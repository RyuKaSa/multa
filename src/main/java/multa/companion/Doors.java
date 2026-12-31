package multa.companion;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Closes behind itself, whatever ended the walk: what it has opened stays on a list until it is shut.
 * Fence gates it shuts in any case, also when somebody else left them open; doors and trapdoors of others stay as they are.
 */
final class Doors {
    /** What it opened itself, and when. */
    private final Map<BlockPos, Integer> opened = new LinkedHashMap<>();
    /** Those it could not get to, and until when it leaves them. */
    private final Map<BlockPos, Integer> given = new HashMap<>();
    private Set<BlockPos> pass = Set.of();
    private int time, passed;
    private String where = "";

    /** The walk needs these cells right now. */
    void passes(BlockPos... cells) {
        pass = Set.of(java.util.Arrays.stream(cells).map(BlockPos::immutable).distinct().toArray(BlockPos[]::new));
        passed = time;
    }

    void open(BlockPos p) {
        BlockPos q = lower(p);
        use(q);
        if (isOpen(Acts.level().getBlockState(q))) {
            opened.put(q, time);
        }
    }

    /** A trapdoor in the way, whichever way it hangs; one it has opened is shut again later, one it has shut stays shut. */
    void turn(BlockPos p) {
        use(p);
        if (isOpen(Acts.level().getBlockState(p))) {
            opened.put(p.immutable(), time);
        } else {
            opened.remove(p);
        }
    }

    private static BlockPos lower(BlockPos p) {
        BlockState s = Acts.level().getBlockState(p);
        return (s.getBlock() instanceof DoorBlock && s.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER ? p.below() : p).immutable();
    }

    private static boolean isOpen(BlockState s) {
        return s.hasProperty(BlockStateProperties.OPEN) && s.getValue(BlockStateProperties.OPEN);
    }

    /** An open gate; one held open by redstone is meant to be open. */
    private static boolean gate(BlockPos p) {
        BlockState s = Acts.level().getBlockState(p);
        return s.getBlock() instanceof FenceGateBlock && isOpen(s) && !s.getValue(BlockStateProperties.POWERED);
    }

    private static AABB cell(BlockPos p) {
        return new AABB(p).expandTowards(0, 1, 0);
    }

    private boolean mine(BlockPos p) { // it stands in it, or is about to go through
        return Acts.me().getBoundingBox().inflate(0.05).intersects(cell(p))
                || time - passed <= 2 && pass.stream().anyMatch(c -> c.equals(p) || c.equals(p.above()) || c.equals(p.below()));
    }

    private static boolean occupied(BlockPos p) {
        return !Acts.level().getEntitiesOfClass(LivingEntity.class, cell(p), e -> e != Acts.me() && e.isAlive()).isEmpty();
    }

    /** Somebody else is using this gate at the moment. */
    private static boolean wanted(BlockPos p) {
        return Acts.level().players().stream().anyMatch(o -> o != Acts.me() && !o.isSpectator() && o.isAlive() && o.position().distanceToSqr(Vec3.atCenterOf(p)) < 25);
    }

    void tick() {
        time++;
        String now = Guard.dimension(Acts.level());
        if (!now.equals(where)) {
            opened.clear();
            given.clear();
            where = now;
        }
        if (Acts.me().containerMenu != Acts.me().inventoryMenu) {
            return;
        }
        for (BlockPos p : List.copyOf(opened.keySet())) {
            if (!Acts.level().isLoaded(p)) {
                continue;
            }
            if (!isOpen(Acts.level().getBlockState(p))) {
                opened.remove(p);
                continue;
            }
            // with somebody in it, it waits as long as it can still reach it
            if (mine(p) || !Acts.me().isWithinBlockInteractionRange(p, 0) || occupied(p) && Acts.me().position().distanceToSqr(Vec3.atCenterOf(p)) < 9) {
                continue;
            }
            use(p);
        }
        if (time % 10 == 0 && Settings.now.level <= 2) {
            for (BlockPos q : BlockPos.betweenClosed(Works.here().offset(-4, -2, -4), Works.here().offset(4, 3, 4))) {
                if (gate(q) && !mine(q) && !wanted(q) && !occupied(q) && Acts.sight(q) != null) {
                    use(q.immutable());
                }
            }
        }
    }

    /** The next one that stands open out of its reach: an own one, or a gate around this place. */
    private BlockPos next(BlockPos middle, int radius) {
        BlockPos me = Works.here(), best = null;
        for (BlockPos p : opened.keySet()) {
            if (p.closerThan(me, 48) && Acts.level().isLoaded(p) && isOpen(Acts.level().getBlockState(p)) && given.getOrDefault(p, 0) < time && !wanted(p)
                    && (best == null || p.distSqr(me) < best.distSqr(me))) {
                best = p;
            }
        }
        if (best != null) {
            return best;
        }
        for (BlockPos q : BlockPos.betweenClosed(middle.offset(-radius, -5, -radius), middle.offset(radius, 5, radius))) {
            if (Acts.level().isLoaded(q) && gate(q) && given.getOrDefault(q, 0) < time && !wanted(q) && (best == null || q.distSqr(me) < best.distSqr(me))) {
                best = q.immutable();
            }
        }
        return best;
    }

    private int looked = -1000;

    /** Goes and shuts what stands open around this place; null when there is nothing to do. */
    Job round(BlockPos middle, int radius) {
        if (time - looked < 100 || Settings.now.level > 2) {
            return null;
        }
        looked = time;
        BlockPos p = next(middle, radius);
        if (p == null) {
            return null;
        }
        return new Job() {
            private final Acts.Walk walk = Acts.Walk.near(p, 2.5, false);
            private boolean there;
            private int waited;

            {
                walk.patience = 1;
            }

            @Override
            public String tick() {
                if (!isOpen(Acts.level().getBlockState(p))) {
                    walk.cancel();
                    looked = -1000; // perhaps there is another one
                    return "ok: shut the " + Things.id(Acts.level().getBlockState(p)) + " at " + Things.at(p);
                }
                if (!there) {
                    String r = walk.tick();
                    if (r == null) {
                        return null;
                    }
                    Acts.still();
                    there = true;
                }
                if (++waited > 60) { // the tick above shuts it as soon as nobody is in the way
                    given.put(p, time + 6000);
                    return FAILED + "could not shut the gate at " + Things.at(p);
                }
                return null;
            }

            @Override
            public void cancel() {
                walk.cancel();
            }

            @Override
            public String progress() {
                return "going to shut the " + Things.id(Acts.level().getBlockState(p)) + " at " + Things.at(p);
            }
        };
    }

    /** Before it leaves the world. */
    void leave() {
        pass = Set.of();
        tick();
    }

    private static void use(BlockPos p) {
        boolean low = Acts.me().isShiftKeyDown(); // with something in the hand the game ignores the click of somebody who crouches
        Acts.me().setShiftKeyDown(false);
        Acts.me().gameMode.useItemOn(Acts.me(), Acts.level(), ItemStack.EMPTY, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(p), Direction.UP, p, false));
        Acts.me().setShiftKeyDown(low);
    }
}
