package multa.companion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;

/** Makes a new field: ground beside water is tilled and planted at once. Without water it stays dry and grows slower. */
final class Field extends Job.Script {
    static final String SEEDS = "wheat_seeds|carrot|potato|beetroot_seeds|melon_seeds|pumpkin_seeds|torchflower_seeds|pitcher_pod";
    private final String seed;
    private final int count;
    private final BlockPos middle;
    private List<BlockPos> tiles;
    private BlockPos at;
    private int step, set, dry, lost;
    private String why = "";

    Field(String seed, int count, BlockPos middle) {
        this.seed = seed;
        this.count = count;
        this.middle = middle;
    }

    static Job till(String seed, int count, BlockPos middle) {
        if (!seed.matches(SEEDS)) {
            return Tools.now(Job.FAILED + seed + " does not grow on a field; these do: " + SEEDS.replace("|", ", "));
        }
        Job hoe = Acts.have(s -> Things.id(s).endsWith("_hoe")) > 0 ? Job.pause(0) : new Works.Get("wooden_hoe", 1, Set.of());
        return Tools.then(hoe, () -> Tools.then(Acts.have(seed) >= Math.min(count, 4) ? Job.pause(0) : new Works.Get(seed, Math.min(count, 16), Set.of()), () -> new Field(seed, count, middle)));
    }

    private static boolean ground(BlockPos p) {
        BlockState s = Acts.level().getBlockState(p), over = Acts.level().getBlockState(p.above());
        return Things.id(s).matches("grass_block|dirt|dirt_path|farmland") && over.canBeReplaced() && over.getFluidState().isEmpty()
                && Acts.level().getBlockState(p.above(2)).getCollisionShape(Acts.level(), p.above(2)).isEmpty()
                && !Guard.byPeople(Acts.level(), p) && mayTill(p);
    }

    /** Grass and earth at its own places too: a field breaks nothing. Never at a place of another multa, nor what was built. */
    private static boolean mayTill(BlockPos p) {
        Settings.Place there = Guard.at(Acts.level(), p);
        Builder.Site site = Builder.site();
        return (there == null || there.known()) && (site == null || !site.planned(p.above()));
    }

    private static boolean wet(BlockPos p) {
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-4, 0, -4), p.offset(4, 1, 4))) {
            if (Acts.level().getFluidState(q).is(FluidTags.WATER)) {
                return true;
            }
        }
        return false;
    }

    /** Tiles that lie together: around the best spot, level, by the water if there is some. */
    private List<BlockPos> choose() {
        List<BlockPos> all = new ArrayList<>();
        for (int x = -32; x <= 32; x++) {
            for (int z = -32; z <= 32; z++) {
                int y = View.ground(middle.getX() + x, middle.getY(), middle.getZ() + z);
                BlockPos p = new BlockPos(middle.getX() + x, y - 1, middle.getZ() + z);
                if (y != Integer.MIN_VALUE && Math.abs(y - middle.getY()) < 16 && ground(p)) {
                    all.add(p);
                }
            }
        }
        List<BlockPos> wet = all.stream().filter(p -> p.closerThan(middle, 14) && wet(p)).toList(); // water close by is worth some steps, but the field stays where it was wanted
        List<BlockPos> from = wet.size() >= Math.min(count, 6) ? wet : all;
        Set<BlockPos> can = new HashSet<>(from);
        BlockPos best = null;
        double most = -1e9;
        for (BlockPos p : from) {
            int near = 0;
            for (int x = -2; x <= 2; x++) {
                for (int z = -2; z <= 2; z++) {
                    near += can.contains(p.offset(x, 0, z)) ? 1 : 0;
                }
            }
            double worth = Math.min(near, count) * 3 - Math.sqrt(p.distSqr(middle)) - (p.closerThan(middle, 3) ? 20 : 0);
            if (worth > most) {
                most = worth;
                best = p;
            }
        }
        if (best == null) {
            return new ArrayList<>();
        }
        BlockPos b = best;
        Comparator<BlockPos> near = Comparator.comparingDouble(p -> p.distSqr(b) + (can.contains(p) ? 0 : 200)); // dry ground only when the wet does not suffice
        return new ArrayList<>(all.stream().filter(p -> p.closerThan(b, 9) && Math.abs(p.getY() - b.getY()) <= 1).sorted(near).limit(count * 2L).toList());
    }

    @Override
    Job next() {
        if (tiles == null) {
            if (!Works.here().closerThan(middle, 40) && step == 0) {
                step = 1;
                return Trail.travel(middle, 6, false);
            }
            step = 0;
            tiles = choose();
            tiles.stream().limit(count).reduce(BlockPos::min).ifPresent(low -> Multa.cur.glow.area(low, tiles.stream().limit(count).reduce(BlockPos::max).orElse(low), () -> set < count));
        }
        if (at != null && step == 1 && !Job.ok(last)) {
            why = last;
        }
        if (at != null && step == 1) { // stands beside it
            BlockPos p = at, over = at.above();
            step = 0;
            if (!Job.ok(last) || !ground(p)) {
                lost++;
                at = null;
            } else if (!Acts.level().getBlockState(over).isAir()) {
                step = 1; // the grass on it first
                return new Acts.Dig(over, true);
            } else {
                step = 2;
                if (!Things.id(Acts.level().getBlockState(p)).equals("farmland")) {
                    Acts.hold(s -> Things.id(s).endsWith("_hoe"));
                    String r = Acts.useTop(p);
                    if (!Job.ok(r)) { // from the side it works as well
                        String first = r;
                        r = Acts.use(p);
                        why = Job.ok(r) ? why : first.replace(Job.FAILED, "") + " (with the " + Things.id(Acts.me().getMainHandItem()) + " in the hand on " + Things.id(Acts.level().getBlockState(p)) + " at " + Things.at(p)
                                + ", over it " + Things.id(Acts.level().getBlockState(over)) + ", standing at " + Things.at(Works.here()) + ")";
                        if (!Job.ok(r)) {
                            Companion.log("the hoe did nothing: " + why);
                        }
                    }
                }
                return Job.pause(5);
            }
        }
        if (at != null && step == 2) {
            step = 0;
            BlockPos p = at;
            at = null;
            if (Things.id(Acts.level().getBlockState(p)).equals("farmland")) {
                String r = Acts.place(p.above(), s -> Things.id(s).equals(seed));
                if (Job.ok(r)) {
                    set++;
                    dry += wet(p) ? 0 : 1;
                    return Job.pause(4);
                }
                why = r;
            }
            lost++;
        }
        if (set >= count || tiles.isEmpty() || Acts.have(seed) == 0 || lost > 12 || Acts.have(s -> Things.id(s).endsWith("_hoe")) == 0) {
            return set == 0 ? fail((lost > 0 ? "could not make a field near " : "found no ground near ") + Things.at(middle) + " for a field; it needs grass or dirt with nothing on it, best beside water" + (why.isEmpty() ? "" : "; " + why.replace(FAILED, "")))
                    : done("ok: made a field and planted " + set + " " + seed + " around " + Things.at(Works.here()) + (dry > 0 ? "; " + dry + " of them have no water within 4 blocks and grow slower" : "; water is near") + ". It takes some days; then farm harvests and plants anew");
        }
        BlockPos p = tiles.removeFirst();
        at = p;
        step = 1;
        return Acts.me().isWithinBlockInteractionRange(p, -0.5) && Acts.seen(p) ? Job.pause(0)
                : new Acts.Walk(q -> q.distSqr(p) <= 9 && !q.equals(p.above()), q -> Acts.Walk.flat(q, p), false, Things.at(p));
    }

    @Override
    public String progress() {
        return "making a field, " + set + "/" + count;
    }
}
