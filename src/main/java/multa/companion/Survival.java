package multa.companion;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BiomeTags;

/** When its own life is at stake it helps itself, whatever its work is: food first, then iron on its body and in its hands. */
final class Survival {
    /** Raw, and what the furnace makes of it. */
    static final Map<String, String> COOKED = Map.of("beef", "cooked_beef", "porkchop", "cooked_porkchop", "mutton", "cooked_mutton", "chicken", "cooked_chicken",
            "rabbit", "cooked_rabbit", "cod", "cooked_cod", "salmon", "cooked_salmon", "potato", "baked_potato");
    private static final List<String> CROPS = List.of("potatoes", "carrots", "wheat", "melon", "sweet_berry_bush");
    private static final List<String> GAME = List.of("cow", "pig", "sheep", "chicken", "rabbit");
    private static final int ENOUGH = 8;

    private Survival() {}

    /** Hungry, or hurt and without the food to get well again. */
    static boolean needs() {
        int food = Acts.me().getFoodData().getFoodLevel();
        return food <= 14 || food < 18 && Acts.me().getHealth() <= 12;
    }

    private static boolean day() {
        return !Mine.Work.night() && Acts.level().getOverworldClockTime() % 24000 < 10500 && Guard.dimension(Acts.level()).equals("minecraft:overworld");
    }

    /** What can be eaten or made into food at once, raw or not. */
    private static int food() {
        var bag = Works.bag();
        return Upkeep.meals() + COOKED.keySet().stream().mapToInt(i -> bag.getOrDefault(i, 0)).sum() + bag.getOrDefault("wheat", 0) / 3;
    }

    /** Land outside of the reach of every named place, as near as there is some; null if it stands on such land already. */
    static BlockPos away() {
        BlockPos me = Works.here();
        if (Guard.farmed(Acts.level(), me, 12) == null) {
            return null;
        }
        double turn = Acts.me().getRandom().nextDouble() * Math.PI * 2;
        for (int far = 40; far <= 480; far += 20) {
            for (int i = 0; i < 16; i++) {
                double a = turn + i * Math.PI / 8;
                BlockPos p = me.offset((int) (Math.cos(a) * far), 0, (int) (Math.sin(a) * far));
                if (Guard.farmed(Acts.level(), p, 12) == null
                        && !Game.biome(Acts.level(), p.atY(64)).is(BiomeTags.IS_OCEAN)
                        && !Game.biome(Acts.level(), p.atY(64)).is(BiomeTags.IS_RIVER)) {
                    return p;
                }
            }
        }
        return null;
    }

    /** Crops around here, fish, then game far enough away from everything that has a name. It comes back with what it has got. */
    static Job forage(BlockPos spot) {
        return new Job.Script() {
            private final int had = food(), level = Acts.me().getFoodData().getFoodLevel();
            private final List<String> crops = new ArrayList<>(CROPS);
            private int stage, hunts;
            private String doing = "looking for food";

            private boolean enough() {
                return found() >= (stage < 2 ? ENOUGH : ENOUGH / 2);
            }

            /** With what it has eaten on the way. */
            private int found() {
                return food() - had + Math.max(0, Acts.me().getFoodData().getFoodLevel() - level) / 3;
            }

            @Override
            Job next() {
                if (enough()) {
                    stage = Math.max(stage, 4);
                }
                if (stage == 0) {
                    while (!crops.isEmpty()) {
                        String c = crops.removeFirst();
                        if (!Works.find(s -> Things.id(s).equals(c), 40, 1).isEmpty()) {
                            doing = "harvesting " + c;
                            return Works.farm(c.equals("sweet_berry_bush") ? "sweet_berries" : c, 40);
                        }
                    }
                    stage = 1;
                }
                if (stage == 1) {
                    stage = 2;
                    var bag = Works.bag();
                    boolean rod = bag.containsKey("fishing_rod");
                    if ((rod || bag.getOrDefault("string", 0) >= 2) && Works.find(s -> Things.id(s).equals("water") && s.getFluidState().isSource(), 24, 12).size() >= 12) {
                        doing = "fishing for food";
                        return rod ? Works.fish(ENOUGH) : Tools.then(Upkeep.made("fishing_rod", 1), () -> Works.fish(ENOUGH));
                    }
                }
                if (stage == 2) {
                    if (!day()) {
                        stage = 4;
                    } else {
                        stage = 3;
                        BlockPos to = away();
                        if (to != null) {
                            doing = "on the way to where hunting is allowed";
                            return Mine.byDay(() -> Trail.travel(to, 8, false), to);
                        }
                    }
                }
                if (stage == 3) {
                    if (hunts++ < 8 && !Mine.Work.night()) {
                        for (String animal : GAME) {
                            if (Works.near(animal, 48).stream().anyMatch(e -> Guard.spares(e) == null)) {
                                doing = "hunting for food";
                                return Works.hunt(animal, 3);
                            }
                        }
                        doing = "looking for animals";
                        BlockPos to = away(); // it must not wander back to the farm
                        return to != null ? Trail.travel(to, 8, false) : Works.explore(null, 60);
                    }
                    stage = 4;
                }
                if (stage == 4) {
                    stage = 5;
                    if (!Works.here().closerThan(spot, 16)) {
                        doing = "going back";
                        return Mine.byDay(() -> Trail.travel(spot, 4, false), spot);
                    }
                }
                int more = found();
                return more > 0 ? done("ok: found food for " + more + " meals") : fail("no ripe crops, no fish and no animals that may be hunted (never within 100 blocks of a named place)");
            }

            @Override
            public String progress() {
                return doing + (found() > 0 ? ", " + found() + " so far" : "");
            }
        };
    }

    /** Three of one colour make a bed; the colour, or null. */
    static String wool(Map<String, Integer> all) {
        return all.entrySet().stream().filter(e -> e.getKey().endsWith("_wool") && e.getValue() >= 3).map(e -> e.getKey().replace("_wool", "_bed")).findFirst().orElse(null);
    }

    /** Wool for a bed from wild sheep, only as long as it is day; then back. */
    static Job sheep(BlockPos spot) {
        return new Job.Script() {
            private int stage, hunts;

            private boolean light() {
                return day() && Acts.level().getOverworldClockTime() % 24000 < 8500 && Acts.me().getHealth() >= 12;
            }

            @Override
            Job next() {
                if (stage == 0) {
                    stage = 1;
                    BlockPos to = away();
                    if (to != null) {
                        return Trail.travel(to, 8, false);
                    }
                }
                if (stage == 1) {
                    if (wool(Works.bag()) == null && light() && hunts++ < 12) {
                        if (Works.near("sheep", 48).stream().anyMatch(e -> Guard.spares(e) == null)) {
                            return Works.hunt("sheep", 1);
                        }
                        BlockPos to = away();
                        return to != null ? Trail.travel(to, 8, false) : Works.explore(null, 60);
                    }
                    stage = 2;
                    if (!Works.here().closerThan(spot, 16)) {
                        return Mine.byDay(() -> Trail.travel(spot, 4, false), spot);
                    }
                }
                return wool(Works.bag()) != null ? done("ok: wool for a bed") : fail("not enough wool of one colour yet");
            }

            @Override
            public String progress() {
                return stage < 2 ? "looking for sheep" : "going back with the wool";
            }
        };
    }

    /** Not yet a full set of armour, or no iron in its hands. */
    static boolean poor() {
        return List.of("HEAD", "CHEST", "LEGS", "FEET").stream().anyMatch(x -> Acts.me().getItemBySlot(net.minecraft.world.entity.EquipmentSlot.valueOf(x)).isEmpty())
                || Acts.have(s -> Things.id(s).matches("(iron|diamond|netherite)_pickaxe") && !Upkeep.low(s)) == 0
                || Acts.have(s -> Things.id(s).matches("(iron|diamond|netherite)_(sword|axe)") && !Upkeep.low(s)) == 0;
    }

    /** Fed, well, and the whole day before it: then it is worth getting iron. Once a day at most, after a failure every third. */
    static boolean ready() {
        return Settings.now.level <= 2 && !Life.fresh() && poor() && Acts.level().getGameTime() >= Multa.cur.geared && day() && Acts.level().getOverworldClockTime() % 24000 < 6000
                && Acts.me().getHealth() >= 16 && Acts.me().getFoodData().getFoodLevel() >= 12 && Upkeep.meals() >= 4;
    }

    /** Digs for iron in a closed mine of its own and makes armour, a pickaxe and a sword of it. The trip a player has ordered waits meanwhile. */
    static Job gear() {
        Brain b = Multa.cur.brain;
        Multa.cur.geared = Acts.level().getGameTime() + 72000;
        Trip t = new Trip();
        t.goal = "iron_armor";
        t.count = 1;
        t.way = Acts.me().getDirection().getSerializedName();
        return new Job.Script() {
            private int step;

            private void back() {
                if (b.lent) {
                    b.trip = b.kept;
                    b.kept = null;
                    b.lent = false;
                    b.save();
                }
            }

            @Override
            Job next() {
                step++;
                if (step == 1) {
                    if (List.of("HEAD", "CHEST", "LEGS", "FEET").stream().noneMatch(x -> Acts.me().getItemBySlot(net.minecraft.world.entity.EquipmentSlot.valueOf(x)).isEmpty())
                            && Acts.canHarvest(net.minecraft.world.level.block.Blocks.DIAMOND_ORE.defaultBlockState())) {
                        step = 2; // only the sword is missing
                        return Job.pause(1);
                    }
                    b.kept = b.trip;
                    b.lent = true;
                    b.trip = t;
                    b.save();
                    return t.start(false);
                }
                if (step == 2) {
                    step = 3;
                }
                back();
                if (step == 3) {
                    return Acts.have(s -> Things.id(s).matches("(iron|diamond|netherite)_(sword|axe)")) > 0 ? Job.pause(1) : new Works.Get("iron_sword", 1, java.util.Set.of());
                }
                Tools.armour();
                if (poor()) {
                    return fail("not everything of iron yet; " + Tools.cut(last.replace(FAILED, ""), 160));
                }
                Multa.cur.geared = 0;
                return done("ok: full armour, and iron tools");
            }

            @Override
            public void cancel() {
                super.cancel();
                back();
                Multa.cur.geared = Math.min(Multa.cur.geared, Acts.level().getGameTime() + 24000);
            }

            @Override
            public String progress() {
                String s = super.progress();
                return "getting iron armour and tools" + (s == null || s.isEmpty() ? "" : ": " + s);
            }
        };
    }
}
