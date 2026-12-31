package multa.companion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A longer job out in the world: so many of something, dug, cut or hunted. The code does the work and remembers the spot;
 * whenever something has to be decided it stops, tells the facts, and the model says how it goes on.
 */
final class Trip {
    // all of this is saved
    String goal = "";
    /** mine or hunt */
    String how = "mine";

    int count, got;
    /** Taken along when it comes into view. */
    List<String> also = new ArrayList<>();
    /** Thrown away when the bag gets full. */
    List<String> junk = new ArrayList<>();
    /** The height to dig at; 999: choose. */
    int height = 999;
    /** mine (closed, the usual) or caves; and which mine: a number, new, or empty for the nearest. */
    String style = "", mine = "";

    /** Where the player wants the mine to be; empty: anywhere. */
    String site = "";

    String dimension = "", spot = "", base = "", way = "north";
    /** Where it set out; there it brings everything when it has no home. */
    String from = "";
    int leg, blocks, ticks;
    /** What it has asked about already. */
    Set<String> told = new TreeSet<>();

    boolean running;
    /** Why it waits, or empty. */
    String why = "";

    private static final Set<String> WORTH = Set.of("coal", "iron", "copper", "gold", "redstone", "lapis", "emerald", "diamond");

    // ---- what it is about

    /** Which blocks give this: from what is known of the game, else by the name. */
    static Predicate<BlockState> source(String thing) {
        String n = Things.full(thing), b = Things.bare(n);
        List<String> known = Recipes.DIGS.get(n);
        if (known == null && WORTH.contains(b)) {
            known = List.of(b + "_ore", "deepslate_" + b + "_ore");
        }
        if (known != null) {
            List<String> all = known;
            return s -> all.contains(Things.id(s));
        }
        String ore = b.replaceFirst("^raw_", "").replaceFirst("_ore$", "");
        Predicate<BlockState> named = Works.named(n);
        return b.startsWith("raw_") || b.endsWith("_ore")
                ? named.or(s -> Things.bare(Things.id(s)).matches("(.*_)?" + java.util.regex.Pattern.quote(ore) + "_ore(_poor|_dense)?"))
                : named;
    }

    /** Counted by what comes into the bag, when that is known; else by the blocks. */
    private boolean items() {
        String n = Things.full(goal);
        return Recipes.DIGS.containsKey(n) || Recipes.DROPS.containsKey(n);
    }

    private boolean ore() {
        String n = Things.full(goal), b = Things.bare(n);
        return b.endsWith("_ore")
                || b.startsWith("raw_")
                || WORTH.contains(b)
                || b.equals("ancient_debris")
                || Recipes.DIGS.getOrDefault(n, List.of()).stream().anyMatch(x -> x.endsWith("_ore"));
    }

    private BlockState sample() {
        String n = Things.full(goal);
        String b = Recipes.DIGS.containsKey(n) ? Recipes.DIGS.get(n).getLast() : WORTH.contains(n) ? n + "_ore" : n;
        var id = net.minecraft.resources.Identifier.tryParse(b);
        BlockState s = id == null
                ? Blocks.AIR.defaultBlockState()
                : net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(id).defaultBlockState();
        return !s.isAir() ? s : Works.named(n).test(Blocks.OAK_LOG.defaultBlockState()) ? Blocks.OAK_LOG.defaultBlockState() : s;
    }

    // ---- the facts

    private static int left(ItemStack t) {
        return t.isDamageableItem() ? Math.max(0, t.getMaxDamage() - t.getDamageValue() - 2) : 99999;
    }

    /** How many blocks like this the tools in the bag will still do. */
    static int uses(BlockState s) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack t = Acts.me().getInventory().getItem(i);
            if (!t.isEmpty() && t.getDestroySpeed(s) > 1.5F && (!s.requiresCorrectToolForDrops() || t.isCorrectToolForDrops(s))) {
                n = Math.min(99999, n + left(t));
            }
        }
        return n;
    }

    /** About how many blocks have to be dug for the rest; from its own experience as soon as there is some. */
    private int work() {
        int rest = Math.max(0, count - got);
        if (!ore()) {
            return rest;
        }
        double each = got >= 3 ? (double) blocks / got : Math.max(5, Math.min(200, Recipes.cost(Things.full(goal))));
        return (int) Math.min(99999, rest * each);
    }

    private static final String USEFUL =
            ".*_(pickaxe|axe|shovel|sword|helmet|chestplate|leggings|boots|ingot|log|planks)|raw_(iron|gold|copper)|coal|charcoal|stick|cobblestone|cobbled_deepslate|diamond|torch|crafting_table|furnace|bread|cooked_.*|apple|baked_potato|carrot";

    private static Map<String, Integer> useful(Map<String, Integer> all) {
        Map<String, Integer> out = new TreeMap<>(all);
        out.keySet().removeIf(i -> !Things.bare(i).matches(USEFUL));
        return out;
    }

    String facts() {
        BlockState s = sample();
        List<String> tools = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack t = Acts.me().getInventory().getItem(i);
            if (t.isDamageableItem() && Things.id(t).matches(".*_(pickaxe|axe|shovel|sword|bow)|bow")) {
                tools.add(Things.id(t) + " (" + left(t) + " uses left)");
            }
        }
        StringBuilder out = new StringBuilder("Facts: ").append(got).append(" of ").append(count).append(' ').append(goal);
        if (how.equals("mine")) {
            out.append(ore() ? "; roughly " + work() + " more blocks to dig, tools in the bag are good for " : "; needs about " + work() + " uses, tools in the bag are good for ")
                    .append(uses(ore() ? Blocks.STONE.defaultBlockState() : s));
            if (!s.isAir() && !Acts.canHarvest(s)) {
                String least = Acts.toolFor(s);
                out.append("; ").append(Things.id(s)).append(" itself needs ").append(least.isEmpty() ? "a special tool" : "at least a " + least);
            }
        }
        out.append(". Tools: ").append(tools.isEmpty() ? "none" : String.join(", ", tools));
        Map<String, Integer> bag = useful(Things.count(Acts.me().getInventory().getNonEquipmentItems()));
        bag.keySet().removeIf(i -> i.matches(".*_(pickaxe|axe|shovel|sword)"));
        out.append(". Useful in the bag: ").append(Things.list(bag))
                .append("; ").append(Acts.freeSlots()).append(" free slots; food ")
                .append(Works.food() < 0 ? "none" : "yes");
        if (Works.bare()) {
            out.append("; armour: none, and monsters live in caves, so a chestplate and leggings are worth their iron");
        }
        Map<String, Integer> stock = new HashMap<>();
        double near = Double.MAX_VALUE;
        for (var c : Chests.with(i -> Things.bare(i).matches(USEFUL))) {
            var seen = Chests.seen(c.getKey());
            near = Math.min(near, Math.sqrt(c.getKey().distSqr(Acts.me().blockPosition())));
            useful(seen.items).forEach((i, n) -> stock.merge(i, n, Integer::sum));
        }
        out.append(". In chests you know: ")
                .append(stock.isEmpty() ? "nothing useful" : Tools.cut(Things.list(stock), 300) + ", the nearest " + Math.round(near) + " blocks away");
        Settings.Place home = Settings.world.places.get(Multa.cur.is.home);
        if (home != null) {
            out.append(home.dimension.equals(Guard.dimension(Acts.level()))
                    ? ". Home is " + Math.round(Math.sqrt(new BlockPos(home.x, home.y, home.z).distSqr(Acts.me().blockPosition()))) + " blocks away"
                    : ". Home is in another dimension");
        }
        return out.append('.').toString();
    }

    String line() {
        return "trip: " + got + " of " + count + " " + goal
                + (running ? "" : ", paused" + (spot.isEmpty() ? "" : " at " + spot) + (why.isEmpty() ? "" : " (" + why + ")")
                        + "; trip with action=go_on walks back there and continues");
    }

    // ---- starting

    /** Going on without the tool makes no sense, for example after it has died and its things still lie there. */
    String unable() {
        if (enclosed()) { // it makes its tools itself
            return null;
        }
        BlockState s = sample();
        return how.equals("hunt") || s.isAir() || Acts.canHarvest(s) && (!ore() || Acts.canHarvest(Blocks.STONE.defaultBlockState()))
                ? null
                : "ok: not gone on yet, because you have no tool for " + goal + ". " + facts()
                        + (Multa.cur.fell == null ? "" : " If you have just died, fetch_my_things first.")
                        + " Get or make one, then call trip with action=go_on again.";
    }

    /** Null if it can start; otherwise what should be thought about first. */
    String unprepared() {
        if (how.equals("hunt")) {
            return null;
        }
        if (enclosed()) {
            boolean better = !Acts.canHarvest(Blocks.DIAMOND_ORE.defaultBlockState()) && !Chests.with(i -> Things.bare(i).matches("(iron|diamond|netherite)_pickaxe|iron_ingot|diamond")).isEmpty()
                    || Works.bare() && !Chests.with(i -> Things.bare(i).matches(".*_(chestplate|leggings)")).isEmpty();
            return !better ? null : "ok: not started yet, because chests you know hold things that would help down there. " + facts()
                    + " Fetch what you need (take), or leave it if it belongs to somebody else: you can also make everything yourself on the way. Then call trip again with sure=true.";
        }
        BlockState s = sample();
        if (s.isAir()) {
            return null;
        }
        boolean hand = !s.requiresCorrectToolForDrops() && !ore();
        String no = !Acts.canHarvest(s)
                ? "you have no tool that gets " + goal
                : !hand && uses(ore() ? Blocks.STONE.defaultBlockState() : s) < work()
                        ? "your tools will probably not last"
                        : ore() && Works.food() < 0 ? "you have nothing to eat" : null;
        return no == null
                ? null
                : "ok: not started yet, because " + no + ". " + facts()
                        + " Decide what fits this task: fetch things from chests (take), craft spares now (craft, get), or gather material on the way (for a mining trip name iron and coal in also, then you can make tools down there; carry wood and a crafting_table for it). Tell the player in one short sentence what you do, then call trip again with sure=true.";
    }

    // ---- the enclosed way

    /** Goals without a number: a bit of everything, or a set of iron for itself. */
    boolean resources() {
        return goal.matches("(a_bit_of_)?(everything|res+ources?|materials?|supplies|ores?)");
    }

    boolean gear() {
        return goal.matches("(full_|set_of_)?(iron_)?(armou?r|gear|armou?r_set)");
    }

    boolean open() {
        return resources() || gear();
    }

    /** Through a mine of its own, closed against caves; otherwise free, through caves too. */
    boolean enclosed() {
        return how.equals("mine") && !style.startsWith("cave") && (open() || ore() || full().matches("cobblestone|cobbled_deepslate|stone"));
    }

    String full() {
        return Things.full(goal);
    }

    /** The height where the goal lies best. */
    int level() {
        return height != 999 ? height : open() || !ore() ? 15 : Works.depth(goal);
    }

    boolean needsIron() {
        BlockState s = sample();
        return !open() && s.requiresCorrectToolForDrops() && !new ItemStack(net.minecraft.world.item.Items.STONE_PICKAXE).isCorrectToolForDrops(s);
    }

    int stock() {
        return open() ? 0 : Acts.have(full());
    }

    boolean enough(Map<String, Integer> before) {
        if (gear()) {
            return Acts.canHarvest(Blocks.DIAMOND_ORE.defaultBlockState())
                    && List.of("HEAD", "CHEST", "LEGS", "FEET").stream().noneMatch(x -> Acts.me().getItemBySlot(net.minecraft.world.entity.EquipmentSlot.valueOf(x)).isEmpty());
        }
        java.util.function.ToIntFunction<String> more = i -> Acts.have(i) - before.getOrDefault(i, 0);
        int ores = 0;
        for (String i : List.of("coal", "raw_iron", "iron_ingot", "raw_copper", "raw_gold", "redstone", "lapis_lazuli", "diamond")) {
            ores += Math.min(24, Math.max(0, more.applyAsInt(i)));
        }
        return blocks > 400 && more.applyAsInt("cobblestone") >= 64 && ores >= 64 && more.applyAsInt("raw_iron") + more.applyAsInt("iron_ingot") >= 8
                || blocks > 1200;
    }

    /** Where something could get at it: beside it and above it, the side of a monster first. */
    static List<BlockPos> gaps() {
        BlockPos me = Works.here();
        List<BlockPos> walls = new ArrayList<>();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            walls.add(me.relative(d));
            walls.add(me.relative(d).above());
        }
        walls.add(me.above(2));
        walls.removeIf(p -> !Acts.level().getBlockState(p).getCollisionShape(Acts.level(), p).isEmpty());
        LivingEntity foe = Works.hostile(8);
        if (foe != null) {
            walls.sort(Comparator.comparingDouble(p -> p.distToCenterSqr(foe.position())));
        }
        return walls;
    }

    /** What every player does when it gets too much: wall oneself in, eat, and wait until one is well again. */
    static Job shelter() {
        Companion.log("walls itself in, health " + Math.round(Acts.me().getHealth()) + " (" + Multa.cur.hits + ")");
        return new Job() {
            private int time;
            private Job meal;

            @Override
            public String tick() {
                Acts.still();
                time++;
                List<BlockPos> gaps = gaps();
                boolean open = !gaps.isEmpty();
                if (time % 3 == 0) {
                    for (BlockPos p : gaps) {
                        if (Job.ok(Acts.place(p, Acts::rubble))) {
                            return null;
                        }
                    }
                }
                LivingEntity near = Works.hostile(3);
                if (near != null && Acts.Fight.clear(near)) { // what is inside or in the gap
                    Acts.Fight.hit(near);
                }
                if (meal == null && !open && Acts.me().getFoodData().getFoodLevel() < 20 && Works.food() >= 0) {
                    meal = Works.eat();
                }
                if (meal != null && meal.tick() != null) {
                    meal = null;
                }
                if (Acts.me().getHealth() >= 17) {
                    return "ok";
                }
                if (!open && time > 60 && meal == null && Acts.me().getFoodData().getFoodLevel() < 18 && Works.food() < 0) { // hungry one does not get well again, so waiting is no use
                    return "ok: nothing to eat";
                }
                return time > 2400 || open && time > 300 ? FAILED + "no shelter" : null;
            }
        };
    }

    // ---- the work

    private final class Work extends Job.Script {
        private final Predicate<BlockState> main = source(goal);
        private final List<Predicate<BlockState>> more = also.stream().map(Trip::source).toList();
        private final Set<BlockPos> bad = new HashSet<>();
        private final String monster = how.equals("hunt") ? creature() : "";
        private int step, gotAt = got, lost, quiet, have, loose;
        private boolean back;
        private BlockPos at;
        private LivingEntity prey;

        Work(boolean back) {
            this.back = back;
            running = true;
            why = "";
            have = stock();
        }

        private String creature() {
            List<String> of = Recipes.DROPS.get(Things.full(goal));
            return of == null ? goal : of.getFirst();
        }

        private boolean wanted(BlockState s) {
            return main.test(s) || more.stream().anyMatch(p -> p.test(s));
        }

        /** Counts what has come into the bag; what was put away or used is not taken off again. */
        private void tally() {
            if (items()) {
                int now = stock();
                got += Math.max(0, now - have);
                have = now;
            }
            if (got > gotAt) {
                gotAt = got;
                quiet = 0;
            }
        }

        private Job pause(String reason, String options) {
            running = false;
            why = reason;
            remember();
            Multa.cur.brain.save();
            return done("ok: paused, because " + reason + ". " + facts() + " " + options
                    + " Then call trip with action=go_on: it walks back to " + spot
                    + " and continues; you can change also and junk with it. Or action=end if this is enough.");
        }

        private void remember() {
            spot = Things.at(Works.here());
            dimension = Guard.dimension(Acts.level());
        }

        /** Things that have to be decided. Each is asked once until it has changed; what makes going on impossible is asked every time. */
        private Job decide() {
            if (Acts.me().getHealth() <= Settings.now.weak && sheltered > 2) {
                sheltered = 0;
                return pause("you are badly hurt", "Eat and rest first, or go home.");
            }
            if (Acts.freeSlots() <= 1) {
                Set<String> thrown = new TreeSet<>();
                Predicate<ItemStack> away = junk.isEmpty() ? s -> false : Things.items(String.join(",", junk));
                int rubble = 0;
                for (int i = 0; i < 36; i++) {
                    ItemStack s = Acts.me().getInventory().getItem(i);
                    if (s.isEmpty() || !away.test(s) || main(s) || s.isDamageableItem()) {
                        continue;
                    }
                    if (Acts.rubble(s) && (rubble += s.getCount()) <= 64) { // steps and bridges are made of it
                        continue;
                    }
                    thrown.add(Things.id(s));
                    Game.drop(Acts.me(), s.copy());
                    Acts.me().getInventory().setItem(i, ItemStack.EMPTY);
                }
                if (thrown.isEmpty()) {
                    return pause(
                            "the bag is full",
                            "You can name things to throw away in junk (for example cobblestone,cobbled_deepslate,tuff,gravel,dirt), or go home, put things into chests and come back.");
                }
                Companion.log("threw away " + String.join(", ", thrown));
            }
            if (how.equals("mine")) {
                BlockState s = sample(), stone = Blocks.STONE.defaultBlockState();
                if (!s.isAir() && !Acts.canHarvest(s) || ore() && !Acts.canHarvest(stone)) {
                    return pause("the tool for " + goal + " is used up", TOOLS);
                }
                int uses = Math.min(uses(ore() ? stone : s), s.isAir() ? 99999 : Math.max(uses(s), ore() ? 0 : 99999));
                boolean needs = ore() || s.requiresCorrectToolForDrops();
                if (uses > 60) {
                    told.remove("tools");
                } else if (needs && uses < work() && uses < 40 && told.add("tools")) {
                    return pause("the tools are nearly used up", TOOLS);
                }
            }
            if (Works.food() >= 0) {
                told.remove("food");
            } else if (Acts.me().getFoodData().getFoodLevel() <= 8 && told.add("food")) {
                return pause("you are hungry and have nothing to eat", "Hunt an animal, fetch food, or go on for a while and take care.");
            }
            if (quiet > 18000) { // a quarter of an hour without one more
                quiet = 0;
                return pause("you found no more " + goal + " for a long while", "Go on here, choose another height or place, or tell the player how it stands.");
            }
            return null;
        }

        /** Is it about to stop for the tools? */
        private boolean undecided() {
            return how.equals("mine") && (ore() || sample().requiresCorrectToolForDrops())
                    && uses(ore() ? Blocks.STONE.defaultBlockState() : sample()) < 40;
        }

        private boolean main(ItemStack s) {
            return Things.id(s).equals(Things.full(goal));
        }

        private static final String TOOLS =
                "Choose what is quickest: craft new ones from what is in the bag (smelt raw_iron with a furnace made of cobblestone, then craft; a crafting_table is needed), mine the missing iron or coal nearby, or fetch some from the chests.";

        /** Something that could be of use and that nobody has thought of: asked once for each kind. */
        private Job offer() {
            if (!how.equals("mine") || !ore()) {
                return null;
            }
            List<BlockPos> seen = Works.find(
                    s -> Things.ore(s)
                            && !wanted(s)
                            && !told.contains("ore " + kind(s)),
                    12,
                    6);
            if (seen.isEmpty()) {
                return null;
            }
            Set<String> kinds = new TreeSet<>();
            seen.forEach(p -> kinds.add(kind(Acts.level().getBlockState(p))));
            kinds.forEach(k -> told.add("ore " + k));
            return pause(
                    "you see " + String.join(" and ", kinds) + ", which is not in your list",
                    "If it is useful for this task or the player, go on with also = the whole new list; otherwise just go on, and it is left alone from now on.");
        }

        private static String kind(BlockState s) {
            return Things.id(s).replace("deepslate_", "");
        }

        private List<BlockPos> targets(int radius) {
            return Works.find(this::wanted, radius, 200).stream()
                    .filter(p -> !bad.contains(p)
                            && Acts.canHarvest(Acts.level().getBlockState(p))
                            && !Route.wardens(Acts.level(), p)
                            && !Multa.caged(p)
                            && Guard.refuses(Acts.level(), p) == null)
                    .toList();
        }

        @Override
        Job next() {
            tally();
            sheltering = false;
            returning = false;
            if (Acts.me().getHealth() <= 10 && sheltered <= 2 && !Acts.me().isInWater() && !Acts.me().isInLava()) {
                sheltered++;
                loose++;
                sheltering = true;
                return shelter();
            }
            if (back) { // to the spot where it stopped
                back = false;
                if (!spot.isEmpty()) {
                    if (!dimension.equals(Guard.dimension(Acts.level()))) {
                        running = false;
                        return fail("the trip goes on in " + dimension + " at " + spot + ", and you are in another dimension");
                    }
                    BlockPos to = Things.pos(spot);
                    if (!Works.here().closerThan(to, 6)) {
                        returning = true;
                        return Trail.travel(to, 2.5, true);
                    }
                }
            }
            if (step == 1) { // arrived at the block
                step = 0;
                if (!Job.ok(last)) {
                    bad.add(at);
                    return Job.pause(1);
                }
                step = 2;
                return new Acts.Dig(at, false);
            }
            if (step == 2) {
                step = 0;
                if (Job.ok(last)) {
                    loose++;
                    if (!items() && dugMain) {
                        got++;
                    }
                } else {
                    bad.add(at);
                }
            }
            if (step == 3) { // a fight has ended
                step = 0;
                if (!Job.ok(last)) {
                    skip.add(prey.getId());
                } else if (!items()) {
                    got++;
                }
                loose++;
            }
            if (step == 5) { // a monster on the way
                step = 0;
                if (!Job.ok(last)) {
                    skip.add(prey.getId());
                }
            }
            if (step == 4) { // came to the end of a stretch
                step = 0;
                if (!last.equals(SEEN)) {
                    lost = Job.ok(last) ? 0 : lost + 1;
                    if (lost > 0) {
                        Companion.log("a stretch of the trip did not work: " + last);
                    }
                    leg++;
                    if (lost >= 4) { // lava, water or somebody's house: another way
                        lost = 0;
                        leg = 0;
                        way = heading().getClockWise().getSerializedName();
                        base = "";
                        Companion.log("the trip turns " + way);
                    }
                }
            }
            if (got >= count && loose == 0) {
                running = false;
                Multa.cur.brain.trip = null;
                long minutes = Math.round(ticks / 1200.0);
                return done("ok: the trip is finished: " + got + " " + goal + ", " + blocks + " blocks dug, " + minutes + " minutes of work. The bag now holds "
                        + Things.list(Things.count(Acts.me().getInventory().getNonEquipmentItems())));
            }
            if (loose > 0 && (Acts.freeSlots() <= 2 || got >= count || undecided())) { // first what lies around, then the counting
                loose = 0;
                return Acts.gather(6, s -> junk.isEmpty() || !Things.items(String.join(",", junk)).test(s));
            }
            if (Acts.me().getHealth() > 16) {
                sheltered = 0;
            }
            Job j = decide();
            if (j != null || !running) {
                return j;
            }
            LivingEntity foe = foe();
            if (foe == null && threat != null && threat.isAlive() && !skip.contains(threat.getId())) {
                foe = threat;
            }
            threat = null;
            if (foe != null) {
                prey = foe;
                step = 5;
                return new Acts.Fight(foe);
            }
            if (how.equals("hunt")) {
                return hunt();
            }
            List<BlockPos> all = got >= count ? List.of() : targets(ore() ? 24 : 48);
            if (all.isEmpty() && got < count) {
                all = spotted.stream()
                        .filter(p -> !bad.contains(p) && wanted(Acts.level().getBlockState(p)))
                        .toList();
            }
            boolean wood = !ore() && sample().is(net.minecraft.tags.BlockTags.LOGS);
            BlockPos me = Works.here();
            at = all.stream()
                    .min(Comparator.comparingDouble(p -> wood ? Math.hypot(p.getX() - me.getX(), p.getZ() - me.getZ()) + 0.3 * Math.abs(p.getY() - me.getY()) : Math.sqrt(p.distSqr(me))))
                    .orElse(null);
            if (loose > 0 && (at == null || loose >= 8 || !at.closerThan(me, 6))) {
                loose = 0;
                return Acts.gather(6, s -> junk.isEmpty() || !Things.items(String.join(",", junk)).test(s));
            }
            if (at != null) {
                dugMain = main.test(Acts.level().getBlockState(at));
                step = 1;
                return Acts.reach(at, true);
            }
            j = offer();
            if (j != null || !running) {
                return j;
            }
            torch();
            step = 4;
            return watch(ore() ? tunnel() : Works.explore(null, 60));
        }

        private boolean dugMain;
        /** What came into view on the way; perhaps only from the top of a jump, so it is kept until it has been tried. */
        private List<BlockPos> spotted = List.of();

        private LivingEntity threat;
        /** Where it stopped last because of something in view, and how often without getting anywhere. */
        private BlockPos stopped;

        private int again;

        /** A monster close by that can be fought: better now, one by one, than all of them in the back. */
        private LivingEntity foe() {
            return Acts.me().getHealth() <= Settings.now.weak + 2
                    ? null
                    : Works.hostile(7, e -> !skip.contains(e.getId()) && (!Things.id(e).equals("creeper") || Acts.Fight.dares()));
        }

        private final Set<Integer> skip = new HashSet<>();

        private Job hunt() {
            if (loose > 0) {
                loose = 0;
                return Acts.gather(8);
            }
            prey = Works.near(monster, 48).stream()
                    .filter(e -> !skip.contains(e.getId()) && Guard.spares(e) == null)
                    .findFirst()
                    .orElse(null);
            if (prey != null) {
                step = 3;
                return new Acts.Fight(prey);
            }
            step = 4;
            return Works.explore(null, 60);
        }

        private int sheltered;

        private void torch() {
            BlockPos me = Works.here();
            if (ore()
                    && Acts.me().onGround()
                    && Acts.have("torch") > 0
                    && Acts.level().getBlockState(me).isAir()
                    && Acts.level().getBrightness(LightLayer.BLOCK, me) <= 2
                    && Acts.level().getBrightness(LightLayer.SKY, me) <= 2) {
                Acts.place(me, s -> Things.id(s).equals("torch"));
            }
        }

        private Direction heading() {
            Direction d = Direction.byName(way);
            return d == null || d.getAxis() == Direction.Axis.Y ? Direction.NORTH : d;
        }

        /** Down to the right height, then a straight corridor with side arms: little digging, much rock seen. */
        private Job tunnel() {
            BlockPos me = Works.here();
            int depth = height == 999 ? Works.depth(goal) : height;
            if (Guard.place(Acts.level(), me) != null) {
                return Works.explore(null, 60);
            }
            if (Math.abs(me.getY() - depth) > 6 && (height != 999 || me.getY() > depth)) {
                base = "";
                return Works.toHeight(depth);
            }
            if (base.isEmpty()) {
                base = Things.at(me);
                leg = 0;
            }
            for (int i = 0; i < 8 && !Route.wardens(Acts.level(), me); i++) { // turns before it reaches the deep dark
                Direction h = heading();
                BlockPos next = Things.pos(base).relative(h, 4 * (leg / 3 + 1));
                if (!dark(next, h)) {
                    if (leg % 3 == 0 || !dark(next, leg % 3 == 1 ? h.getCounterClockWise() : h.getClockWise())) {
                        break;
                    }
                    leg++;
                } else {
                    way = h.getClockWise().getSerializedName();
                    base = Things.at(me);
                    leg = 0;
                }
            }
            Direction d = heading();
            BlockPos main = Things.pos(base).relative(d, 4 * (leg / 3 + 1));
            BlockPos to = switch (leg % 3) {
                case 0 -> main;
                case 1 -> main.relative(d.getCounterClockWise(), 14);
                default -> main.relative(d.getClockWise(), 14);
            };
            return new Acts.Walk(
                    p -> Math.hypot(p.getX() - to.getX(), p.getZ() - to.getZ()) <= 1.5 && Math.abs(p.getY() - to.getY()) <= 3,
                    p -> Acts.Walk.flat(p, to) * 3,
                    true,
                    "the end of the corridor");
        }

        private static boolean dark(BlockPos from, Direction way) {
            return Route.wardens(Acts.level(), from) || Route.wardens(Acts.level(), from.relative(way, 8)) || Route.wardens(Acts.level(), from.relative(way, 16));
        }

        private static final String SEEN = "ok: something in sight";

        /** Ends the way as soon as there is something to take or to decide. */
        private Job watch(Job inner) {
            return new Job() {
                private int time;

                @Override
                public String tick() {
                    if (++time % 10 != 0 || again > 2 && time < 200) { // it has stopped here for nothing already: on with it
                        return inner.tick();
                    }
                    spotted = targets(ore() ? 16 : 32);
                    threat = foe();
                    if (!spotted.isEmpty()
                                    || threat != null
                                    || Acts.freeSlots() <= 1
                                    || Acts.me().getHealth() <= Settings.now.weak
                                    || how.equals("mine") && ore() && !Acts.canHarvest(Blocks.STONE.defaultBlockState())) {
                        inner.cancel();
                        BlockPos me = Works.here();
                        again = stopped != null && stopped.closerThan(me, 2) ? again + 1 : 0;
                        stopped = me;
                        return SEEN;
                    }
                    return inner.tick();
                }

                @Override
                public void cancel() {
                    inner.cancel();
                }
            };
        }

        private int minedBefore = Multa.cur.dug;

        private BlockPos anchor;
        private int stands, dugThen;

        /** Nothing moves for a minute: whatever it is, it is dropped, and another way is tried. */
        private void watchdog() {
            if (!sheltering && sheltered <= 2 && Acts.me().getHealth() <= 10 && child != null && !Acts.me().isInWater() && !Acts.me().isInLava()) { // at once, not after this block
                child.cancel();
                child = null;
                back = back || returning;
                step = 0;
                last = "ok";
            }
            BlockPos me = Works.here();
            if (anchor == null || !anchor.closerThan(me, 4) || Multa.cur.dug != dugThen || sheltering) {
                anchor = me;
                dugThen = Multa.cur.dug;
                stands = 0;
            } else if (++stands > 1200 && child != null) {
                Companion.log("the trip got stuck at " + Things.at(me) + " in step " + step + ": " + super.progress());
                child.cancel();
                child = null;
                last = Job.FAILED + "no progress";
                stands = 0;
                if (step == 0) {
                    bad.addAll(spotted);
                    way = heading().getClockWise().getSerializedName();
                    base = "";
                }
            }
        }

        private boolean sheltering, returning;

        /** Called with every tick from outside, because next() is only asked between two steps. */
        void clock() {
            ticks++;
            quiet++;
            blocks += Multa.cur.dug - minedBefore;
            minedBefore = Multa.cur.dug;
            watchdog();
        }

        @Override
        public void cancel() {
            super.cancel();
            tally();
            running = false;
            why = "you did something else";
            remember();
        }

        @Override
        public String progress() {
            String now = super.progress();
            return got + "/" + count + " " + goal + ", " + blocks + " blocks dug" + (now.isEmpty() ? "" : " > " + now);
        }
    }

    /** The job as the brain sees it: the work with a clock. */
    Job start(boolean back) {
        if (enclosed()) {
            Mine.Work w = new Mine.Work(this);
            return thrifty(w, w::clock);
        }
        Work w = new Work(back);
        return thrifty(w, w::clock);
    }

    private static Job thrifty(Job w, Runnable clock) {
        return new Job() {
            @Override
            public String tick() {
                Multa.cur.thrift = true;
                try {
                    clock.run();
                    return w.tick();
                } finally {
                    Multa.cur.thrift = false;
                }
            }

            @Override
            public void cancel() {
                w.cancel();
            }

            @Override
            public String progress() {
                return w.progress();
            }
        };
    }
}
