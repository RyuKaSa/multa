package multa.companion;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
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
    /** How deep it may jump down: three blocks do no harm, more only when there is no other way. */
    int leap = 3;
    /** Everything within reach was looked at and the goal was not there. */
    boolean enclosed;

    private final PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.guess, b.guess));
    private final Long2DoubleOpenHashMap best = new Long2DoubleOpenHashMap();
    private final Long2ObjectOpenHashMap<Boolean> diggable = new Long2ObjectOpenHashMap<>();
    private Node closest;
    private double least = Double.MAX_VALUE;
    int looked;
    int most = MOST;
    List<BlockPos> path;
    boolean complete;

    Route(ServerLevel level, BlockPos start, Predicate<BlockPos> goal, ToDoubleFunction<BlockPos> left, boolean digs, boolean bare) {
        this.level = level;
        if (Math.abs(level.getGameTime() - cleared) > 12000) { // a data pack may have changed what counts as what
            cleared = level.getGameTime();
            KINDS.clear();
        }
        this.goal = goal;
        this.left = left;
        this.digs = digs;
        this.bare = bare;
        Node first = new Node(start, null, 0, left.applyAsDouble(start), 0);
        closest = first;
        open.add(first);
        best.defaultReturnValue(Double.NaN);
        best.put(start.asLong(), 0);
        cells.defaultReturnValue(0);
    }

    boolean flooded;
    /** On long ways under ground: rather stairs of its own than through a dark cave, where monsters shoot from afar. */
    boolean wary;

    /** More than three blocks under the surface: nobody finds a way there before the air is gone. */
    private boolean deep(BlockPos p) {
        for (int i = 0; i <= 4; i++) {
            if (!wet(p.above(i))) {
                return false;
            }
        }
        return true;
    }

    private static int asked = -1;
    private static boolean hushed;

    /** It stands in or right beside the deep dark, where a warden hears every step, block and blow: then it sneaks and leaves its hands off everything. */
    static boolean hush() {
        if (Settings.now.level > 2 || Acts.me().getY() > 36) {
            return false;
        }
        int now = Acts.me().tickCount * 31 + Acts.me().getId();
        if (now / 10 != asked) {
            asked = now / 10;
            BlockPos p = Acts.me().blockPosition();
            hushed = wardens(Acts.level(), p);
            for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                hushed |= wardens(Acts.level(), p.relative(d, 10));
            }
        }
        return hushed;
    }

    /** The deep dark: nobody survives a warden, so one turns around where the sculk begins. */
    static boolean wardens(ServerLevel level, BlockPos p) {
        return p.getY() < 32 && level.hasChunkAt(p) && level.getBiome(p).is(net.minecraft.world.level.biome.Biomes.DEEP_DARK);
    }

    private final Long2ObjectOpenHashMap<Boolean> lavas = new Long2ObjectOpenHashMap<>();

    /** Lava so near that it may run here; looked up for four by four by four blocks at once. */
    private boolean flows(BlockPos p) {
        BlockPos c = new BlockPos(p.getX() >> 2, p.getY() >> 2, p.getZ() >> 2);
        return lavas.computeIfAbsent(c.asLong(), (long k) -> {
            BlockPos a = new BlockPos((c.getX() << 2) - 3, (c.getY() << 2) - 1, (c.getZ() << 2) - 3), b = a.offset(9, 8, 9);
            boolean any = false;
            for (int i = 0; i < 8 && !any; i++) { // most parts of the ground hold no lava at all
                BlockPos e = new BlockPos((i & 1) > 0 ? a.getX() : b.getX(), (i & 2) > 0 ? a.getY() : b.getY(), (i & 4) > 0 ? a.getZ() : b.getZ());
                if (level.isOutsideBuildHeight(e.getY()) || !level.hasChunkAt(e)) {
                    continue;
                }
                var chunk = level.getChunkAt(e);
                any = chunk.getSection(chunk.getSectionIndex(e.getY())).maybeHas(s -> s.getFluidState().is(FluidTags.LAVA));
            }
            if (any) {
                for (BlockPos q : BlockPos.betweenClosed(a, b)) {
                    if (state(level, q).getFluidState().is(FluidTags.LAVA)) {
                        return true;
                    }
                }
            }
            return false;
        });
    }

    /** Open to at least three sides and without any light; a tunnel of its own is not. */
    private boolean cave(BlockPos p) {
        return ask(p, CAVE, () -> hollow(p));
    }

    private boolean hollow(BlockPos p) {
        if (!free(p, true) || level.getMaxLocalRawBrightness(p) > 0) {
            return false;
        }
        int open = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            open += free(p.relative(d), true) ? 1 : 0;
        }
        return open >= 3;
    }

    /** Steps that did not work although they looked possible. */
    java.util.Set<Long> avoid = java.util.Set.of();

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
            double rest = left.applyAsDouble(n.pos);
            if (rest < least && (!wary || (rest += flows(n.pos) || wardens(n.pos) ? 200 : cave(n.pos) ? 40 : 0) < least)) { // it will stand there and plan anew
                least = rest;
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
                || s.is(Blocks.BUBBLE_COLUMN)
                || s.is(Blocks.CAMPFIRE)
                || s.is(Blocks.SOUL_CAMPFIRE)
                || s.getFluidState().is(FluidTags.LAVA)
                || s.is(Blocks.NETHER_PORTAL)
                || s.is(Blocks.END_PORTAL);
    }

    static boolean opens(BlockState s) {
        return s.getBlock() instanceof DoorBlock d && d.type().canOpenByHand()
                || s.getBlock() instanceof FenceGateBlock;
    }

    /** A wooden trapdoor in the way of the head, or of the feet when it hangs in the upper half. */
    static boolean flap(BlockState s, boolean feet) {
        return s.is(BlockTags.WOODEN_TRAPDOORS)
                && !s.getValue(BlockStateProperties.OPEN)
                && !(feet && s.getValue(BlockStateProperties.HALF) == Half.BOTTOM);
    }

    // What is known about a kind of block. Asked once for each kind instead of at every step.
    private static final int HURTS = 1, OPENS = 2, FLAP = 4, WATER = 8, LAVA = 16, CLIMB = 32, BUBBLE = 64, EMPTY = 128, LOW = 256, FLOOR = 512, RUBBLE = 1024;
    // what is known about a place, besides: always two bits, asked and yes
    private static final int KNOWN = 1 << 12, NEAR = 1 << 13, SCULK = 1 << 15, CAVE = 1 << 17;
    private static final Reference2IntOpenHashMap<BlockState> KINDS = new Reference2IntOpenHashMap<>();
    private static long cleared;

    static {
        KINDS.defaultReturnValue(-1);
    }

    private static int kind(ServerLevel level, BlockPos p) {
        BlockState s = state(level, p);
        int k = KINDS.getInt(s);
        if (k >= 0) {
            return k;
        }
        VoxelShape shape = s.getCollisionShape(level, p);
        boolean opens = opens(s), hurts = hurts(s);
        double top = shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
        k = (hurts ? HURTS : 0) | (opens ? OPENS : 0)
                | (s.is(BlockTags.WOODEN_TRAPDOORS) ? FLAP : 0)
                | (s.getFluidState().is(FluidTags.WATER) ? WATER : 0)
                | (s.getFluidState().is(FluidTags.LAVA) ? LAVA : 0)
                | (s.is(BlockTags.CLIMBABLE) ? CLIMB : 0)
                | (s.is(Blocks.BUBBLE_COLUMN) ? BUBBLE : 0)
                | (shape.isEmpty() ? EMPTY : top <= 0.51 ? LOW : 0)
                | (!shape.isEmpty() && !opens && top > 0.51 && top <= 1.0 && carries(shape) && !s.is(Blocks.MAGMA_BLOCK) && !hurts ? FLOOR : 0)
                | (Things.id(s).matches("stone|dirt|grass_block|deepslate|granite|diorite|andesite|tuff|cobblestone|netherrack|coarse_dirt|cobbled_deepslate|blackstone|basalt") ? RUBBLE : 0);
        if (!s.getBlock().hasDynamicShape()) {
            KINDS.put(s, k);
        }
        return k;
    }

    private static final VoxelShape MIDDLE = net.minecraft.world.phys.shapes.Shapes.box(0.2, 0.51, 0.2, 0.8, 1, 0.8);

    /** Somebody in the middle of the cell above stands on it. The plate of an open trapdoor is as high, but it hangs at the side. */
    private static boolean carries(VoxelShape shape) {
        return net.minecraft.world.phys.shapes.Shapes.joinIsNotEmpty(shape, MIDDLE, net.minecraft.world.phys.shapes.BooleanOp.AND);
    }

    private static boolean free(int k, boolean feet) {
        return (k & HURTS) == 0 && (k & (OPENS | FLAP | EMPTY | (feet ? LOW : 0))) != 0;
    }

    /** Can a body be inside this cell? Low things such as carpets, slabs and paths are fine for the feet. */
    static boolean free(ServerLevel level, BlockPos p, boolean feet) {
        return free(kind(level, p), feet);
    }

    static boolean wet(ServerLevel level, BlockPos p) {
        return state(level, p).getFluidState().is(FluidTags.WATER);
    }

    /** What was already asked on this search. */
    private final Long2IntOpenHashMap cells = new Long2IntOpenHashMap(1024);

    private int cell(BlockPos p) {
        long at = p.asLong();
        int k = cells.get(at);
        if (k == 0) {
            k = KNOWN | kind(level, p);
            cells.put(at, k);
        }
        return k;
    }

    private boolean ask(BlockPos p, int what, java.util.function.BooleanSupplier answer) {
        int k = cell(p);
        if ((k & what) == 0) {
            boolean yes = answer.getAsBoolean();
            k |= what | (yes ? what << 1 : 0);
            cells.put(p.asLong(), k);
            return yes;
        }
        return (k & what << 1) != 0;
    }

    private boolean free(BlockPos p, boolean feet) {
        return free(cell(p), feet);
    }

    private boolean wet(BlockPos p) {
        return (cell(p) & WATER) != 0;
    }

    private boolean climbs(BlockPos p) {
        return (cell(p) & CLIMB) != 0;
    }

    private boolean stands(BlockPos p) {
        int k = cell(p);
        return (k & BUBBLE) == 0 && ((k & (WATER | CLIMB | LOW)) != 0 || (cell(p.below()) & FLOOR) != 0);
    }

    private boolean lava(BlockPos p) {
        return ask(p, NEAR, () -> {
            for (int y = 0; y < 2; y++) {
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    if ((cell(p.above(y).relative(d)) & LAVA) != 0) {
                        return true;
                    }
                }
            }
            return (cell(p.above(2)) & LAVA) != 0;
        });
    }

    private boolean wardens(BlockPos p) {
        return p.getY() < 32 && ask(p, SCULK, () -> wardens(level, p));
    }

    /** Lava directly beside or over somebody standing here; it flows, so what is dry now may not be so in a moment. */
    static boolean lava(ServerLevel level, BlockPos p) {
        for (int y = 0; y < 2; y++) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (state(level, p.above(y).relative(d)).getFluidState().is(FluidTags.LAVA)) {
                    return true;
                }
            }
        }
        return state(level, p.above(2)).getFluidState().is(FluidTags.LAVA);
    }

    static boolean stands(ServerLevel level, BlockPos p) {
        int k = kind(level, p); // a bubble column pulls down, or throws up
        return (k & BUBBLE) == 0 && ((k & (WATER | CLIMB | LOW)) != 0 || (kind(level, p.below()) & FLOOR) != 0);
    }

    /** What it costs to have this cell free: 0 when it is, more when it has to be dug, or -1 if that is not possible. */
    private double clear(BlockPos p, boolean feet) {
        if (free(p, feet)) {
            return 0;
        }
        if (!digs) {
            return -1;
        }
        if (state(level, p).is(Blocks.POWDER_SNOW)) { // two blows, with anything
            return mayDig(level, p, flooded) ? 3 : -1;
        }
        Boolean can = diggable.get(p.asLong());
        if (can == null) {
            can = mayDig(level, p, flooded) && (bare || Acts.canHarvest(state(level, p)));
            diggable.put(p.asLong(), can);
        }
        if (!can) {
            return -1;
        }
        double hard = state(level, p).getDestroySpeed(level, p);
        if (wary && Acts.canHarvest(state(level, p))) { // about what it takes in time, compared with steps
            return 1.5 + Math.min(8, hard);
        }
        return Acts.canHarvest(state(level, p)) ? 4 + 2 * Math.min(8, hard) : 6 + 18 * hard; // by hand it takes ages
    }

    /** A block may be set where nothing is, but not in protected places, because there it could never be taken away again. */
    private boolean maySet(BlockPos p) {
        BlockState s = state(level, p);
        Builder.Site site = Builder.site();
        if (site != null && !site.away) { // scaffolding may stand everywhere, because it is taken down again
            return s.canBeReplaced() && !hurts(s) && !site.planned(p);
        }
        return s.canBeReplaced() && s.getFluidState().isEmpty() && !hurts(s) && Guard.place(level, p) == null;
    }

    static boolean mayDig(ServerLevel level, BlockPos p) {
        return mayDig(level, p, false);
    }

    /** flooded: it is in the water already and has to get out. */
    static boolean mayDig(ServerLevel level, BlockPos p, boolean flooded) {
        BlockState s = state(level, p);
        if (s.getDestroySpeed(level, p) < 0
                || !s.getFluidState().isEmpty()
                || hurts(s) && !s.is(Blocks.POWDER_SNOW)
                || Guard.refuses(level, p) != null) {
            return false;
        }
        for (Direction d : Direction.values()) { // never open a way for water or lava
            BlockState n = state(level, p.relative(d));
            if (!n.getFluidState().isEmpty() && !(flooded && n.getFluidState().is(FluidTags.WATER)) || d == Direction.UP && n.getBlock() instanceof FallingBlock) {
                return false;
            }
        }
        return true;
    }

    private void go(Node from, BlockPos to, double cost) {
        go(from, to, cost, 0);
    }

    private void go(Node from, BlockPos to, double cost, int sets) {
        if (avoid.contains(to.asLong()) || !flooded && deep(to) && !deep(from.pos)) {
            return;
        }
        if (wary && lava(to) && !lava(from.pos)) {
            return;
        }
        double total = from.cost + cost + (wet(to) && wet(to.above()) ? 12 : 0) // under water there is no air and it is slow
                + (lava(to) ? 15 : 0)
                + (wary && cave(to) ? 14 : 0)
                + (wary && flows(to) ? 25 : 0)
                + (wardens(to) && !Multa.cur.brain.accompanies() ? wary ? 20 : 60 : 0);
        double old = best.get(to.asLong());
        if (Double.isNaN(old) || total < old - 1e-9) {
            best.put(to.asLong(), total);
            open.add(new Node(to, from, total, total + left.applyAsDouble(to), from.used + sets));
        }
    }

    /** What it digs on this step and can set again: straight up through rock it stands on what it has just dug. */
    private int gains(BlockPos... cells) {
        if (blocks < 0) { // it sets none anyway
            return 0;
        }
        int n = 0;
        for (BlockPos p : cells) {
            int k = cell(p);
            n += !free(k, false) && (k & RUBBLE) != 0 && Acts.canHarvest(state(level, p)) ? 1 : 0;
        }
        return n;
    }

    /** Would it have dug this block away itself on the way to here? In a tight spiral one stair is the ceiling of another. */
    private boolean gone(Node n, BlockPos floor) {
        if (!digs) {
            return false;
        }
        int i = 0;
        for (Node a = n; a != null && i < 10; a = a.from, i++) {
            if (floor.equals(a.pos) || floor.equals(a.pos.above()) || a.from != null && a.pos.getY() > a.from.pos.getY() && floor.equals(a.from.pos.above(2))) {
                return true;
            }
        }
        return false;
    }

    private void around(Node n) {
        BlockPos p = n.pos;
        boolean swims = wet(p);
        double head = clear(p.above(2), false);
        boolean sets = blocks >= 0 && n.used < blocks && !swims && !climbs(p);
        if (sets && head >= 0 && (free(p, true) ? maySet(p) : Guard.place(level, p) == null)) { // where it stands may still be rock now // jumps and sets a block under itself
            go(n, p.above(), 5 + head, head > 0 ? 1 - gains(p.above(2)) : 1);
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos q = p.relative(d);
            double feet = clear(q, true), top = clear(q.above(), false);
            if (feet >= 0 && top >= 0) {
                double cost = 1 + feet + top + (wet(q) ? 1.5 : 0);
                if (stands(q) && !gone(n, q.below())) {
                    go(n, q, cost, feet + top > 0 ? -gains(q, q.above()) : 0);
                } else if (feet == 0) {
                    if (sets && maySet(q.below())) { // a bridge
                        go(n, q, cost + 6, 1);
                    }
                    BlockPos down = q;
                    for (int fall = 1; fall <= leap || wet(down.below()) && fall < 20; fall++) {
                        down = down.below();
                        if (!free(down, true)) {
                            break;
                        }
                        if (stands(down)) {
                            go(n, down, cost + fall * 0.6 + (fall > 3 && !wet(down) ? (fall - 3) * 6 : 0));
                            break;
                        }
                    }
                }
                if (digs) { // a step down, dug as stairs
                    BlockPos low = q.below();
                    double hole = clear(low, true);
                    if (hole > 0 && stands(low) && !gone(n, low.below())) {
                        go(n, low, cost + hole + 1);
                    }
                }
            }
            if (head >= 0) {
                BlockPos up = q.above();
                double a = clear(up, true), b = clear(up.above(), false);
                if (a >= 0 && b >= 0 && stands(up) && !gone(n, q)) {
                    go(n, up, 2 + head + (swims ? 5 : 1) * (a + b), digs && a + b + head > 0 ? -gains(p.above(2), up, up.above()) : 0); // digging while afloat takes five times as long
                }
            }
            Direction side = d.getClockWise();
            BlockPos corner = q.relative(side);
            if (feet == 0
                    && top == 0
                    && free(p.relative(side), true)
                    && free(p.relative(side).above(), false)
                    && free(corner, true)
                    && free(corner.above(), false)
                    && stands(corner)
                    && !opens(state(level, q))
                    && !opens(state(level, p))
                    && !opens(state(level, corner))) {
                go(n, corner, 1.42 + (wet(corner) ? 1.5 : 0));
            }
        }
        if ((swims || climbs(p)) && head == 0) {
            if (stands(p.above())) {
                go(n, p.above(), 1.5);
            }
        }
        if (free(p.below(), true) && (wet(p.below()) || climbs(p.below()))) {
            go(n, p.below(), 1.5);
        }
    }
}
