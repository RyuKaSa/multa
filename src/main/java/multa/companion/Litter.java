package multa.companion;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** What its walks have changed on the land: steps set under itself, and holes near a home. It takes the ones away and fills the others. */
final class Litter {
    private static final int FAR = 24, MOST = 200;
    /** What it set, and what stood there then. */
    private final Map<BlockPos, BlockState> laid = new LinkedHashMap<>();
    private final Map<BlockPos, BlockState> holes = new LinkedHashMap<>();
    private final Map<BlockPos, Integer> tries = new HashMap<>();

    static boolean home(BlockPos p) {
        return Route.homes(Acts.level()).stream().anyMatch(h -> Math.abs(p.getX() - h.getX()) <= 40 && Math.abs(p.getZ() - h.getZ()) <= 40 && Math.abs(p.getY() - h.getY()) <= 16);
    }

    /** Under the ground nobody sees it, and there it may be the way back. */
    private static boolean seen(BlockPos p) {
        int ground = Integer.MAX_VALUE;
        for (int x = -4; x <= 4; x += 4) {
            for (int z = -4; z <= 4; z += 4) {
                ground = Math.min(ground, Acts.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX() + x, p.getZ() + z));
            }
        }
        return p.getY() >= ground - 4;
    }

    /** upright: a step under its own feet; else a bridge, which only goes away at home. */
    void laid(BlockPos p, boolean upright) {
        Builder.Site site = Builder.site();
        if (Acts.level().dimensionType().hasSkyLight() && (site == null || site.away) && (home(p) || upright && seen(p))) {
            laid.put(p.immutable(), Acts.level().getBlockState(p));
            tries.remove(p);
            while (laid.size() > MOST) {
                laid.remove(laid.keySet().iterator().next());
            }
        }
    }

    /** It is about to dig here to get on. */
    void digs(BlockPos p) {
        BlockState s = Acts.level().getBlockState(p);
        if (laid.remove(p) == null && home(p) && Things.id(s).matches("grass_block|dirt|coarse_dirt|sand|gravel|stone|cobblestone|andesite|diorite|granite|podzol|mud|clay") && seen(p)) {
            holes.put(p.immutable(), s);
            while (holes.size() > MOST) {
                holes.remove(holes.keySet().iterator().next());
            }
        }
    }

    private static boolean fills(BlockState was, String item) {
        String n = Things.id(was);
        return item.equals(n) || n.matches("grass_block|podzol") && item.equals("dirt") || n.equals("stone") && item.equals("cobblestone");
    }

    private void sift() {
        laid.entrySet().removeIf(e -> Acts.level().isLoaded(e.getKey()) && Acts.level().getBlockState(e.getKey()).getBlock() != e.getValue().getBlock());
        holes.keySet().removeIf(p -> Acts.level().isLoaded(p) && !Acts.level().getBlockState(p).canBeReplaced());
    }

    /** Does it stand on blocks of its own? */
    boolean under() {
        return laid.containsKey(Works.here().below());
    }

    private BlockPos next() {
        BlockPos me = Works.here(), best = null;
        if (laid.containsKey(me.below())) { // it stands on top of them: down with it, block by block
            return me.below();
        }
        double least = Double.MAX_VALUE;
        for (BlockPos p : laid.keySet()) {
            double d = p.distSqr(me) - 4 * p.getY();
            if (p.closerThan(me, FAR) && d < least) {
                least = d;
                best = p;
            }
        }
        return best;
    }

    private BlockPos hole() {
        BlockPos me = Works.here();
        return holes.entrySet().stream().filter(e -> e.getKey().closerThan(me, FAR) && !me.equals(e.getKey()) && !me.equals(e.getKey().below())
                && Acts.have(s -> fills(e.getValue(), Things.id(s))) > 0).map(Map.Entry::getKey).min(java.util.Comparator.comparingDouble(p -> p.getY() * 100 + p.distSqr(me))).orElse(null);
    }

    /** Beside the pit and higher than all of it: who fills it from inside takes away the own way out. */
    private Job out(BlockPos at) {
        int top = holes.keySet().stream().filter(p -> p.closerThan(at, 8)).mapToInt(BlockPos::getY).max().orElse(at.getY());
        return new Acts.Walk(p -> p.getY() > top && !holes.containsKey(p.below()) && p.closerThan(at, 4.3),
                p -> Math.sqrt(p.distSqr(at)) + 2 * Math.max(0, top + 1 - p.getY()), false, "the edge of the hole at " + Things.at(at));
    }

    /** Null when there is nothing to tidy up here. */
    Job tidy() {
        if (laid.isEmpty() && holes.isEmpty()) {
            return null;
        }
        sift();
        if (next() == null && hole() == null) {
            return null;
        }
        return Guard.asked(laid::containsKey, new Job.Script() {
            private BlockPos at;
            private boolean there, fills;
            private int taken, filled, steps;

            private void lost() {
                if (tries.merge(at, 1, Integer::sum) > 2) {
                    laid.remove(at);
                    holes.remove(at);
                }
                at = null;
            }

            @Override
            Job next() {
                if (at != null && !there) {
                    there = true;
                    if (!Job.ok(last)) {
                        lost();
                    } else if (fills) {
                        BlockState was = holes.get(at);
                        String r = was == null ? Job.FAILED : Acts.place(at, s -> fills(was, Things.id(s)));
                        if (Job.ok(r)) {
                            filled++;
                            holes.remove(at);
                            at = null;
                            return Job.pause(4);
                        }
                        lost();
                    } else {
                        Acts.Dig d = new Acts.Dig(at, true);
                        d.bare = true;
                        return d;
                    }
                } else if (at != null) {
                    if (Job.ok(last)) {
                        laid.remove(at);
                        taken++;
                        at = null;
                        return Job.pause(6); // it falls onto the next one
                    }
                    lost();
                }
                sift();
                at = steps++ > 120 ? null : Litter.this.next();
                fills = at == null;
                at = at == null && steps < 120 ? hole() : at;
                if (at == null) {
                    if (taken + filled > 0) {
                        Companion.log("tidied up: took away " + taken + " blocks it had set on its way" + (filled > 0 ? ", filled " + filled + " holes" : ""));
                    }
                    return done("ok");
                }
                there = false;
                return at.equals(Works.here().below()) ? Job.pause(1) : fills ? out(at) : Acts.reach(at, false);
            }

            @Override
            public String progress() {
                return "taking away its scaffolding, " + laid.size() + " left";
            }
        });
    }
}
