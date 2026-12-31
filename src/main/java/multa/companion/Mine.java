package multa.companion;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * A mine of its own: stairs down and corridors, closed on all sides. Whatever it opens, a cave, water or lava, it walls up again at once,
 * so nothing gets in. It is remembered with every cell and how far each corridor has come, and the next trip continues there.
 */
final class Mine {
    /** One height of the mine with its corridors. */
    static final class Level {
        int y;
        long base;
        String way = "north";
        /** How many stretches are done: ahead, left arm, right arm, ahead ... */
        int leg;
        /** Every step from the door to the base. */
        List<Long> path = new ArrayList<>();
        /** Caves, water or lava on all sides: nothing more to do here. */
        boolean closed;

        String line() {
            return "y " + y + (closed ? " (closed in on all sides)" : "") + " with " + (leg + 2) / 3 + " crossings, going " + way;
        }
    }

    // all of this is saved
    int number;
    String dimension = "";
    long door;
    List<Level> levels = new ArrayList<>();
    /** The floor cells it has dug. */
    Set<Long> cells = new HashSet<>();
    int blocks;
    Map<String, Integer> found = new TreeMap<>();

    BlockPos entrance() {
        return BlockPos.of(door);
    }

    String line() {
        return "mine-" + number + ": entrance " + Things.at(entrance()) + (levels.isEmpty() ? ", only stairs so far" : "; " + String.join("; ", levels.stream().map(Level::line).toList()))
                + "; " + blocks + " blocks dug" + (found.isEmpty() ? "" : "; so far " + Things.list(found));
    }

    private boolean own(BlockPos p) {
        return cells.contains(p.asLong()) || cells.contains(p.below().asLong());
    }

    // ---- small jobs

    private static BlockState at(BlockPos p) {
        return Route.state(Acts.level(), p);
    }

    private static boolean open(BlockPos p) {
        BlockState s = at(p);
        return !s.getFluidState().isEmpty() || s.getCollisionShape(Acts.level(), p).isEmpty() && !Things.id(s).endsWith("torch");
    }

    /** Close to the surface there is nothing to close; there the way in has to be. */
    private static boolean sky(BlockPos p) {
        return Acts.level().canSeeSky(p) || p.getY() >= Acts.level().getHeight(Heightmap.Types.OCEAN_FLOOR, p.getX(), p.getZ()) - 1;
    }

    private static boolean lava(BlockPos p) {
        return at(p).getFluidState().is(FluidTags.LAVA);
    }

    private static boolean loose(BlockPos p) {
        return at(p).getBlock() instanceof net.minecraft.world.level.block.FallingBlock;
    }

    /** One step ahead, level or as a stair: clears the place, closes every hole around it, then goes there. */
    private final class Step implements Job {
        private final BlockPos from, to;
        private final Direction way;
        private final List<BlockPos> need;
        private Job job;
        private int time, falls, tries, grounds, wet, plants;
        private String bad = "";
        private boolean closed;

        Step(BlockPos from, Direction way, int dy) {
            this.from = from;
            this.way = way;
            to = from.relative(way).above(dy);
            need = dy < 0
                    ? List.of(to.above(2), to.above(), to)
                    : dy > 0 ? List.of(from.above(2), to.above(), to) : List.of(to.above(), to);
        }

        private boolean mine(BlockPos p) {
            return need.contains(p) || own(p) || p.equals(from) || p.equals(from.above()) || p.equals(from.above(2)) || Mine.this.vein.contains(p);
        }

        @Override
        public String tick() {
            if (job != null) {
                String r = job.tick();
                if (r == null) {
                    return null;
                }
                job = null;
                if (!Job.ok(r) && ++tries > 3) {
                    return r;
                }
            }
            if (++time > 1200) {
                return FAILED + "this step takes too long";
            }
            for (BlockPos p : need) {
                if (lava(p)) {
                    return FAILED + "lava";
                }
                if (Route.wet(Acts.level(), p) && !closed) { // fill it, then dig it out dry
                    if (!Job.ok(Acts.place(p, Acts::rubble)) && ++tries > 6 || ++wet > 12) {
                        return FAILED + "water";
                    }
                    return null;
                }
                if (Route.free(Acts.level(), p, p.equals(to))) {
                    continue;
                }
                int hot = 0;
                for (Direction d : Direction.values()) {
                    hot += lava(p.relative(d)) ? 1 : 0;
                }
                if (hot > 2 || hot > 0 && Acts.have(Acts::rubble) < 6) {
                    return FAILED + "lava";
                }
                if (Guard.refuses(Acts.level(), p) instanceof String no) {
                    return FAILED + no;
                }
                if (++falls > 40) {
                    return FAILED + "it keeps falling down";
                }
                closed = false;
                Acts.still();
                Acts.Dig dig = new Acts.Dig(p, true);
                dig.bare = Things.id(at(p)).startsWith("snow"); // nothing drops without a shovel, but it is quickly gone
                job = dig;
                return null;
            }
            if (loose(to.above(2)) && Guard.refuses(Acts.level(), to.above(2)) == null && ++falls < 40) { // gravel over the next step comes down first, not on its head
                Acts.still();
                job = new Acts.Dig(to.above(2), true);
                return null;
            }
            if (!Acts.level().getEntitiesOfClass(net.minecraft.world.entity.item.FallingBlockEntity.class, new net.minecraft.world.phys.AABB(to).expandTowards(0, 24, 0)).isEmpty()) {
                Acts.still();
                return null;
            }
            if (loose(to.below()) && open(to.below(2)) && Acts.have(Acts::rubble) > 0 && !sky(to) && Guard.refuses(Acts.level(), to.below()) == null && ++falls < 40) { // a floor of gravel over a cave falls a moment after it was touched: stone instead
                Acts.still();
                job = new Acts.Dig(to.below(), true);
                return null;
            }
            for (BlockPos hole : holes(need, this::mine)) {
                if (time % 3 != 0) {
                    return null;
                }
                if (hole.getY() >= to.getY() && look.apply(hole) instanceof Job j) {
                    job = j;
                    return null;
                }
                Acts.still();
                BlockState there = at(hole);
                if (!there.canBeReplaced() && there.getFluidState().isEmpty() && ++plants < 6 && Guard.refuses(Acts.level(), hole) == null) { // moss, vines, dripstone: away, then stone
                    job = new Acts.Dig(hole, true);
                    return null;
                }
                String r = Acts.place(hole, Acts::rubble);
                if (Job.ok(r)) {
                    return null;
                }
                if (hole.equals(to.below())) {
                    bad = r.replace(FAILED, "");
                }
            }
            if (open(to.below()) && !sky(to)) {
                if (time % 3 != 0 || ++grounds < 5) {
                    return null;
                }
                return FAILED + "no ground to stand on" + (bad.isEmpty() ? "" : " (" + bad + ")");
            }
            closed = true;
            if (Works.here().equals(to)) {
                cells.add(to.asLong());
                return "ok";
            }
            if (time % 200 > 190) {
                return FAILED + "could not get there";
            }
            Acts.Walk go = new Acts.Walk(p -> p.equals(to), p -> Acts.Walk.flat(p, to), false, Things.at(to));
            go.patience = 1; // one step, no way round through the whole mine
            job = go;
            return null;
        }

        @Override
        public void cancel() {
            if (job != null) {
                job.cancel();
            }
            Acts.still();
        }

        @Override
        public String progress() {
            return "digging " + (to.getY() < from.getY() ? "stairs down" : to.getY() > from.getY() ? "stairs up" : "a corridor") + " at " + Things.at(to);
        }
    }

    /** What is open around these cells and does not belong to the mine; the ground first, then lava and water. */
    private static List<BlockPos> holes(Collection<BlockPos> cells, java.util.function.Predicate<BlockPos> mine) {
        if (Acts.have(Acts::rubble) == 0) {
            return List.of();
        }
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos p : cells) {
            for (Direction d : Direction.values()) {
                BlockPos q = p.relative(d);
                if (!mine.test(q) && !out.contains(q) && open(q) && !sky(q)) {
                    out.add(q);
                }
            }
        }
        out.sort(java.util.Comparator.comparingInt(q -> lava(q) ? 0 : at(q).getFluidState().isEmpty() ? 2 : 1));
        return out;
    }

    /** What this trip has a use for; and a look into a cave it has opened. Both are set by the work that is going on. */
    private transient java.util.function.Predicate<BlockState> wants = Things::ore;
    private transient java.util.function.Function<BlockPos, Job> look = p -> null;

    /** Cells opened beside the corridor to get at an ore. */
    private final transient Set<BlockPos> vein = new HashSet<>();

    /** An ore and all that hangs on it, as far as the arm reaches, from where it stands; closes what that opens. */
    /** Stone in reach that borders on the mine and otherwise only on solid blocks. */
    private List<BlockPos> quarry() {
        List<BlockPos> out = new ArrayList<>();
        BlockPos me = Works.here();
        for (BlockPos q : BlockPos.betweenClosed(me.offset(-2, 0, -2), me.offset(2, 2, 2))) {
            BlockState s = at(q);
            if (out.size() >= 12 || own(q) || s.isAir() || Things.ore(s) || !Acts.canHarvest(s) || !Acts.rubble(new net.minecraft.world.item.ItemStack(s.getBlock().asItem()))
                    || Guard.refuses(Acts.level(), q) != null) {
                continue;
            }
            boolean mine = false, tight = true;
            for (Direction d : Direction.values()) {
                BlockPos n = q.relative(d);
                mine |= own(n);
                tight &= own(n) || out.contains(n) || at(n).isCollisionShapeFullBlock(Acts.level(), n);
            }
            if (mine && tight) {
                out.add(q.immutable());
            }
        }
        return out;
    }

    private final class Vein extends Job.Script {
        private final Set<BlockPos> mined = new HashSet<>();
        private final Deque<BlockPos> todo = new ArrayDeque<>();
        private final Set<BlockPos> seen = new HashSet<>();
        private BlockPos now;
        private final Set<BlockPos> start;
        private int plugs;

        Vein(Collection<BlockPos> start) {
            this.start = Set.copyOf(start);
            todo.addAll(start);
            seen.addAll(start);
        }

        @Override
        Job next() {
            if (now != null) {
                if (Job.ok(last)) {
                    vein.add(now);
                    mined.add(now);
                    for (Direction d : Direction.values()) {
                        BlockPos q = now.relative(d);
                        if (wants.test(at(q)) && seen.add(q)) {
                            todo.add(q);
                        }
                    }
                }
                now = null;
            }
            for (BlockPos hole : holes(mined, q -> own(q) || vein.contains(q) || seen.contains(q) || q.closerThan(Works.here(), 1.1))) {
                if (plugs++ < 60 && Job.ok(Acts.place(hole, Acts::rubble))) {
                    return Job.pause(3);
                }
            }
            while (!todo.isEmpty()) {
                BlockPos p = todo.poll();
                BlockState s = at(p);
                if (Acts.me().getBoundingBox().move(0, -0.5, 0).intersects(new net.minecraft.world.phys.AABB(p)) && open(p.below()) && open(p.below(2))) {
                    continue; // it stands on it, and below is a cave
                }
                boolean hot = false;
                for (Direction d : Direction.values()) {
                    hot |= lava(p.relative(d));
                }
                if ((wants.test(s) || start.contains(p)) && Acts.canHarvest(s) && !hot && Acts.me().isWithinBlockInteractionRange(p, 0) && Guard.refuses(Acts.level(), p) == null) {
                    now = p;
                    return new Acts.Dig(p, true);
                }
            }
            if (plugs >= 0) {
                plugs = Integer.MIN_VALUE / 2;
                return Acts.gather(3.5, 1.5, i -> !i.isDamageableItem() || i.getMaxDamage() - i.getDamageValue() >= 4);
            }
            return done("ok");
        }

        @Override
        public String progress() {
            return "taking an ore";
        }
    }

    /** Along cells it knows, from near the first to the last. */
    private static Job along(List<Long> path, boolean up) {
        List<BlockPos> way = new ArrayList<>();
        for (int i = 0; i < path.size(); i += 6) {
            way.add(BlockPos.of(path.get(i)));
        }
        if (!path.isEmpty()) {
            way.add(BlockPos.of(path.getLast()));
        }
        List<BlockPos> all = up ? way.reversed() : way;
        BlockPos me = Works.here();
        int near = 0;
        for (int i = 0; i < all.size(); i++) {
            near = all.get(i).distSqr(me) < all.get(near).distSqr(me) ? i : near;
        }
        int start = near;
        return new Job.Script() {
            private int i = start, failed;

            @Override
            Job next() {
                failed = i == start || Job.ok(last) ? 0 : failed + 1;
                if (failed > 2) {
                    return fail(last);
                }
                return i < all.size() ? Acts.Walk.near(all.get(i++), 1.2, true).anyhow() : done("ok");
            }

            @Override
            public String progress() {
                return (up ? "up" : "down") + " through its mine";
            }
        };
    }

    // ---- the work

    /** Finds the mine to go on with, or null for a new one. */
    /** The place, mark or position meant with this; without a word the mine the player has named. Null if there is none. */
    static BlockPos site(String wish) {
        String w = wish.trim();
        if (w.matches("-?\\d+[ ,]+-?\\d+[ ,]+-?\\d+")) {
            return Things.pos(w.replaceAll("[ ,]+", " "));
        }
        if (w.equalsIgnoreCase("here")) {
            return Works.here().immutable();
        }
        if (!w.isEmpty()) {
            return Plans.where(w);
        }
        String here = Guard.dimension(Acts.level());
        BlockPos me = Works.here();
        var named = new ArrayList<BlockPos>();
        Multa.cur.brain.marks.stream().filter(m -> Guard.pit(m.name) && m.dimension.equals(here)).map(m -> Things.pos(m.at)).filter(p -> p.closerThan(me, 1000)).forEach(named::add);
        if (!named.isEmpty()) { // shown by standing there: more exact than the middle of a place
            return named.getLast();
        }
        Settings.world.places().forEach((n, p) -> {
            if (Guard.pit(n) && p.dimension.equals(here)) {
                named.add(new BlockPos(p.x, p.y, p.z));
            }
        });
        return named.stream().filter(p -> p.closerThan(me, 1000)).min(java.util.Comparator.comparingDouble(p -> p.distSqr(me))).orElse(null);
    }

    static Mine choose(List<Mine> all, Trip t) {
        if (t.site.isEmpty()) {
            return choose(all, t.mine);
        }
        BlockPos at = Things.pos(t.site);
        String here = Guard.dimension(Acts.level());
        return all.stream().filter(m -> m.dimension.equals(here) && (m.entrance().closerThan(at, 28) || m.near(at)))
                .min(java.util.Comparator.comparingDouble(m -> m.entrance().distSqr(at))).orElse(null);
    }

    private static Mine choose(List<Mine> all, String wish) {
        String here = Guard.dimension(Acts.level());
        if (wish.matches(".*new.*")) {
            return null;
        }
        BlockPos me = Works.here();
        return all.stream()
                .filter(m -> m.dimension.equals(here))
                .filter(m -> !wish.isEmpty() || Multa.cur.falls < 2 || Multa.cur.fell == null || !m.near(Multa.cur.fell)) // died there twice: not a third time
                .filter(m -> wish.matches(".*\\d+") ? wish.endsWith("-" + m.number) || wish.equals("" + m.number) : m.entrance().distSqr(me) < 400 * 400)
                .min(java.util.Comparator.comparingDouble(m -> m.entrance().distSqr(me)))
                .orElse(null);
    }

    static final class Work extends Job.Script {
        private final Trip t;
        private final BlockPos origin = Works.here();
        private Mine mine;
        private Level level;
        private BlockPos cell;
        private Direction way;
        private boolean arrived;
        private List<BlockPos> rocks;
        private int reaches, stage, turns, dark, seen, stuck, have, got, sheltered, arm, quiet, nights;
        private boolean needy;
        private final Map<String, Integer> later = new HashMap<>(), tried = new HashMap<>();
        private final Map<String, Integer> before = Works.bag();
        private String doing = "";
        private String failed = "";

        Work(Trip t) {
            this.t = t;
            t.running = true;
            t.why = "";
            have = t.stock();
            if (t.from.isEmpty()) {
                t.from = Things.at(origin);
            }
            mine = choose(Multa.cur.brain.mines, t);
        }

        // ---- what it needs down there

        private static int uses() {
            return Trip.uses(Blocks.STONE.defaultBlockState());
        }

        private static boolean ironPick() {
            return Trip.uses(Blocks.DIAMOND_ORE.defaultBlockState()) >= 12;
        }

        /** Sticks it could make from the wood in the bag. */
        private static int sticks() {
            return Acts.have("stick") + 2 * Acts.have(s -> Things.id(s).endsWith("_planks")) + 8 * Acts.have(s -> Things.id(s).matches(".*_(log|stem)"));
        }

        private static int stones() {
            return Acts.have(s -> Things.id(s).matches("cobblestone|cobbled_deepslate|blackstone"));
        }

        private Job once(String what, Job job) {
            if (later.getOrDefault(what, -1) > t.blocks) {
                return null;
            }
            int n = tried.merge(what, 1, Integer::sum);
            if (n % 3 == 0) { // three times without success: not again before it has come further
                later.put(what, t.blocks + 40);
            }
            doing = what;
            return job;
        }

        private static boolean wears(net.minecraft.world.entity.EquipmentSlot s) {
            return !Acts.me().getItemBySlot(s).isEmpty();
        }

        /** The next thing worth its iron: a pickaxe first, then what protects. */
        private String[] iron() {
            if (t.full().matches("raw_iron|coal|raw_copper") || plain()) { // a stone pickaxe does for these; an iron one costs time, and coal
                return null;
            }
            return !ironPick()
                    ? new String[] {"iron_pickaxe", "3"}
                    : t.resources()
                            ? null
                            : !wears(net.minecraft.world.entity.EquipmentSlot.CHEST) && Acts.have("iron_chestplate") == 0
                                    ? new String[] {"iron_chestplate", "8"}
                                    : !wears(net.minecraft.world.entity.EquipmentSlot.LEGS) && Acts.have("iron_leggings") == 0
                                            ? new String[] {"iron_leggings", "7"}
                                            : Acts.have(s -> Things.id(s).matches("(iron|diamond|netherite)_sword")) == 0
                                                    ? new String[] {"iron_sword", "2"}
                                                    : !wears(net.minecraft.world.entity.EquipmentSlot.HEAD) && Acts.have("iron_helmet") == 0
                                                            ? new String[] {"iron_helmet", "5"}
                                                            : !wears(net.minecraft.world.entity.EquipmentSlot.FEET) && Acts.have("iron_boots") == 0
                                                                    ? new String[] {"iron_boots", "4"}
                                                                    : Acts.have("iron_pickaxe") < 2 && Trip.uses(Blocks.DIAMOND_ORE.defaultBlockState()) < 120 ? new String[] {"iron_pickaxe", "3"} : null;
        }

        /** Makes what is missing out of what is in the bag; null if there is nothing to do. */
        private Job upkeep() {
            Tools.armour();
            for (int i = 0; i < 36; i++) { // worn out, only in the way
                ItemStack w = Acts.me().getInventory().getItem(i);
                if (Things.id(w).matches("(stone|wooden)_.*") && w.isDamageableItem() && w.getMaxDamage() - w.getDamageValue() < 4 && !w.isEnchanted()) {
                    Game.drop(Acts.me(), w.copy());
                    Acts.me().getInventory().setItem(i, ItemStack.EMPTY);
                }
            }
            boolean wood = sticks() >= 2 && (Acts.have("crafting_table") > 0 || sticks() >= 10);
            Job j = null;
            if ((uses() < 25 || !Acts.canHarvest(Blocks.IRON_ORE.defaultBlockState())) && wood && stones() >= 3) {
                j = once("making a pickaxe", Works.make("stone_pickaxe", stones() >= 6 && sticks() >= 16 && !ironPick() ? 2 : 1)); // two at once: setting up the table takes longer
            }
            if (j == null && wood && stones() >= 2 && Acts.have(s -> Things.id(s).endsWith("_sword")) == 0) {
                j = once("making a sword", Works.make("stone_sword", 1));
            }
            if (j == null && wood && sticks() >= 6 && stones() >= 12 && Acts.have(s -> Things.id(s).endsWith("_shovel")) == 0) {
                j = once("making a shovel", Works.make("stone_shovel", 1));
            }
            int coal = Acts.have("coal") + Acts.have("charcoal");
            if (j == null && wood && iron() instanceof String[] want) {
                int cost = Integer.parseInt(want[1]), ingots = Acts.have("iron_ingot"), raw = Acts.have("raw_iron");
                if (ingots >= cost) {
                    j = once("making " + want[0], Works.make(want[0], 1));
                } else if (ingots + raw >= cost && (stones() >= 8 || Acts.have("furnace") > 0)) {
                    int burns = Math.max(coal * 8, Math.max(0, sticks() / 8 - 4) * 3 / 2); // wood burns as well, but some is for tools
                    if (burns >= cost - ingots) {
                        j = once("smelting iron", Works.smelt("iron_ingot", Math.min(raw, burns)));
                    } else {
                        j = up("something to burn");
                    }
                }
            }
            if (j == null && Acts.have("torch") < 4 && coal > 0 && sticks() > 4) {
                j = once("making torches", Works.make("torch", 4 * Math.min(4, coal)));
            }
            if (j == null && coal > 1 && stones() >= 8 && Works.food() < 0) {
                for (String meat : List.of("beef", "porkchop", "mutton", "chicken", "rabbit")) {
                    if (j == null && Acts.have(meat) > 0) {
                        j = once("cooking", Works.smelt("cooked_" + meat, Acts.have(meat)));
                    }
                }
            }
            return j;
        }

        /** The height it stays at because there was no way further down; 999: none. */
        private int settled = 999;

        /** Is there enough of what it looks for at this height as well? */
        private boolean enough(int y) {
            String o = t.full();
            return t.height == 999 && !t.open() && (o.contains("iron") ? y <= 44 : o.contains("diamond") || o.contains("redstone") ? y <= -30 : o.contains("coal") || o.contains("copper"));
        }

        private int upAt = -400;
        private boolean needs, moved, deep;
        private int waits, bridged, aside, ends, clears;

        /** For what there is not in a mine it goes up by itself, and then comes back to this corridor. */
        private Job up(String what) {
            if (t.blocks - upAt < 200) {
                return null;
            }
            if (night() && weak() && !sky(Works.here())) {
                doing = "waiting down here for the morning, then up for " + what;
                return burrow(Work::night);
            }
            upAt = t.blocks;
            needs = true;
            stage = 0;
            arm = 0;
            tried.clear();
            later.clear();
            Companion.log("goes up for " + what);
            doing = "going up for " + what;
            return outside(along(level.path, true));
        }

        /** What it gets before it goes down, because there is no wood in a mine. */
        private Job supply() {
            if (plain() && uses() > t.count - t.got + 90) {
                return null;
            }
            int logs = sticks() / 8;
            int enough = plain() ? 2 : Acts.have("raw_iron") >= 8 && Acts.have("coal") + Acts.have("charcoal") < 2 ? 24 : 8;
            if (logs < enough) {
                Job j = once("getting wood", Works.mine("log", enough - logs + 2, 12, false));
                if (j != null) {
                    return j;
                }
            }
            if (Acts.have("crafting_table") == 0 && sticks() >= 8) {
                Job j = once("making a crafting table", Works.make("crafting_table", 1));
                if (j != null) {
                    return j;
                }
            }
            if (!Acts.canHarvest(Blocks.STONE.defaultBlockState())) {
                Job j = once("making a pickaxe", Works.make("wooden_pickaxe", 1));
                if (j != null) {
                    return j;
                }
            }
            if (!night() && Works.food() < 0 && Acts.have(s -> Things.id(s).matches("beef|porkchop|mutton|chicken|rabbit")) < 3) {
                for (String animal : List.of("cow", "pig", "sheep", "chicken")) {
                    if (Works.near(animal, 40).stream().anyMatch(e -> Guard.spares(e) == null)) {
                        Job j = once("getting food", Works.hunt(animal, 4));
                        if (j != null) {
                            return j;
                        }
                    }
                }
            }
            return null;
        }

        /** Throws the most common rock away when the bag gets full. */
        private boolean lighten() {
            int rubble = 0, cobble = 0;
            boolean some = false;
            for (int i = 0; i < 36; i++) {
                ItemStack s = Acts.me().getInventory().getItem(i);
                String n = Things.id(s);
                boolean named = !t.junk.isEmpty() && Things.items(String.join(",", t.junk)).test(s) && !n.equals(t.full());
                if (s.isEmpty() || s.isDamageableItem() || n.equals(t.full()) || !named && !n.matches("sulfur|cinnabar|sulfur_spike|potent_sulfur|cobbled_deepslate|cobblestone|tuff|gravel|dirt|diorite|andesite|granite|flint|calcite|smooth_basalt|rotten_flesh|sand|red_sand|sandstone|clay_ball|wheat_seeds|.*_sapling|bone|string|spider_eye|arrow")) {
                    continue;
                }
                if (n.equals("cobblestone") && (cobble += s.getCount()) <= (t.resources() ? 128 : 64) || Acts.rubble(s) && (rubble += s.getCount()) <= 64) {
                    continue;
                }
                Game.drop(Acts.me(), s.copy());
                Acts.me().getInventory().setItem(i, ItemStack.EMPTY);
                some = true;
                if (Acts.freeSlots() >= 6) {
                    break;
                }
            }
            return some;
        }

        // ---- where to

        private int depth() {
            boolean first = t.height == 999 && !t.full().equals("raw_iron") && !t.open()
                    && (t.needsIron() && !ironPick() || Works.bare() && t.level() < 0 && !(level != null && level.y > 0 && level.leg > 45));
            if (settled != 999) {
                return settled;
            }
            if (plain() && t.height == 999) {
                return mine == null ? 50 : mine.entrance().getY() - 9;
            }
            deep |= !first && t.level() < 0; // once it goes for the deep it stays there
            int y = first && !(deep && ironPick()) ? 15 : t.level();
            if (mine == null) {
                return y;
            }
            int door = mine.entrance().getY();
            if (!t.site.isEmpty() && door < 40) { // a spot under the ground is meant as it is
                y = t.height == 999 ? door : Math.min(y, door);
            }
            y = Math.min(y, Math.max(door - 12, 15)); // on low land there is only earth and sand higher up
            int y0 = y;
            for (int off : new int[] {0, -8, 8, -16, 16, 24}) {
                int at = y0 + off;
                if ((at >= -58 || off == 0) && mine.levels.stream().noneMatch(l -> l.closed && Math.abs(l.y - at) <= 6)) {
                    return at;
                }
            }
            return y;
        }

        private Job pause(String reason, String options) {
            t.running = false;
            t.why = reason;
            t.spot = Things.at(Works.here());
            t.dimension = Guard.dimension(Acts.level());
            Multa.cur.brain.save();
            return done("ok: paused, because " + reason + ". " + t.facts() + " " + options + " Then call trip with action=go_on; or action=end if this is enough.");
        }

        private boolean plain() {
            return t.full().matches("cobblestone|cobbled_deepslate|stone");
        }

        /** An ore this trip has a use for. The rest stays in the rock: copper by the hundred only costs time and room. */
        private boolean takes(BlockState s) {
            if (!Things.ore(s)) {
                return false;
            }
            String k = Things.bare(Things.id(s)).replace("deepslate_", "");
            if (t.resources() || !k.matches("(coal|iron|copper|gold|lapis|redstone|diamond|emerald)_ore") || k.matches("(diamond|emerald)_ore") || Trip.source(t.goal).test(s)
                    || t.also.stream().anyMatch(a -> Trip.source(a).test(s))) {
                return true;
            }
            return k.equals("coal_ore") ? Acts.have("coal") < (plain() ? 8 : t.full().equals("raw_iron") ? 16 : 32) : k.equals("iron_ore") && !plain() && Acts.have("raw_iron") < 32 && (t.gear() || iron() != null || t.full().matches("coal|raw_copper"));
        }

        private final List<BlockPos> looked = new ArrayList<>();

        /** Broken into a cave: a look inside, and what shines there is taken before the hole is closed again. Not when it is hurt, hungry or somebody waits there. */
        private Job look(BlockPos hole) {
            if (plain() || Acts.me().getHealth() < 15 || Acts.me().getFoodData().getFoodLevel() < 10 || Acts.freeSlots() < 3 || looked.stream().anyMatch(p -> p.closerThan(hole, 14))
                    || !at(hole).getFluidState().isEmpty() || Route.wardens(Acts.level(), hole) || Works.hostile(20) != null) {
                return null;
            }
            looked.add(hole.immutable());
            BlockPos from = Works.here().immutable();
            return new Job.Script() {
                private final Set<BlockPos> bad = new HashSet<>();
                private final long began = Acts.level().getGameTime();
                private BlockPos ore;
                private int step, taken;

                @Override
                Job next() {
                    if (step == 0) {
                        step = 1;
                        Acts.Walk in = new Acts.Walk(p -> p.closerThan(hole, 3) && !mine.own(p) && !p.equals(from), p -> Acts.Walk.flat(p, hole), true, "a cave");
                        in.patience = 1;
                        return in;
                    }
                    if (step == 9) {
                        if (taken > 0 || Acts.TRACE) {
                            Companion.log("took " + taken + " ores out of a cave at " + Things.at(hole));
                        }
                        return done("ok");
                    }
                    if (step == 3) {
                        step = 2;
                        if (Job.ok(last)) {
                            taken++;
                        } else {
                            bad.add(ore);
                        }
                    }
                    if (step == 1) {
                        step = 2;
                        if (!Job.ok(last)) {
                            return back();
                        }
                    }
                    LivingEntity foe = Works.hostile(7);
                    if (Acts.me().getHealth() < 11 || Acts.level().getGameTime() - began > 2400 || Acts.freeSlots() < 2 || foe != null && (Things.id(foe).equals("creeper") || Works.hostile(12, e -> e != foe) != null)) {
                        return back();
                    }
                    if (foe != null) {
                        return new Acts.Fight(foe);
                    }
                    BlockPos me = Works.here();
                    if (Acts.have("torch") > 4 && at(me).isAir() && Acts.me().onGround() && Acts.level().getBrightness(LightLayer.BLOCK, me) <= 1) {
                        Acts.place(me, s -> Things.id(s).equals("torch"));
                    }
                    ore = Works.find(Work.this::takes, 20, 60).stream()
                            .filter(p -> !bad.contains(p) && p.closerThan(hole, 30) && !Multa.busy(p) && Acts.canHarvest(at(p)) && Guard.refuses(Acts.level(), p) == null && !Route.wardens(Acts.level(), p) && !Multa.caged(p)
                                    && java.util.Arrays.stream(Direction.values()).noneMatch(d -> lava(p.relative(d))))
                            .min(java.util.Comparator.comparingDouble(p -> p.distSqr(me))).map(BlockPos::immutable).orElse(null);
                    if (ore == null) {
                        return back();
                    }
                    step = 3;
                    BlockPos o = ore;
                    return Tools.then(Acts.reach(o, true), () -> Tools.then(new Acts.Dig(o, true), () -> Acts.gather(4)));
                }

                private Job back() {
                    step = 9;
                    return Acts.Walk.near(from, 0.6, true).anyhow();
                }

                @Override
                public String progress() {
                    return "looking into a cave";
                }
            };
        }

        /** Ores in the walls, the ground or the ceiling of this step. */
        private List<BlockPos> ores() {
            Set<BlockPos> out = new java.util.LinkedHashSet<>();
            for (BlockPos p : List.of(cell, cell.above(), cell.above(2))) {
                if (p.equals(cell.above(2)) && !open(p)) {
                    continue;
                }
                for (Direction d : Direction.values()) {
                    BlockPos q = p.relative(d);
                    if (takes(at(q)) && Acts.canHarvest(at(q)) && !(d == Direction.UP && loose(q.above()))) {
                        out.add(q);
                    }
                }
            }
            return new ArrayList<>(out);
        }

        private boolean blocked(Direction d, int dy) {
            for (int i : new int[] {2, 6, 10}) {
                if (dy != 0 && Route.wardens(Acts.level(), cell.relative(d, i).below(i)) || Route.wardens(Acts.level(), cell.relative(d, i))) {
                    return true;
                }
            }
            return Guard.place(Acts.level(), cell.relative(d, 3)) != null || dy == 0 && others(cell, d);
        }

        /** Somebody else's mine lies that way at this height: that rock has been seen, and two corridors would only break into each other. */
        private static boolean others(BlockPos cell, Direction d) {
            for (Multa m : Multa.ALL) {
                for (Mine o : m == Multa.cur || m.brain == null ? List.<Mine>of() : m.brain.mines) {
                    if (!o.dimension.equals(Guard.dimension(Acts.level())) || !o.entrance().closerThan(cell, 300)) {
                        continue;
                    }
                    for (int i = 3; i <= 12; i += 3) {
                        for (int h = -3; h <= 3; h++) {
                            if (o.cells.contains(cell.relative(d, i).above(h).asLong())) {
                                return true;
                            }
                        }
                    }
                }
            }
            return false;
        }

        private static boolean sculk(BlockPos p) {
            return p.getY() < 32 && Game.biome(Acts.level(), p).is(net.minecraft.world.level.biome.Biomes.DEEP_DARK);
        }

        /** Below here is the deep dark: which way, and how far on the level, until one can go down safely? False if that is not the reason. */
        private boolean around() {
            int y = depth();
            if (y >= 0) {
                return false;
            }
            BlockPos high = cell;
            for (int i = level.path.size() - 1; i > 0 && high.getY() < 3; i--) { // above it one is safe
                high = BlockPos.of(level.path.get(i));
            }
            int best = 400;
            Direction to = null;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                for (int n = 0; n < best; n += 8) {
                    boolean free = true;
                    for (int k = 0; k <= 32 && free; k += 8) {
                        for (int h = y; h < 0 && free; h += 8) {
                            free = !sculk(high.relative(d, n + k).atY(h)) && !sculk(high.relative(d, n + k).relative(d.getClockWise(), 14).atY(h)) && !sculk(high.relative(d, n + k).relative(d.getCounterClockWise(), 14).atY(h));
                        }
                    }
                    if (free) {
                        best = n;
                        to = d;
                        break;
                    }
                }
            }
            if (to == null || best == 0) {
                return false;
            }
            while (level.path.size() > 1 && BlockPos.of(level.path.getLast()).getY() < high.getY()) {
                level.path.removeLast();
            }
            cell = BlockPos.of(level.path.getLast());
            way = to;
            aside = best + 8;
            Companion.log("mine-" + mine.number + ": deep dark below, goes round it, " + aside + " blocks " + to.getSerializedName() + " at y " + cell.getY());
            return true;
        }

        private void tally() {
            int now = t.stock();
            t.got += Math.max(0, now - have);
            quiet = now > have ? 0 : quiet;
            have = now;
        }

        @Override
        Job next() {
            tally();
            if (!Job.ok(last) && !doing.isEmpty() && !last.equals(failed)) {
                failed = last;
                Companion.log(doing + " did not work: " + last.replace(FAILED, ""));
            } else if (Job.ok(last)) {
                tried.remove(doing);
            }
            if (Acts.me().getHealth() <= 10 && sheltered < 4 && (Works.food() >= 0 || Acts.me().getFoodData().getFoodLevel() >= 18) && stage != 0 && !Acts.me().isInWater() && !Acts.me().isInLava()) {
                sheltered++;
                doing = "resting behind a wall";
                Companion.log("walls itself in, health " + Math.round(Acts.me().getHealth()) + " (" + Multa.cur.hits + ")");
                return Trip.shelter();
            }
            if (Acts.me().getHealth() > 16) {
                sheltered = 0;
            }
            return switch (stage) {
                case 0 -> surface();
                case 1 -> enter();
                case 2 -> dig();
                case 3 -> arrived();
                case 4 -> leave();
                default -> finish();
            };
        }

        static boolean night() {
            return Acts.level().isDarkOutside() && Acts.level().dimensionType().hasSkyLight();
        }

        /** The way from here into solid ground that may be dug, or null. */
        private static Direction rock(BlockPos p) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                boolean solid = true;
                for (int i = 1; i <= 8 && solid; i++) {
                    for (int y = 0; y < 2 && solid; y++) {
                        BlockPos q = p.relative(d, i).above(y);
                        solid = !at(q).isAir() && at(q).getFluidState().isEmpty() && Guard.refuses(Acts.level(), q) == null;
                    }
                }
                if (solid) {
                    return d;
                }
            }
            return null;
        }

        private Job surface() {
            if (night() && Works.hostile(10) == null && Works.bare() && sky(Works.here()) && Guard.place(Acts.level(), Works.here()) == null && nights++ < 6
                    && (needs || (mine != null ? !mine.near(Works.here()) : !Acts.canHarvest(Blocks.STONE.defaultBlockState())))) {
                doing = "hiding for the night";
                return burrow(Work::night);
            }
            if (mine != null && t.mine.isEmpty() && t.site.isEmpty() && !mine.entrance().closerThan(Works.here(), 350)) {
                Companion.log("mine-" + mine.number + " is too far away for now, so a new one here");
                mine = null;
            }
            if (mine != null) {
                Job j = !needs && (Acts.canHarvest(Blocks.STONE.defaultBlockState()) && (sticks() >= 8 || plain()) || mine.own(Works.here())) ? null : supply();
                needs &= j != null;
                if (j != null) {
                    return j;
                }
                stage = 1;
                doing = "going to mine-" + mine.number;
                return mine.own(Works.here()) || mine.near(Works.here()) ? Job.pause(1) : byDay(() -> Trail.travel(mine.entrance(), 2, true), mine.entrance());
            }
            if (Works.here().getY() > 50 || sky(Works.here())) {
                Job j = supply();
                if (j != null) {
                    return j;
                }
            }
            if (!Acts.canHarvest(Blocks.STONE.defaultBlockState())) {
                return pause("you have no pickaxe and I could not make one", "Get wood (chop) or a pickaxe from a chest or a player.");
            }
            BlockPos me = Works.here();
            if (!t.site.isEmpty() && !arrived && !me.closerThan(Things.pos(t.site), 4)) { // where the player wants it, and nowhere else
                if (reaches++ > 3) {
                    return pause("I cannot get to the place for the mine at " + t.site + ": " + last.replace(FAILED, ""), "Try go_to, or let the player show the way.");
                }
                doing = "going to the place for the mine at " + t.site;
                return byDay(() -> Trail.travel(Things.pos(t.site), 2, true), Things.pos(t.site));
            }
            if (!t.site.isEmpty() && me.getY() < 40 && !sky(me)) { // in a built room, a stronghold for example: out to the nearest rock
                arrived = true;
                if (rocks == null && rock(me) == null) {
                    rocks = new ArrayList<>();
                    for (BlockPos p : BlockPos.betweenClosed(me.offset(-28, -4, -28), me.offset(28, 4, 28))) {
                        if (Route.stands(Acts.level(), p) && Route.free(Acts.level(), p, true) && Route.free(Acts.level(), p.above(), false) && Works.dry(p) && rock(p) != null) {
                            rocks.add(p.immutable());
                        }
                    }
                    rocks.sort(java.util.Comparator.comparingDouble(p -> p.distSqr(me)));
                    rocks = new ArrayList<>(rocks.subList(0, Math.min(rocks.size(), 400)));
                }
                if (rocks != null && !rocks.isEmpty() && rock(me) == null && reaches++ < 12) {
                    BlockPos p = rocks.removeFirst();
                    rocks.removeIf(q -> q.closerThan(p, 3));
                    doing = "looking for rock near " + t.site;
                    Acts.Walk w = Acts.Walk.near(p, 0.5, false);
                    w.patience = 1;
                    return w;
                }
            }
            if (!t.site.isEmpty() && stuck > 6) {
                return pause("nothing can be dug at " + t.site + (Guard.place(Acts.level(), me) != null ? ": it is in the protected area around " + Guard.place(Acts.level(), me) : ": the ground there is wet or loose"), "Let the player name another spot.");
            }
            if (Guard.place(Acts.level(), me) != null || !Works.dry(me) || !Acts.me().onGround() || at(me).is(Blocks.POWDER_SNOW) || at(me.below()).is(Blocks.POWDER_SNOW) || at(me.below(2)).is(Blocks.POWDER_SNOW) || at(me.below()).is(net.minecraft.tags.BlockTags.LEAVES) || at(me.below()).is(net.minecraft.tags.BlockTags.LOGS)) {
                if (stuck++ > 30) {
                    return pause("I found no free, dry ground for a mine", "Go somewhere else, or let the player name a place.");
                }
                doing = "looking for a place for a mine";
                return t.site.isEmpty() ? further(60) : further(8);
            }
            mine = new Mine();
            settled = 999;
            mine.number = Multa.cur.brain.mines.stream().mapToInt(m -> m.number).max().orElse(0) + 1;
            mine.dimension = Guard.dimension(Acts.level());
            mine.door = me.asLong();
            mine.cells.add(me.asLong());
            Multa.cur.brain.mines.add(mine);
            level = new Level();
            level.path.add(me.asLong());
            cell = me;
            way = !t.site.isEmpty() && rock(me) != null ? rock(me) : Acts.me().getDirection();
            stage = 2;
            stuck = 0;
            Companion.log("starts mine-" + mine.number + " at " + Things.at(me));
            return Job.pause(1);
        }

        /** Down the known way to the level that fits. */
        private Job enter() {
            int y = depth();
            level = mine.levels.stream().filter(l -> Math.abs(l.y - y) <= 6).findFirst().orElse(null);
            stage = 3;
            if (level != null) {
                doing = "going down into mine-" + mine.number;
                return along(level.path, false);
            }
            Level above = mine.levels.stream().filter(l -> l.y > y).min(java.util.Comparator.comparingInt(l -> l.y)).orElse(null);
            level = new Level();
            if (above != null) {
                level.path.addAll(above.path);
                return along(above.path, false);
            }
            level.path.add(mine.door);
            return Acts.Walk.near(mine.entrance(), 1, true).anyhow();
        }

        private Job arrived() {
            if (!Job.ok(last) && stuck++ < 2) {
                stage = 1;
                return Job.pause(20);
            }
            if (!Job.ok(last)) {
                Companion.log("mine-" + mine.number + " cannot be entered: " + last);
                mine = null;
                stage = stuck = 0;
                return Job.pause(1);
            }
            stuck = 0;
            cell = BlockPos.of(level.path.getLast());
            way = Direction.byName(level.way);
            way = way == null || way.getAxis() == Direction.Axis.Y ? Acts.me().getDirection() : way;
            stage = 2;
            return Acts.Walk.near(cell, 0.5, true).anyhow();
        }

        /** The next step of the stairs or the corridors, with all that comes in between. */
        private Job dig() {
            mine.wants = this::takes;
            mine.look = this::look;
            if (t.open() ? t.enough(before) : t.got >= t.count) {
                stage = 4;
                return Job.pause(1);
            }
            if (Acts.freeSlots() <= 2 && !lighten() && Acts.freeSlots() == 0) {
                doing = "bringing up a full bag";
                stage = 4;
                return Job.pause(1);
            }
            if (upkeep() instanceof Job j) {
                return j;
            }
            if (Acts.have(Acts::rubble) < (bridged > 0 ? 40 : 8) && uses() > 20) { // the stone for closing holes
                List<BlockPos> walls = mine.quarry(); // out of the walls beside it, not somewhere in the open; else the way on brings some
                if (!walls.isEmpty()) {
                    doing = "getting stone from the walls";
                    return mine.new Vein(walls);
                }
            }
            if (uses() < 4 && up("a new pickaxe") instanceof Job j) {
                return j;
            }
            if (uses() < 4) {
                return pause("the pickaxes are used up and there is no wood for new ones", "Go up and get wood (about 8 logs), or take pickaxes from a chest.");
            }
            if ((Acts.me().getFoodData().getFoodLevel() <= 9 || Acts.me().getHealth() <= 10 && Acts.me().getFoodData().getFoodLevel() < 18) && Works.food() < 0 && up("food") instanceof Job j) {
                return j;
            }
            if (Acts.me().getFoodData().getFoodLevel() <= 6 && Works.food() < 0 && !needy) {
                needy = true;
                return pause("you are hungry and have nothing to eat", "Go up, hunt an animal or fetch food from a chest.");
            }
            if (quiet > 54000) {
                quiet = 0;
                return pause("you found no more " + t.goal + " for three quarters of an hour", "Go on here, choose another height, or a new mine somewhere else (mine=new).");
            }
            for (BlockPos own : List.of(cell, cell.above())) { // its furnace or table stands in the corridor
                if (Things.id(at(own)).matches("furnace|crafting_table") && mine.own(own) && Acts.me().isWithinBlockInteractionRange(own, 0) && clears++ < 40) {
                    doing = "taking its " + Things.id(at(own)) + " along";
                    return Guard.asked(own::equals, new Acts.Dig(own, true));
                }
            }
            if (!Works.here().equals(cell) && !Works.here().closerThan(cell, 1.5)) { // came off the way, by a fight or for something lying about
                if (stuck++ > 6) {
                    stuck = 0;
                    if (!moved && Works.here().getY() < cell.getY() + 30) { // lost it for good, fallen into a cave perhaps: a new one from here
                        moved = true;
                        Companion.log("mine-" + mine.number + " is out of reach, a new mine from here");
                        mine = null;
                        level = null;
                        arm = turns = 0;
                        stage = 0;
                        return Job.pause(1);
                    }
                    return pause("I cannot get back to my corridor at " + Things.at(cell), "Try again, or start a new mine (mine=new).");
                }
                doing = "back to its corridor";
                if (!Works.here().closerThan(cell, 24) && level.path.size() > 6) {
                    return along(level.path, false);
                }
                return Acts.Walk.near(cell, 0.9, true).anyhow();
            }
            if (Acts.me().onGround() && dark >= 10 || Acts.level().getBrightness(LightLayer.BLOCK, cell) <= 3 && !sky(cell) && dark >= 4) {
                if (Acts.have("torch") > 0 && at(cell).isAir() && Job.ok(Acts.place(cell, s -> Things.id(s).equals("torch")))) {
                    dark = 0;
                }
            }
            int y = depth();
            if (level.base == 0 || Math.abs(level.y - y) > 6) {
                if (Math.abs(cell.getY() - y) <= 1) {
                    level.base = cell.asLong();
                    level.y = cell.getY();
                    level.way = way.getSerializedName();
                    if (!mine.levels.contains(level)) {
                        mine.levels.add(level);
                    }
                    turns = arm = 0;
                    Multa.cur.brain.save();
                    Companion.log("mine-" + mine.number + " has reached y " + cell.getY() + " after " + t.blocks + " blocks");
                } else {
                    if (level.base != 0) { // deeper, or higher, from a level that is there already
                        Level next = new Level();
                        next.path.addAll(level.path);
                        next.way = level.way;
                        level = next;
                        if (!cell.equals(BlockPos.of(level.path.getLast()))) {
                            cell = BlockPos.of(level.path.getLast());
                            return Job.pause(1);
                        }
                    }
                    if (aside > 0) { // no way down around here: some way off on the level first
                        aside--;
                        return step(0);
                    }
                    return step(cell.getY() > y ? -1 : 1);
                }
            }
            return corridor();
        }

        /** Corridors this far apart, or two of them would look at the same veins. */
        private static final int LEG = 8, ARM = 24;

        private Job corridor() {
            BlockPos base = BlockPos.of(level.base);
            if (arm > 0) { // in the middle of a stretch
                return step(0);
            }
            if (!cell.equals(base)) {
                cell = base;
                doing = "back to the crossing";
                return Acts.Walk.near(base, 0.5, false).anyhow();
            }
            Direction main = Direction.byName(level.way);
            switch (level.leg % 3) {
                case 0 -> {
                    way = main;
                    arm = LEG;
                }
                case 1 -> {
                    way = main.getCounterClockWise();
                    arm = ARM;
                }
                default -> {
                    way = main.getClockWise();
                    arm = ARM;
                }
            }
            return step(0);
        }

        private Job step(int dy) {
            boolean stairs = arm == 0;
            if (blocked(way, dy)) {
                return turn("a place it keeps away from");
            }
            doing = "";
            BlockPos from = cell;
            Job one = mine.new Step(from, way, dy);
            Direction d = way;
            return Tools.then(one, () -> new Job.Script() {
                private boolean looked;

                @Override
                Job next() {
                    if (looked) {
                        return done("ok");
                    }
                    looked = true;
                    cell = from.relative(d).above(dy);
                    dark++;
                    stuck = 0;
                    turns = 0;
                    if (stairs) {
                        level.path.add(cell.asLong());
                        door();
                    } else if (--arm == 0) {
                        ended();
                    }
                    if (++seen % 20 == 0) {
                        Multa.cur.brain.save();
                    }
                    if (plain() && !stairs && seen % 2 == 0 && t.got < t.count) { // out of the walls too, not only the corridor itself
                        List<BlockPos> rock = mine.quarry();
                        rock.removeIf(p -> !Trip.source(t.goal).test(at(p)) && !Things.id(at(p)).equals(t.full().equals("cobbled_deepslate") ? "deepslate" : "stone"));
                        if (!rock.isEmpty()) {
                            return mine.new Vein(rock);
                        }
                    }
                    List<BlockPos> ores = ores();
                    return ores.isEmpty() ? Job.pause(1) : mine.new Vein(ores);
                }
            }, why -> {
                if (dy != 0 && why.contains("no ground") && Acts.have(Acts::rubble) >= 12) { // a cave below: across it on the level, with ground, walls and ceiling of its own
                    bridged++;
                    return step(0);
                }
                return turn(why);
            });
        }

        /** A stretch is done, or cannot go on. */
        private void ended() {
            arm = 0;
            if (level.leg % 3 == 0) {
                level.base = cell.asLong();
                BlockPos last = BlockPos.of(level.path.getLast());
                for (int i = 1; i <= last.distManhattan(cell); i++) {
                    level.path.add(last.relative(way, i).asLong());
                }
            }
            level.leg++;
        }

        private Job turn(String why) {
            Companion.log("mine-" + mine.number + " turns at " + Things.at(cell) + ": " + why.replace(FAILED, ""));
            boolean hurts = why.matches("(?s).*(water|lava|falling|ground|no way).*");
            if (arm > 0) {
                boolean main = level.leg % 3 == 0;
                Direction back = way.getOpposite();
                int least = main ? 0 : 1;
                BlockPos end = cell;
                if (hurts) {
                    for (int i = 0; i < 2 && cell.distManhattan(BlockPos.of(level.base)) > least; i++) {
                        mine.cells.remove(cell.asLong());
                        cell = cell.relative(back);
                    }
                }
                arm = 0;
                if (main) { // ahead is closed: the corridor goes on to a side from here
                    if (turns++ > 3) {
                        turns = 0;
                        level.closed = true;
                        int next = depth();
                        if (Math.abs(next - level.y) > 6) { // another height, from here
                            Companion.log("mine-" + mine.number + " leaves y " + level.y + ", closed in, for y " + next);
                            return sealed();
                        }
                        return pause("this level is closed in by lava, water or places I keep away from", "Go on at another height, or in a new mine (mine=new).");
                    }
                    way = way.getClockWise();
                    level.way = way.getSerializedName();
                    level.leg += 3 - level.leg % 3;
                    if (!cell.equals(BlockPos.of(level.base))) {
                        level.path.add(cell.asLong());
                    }
                    level.base = cell.asLong();
                } else {
                    level.leg++;
                }
                return cell.equals(end) && !hurts ? Job.pause(1) : sealed();
            }
            if (hurts || ++turns > 4) { // back up a little, shut that end, and down another way
                turns = 0;
                if (level.path.size() < 4 || stuck++ > 8 || ends > 12) { // no way down here at all: elsewhere
                    stage = stuck = ends = 0;
                    aside = 0;
                    Multa.cur.brain.mines.remove(mine);
                    mine = null;
                    return further(60);
                }
                for (int i = 0; i < Math.min(8, level.path.size() / 2); i++) {
                    mine.cells.remove(level.path.removeLast());
                }
                cell = BlockPos.of(level.path.getLast());
                way = way.getClockWise();
                if (++ends >= 4 && enough(cell.getY())) {
                    settled = cell.getY();
                    Companion.log("mine-" + mine.number + " finds no way down at " + Things.at(cell) + ", stays at this height");
                    return sealed();
                }
                if (ends % 4 == 0) {
                    aside = 40;
                    if (!around()) {
                        for (int i = 0; i < 4 && blocked(way, 0); i++) {
                            way = way.getClockWise();
                        }
                    }
                    Companion.log("mine-" + mine.number + " finds no way down at " + Things.at(cell) + ", goes " + way.getSerializedName() + " first");
                }
                return sealed();
            }
            way = way.getClockWise();
            return Job.pause(1);
        }

        /** Goes to the cell and closes whatever is open there to places that are no longer part of the mine. */
        private Job sealed() {
            BlockPos at = cell;
            return Tools.then(Acts.Walk.near(at, 0.5, true).anyhow(), () -> new Job() {
                private int time;

                @Override
                public String tick() {
                    Acts.still();
                    List<BlockPos> open = holes(List.of(at, at.above(), at.above(2)), q -> mine.own(q) || q.equals(at.above(2)) || mine.own(q.below()) || q.closerThan(at, 0.5));
                    if (open.isEmpty() || time++ > 80) {
                        return "ok";
                    }
                    if (time % 3 == 0) {
                        for (BlockPos p : open) {
                            if (Job.ok(Acts.place(p, Acts::rubble))) {
                                break;
                            }
                        }
                    }
                    return null;
                }
            });
        }

        /** Shuts the entrance behind itself, a few steps down. */
        private void door() {
            if (level.path.size() == 5 && mine.levels.isEmpty()) {
                BlockPos first = BlockPos.of(level.path.get(1));
                for (BlockPos p : List.of(first, first.above(), first.above(2))) {
                    if (at(p).isAir() && !p.closerThan(cell, 1.5)) {
                        Acts.place(p, Acts::rubble);
                    }
                }
            }
        }

        /** Not fit for a night in the open. */
        static boolean weak() {
            return Works.bare() || Acts.me().getHealth() < 13;
        }

        /** Up its stairs; when it is dark outside and it is not fit for that, it waits a few steps below the door. */
        private Job outside(Job way) {
            return new Job() {
                private Job hole;
                private int rests;

                @Override
                public String tick() {
                    if (hole != null) {
                        if (hole.tick() == null) {
                            return null;
                        }
                        hole = null;
                    }
                    BlockPos me = Works.here();
                    if (rests < 2 && mine != null && Acts.me().tickCount % 5 == 0 && night() && weak() && !sky(me) && Acts.me().onGround()
                            && Math.abs(mine.entrance().getY() - me.getY()) <= 9 && mine.entrance().getY() - me.getY() > 3) {
                        rests++;
                        hole = burrow(Work::night);
                        return null;
                    }
                    return way.tick();
                }

                @Override
                public void cancel() {
                    way.cancel();
                    if (hole != null) {
                        hole.cancel();
                    }
                }

                @Override
                public String progress() {
                    return hole != null ? "waiting for the morning below the door" : way.progress();
                }
            };
        }

        private Direction search;
        private BlockPos searched;

        /** On in one direction, so that it does not walk back and forth in the same land; another one when it got nowhere. */
        private Job further(int blocks) {
            BlockPos me = Works.here();
            if (search == null) {
                search = Direction.Plane.HORIZONTAL.getRandomDirection(Acts.me().getRandom());
            } else if (searched != null && searched.closerThan(me, blocks / 3.0)) {
                search = search.getClockWise();
            }
            searched = me;
            return Works.explore(search, blocks);
        }

        private Job leave() {
            if ((night() || Acts.level().getOverworldClockTime() % 24000 > 9500) && weak() && !sky(Works.here()) && waits++ < 2) { // the way up and home takes time as well
                doing = "waiting down here for the morning";
                return burrow(() -> night() || Acts.level().getOverworldClockTime() % 24000 > 9500);
            }
            stage = 5;
            Multa.cur.brain.save();
            doing = "going up";
            return outside(along(level.path, true));
        }

        private Job finish() {
            if (stage == 5) {
                stage = 6;
                doing = "going home";
                Settings.Place home = Settings.world.places.get(Multa.cur.is.home);
                BlockPos to = home != null && home.dimension.equals(Guard.dimension(Acts.level())) ? new BlockPos(home.x, home.y, home.z) : t.from.isEmpty() ? origin : Things.pos(t.from);
                return byDay(() -> Trail.travel(to, 3, true), to);
            }
            tally();
            t.running = false;
            Map<String, Integer> gained = Works.bag();
            before.forEach((i, n) -> gained.computeIfPresent(i, (k, m) -> m > n ? m - n : null));
            gained.keySet().removeIf(i -> i.matches(".*_(pickaxe|sword)|crafting_table|stick"));
            gained.forEach((i, n) -> mine.found.merge(i, n, Integer::sum));
            String where = Job.ok(last) ? "back at " + Things.at(Works.here()) : "but the way back failed at " + Things.at(Works.here()) + ": " + last.replace(FAILED, "");
            boolean all = t.open() ? t.enough(before) : t.got >= t.count;
            if (all) {
                Multa.cur.brain.trip = null;
            } else {
                t.why = "the bag was full";
                t.spot = Things.at(Works.here());
                t.dimension = Guard.dimension(Acts.level());
            }
            Multa.cur.brain.save();
            return done("ok: " + (all ? (t.goal.equals("iron_armor") ? "you now wear a full set of iron armor and have an iron pickaxe; " : "") + "the goal is reached, there is nothing more to do for it" : "came up with a full bag; put things into chests and go_on for the rest") + ", " + where + ". "
                    + (t.open() ? "" : t.got + " of " + t.count + " " + t.goal + "; ") + "brought: " + Things.list(gained) + ". " + t.blocks + " blocks dug, "
                    + Math.round(t.ticks / 1200.0) + " minutes. " + mine.line() + ". To go on there later start a trip again; it continues in this mine.");
        }

        private int dug = Multa.cur.dug;

        void clock() {
            t.ticks++;
            quiet += level != null && level.base != 0 && Math.abs(level.y - t.level()) <= 24 ? 1 : 0; // on the way there is nothing to expect yet
            int n = Multa.cur.dug - dug;
            dug = Multa.cur.dug;
            t.blocks += n;
            if (mine != null) {
                mine.blocks += n;
            }
        }

        @Override
        public void cancel() {
            super.cancel();
            tally();
            t.running = false;
            t.why = "you did something else";
            t.spot = Things.at(Works.here());
            t.dimension = Guard.dimension(Acts.level());
            Multa.cur.brain.save();
        }

        @Override
        public String progress() {
            String now = super.progress();
            return (t.open() ? "getting " + t.goal : t.got + "/" + t.count + " " + t.goal) + ", " + t.blocks + " blocks dug" + (mine == null ? "" : ", in mine-" + mine.number)
                    + (doing.isEmpty() && now.isEmpty() ? "" : " > " + (doing.isEmpty() ? now : doing + (now.isEmpty() ? "" : ": " + now)));
        }
    }

    /** A long way over land; without armour it spends the nights of it in a hole. */
    static Job byDay(java.util.function.Supplier<Job> travel, BlockPos to) {
        return new Job() {
            private Job way = travel.get(), hole;
            private int nights;

            @Override
            public String tick() {
                if (hole != null) {
                    if (hole.tick() == null) {
                        return null;
                    }
                    hole = null;
                    way = travel.get();
                }
                BlockPos me = Works.here();
                if (nights < 6 && Acts.me().tickCount % 20 == 0 && Works.hostile(10) == null && Work.night() && Work.weak() && sky(me) && (to == null || !me.closerThan(to, 24)) && Acts.me().onGround()
                        && Acts.level().players().stream().noneMatch(p -> !(p instanceof Body) && !p.isSpectator() && p.closerThan(Acts.me(), 32)) // with a player about it goes on
                        && Guard.place(Acts.level(), me) == null) {
                    nights++;
                    way.cancel();
                    hole = burrow(Work::night);
                    return null;
                }
                return way.tick();
            }

            @Override
            public void cancel() {
                (hole != null ? hole : way).cancel();
            }

            @Override
            public String progress() {
                return hole != null ? "waiting for the morning in a hole" : way.progress();
            }
        };
    }

    /** At night without armour it is not out in the open: a hole of two blocks with a lid, until it gets light. */
    static Job burrow(java.util.function.BooleanSupplier stay) {
        BlockPos start = Works.here();
        return new Job.Script() {
            private int step, dawn;
            private final java.util.List<BlockPos> dug = new java.util.ArrayList<>();

            @Override
            Job next() {
                BlockPos me = Works.here();
                if (step < 3) {
                    step++;
                    BlockPos p = me.below();
                    if (Job.ok(last) && Guard.refuses(Acts.level(), p) == null && !Route.wet(Acts.level(), p) && !Route.free(Acts.level(), p.below(), false)) {
                        dug.add(p);
                        return new Acts.Dig(p, true);
                    }
                    step = 3;
                }
                if (step == 3) {
                    step = 4;
                    return Job.pause(12);
                }
                if (step < 9999 && (stay.getAsBoolean() && step++ < 1200 || Works.hostile(20) != null && dawn++ < 60)) { // what still stands about in the first light burns soon
                    if (Acts.me().isInWall() && Guard.refuses(Acts.level(), me.above()) == null) { // gravel has come down on its head
                        return new Acts.Dig(me.above(), true);
                    }
                    BlockPos lid = me.above(2);
                    if (open(lid)) {
                        Acts.place(lid, x -> Acts.rubble(x) || Things.id(x).matches("dirt|.*_log|.*_planks|sand|gravel"));
                    }
                    return Job.pause(20);
                }
                if (step < 9999) {
                    return up(start);
                }
                for (BlockPos p : dug.reversed()) { // nobody shall fall into it
                    if (open(p) && !p.equals(me) && !p.equals(me.above())) {
                        Acts.place(p, x -> Acts.rubble(x) || Things.id(x).equals("dirt"));
                    }
                }
                return done("ok");
            }

            private Job up(BlockPos to) {
                step = 9999;
                return Acts.Walk.near(to, 1.5, true).anyhow();
            }

            @Override
            public String progress() {
                return "hiding in a hole";
            }
        };
    }

    /** On one of its stairs or corridors, or right beside. */
    private boolean near(BlockPos p) {
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-1, -1, -1), p.offset(1, 1, 1))) {
            if (cells.contains(q.asLong())) {
                return true;
            }
        }
        return false;
    }
}
