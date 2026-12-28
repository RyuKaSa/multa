package multa.companion;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Finds a way on foot (A*), a few hundred steps per tick so that the server never notices. */
final class Route {
    private static final int PER_TICK = 700;
    static final int MOST = 14000;

    private record Node(BlockPos pos, Node from, double cost, double guess, int used) {}

    private final ServerLevel level;
    private final Predicate<BlockPos> goal;
    private final ToDoubleFunction<BlockPos> left;
    /** May it dig through what the rules allow? */
    private final boolean digs;
    /** The hard way: also digs what drops nothing by hand, and sets blocks under itself, up to so many. */
    private final boolean bare;
    /** How many blocks it may set down on the way. */
    int blocks;
    /** Everything within reach was looked at and the goal was not there. */
    boolean enclosed;

    private final PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.guess, b.guess));
    private final Long2ObjectOpenHashMap<Double> best = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<Boolean> diggable = new Long2ObjectOpenHashMap<>();
    private Node closest;
    private int looked;
    int most = MOST;
    List<BlockPos> path;
    boolean complete;

    Route(ServerLevel level, BlockPos start, Predicate<BlockPos> goal, ToDoubleFunction<BlockPos> left, boolean digs, boolean bare) {
        this.level = level;
        this.goal = goal;
        this.left = left;
        this.digs = digs;
        this.bare = bare;
        Node first = new Node(start, null, 0, left.applyAsDouble(start), 0);
        closest = first;
        open.add(first);
        best.put(start.asLong(), (Double) 0.0);
    }

    /** True as soon as path is set. */
    boolean step() {
        for (int i = 0; i < PER_TICK; i++) {
            Node n = open.poll();
            if (n == null || looked++ > most) {
                enclosed = n == null;
                finish(closest);
                return true;
            }
            if (n.cost > best.get(n.pos.asLong())) {
                continue;
            }
            if (goal.test(n.pos)) {
                complete = true;
                finish(n);
                return true;
            }
            if (left.applyAsDouble(n.pos) < left.applyAsDouble(closest.pos)) {
                closest = n;
            }
            around(n);
        }
        return false;
    }

    private void finish(Node n) {
        path = new ArrayList<>();
        for (; n != null; n = n.from) {
            path.add(n.pos);
        }
        Collections.reverse(path);
    }

    static BlockState state(ServerLevel level, BlockPos p) {
        LevelChunk c = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
        return c == null ? Blocks.BARRIER.defaultBlockState() : c.getBlockState(p);
    }

    private static boolean hurts(BlockState s) {
        return s.is(Blocks.FIRE)
                || s.is(Blocks.SOUL_FIRE)
                || s.is(Blocks.CACTUS)
                || s.is(Blocks.SWEET_BERRY_BUSH)
                || s.is(Blocks.WITHER_ROSE)
                || s.is(Blocks.COBWEB)
                || s.is(Blocks.POWDER_SNOW)
                || s.is(Blocks.CAMPFIRE)
                || s.is(Blocks.SOUL_CAMPFIRE)
                || s.getFluidState().is(FluidTags.LAVA)
                || s.is(Blocks.NETHER_PORTAL)
                || s.is(Blocks.END_PORTAL);
    }

    private static boolean opens(BlockState s) {
        return s.getBlock() instanceof DoorBlock d && d.type().canOpenByHand()
                || s.getBlock() instanceof FenceGateBlock;
    }

    /** A wooden trapdoor in the way of the head, or of the feet when it hangs in the upper half. */
    static boolean flap(BlockState s, boolean feet) {
        return s.is(BlockTags.WOODEN_TRAPDOORS)
                && !s.getValue(BlockStateProperties.OPEN)
                && !(feet && s.getValue(BlockStateProperties.HALF) == Half.BOTTOM);
    }

    /** Can a body be inside this cell? Low things such as carpets, slabs and paths are fine for the feet. */
    static boolean free(ServerLevel level, BlockPos p, boolean feet) {
        BlockState s = state(level, p);
        if (hurts(s)) {
            return false;
        }
        if (opens(s) || s.is(BlockTags.WOODEN_TRAPDOORS)) {
            return true;
        }
        VoxelShape shape = s.getCollisionShape(level, p);
        return shape.isEmpty() || feet && shape.max(Direction.Axis.Y) <= 0.51;
    }

    static boolean wet(ServerLevel level, BlockPos p) {
        return state(level, p).getFluidState().is(FluidTags.WATER);
    }

    private static boolean climbs(ServerLevel level, BlockPos p) {
        return state(level, p).is(BlockTags.CLIMBABLE);
    }

    static boolean stands(ServerLevel level, BlockPos p) {
        if (wet(level, p) || climbs(level, p)) {
            return true;
        }
        VoxelShape here = state(level, p).getCollisionShape(level, p);
        if (!here.isEmpty() && here.max(Direction.Axis.Y) <= 0.51) {
            return true;
        }
        BlockState below = state(level, p.below());
        VoxelShape shape = below.getCollisionShape(level, p.below());
        return !shape.isEmpty()
                && !opens(below)
                && shape.max(Direction.Axis.Y) > 0.51
                && shape.max(Direction.Axis.Y) <= 1.0
                && !below.is(Blocks.MAGMA_BLOCK)
                && !hurts(below);
    }

    /** What it costs to have this cell free: 0 when it is, more when it has to be dug, or -1 if that is not possible. */
    private double clear(BlockPos p, boolean feet) {
        if (free(level, p, feet)) {
            return 0;
        }
        if (!digs) {
            return -1;
        }
        Boolean can = diggable.get(p.asLong());
        if (can == null) {
            can = mayDig(level, p) && (bare || Acts.canHarvest(state(level, p)));
            diggable.put(p.asLong(), can);
        }
        if (!can) {
            return -1;
        }
        double hard = state(level, p).getDestroySpeed(level, p);
        return Acts.canHarvest(state(level, p)) ? 4 + 2 * Math.min(8, hard) : 6 + 18 * hard; // by hand it takes ages
    }

    /** A block may be set where nothing is, but not in protected places, because there it could never be taken away again. */
    private boolean maySet(BlockPos p) {
        BlockState s = state(level, p);
        return s.canBeReplaced() && s.getFluidState().isEmpty() && !hurts(s) && Guard.place(level, p) == null;
    }

    static boolean mayDig(ServerLevel level, BlockPos p) {
        BlockState s = state(level, p);
        if (s.getDestroySpeed(level, p) < 0
                || !s.getFluidState().isEmpty()
                || hurts(s)
                || Guard.refuses(level, p) != null) {
            return false;
        }
        for (Direction d : Direction.values()) { // never open a way for water or lava
            BlockState n = state(level, p.relative(d));
            if (!n.getFluidState().isEmpty() || d == Direction.UP && n.getBlock() instanceof FallingBlock) {
                return false;
            }
        }
        return true;
    }

    private void go(Node from, BlockPos to, double cost) {
        go(from, to, cost, 0);
    }

    private void go(Node from, BlockPos to, double cost, int sets) {
        double total = from.cost + cost;
        Double old = best.get(to.asLong());
        if (old == null || total < old - 1e-9) {
            best.put(to.asLong(), (Double) total);
            open.add(new Node(to, from, total, total + left.applyAsDouble(to), from.used + sets));
        }
    }

    private void around(Node n) {
        BlockPos p = n.pos;
        boolean swims = wet(level, p);
        double head = clear(p.above(2), false);
        boolean sets = n.used < blocks && !swims && !climbs(level, p);
        if (sets && head >= 0 && maySet(p)) { // jumps and sets a block under itself
            go(n, p.above(), 5 + head, 1);
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos q = p.relative(d);
            double feet = clear(q, true), top = clear(q.above(), false);
            if (feet >= 0 && top >= 0) {
                double cost = 1 + feet + top + (wet(level, q) ? 1.5 : 0);
                if (stands(level, q)) {
                    go(n, q, cost);
                } else if (feet == 0) {
                    if (sets && maySet(q.below())) { // a bridge
                        go(n, q, cost + 6, 1);
                    }
                    BlockPos down = q;
                    for (int fall = 1; fall <= 3 || wet(level, down.below()) && fall < 20; fall++) {
                        down = down.below();
                        if (!free(level, down, true)) {
                            break;
                        }
                        if (stands(level, down)) {
                            go(n, down, cost + fall * 0.6);
                            break;
                        }
                    }
                }
                if (digs) { // a step down, dug as stairs
                    BlockPos low = q.below();
                    double hole = clear(low, true);
                    if (hole > 0 && stands(level, low)) {
                        go(n, low, cost + hole + 1);
                    }
                }
            }
            if (head >= 0) {
                BlockPos up = q.above();
                double a = clear(up, true), b = clear(up.above(), false);
                if (a >= 0 && b >= 0 && stands(level, up) && !(swims && a > 0)) {
                    go(n, up, 2 + head + a + b);
                }
            }
            Direction side = d.getClockWise();
            BlockPos corner = q.relative(side);
            if (feet == 0
                    && top == 0
                    && free(level, p.relative(side), true)
                    && free(level, p.relative(side).above(), false)
                    && free(level, corner, true)
                    && free(level, corner.above(), false)
                    && stands(level, corner)
                    && !opens(state(level, q))
                    && !opens(state(level, p))
                    && !opens(state(level, corner))) {
                go(n, corner, 1.42 + (wet(level, corner) ? 1.5 : 0));
            }
        }
        if ((swims || climbs(level, p)) && head == 0) {
            if (stands(level, p.above())) {
                go(n, p.above(), 1.5);
            }
        }
        if (free(level, p.below(), true) && (wet(level, p.below()) || climbs(level, p.below()))) {
            go(n, p.below(), 1.5);
        }
    }
}
