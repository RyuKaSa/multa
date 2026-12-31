package multa.companion;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.world.level.block.state.BlockState;
import java.util.Set;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayDeque;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Everything the model can call. Level 1 is the easiest (whole jobs), level 5 the hardest (bare hands).
 * An easier level replaces tools of the harder ones instead of adding to them, so the list stays short.
 */
final class Tools {
    record Tool(String name, String levels, String about, String[] args, Function<JsonObject, Job> run) {}

    private static final Map<String, Tool> ALL = new LinkedHashMap<>();

    /** args: "name type! what it is", with ! when it has to be given. */
    private static void tool(String name, String levels, String about, Function<JsonObject, Job> run, String... args) {
        ALL.put(name, new Tool(name, levels, about, args, run));
    }

    static Job order(String name, String tool, JsonObject args, Supplier<Job> what) {
        Multa.cur.brain.order(name, tool, args, what);
        Multa.cur.brain.save();
        return now(
                "ok: from now on you are " + name
                        + ". It starts when you have answered, goes on by itself, also after other tasks and a restart, and ends with off_duty");
    }

    private static final String REPEATS = "farm|mine|attack|fish|breed|plant|pick_up|sort_chests|trade|smelt|craft";
    /** What can be a step of a list as well, besides those. */
    private static final String STEPS = REPEATS + "|take|put|get|go_to|light_up|sleep|equip";

    /** One step of an endless list: "craft {\"item\": \"paper\"}", "craft item=paper count=0", or an object. */
    /** What an argument list lacks, or null. */
    static String missing(String tool, JsonObject args) {
        Tool t = ALL.get(tool);
        for (String need : t == null ? new String[0] : t.args()) {
            String[] p = need.split(" ", 3);
            if (p[1].endsWith("!") && !args.has(p[0])) {
                return tool + " needs \"" + p[0] + "\"";
            }
        }
        return null;
    }

    static Works.Step step(JsonElement e) {
        JsonObject with = new JsonObject();
        String t;
        if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            t = text(o, "tool", text(o, "name", ""));
            JsonElement in = o.get("args");
            if (in == null) {
                o.entrySet().stream().filter(x -> !x.getKey().equals("tool")).forEach(x -> with.add(x.getKey(), x.getValue()));
            } else {
                (in.isJsonObject() ? in.getAsJsonObject() : JsonParser.parseString(in.getAsString()).getAsJsonObject()).entrySet().forEach(x -> with.add(x.getKey(), x.getValue()));
            }
        } else {
            String s = e.getAsString().trim();
            if (s.startsWith("{")) {
                return step(JsonParser.parseString(s));
            }
            t = s.split("[\\s({:]", 2)[0];
            String rest = s.substring(t.length()).trim();
            if (rest.contains("{")) {
                JsonParser.parseString(rest.substring(rest.indexOf('{'), rest.lastIndexOf('}') + 1)).getAsJsonObject().entrySet().forEach(x -> with.add(x.getKey(), x.getValue()));
            } else {
                var m = java.util.regex.Pattern.compile("(\\w+)\\s*=\\s*(\"[^\"]*\"|.*?)(?=[,;]?\\s+\\w+\\s*=|$)").matcher(rest);
                while (m.find()) {
                    with.addProperty(m.group(1), m.group(2).replace("\"", "").trim());
                }
                if (with.isEmpty() && !rest.isEmpty()) {
                    throw new IllegalArgumentException(rest);
                }
            }
        }
        String every = text(with, "every", "").toLowerCase(java.util.Locale.ROOT).trim(), when = text(with, "when", "").toLowerCase(java.util.Locale.ROOT).trim();
        with.remove("every");
        with.remove("when");
        int n = 0;
        if (!every.isEmpty() && !every.matches("(1 )?round|time|always")) {
            var m = java.util.regex.Pattern.compile("(?:once (?:a|per) )?(\\d*) ?(day|round|night|morning)s?|(daily)").matcher(every);
            if (!m.matches()) {
                throw new IllegalArgumentException(every);
            }
            n = m.group(3) != null || m.group(1).isEmpty() ? 1 : Integer.parseInt(m.group(1));
            n = "round".equals(m.group(2)) ? -Math.max(1, n) : Math.max(1, n);
            when = "night".equals(m.group(2)) ? "night" : "morning".equals(m.group(2)) ? "day" : when;
        }
        if (!when.matches("|day|night")) {
            throw new IllegalArgumentException(when);
        }
        return new Works.Step(t, with, n, when);
    }

    private static String named(Works.Step s) {
        return plain(s) + (s.every() == 1 ? " once a day" : s.every() > 1 ? " every " + s.every() + " days" : s.every() < 0 ? " every " + -s.every() + " rounds" : "")
                + (s.when().isEmpty() ? "" : " by " + s.when());
    }

    private static String plain(Works.Step s) {
        for (String k : List.of("crop", "name", "creature", "animal", "item", "to")) {
            if (s.args().has(k)) {
                return s.tool() + " " + text(s.args(), k, "");
            }
        }
        return s.tool();
    }

    /** The blocks around it as letters: two floors from above and one cut from the side. Closed caves are not shown. */
    static String map() {
        BlockPos me = Acts.me().blockPosition();
        int r = 5;
        Set<BlockPos> open = new HashSet<>(Set.of(me, me.above()));
        ArrayDeque<BlockPos> next = new ArrayDeque<>(open);
        while (!next.isEmpty()) {
            BlockPos p = next.poll();
            for (Direction d : Direction.values()) {
                BlockPos q = p.relative(d);
                if (Math.abs(q.getX() - me.getX()) <= r
                        && Math.abs(q.getZ() - me.getZ()) <= r
                        && q.getY() >= me.getY() - 4
                        && q.getY() <= me.getY() + 7
                        && !Route.state(Acts.level(), q).isSolidRender()
                        && open.add(q)) {
                    next.add(q);
                }
            }
        }
        Set<BlockPos> people = new HashSet<>();
        Companion.server.getPlayerList().getPlayers().forEach(p -> {
            if (p != Acts.me() && p.level() == Acts.level()) {
                people.add(p.blockPosition());
            }
        });
        StringBuilder out = new StringBuilder(
                "MAP. @ you (feet), o your head, P a player, . free, # can be dug, X must stay (built or protected; dig only with asked=true after the player allowed it), D door or gate, H ladder, ~ water, ! lava or fire, ? not loaded.\n");
        for (int up = 0; up < 2; up++) {
            out.append(up == 0 ? "From above, at the height of your feet, y " : "From above, at the height of your head, y ")
                    .append(me.getY() + up)
                    .append("; left to right x ")
                    .append(me.getX() - r)
                    .append(" to ")
                    .append(me.getX() + r)
                    .append(":\n");
            for (int z = -r; z <= r; z++) {
                out.append("z ").append(me.getZ() + z).append(' ');
                for (int x = -r; x <= r; x++) {
                    out.append(sign(me.offset(x, up, z), me, open, people));
                }
                out.append('\n');
            }
        }
        boolean alongX = Math.abs(Acts.me().getLookAngle().x) > Math.abs(Acts.me().getLookAngle().z);
        out.append("From the side, ")
                .append(alongX ? "z " + me.getZ() + "; left to right x " : "x " + me.getX() + "; left to right z ")
                .append((alongX ? me.getX() : me.getZ()) - r)
                .append(" to ")
                .append((alongX ? me.getX() : me.getZ()) + r)
                .append(":\n");
        for (int y = 6; y >= -3; y--) {
            out.append("y ").append(me.getY() + y).append(' ');
            for (int i = -r; i <= r; i++) {
                out.append(sign(alongX ? me.offset(i, y, 0) : me.offset(0, y, i), me, open, people));
            }
            out.append('\n');
        }
        return out.toString().trim();
    }

    private static char sign(BlockPos p, BlockPos me, Set<BlockPos> open, Set<BlockPos> people) {
        if (p.equals(me)) {
            return '@';
        }
        if (p.equals(me.above())) {
            return 'o';
        }
        if (people.contains(p)) {
            return 'P';
        }
        BlockState s = Route.state(Acts.level(), p);
        if (s.is(net.minecraft.world.level.block.Blocks.BARRIER)) {
            return '?';
        }
        if (open.contains(p)) {
            if (s.getFluidState().is(net.minecraft.tags.FluidTags.LAVA) || Things.id(s).matches(".*fire|cactus|magma_block")) {
                return '!';
            }
            if (!s.getFluidState().isEmpty()) {
                return '~';
            }
            if (s.is(net.minecraft.tags.BlockTags.CLIMBABLE)) {
                return 'H';
            }
            if (Things.id(s).matches(".*_(door|gate|trapdoor)")) {
                return 'D';
            }
            if (s.getCollisionShape(Acts.level(), p).isEmpty()) {
                return '.';
            }
        }
        return s.isAir() || Guard.refuses(Acts.level(), p) == null ? '#' : 'X'; // closed caves look like stone
    }

    private static Job places(JsonObject a) {
        List<BlockPos> all = new ArrayList<>(List.of(pos(a).immutable()));
        if (a.get("more").isJsonArray()) {
            a.getAsJsonArray("more").forEach(e -> all.add(Things.pos(e.getAsString()).immutable()));
        }
        return new Job.Script() {
            private int at, set, row;
            private String why = "";

            @Override
            Job next() {
                if (at > 0) {
                    if (Job.ok(last)) {
                        set++;
                        row = 0;
                    } else {
                        why = last.replace(FAILED, "");
                        row++;
                    }
                }
                if (at == all.size() || at >= 100 || row >= 8) {
                    String end = "set " + set + " of " + all.size() + (why.isEmpty() ? "" : "; the last problem: " + why)
                            + (row >= 8 ? "; stopped after 8 failures in a row" : "");
                    return set > 0 ? done("ok: " + end) : fail(end);
                }
                BlockPos p = all.get(at++);
                JsonObject one = new JsonObject();
                one.add("item", a.get("item"));
                one.addProperty("x", p.getX());
                one.addProperty("y", p.getY());
                one.addProperty("z", p.getZ());
                return Tools.start("place", one, 1);
            }
        };
    }

    /** Several kinds were asked for in one call: names those of which nothing came, or it would be believed that all are there. */
    private static Job each(String wish, Job job) {
        String[] kinds = wish.split("[,;]");
        if (kinds.length < 2) {
            return job;
        }
        int[] before = java.util.Arrays.stream(kinds).mapToInt(k -> Acts.have(Things.items(k))).toArray();
        return new Job.Script() {
            private boolean went;

            @Override
            Job next() {
                if (!went) {
                    went = true;
                    return job;
                }
                List<String> none = new ArrayList<>();
                for (int i = 0; i < kinds.length; i++) {
                    if (!kinds[i].isBlank() && Acts.have(Things.items(kinds[i])) <= before[i]) {
                        none.add(kinds[i].trim());
                    }
                }
                return done(last + (none.isEmpty() || !Job.ok(last) ? "" : "; but nothing of: " + String.join(", ", none)));
            }

            @Override
            public String progress() {
                return job.progress();
            }
        };
    }

    static Job now(String result) {
        return () -> result;
    }

    static String text(JsonObject a, String key, String other) {
        JsonElement e = a.get(key);
        return e == null || e.isJsonNull()
                ? other
                : e.isJsonPrimitive() ? e.getAsString().trim() : e.toString();
    }

    static int number(JsonObject a, String key, int other, int least, int most) {
        String t = text(a, key, "");
        return t.isEmpty() ? other : Math.clamp(Math.round(Double.parseDouble(t)), least, most);
    }

    static BlockPos pos(JsonObject a) {
        return a.has("x") && a.has("y") && a.has("z")
                ? new BlockPos(
                        number(a, "x", 0, -30000000, 30000000),
                        number(a, "y", 0, -2048, 2048),
                        number(a, "z", 0, -30000000, 30000000))
                : Things.pos(text(a, "position", ""));
    }

    static String item(JsonObject a) {
        return Things.full(text(a, "item", ""));
    }

    private static final String ASKED =
            "asked boolean true only if the player explicitly told you to break protected or player-built blocks there";

    private static final String BY_HAND =
            "by_hand boolean true only if the block shall go even though it drops nothing without the right tool";

    private static boolean byHand(JsonObject a) {
        return text(a, "by_hand", "").equalsIgnoreCase("true");
    }

    private static Job asked(JsonObject a, Predicate<BlockPos> which, Job job) {
        return text(a, "asked", "").equalsIgnoreCase("true") ? Guard.asked(which, job) : job;
    }

    static {
        tool(
                "look",
                "12345",
                "Where you are, what is around you, who is near and what is in your bag.",
                a -> now(look()));
        tool(
                "wait",
                "12345",
                "Wait some seconds, for example for a furnace. Not needed for a standing order, that runs by itself after your answer.",
                a -> Job.pause(20 * number(a, "seconds", 5, 1, 300)),
                "seconds int! 1 to 300");
        tool(
                "say",
                "12345",
                "Say something in the chat while you keep working. Your final answer is said by itself, without this tool.",
                a -> {
                    Talk.say(text(a, "text", ""));
                    return now("ok");
                },
                "text string! one or two short sentences");
        tool(
                "note_write",
                "12345",
                "Replace your note. It is your only memory: your plan, how far you are, what you learned. Keep it under 1500 letters.",
                a -> {
                    Multa.cur.brain.note = cut(text(a, "text", ""), 3000);
                    Multa.cur.brain.save();
                    return now("ok: noted");
                },
                "text string! the whole new note");
        tool(
                "note_edit",
                "12345",
                "Change one part of your note, for example mark a step as done.",
                a -> {
                    String old = text(a, "old", ""), fresh = text(a, "new", "");
                    if (old.isEmpty()) {
                        Multa.cur.brain.note = cut(Multa.cur.brain.note + "\n" + fresh, 3000);
                    } else if (Multa.cur.brain.note.contains(old)) {
                        Multa.cur.brain.note = cut(Multa.cur.brain.note.replace(old, fresh), 3000);
                    } else {
                        return now(Job.FAILED + "the note does not contain that text. The note is: "
                                + Multa.cur.brain.note);
                    }
                    Multa.cur.brain.save();
                    return now("ok: the note is now: " + Multa.cur.brain.note);
                },
                "old string! text in the note; empty to add at the end",
                "new string! what to put there");
        tool(
                "turn",
                "12345",
                "Turn your head and body.",
                a -> {
                    Acts.turn(
                            Acts.me().getYRot() + number(a, "right", 0, -360, 360),
                            Acts.me().getXRot() - number(a, "up", 0, -180, 180));
                    return now("ok: facing " + facing() + "; in front: " + front());
                },
                "right int degrees to the right, negative for left",
                "up int degrees up, negative for down");
        tool(
                "move",
                "12345",
                "Walk straight without looking for a way.",
                a -> move(text(a, "direction", "forward"), number(a, "blocks", 1, 1, 50)),
                "direction string! forward, back, left, right or jump_forward",
                "blocks int! how far");

        tool(
                "click",
                "345",
                "Hold a mouse button on whatever is in front of you: left digs or hits, right uses, opens, places or eats.",
                a -> click(text(a, "button", "left").startsWith("l"), number(a, "seconds", 1, 0, 60)),
                "button string! left or right",
                "seconds int how long, 0 to 60");
        tool(
                "select_slot",
                "345",
                "Take the item from this place of the hotbar into your hand.",
                a -> {
                    Acts.me().getInventory().setSelectedSlot(number(a, "slot", 1, 1, 9) - 1);
                    return now("ok: holding " + Things.id(Acts.me().getMainHandItem()));
                },
                "slot int! 1 to 9");
        tool(
                "window",
                "125",
                "Shows every numbered slot of the open window, or of your own bag if nothing is open.",
                a -> now(window()));
        tool(
                "move_item",
                "125",
                "Move items from one slot to another in the open window, for example of an anvil, grindstone, stonecutter, smithing or enchanting table that you opened with use_block.",
                a -> now(moveItem(
                        number(a, "from", -1, -1, 1000), number(a, "to", -1, -1, 1000), number(a, "count", 64, 1, 64))),
                "from int! slot number",
                "to int! slot number",
                "count int how many, else all");
        tool(
                "quick_move",
                "125",
                "Shift-click a slot of the open window: the whole stack goes to the other side, where it fits. The easiest way to fill a machine from your bag and to empty its output.",
                a -> now(quickMove(number(a, "slot", -1, -1, 1000))),
                "slot int! slot number");
        tool("close_window", "125", "Close the open window.", a -> {
            Acts.me().closeContainer();
            return now("ok");
        });
        tool(
                "press_button",
                "125",
                "Press a numbered choice in the open window: enchanting table 0 to 2, stonecutter and loom the number of the pattern, lectern pages.",
                a -> {
                    var menu = Acts.me().containerMenu;
                    if (menu == Acts.me().inventoryMenu) {
                        return now(Job.FAILED + "no window is open");
                    }
                    boolean ok = menu.clickMenuButton(Acts.me(), number(a, "number", 0, 0, 500));
                    menu.broadcastChanges();
                    return now(ok ? window() : Job.FAILED + "that choice is not possible now; " + window());
                },
                "number int! counted from 0");
        tool(
                "repair",
                "12",
                "Repair a worn tool, weapon or armour from your bag at an anvil nearby. Keeps enchantments and name; takes the material from the bag or known chests; says so if the experience is not enough. Always use this for \"repair\", never craft a new one instead.",
                a -> Works.repair(item(a)),
                "item string! for example iron_pickaxe or just pickaxe");

        tool(
                "craft",
                "1234",
                "Craft an item from what is in your bag, any number in one call. Uses a crafting table nearby, or sets one down and takes it along again.",
                a -> Settings.now.level <= 2
                        ? Works.make(item(a), number(a, "count", 1, 0, 2000))
                        : Works.craft(item(a), number(a, "count", 1, 1, 640)),
                "item string! the finished item, for example bread",
                "count int how many");
        tool(
                "smelt",
                "1234",
                "Smelt or cook in a furnace nearby; fuel comes from your bag.",
                a -> Settings.now.level <= 2
                        ? Works.smeltAll(text(a, "item", "ores").toLowerCase(java.util.Locale.ROOT).trim(), number(a, "count", 0, 0, 2000))
                        : Works.smelt(item(a), number(a, "count", 1, 1, 256)),
                "item string! the RESULT, for example iron_ingot",
                "count int how many");
        tool("recipe", "234", "What an item is made of.", a -> now(Recipes.describe(item(a))), "item string! the item");
        tool(
                "equip",
                "1234",
                "Take something into your hand or put armour on.",
                a -> now(item(a).matches("armou?r|best|best_armou?r|all") ? armour() : equip(item(a))),
                "item string! the item; or armor to put on the best you have, everything at once");
        tool(
                "drop",
                "1234",
                "Throw something out of your bag.",
                a -> now("ok: dropped "
                        + Works.drop(Things.items(text(a, "item", "")), number(a, "count", 64, 1, 2304))),
                "item string! the item",
                "count int how many");
        tool(
                "place",
                "1234",
                "Set blocks from your bag down at a position, or at many positions in one call; walks there if needed. At your own feet you jump and set it under yourself, so you stand one higher.",
                a -> {
                    if (a.has("more")) {
                        return places(a);
                    }
                    BlockPos p = pos(a);
                    if (p.equals(Acts.me().blockPosition())) {
                        return Acts.up(p, s -> Things.id(s).equals(item(a)));
                    }
                    return then(
                            Acts.me().isWithinBlockInteractionRange(p, -0.3)
                                    ? Job.pause(0)
                                    : new Acts.Walk(
                                            q -> q.distSqr(p) <= 12
                                                    && !q.equals(p)
                                                    && !q.above().equals(p),
                                            q -> Acts.Walk.flat(q, p),
                                            false,
                                            Things.at(p)),
                            () -> now(Acts.place(p, s -> Things.id(s).equals(item(a)))));
                },
                "item string! the block",
                "x int!",
                "y int!",
                "z int!",
                "more array further positions, each as \"x y z\"; always use this when there are several");
        tool(
                "pick_up",
                "123",
                "Collect the things that lie on the ground around you.",
                a -> Works.pickUp(number(a, "radius", 16, 2, 32)),
                "radius int up to 32");
        tool(
                "fetch_my_things",
                "12",
                "After dying: walk back to where you died and collect what you carried.",
                a -> Works.fetch());
        tool(
                "eat",
                "1234",
                "Eat the best food from your bag. The only way to eat; it heals you over time.",
                a -> Works.eat());

        tool(
                "scan",
                "123",
                "Find the nearest blocks or creatures of a kind that are not hidden underground.",
                a -> now(scan(text(a, "name", ""), number(a, "radius", 48, 4, 64))),
                "name string! for example oak_log, chest, cow, iron_ore; or \"room for sugar_cane\": the free places where that plant could live",
                "radius int up to 64");
        tool(
                "find_item",
                "123",
                "In which known chests an item is, and how many you carry.",
                a -> now(find(text(a, "item", ""))),
                "item string! an item or a group such as food or ores");
        tool(
                "look_at",
                "3",
                "Look at a position.",
                a -> {
                    Acts.face(Vec3.atCenterOf(pos(a)));
                    return now("ok: in front: " + front());
                },
                "x int!",
                "y int!",
                "z int!");
        tool(
                "dig",
                "123",
                "Dig ONE block at an exact position; walks there if needed. For more than one block use mine or clear.",
                a -> {
                    BlockPos p = pos(a);
                    return asked(
                            a,
                            p::equals,
                            then(
                                    then(Job.pause(0), () -> byHand(a) ? Job.pause(0) : Works.ready(p)),
                                    () -> then(Acts.reach(p, true), () -> {
                                        Acts.Dig d = new Acts.Dig(p, false);
                                        d.bare = byHand(a);
                                        return then(d, () -> Acts.gather(6));
                                    })));
                },
                "x int!",
                "y int!",
                "z int!",
                BY_HAND,
                ASKED);
        tool(
                "clear",
                "12",
                "Dig away everything between two corners in one call, for example a wall or a hole; from the top down.",
                a -> {
                    BlockPos p = pos(a),
                            q =
                                    new BlockPos(
                                            number(a, "x2", p.getX(), -30000000, 30000000),
                                            number(a, "y2", p.getY(), -2048, 2048),
                                            number(a, "z2", p.getZ(), -30000000, 30000000));
                    var box = BoundingBox.fromCorners(p, q);
                    return asked(a, box::isInside, Works.clear(box, text(a, "name", ""), byHand(a)));
                },
                "x int!",
                "y int!",
                "z int!",
                "x2 int! the opposite corner",
                "y2 int!",
                "z2 int!",
                "name string only blocks of this kind",
                BY_HAND,
                ASKED);

        tool(
                "go_to",
                "12",
                "Walk to a named place such as home, to a player, to a position, to anything in your place_memory, or to a villager by its job or offer, for example mending. Opens doors and finds the shortest way.",
                a -> goTo(text(a, "to", "")),
                "to string! a place, a player, or \"x y z\"");
        tool(
                "explore",
                "12",
                "Walk into land you have not seen and tell what you came by: landscapes, villages, creatures, ores, chests. Without a direction it goes where you have been least.",
                a -> Works.scout(
                        Direction.byName(text(a, "direction", "").toLowerCase()), number(a, "blocks", 80, 10, 300)),
                "direction string north, east, south or west",
                "blocks int how far");
        tool(
                "follow",
                "12",
                "Stay with a player. If you are a villager, this makes them your boss and you their companion.",
                a -> {
                    String who = text(a, "player", "");
                    int s = number(a, "seconds", 0, 0, 1800);
                    if (s > 0 || Works.player(who) == null && !a.has("person")) {
                        return Works.follow(who, Math.max(s, 5));
                    }
                    a.addProperty("person", true); // also when they are not back yet after a restart
                    if (Works.player(who) == null || !Body.ours(Works.player(who))) {
                        Bond.follows(Multa.cur, who);
                    }
                    return order("following " + who, "follow", a, () -> Works.follow(who, 0));
                },
                "player string! the name",
                "seconds int only if the player named a time; else you follow until you are told to stop");
        tool(
                "settle",
                "12",
                "Move the home of your own life to another place: near another multa, to a position, or to where you stand. Not closer than 100 blocks to named places of players.",
                Life::settle,
                "near string another multa, or a building of yours",
                "at string x y z");
        tool(
                "bond",
                "12",
                "Change with whom you go: a player as your new boss, or nobody, which makes you a villager with a life of your own. For when your boss lets you go or hands you over to somebody, or when you decide to leave by yourself, for example because you are treated badly. Say it in the chat too.",
                a -> now(Bond.choose(Multa.cur, text(a, "with", ""), text(a, "why", ""))),
                "with string! the name of a player, or nobody",
                "why string in a few words");
        tool(
                "share_work",
                "12",
                "Hand out parts of what your player has just ordered to the other multas, when the order was meant for several of you. Give each one its part as a complete task. For one building together: draw it first with design, then everybody gets \"build <name>\", code shares out the blocks; others can bring material instead. Do your own part yourself afterwards.",
                a -> now(Talk.share(a)),
                "tasks array! one text for each: \"multa-3: chop 64 logs and put them into the chest at 10 64 20\"");
        tool(
                "task_list",
                "12345",
                "Write down what is to be done, one task after the other; replaces the old list. Use it whenever there is more than one thing to do. Give an empty list to drop everything.",
                a -> {
                    List<String> steps = new ArrayList<>();
                    JsonElement e = a.get("tasks");
                    if (e != null && e.isJsonArray()) {
                        e.getAsJsonArray().forEach(x -> steps.add(x.isJsonPrimitive() ? x.getAsString() : x.toString()));
                    } else if (e != null && e.isJsonPrimitive()) {
                        steps.addAll(List.of(e.getAsString().split("\\s*[\n;]\\s*")));
                    }
                    Brain b = Multa.cur.brain;
                    b.plan(steps);
                    return now(b.task() == null ? "ok: the list is empty" : "ok: your list:\n" + b.list() + b.endless(steps));
                },
                "tasks array! short texts, each with all numbers and places that matter, in an order that works: what a task needs is fetched or made before it, results are put away after they are there, sleeping comes late, and guarding, following or repeating last");
        tool(
                "task_done",
                "12345",
                "Tick off the task marked now and get the next one.",
                a -> now(Multa.cur.brain.finish(text(a, "result", ""), text(a, "failed", "").equalsIgnoreCase("true"))),
                "result string one short sentence: what came out, positions, what is still missing",
                "failed boolean true if it cannot be done");
        tool(
                "view",
                "12",
                "What a space is like, measured exactly and said in words. Without arguments: the room you are in (size, doors, openings, holes, windows, floors, what stands in it), or in the open the land around (heights, level free ground to build on, buildings, trees, water). With two corners: everything in that box, with its rooms.",
                a -> now(View.look(a)),
                "x int look from here instead, or the first corner of a box",
                "y int",
                "z int",
                "x2 int the opposite corner",
                "y2 int",
                "z2 int",
                "from string a mark instead of x y z",
                "to string a mark instead of x2 y2 z2",
                "radius int for open land, 4 to 32, usually 16",
                "layers boolean true: also draw it in letters, layer by layer; long, only for the exact shape");
        tool(
                "mark",
                "12",
                "Keep a spot the player shows, under a name: where they stood when they said it, or the block they looked at. Without a name: all marks. For the corners of a building use corner1 and corner2.",
                a -> now(Marks.mark(a)),
                "name string",
                "spot string leave it out for where they stood (\"here\", \"this corner\", \"where I am\"); look only if they speak of the block they look at (\"there\", \"that block\")",
                "player string whose spot; usually leave it out",
                "x int only to give the position yourself",
                "y int",
                "z int",
                "remove boolean");
        tool(
                "till",
                "12",
                "Make a new field in one call: gets a hoe and seeds if they are missing, chooses ground beside water near there, tills it and plants. To harvest later use farm; to plant on a field that exists use plant.",
                a -> {
                    BlockPos near = Signs.near(a);
                    String i = item(a);
                    return Field.till(i.isEmpty() || i.equals("wheat") ? "wheat_seeds" : i.replaceFirst("^(carrot|potato)e?s$", "$1").replaceFirst("^(beetroot|melon|pumpkin)$", "$1_seeds"), number(a, "count", 9, 1, 128), near == null ? Works.here() : near);
                },
                "item string what grows there: wheat_seeds (usual), carrot, potato, beetroot_seeds, melon_seeds, pumpkin_seeds",
                "count int how many plants, usually 9",
                "near string me, a building, a mark, a place or \"x y z\"; without it here");
        tool(
                "live",
                "12",
                "Live your own life at a place while no player needs you: you plan days ahead, gather, build yourself a home and whatever you dream of, put up signs and keep a diary. It goes on by itself, also when everybody has left and after a restart, and hardly costs anything. action=stop when a player calls you back.",
                Life::live,
                "place string a named place, a mark or \"here\" (where the player stands)",
                "wish string what the player would like you to do or build there, in their words",
                "chests boolean true only if the player allows you to use their chests there too; else you only use your own",
                "action string start or stop");
        tool(
                "diary",
                "12",
                "Your diary: what you did, built and thought while you lived your own life. Read it when a player asks what you have been up to; with text you write something down for good.",
                a -> {
                    if (a.has("text") && !text(a, "text", "").isBlank()) {
                        Life.note(text(a, "text", ""));
                        return now("ok: written into the diary");
                    }
                    return now(Life.diary(text(a, "find", ""), number(a, "count", 12, 1, 60)));
                },
                "text string to write",
                "find string only entries with this word",
                "count int how many entries, usually 12");
        tool(
                "write_sign",
                "12",
                "Put up a sign and write on it, or write anew on one that stands at the position; without text: read all signs around. Makes the sign itself if there is none. About 60 letters fit on the front, as many more go on the back. Use / for a new line.",
                Signs::write,
                "text string what it says",
                "x int where; or on which sign",
                "y int",
                "z int",
                "near string instead: a mark, a place, a building of yours",
                "item string which sign, for example oak_sign",
                "asked boolean true only if the player asked you to change a sign of a player",
                "radius int for reading");
        tool(
                "set_up",
                "12",
                "Put a chest, bed, crafting table, furnace, lantern, flower pot or the like at a good free spot, indoors against a wall. Gets the thing first if it is missing.",
                Signs::setUp,
                "item string!",
                "near string a mark, a place, a building of yours or \"x y z\"; without it here");
        tool(
                "map",
                "123",
                "A map of the blocks close around you, from above and from the side, with exact positions. For when you are stuck.",
                a -> now("ok: " + map()));
        tool(
                "repeat",
                "12",
                "Do the same job, or a whole list of steps in turn, again and again without an end, for example farm sugar cane all day, or: harvest, craft paper, sell it, store the emeralds. It waits until there is something to do, fights off monsters, eats, fetches food from the chests when little is left, repairs or replaces worn tools and armour, closes gates, comes back to this spot, puts things into a chest when the bag gets full, and only ends when the player says so.",
                a -> {
                    List<Works.Step> steps = new ArrayList<>();
                    JsonElement list = a.get("steps");
                    boolean several = list != null && !list.isJsonNull() && !(list.isJsonArray() && list.getAsJsonArray().isEmpty());
                    try {
                        if (several) {
                            JsonElement l = list.isJsonArray() ? list : JsonParser.parseString(list.getAsString());
                            l.getAsJsonArray().forEach(x -> steps.add(step(x)));
                        } else {
                            JsonObject one = new JsonObject();
                            one.addProperty("tool", text(a, "tool", ""));
                            JsonElement e = a.get("args");
                            one.add("args", e == null || e.isJsonNull() ? new JsonObject() : e);
                            steps.add(step(one));
                        }
                    } catch (RuntimeException x) {
                        return now(Job.FAILED + "not readable; args must be the arguments of the tool, for example {\"crop\": \"sugar_cane\"}, and each step a text such as: craft {\"item\": \"paper\", \"count\": 0}");
                    }
                    for (Works.Step one : steps) {
                        if (!one.tool().matches(several ? STEPS : REPEATS)) {
                            return now(Job.FAILED + "only these can be repeated: " + (several ? STEPS : REPEATS).replace("|", ", ") + "; not \"" + one.tool() + "\"");
                        }
                        if (one.tool().equals("mine")) {
                            one.args().addProperty("unprepared", true);
                        }
                        for (String need : ALL.get(one.tool()).args()) {
                            String[] p = need.split(" ", 3);
                            if (p[1].endsWith("!") && !one.args().has(p[0])) {
                                return now(Job.FAILED + one.tool() + " needs \"" + p[0] + "\" in " + (several ? "its step" : "args"));
                            }
                        }
                    }
                    if (!a.has("spot")) {
                        a.addProperty("spot", Things.at(Acts.me().blockPosition()));
                    }
                    if (!several) {
                        a.add("args", steps.getFirst().args());
                    }
                    BlockPos spot = Things.pos(text(a, "spot", "")).immutable();
                    String c = text(a, "chest", "");
                    BlockPos chest = c.isEmpty() ? null : Chests.one(Things.pos(c)).immutable();
                    if (chest != null && !Chests.isChest(chest) && spot.closerThan(Acts.me().blockPosition(), 48)) {
                        return now(Job.FAILED + "there is no chest at " + Things.at(chest));
                    }
                    Map<String, Integer> gains = new HashMap<>();
                    Supply.complete(steps);
                    int[] at = {0}; // where it goes on after another task
                    long[] last = new long[steps.size()];
                    java.util.Arrays.fill(last, -1);
                    if (a.has("last") && a.get("last").isJsonArray() && a.getAsJsonArray("last").size() == last.length) { // from before a restart
                        for (int i = 0; i < last.length; i++) {
                            last[i] = a.getAsJsonArray("last").get(i).getAsLong();
                        }
                    }
                    Runnable kept = () -> {
                        com.google.gson.JsonArray l = new com.google.gson.JsonArray();
                        for (long d : last) {
                            l.add(d);
                        }
                        a.add("last", l);
                        Multa.cur.brain.save();
                    };
                    return order(
                            "repeating " + (several ? "the list [" + String.join(", ", steps.stream().map(Tools::named).toList()) + "]" : named(steps.getFirst())) + " at " + Things.at(spot),
                            "repeat",
                            a,
                            () -> Works.repeat(steps, at, last, kept, spot, chest, gains, number(a, "patrol", 0, 0, 48)));
                },
                "tool string for one job: " + REPEATS.replace("|", ", "),
                "args object the arguments for that tool, for example {\"crop\": \"sugar_cane\"}",
                "steps array instead of tool and args, when several things shall be done in turn, over and over: each step one text, the tool and its arguments, for example [\"farm {\\\"crop\\\": \\\"sugar_cane\\\"}\", \"craft {\\\"item\\\": \\\"paper\\\", \\\"count\\\": 0}\", \"trade {\\\"item\\\": \\\"emerald\\\", \\\"pay\\\": \\\"paper\\\", \\\"times\\\": 0}\", \"put {\\\"item\\\": \\\"emerald\\\", \\\"x\\\": 1, \\\"y\\\": 64, \\\"z\\\": 2}\"]. Count 0 means as many as possible. A step may also have \"every\": \"day\" (once per Minecraft day; also \"2 days\", \"3 rounds\") and \"when\": \"day\" or \"night\"; so daily tasks belong in the same list. In a list, craft and a sale (trade with item emerald and pay) fetch their material from the known chests by themselves, a sale goes on until the stock or the villager is used up, and waits for the day. Besides the tools above also take, put, get, go_to, light_up, sleep, equip. It runs without you, and a step with nothing to do is left out for that round",
                "chest string \"x y z\" of the chest for the harvest, if the player wants it stored; else it stays in the bag until that is full",
                "patrol int if you shall also guard the place: how many blocks around it your round goes between the work, for example 16; leave it out otherwise");
        tool(
                "stop_job",
                "12345",
                "End what you are doing right now, when the player wants that. Your task list and standing order stay; use task_list and off_duty for those.",
                a -> now("ok: stopped"));
        tool(
                "use_on",
                "12",
                "Use an item on creatures nearby, one after the other, in one call: shears on sheep (wool), a bucket or bowl on cows (milk, stew), dye on sheep, a name tag, food for a hurt pet, a saddle.",
                a -> Works.useOn(text(a, "creature", ""), item(a), number(a, "count", 0, 0, 64)),
                "creature string! for example sheep",
                "item string! what to use, for example shears",
                "count int on how many; else all within 24 blocks that it works on");
        tool(
                "enchant",
                "12",
                "Enchant an item from your bag at an enchanting table nearby, in one call. Takes the best choice that your experience and lapis allow. Books work too.",
                a -> Works.enchant(item(a), number(a, "choice", 3, 1, 3)),
                "item string! for example diamond_pickaxe",
                "choice int 1 to 3: the highest choice to take, 3 is the best and dearest");
        tool(
                "brew",
                "12",
                "Brew potions at a brewing stand nearby, all steps in one call: fills the bottles at water, puts everything in, waits and takes them out. Takes the ingredients from the bag or known chests. Name them in order, nearly always nether_wart first: nether_wart,sugar is swiftness; then blaze_powder strength, glistering_melon_slice healing, ghast_tear regeneration, magma_cream fire resistance, golden_carrot night vision, pufferfish water breathing, rabbit_foot leaping, phantom_membrane slow falling, spider_eye poison. At the end redstone makes it longer, glowstone_dust stronger, gunpowder a splash potion.",
                a -> Works.brew(List.of(text(a, "ingredients", "").split("\\s*[,;]\\s*")), number(a, "count", 3, 1, 3)),
                "ingredients string! in order, for example nether_wart,sugar,redstone",
                "count int how many bottles, 1 to 3");
        tool(
                "light_up",
                "12",
                "Put torches on every dark spot around you, in the right distances, so that no monsters appear. Takes torches from the bag, or makes them.",
                a -> Works.light(number(a, "radius", 16, 4, 32), number(a, "count", 64, 1, 128)),
                "radius int 4 to 32",
                "count int the most torches to use");
        tool(
                "forget_place",
                "12",
                "Forget a named place, a mark or one of your mines (mine-1) when the player wants that. A place is then no longer protected.",
                a -> {
                    String n = Things.clean(text(a, "name", ""));
                    if (n.matches("(all_?)?((your|my|the|of|old)_)*mines|all")) {
                        return now(n.equals("all") ? Job.FAILED + "say which, or use the tool forget" : Multa.cur.brain.forgetMines());
                    }
                    if (n.matches("mine_?\\d+") && Multa.cur.brain.mines.removeIf(m -> n.replaceFirst("mine_?", "").equals("" + m.number))
                            || Multa.cur.brain.marks.removeIf(m -> Things.clean(m.name).equals(n))) {
                        Multa.cur.brain.save();
                        return now("ok: forgotten");
                    }
                    if (Settings.world.places.remove(Settings.key(n)) == null) {
                        return now(Job.FAILED + "you have no place called " + n + " that you may forget; your home and common places are changed with commands");
                    }
                    Settings.save();
                    return now("ok: forgotten");
                },
                "name string!");
        tool(
                "off_duty",
                "12",
                "End your standing order (guarding, following or repeating), when the player wants you to stop it, stay somewhere or go away.",
                a -> {
                    Multa.cur.brain.relieve();
                    Acts.still();
                    return now("ok: no standing order any more");
                });
        tool(
                "mine",
                "12",
                "Find, dig and collect many blocks of a kind out in the world, in one call; trees are cut down whole. Never takes anything from chests. This is the tool for \"chop wood\" or \"dig 20 sand\". Not for ores or for \"resources\": trip does that, and safely.",
                a -> {
                    String said = Things.clean(text(a, "name", ""));
                    // in the ground it is called stone
                    String name = said.equals("cobblestone") ? "stone" : said.equals("cobbled_deepslate") ? "deepslate" : text(a, "name", "");
                    var kind = Works.named(name);
                    String short_ = Settings.now.level > 1 || text(a, "unprepared", "").equalsIgnoreCase("true")
                            ? null
                            : Works.unprepared(name, number(a, "count", 1, 1, 256));
                    if (short_ != null) {
                        return now(Job.FAILED + short_);
                    }
                    return asked(
                            a,
                            p -> kind.test(Acts.level().getBlockState(p)),
                            Works.mine(name, number(a, "count", 1, 1, 256), 4, Settings.now.level == 1));
                },
                "name string! the block, for example log (any wood), oak_log, stone, iron_ore",
                "count int how many",
                "unprepared boolean true to start although your tools will not last, when better ones cannot be had",
                ASKED);
        tool(
                "trip",
                "12",
                "The right tool for \"get me resources\", for diamonds, iron and other ores, for \"get yourself iron armor\", and for \"go back to the mine\"; one call is enough, also with an empty bag: it gets wood, food and tools by itself. A longer job out in the world, for more of something than lies around: it digs, tunnels, cuts or hunts for minutes without you, takes other useful things along, keeps the good tools for what needs them, sets torches, and remembers its spot. It stops and tells you the facts when something has to be decided: tools or food run out, the bag is full, something useful is in sight, nothing more is found. You solve that with the other tools and call it with action=go_on; it walks back to the spot and continues with what was reached.",
                a -> trip(a),
                "action string start, go_on or end; empty is start",
                "goal string what to bring, for example diamond, raw_iron, cobblestone, log, sand, leather; or a creature; or resources (a bit of everything from below); or iron_armor (makes itself a pickaxe and a full set of iron)",
                "style string for ores and stone: mine (the usual: stairs down and corridors of its own, closed against caves, water and lava, with torches; safe; works with an empty bag too, it gets wood and makes its tools, and iron armor before it goes deep; brings the other ores along) or caves (looks around in open caves: finds more at once, but monsters and getting lost are likely; only if asked for or well equipped)",
                "mine string where to dig: a named place, a mark or \"x y z\" the player gave you; or the number of one of your mines; or new for a new one right here. Empty: the place the player named mine, else your nearest mine, which continues where it stopped",
                "count int how many in all",
                "also string what else to take when it is in sight, with commas, for example iron,coal,redstone; for mining, iron and coal let you make new tools down there",
                "junk string what to throw away when the bag gets full, for example cobbled_deepslate,tuff,gravel,dirt,diorite,andesite,granite",
                "height int the height to dig at, if you know a better one than usual",
                "sure boolean true to start after you have read what is missing");
        tool(
                "attack",
                "12",
                "Hunt creatures of a kind and collect what they drop; stops when badly hurt. Pets, villagers and animals near named places are safe from you. With the name of a player or a multa: count blows, no more; think twice.",
                a -> Works.hunt(text(a, "creature", ""), number(a, "count", 1, 1, 30)),
                "creature string! for example zombie or cow",
                "count int how many");
        tool(
                "sleep",
                "12",
                "Walk to a free bed and sleep there until the morning: the nearest one to you, or with near the one beside the player (near=me), a building, a place or a position. From then on you come back at this bed after dying. By day you cannot sleep, but the bed counts all the same.",
                a -> {
                    String n = text(a, "near", "");
                    ServerPlayer p = Works.player(n);
                    BlockPos b = n.isBlank() ? null : n.matches("(?i)me|player") ? Marks.feet() : p != null && p.level() == Acts.level() ? p.blockPosition() : Plans.where(n);
                    return !n.isBlank() && b == null ? now(Job.FAILED + "I do not know where " + n + " is") : Works.sleep(b);
                },
                "near string me (the player), the name of a player, a building, a named place, a mark or \"x y z\"; without it the nearest bed to you");
        tool(
                "travel",
                "12",
                "Go into another dimension and come back: through the nearest portal you see or remember; to the Nether you also build and light a portal if you know none (14 obsidian, flint_and_steel). Positions mean something else in every dimension; what you remember is kept for each of them.",
                a -> {
                    String d = Portals.named(text(a, "to", ""));
                    return d == null ? now(Job.FAILED + "to must be nether, overworld or end") : Portals.travel(d);
                },
                "to string! nether, overworld or end");
        tool(
                "use_block",
                "12",
                "Right-click a block: levers, buttons, doors, bells, and every block with a window (anvil, grindstone, stonecutter, smithing table, enchanting table, brewing stand, ...); then you see its slots and go on with move_item and press_button. With an item it is used on the block.",
                a -> {
                    BlockPos p = pos(a);
                    return then(Acts.reach(p, false), () -> {
                        if (!item(a).isEmpty() && !Acts.hold(s -> Things.id(s).equals(item(a)))) {
                            return now(Job.FAILED + "no " + item(a) + " in the bag");
                        }
                        String used = Acts.use(p);
                        opened = p.immutable();
                        if (Job.ok(used)) {
                            Used.touch(p);
                        }
                        return Job.ok(used) && Acts.me().containerMenu != Acts.me().inventoryMenu
                                ? now(Settings.now.level <= 2 && Chests.isChest(p)
                                        ? "ok: opened; it holds " + Things.list(Chests.note(p).items) + ". Use take and put with several names at once, they do it in one call"
                                        : "ok: a window opened; " + window().substring(4))
                                : now(used);
                    });
                },
                "x int!",
                "y int!",
                "z int!",
                "item string something to use on it");
        tool(
                "design",
                "12",
                "Draw a building as named parts; code works out every block and shows it to you as letters. For anything that is more than one simple shape; a single arch, sphere, pyramid, house and so on goes straight to build with shape. Without a name it lists your designs. Seen from the front: x to the right, y up, z away from you, 0,0,0 is the lowest corner in front on the left. Then look, change parts, and build.",
                Plans::design,
                "name string",
                "parts array each part one text: \"name: kind key=value ...\". Kinds: " + Design.KINDS + ". Keys: size=9x4x7 (width x height x depth) or radius=6; block=oak_planks (or a role from materials); on=<earlier part> (stands on it, centred, and takes its width and depth if there is no size); at=x,y,z (from 0,0,0, or from the corner of of=<part>); hollow=yes; overhang=1; for door and windows side=front/back/left/right/all, every=3, size, up, offset. Example: [\"base: floor size=9x1x7 block=cobblestone\", \"walls: walls size=9x4x7 on=base block=wall\", \"door: door side=front block=oak_door\", \"windows: windows every=3\", \"roof: roof style=gable on=walls overhang=1 block=spruce_stairs\"]",
                "change array only these parts new, the others stay; \"-name\" takes a part away",
                "materials string roles or swaps, for example wall=oak_planks,frame=oak_log");
        tool(
                "copy_building",
                "12",
                "Remember a building that stands in the world, block by block, to build it again somewhere else, turned, with other blocks or changed. Everything that hangs together with that block is taken; or give two corners.",
                Plans::copy,
                "name string",
                "x int one of its blocks; without a position the one the player looks at",
                "y int",
                "z int",
                "x2 int the other corner, if you want exactly a box",
                "y2 int",
                "z2 int",
                "from string instead of positions: the mark of one corner",
                "to string the mark of the opposite corner; if the player stood on the ground at both, the whole height is taken");
        tool(
                "view_building",
                "12",
                "See a design as letters from a side or cut open, or only what is not yet as drawn.",
                Plans::view,
                "name string!",
                "side string front, back, left, right, top, cuts like y=2 or x=4, several with commas; or differences: what is missing or wrong at the place where it was built");
        tool(
                "build",
                "12",
                "Build a design (name) or a simple shape. Does everything itself: gets the material and tools (chests, mining, crafting), clears the ground, sets up scaffolding and takes it down, checks at the end. Call it again with the same name to go on after a break or to mend it.",
                Plans::build,
                "name string a design or copy",
                "shape string instead of a name: box, floor, wall, walls, house, sphere, dome, pyramid, cylinder, tower, cone, arch",
                "item string the block, for a shape",
                "materials string for a design or copy in other blocks: stone_bricks=oak_planks,glass=white_wool",
                "width int",
                "height int",
                "depth int",
                "radius int for sphere, dome, cylinder, tower, cone",
                "hollow boolean",
                "x int the middle of its ground (for box, walls, house, floor, wall: the corner with the smallest x and z); without a position where the player looks",
                "y int the lowest layer",
                "z int",
                "from string instead of x y z: from where the next three are counted: me (the player, where they stood when they said it), original (for a copy: where it was copied from), a mark, a named place, another building, or \"x y z\"",
                "forward int so many free blocks between that and the building, the way the player looked; from a building: behind its front; negative is towards the player, or in front of it",
                "right int so many blocks to the right, negative to the left; without forward these are free blocks in between",
                "up int so high above or below; without it it stands on the ground",
                "mirror boolean left and right changed over",
                "at string instead of x y z: the mark where the middle of its ground shall be",
                "turn string right, left or around: turned from how it would stand (a copy: from the original); or north, east, south, west: the way one looks at its front; usually leave it out",
                "show boolean true: only show the place with lights and ask first",
                "gather boolean false: only use what is in the bag",
                "foundation boolean false: no walls down to the ground where it stands on a slope",
                "asked boolean true only if the player said that what stands there may go");
        tool(
                "road",
                "12",
                "Build a road from one place to another: finds the line that climbs least, sets the blocks into the ground, cuts through hills, crosses water and ravines on a bridge with rails, and puts torches beside it. Gathers the material. Call it again with the same name to go on or to mend it.",
                Land::road,
                "to string! a named place, a mark, a building of yours, or \"x y z\"",
                "from string the same; without it from where you stand",
                "name string how it is called, for example road_to_mine",
                "block string cobblestone if you leave it out; planks for a bridge",
                "width int 1 to 5, usually 2",
                "lights boolean false: without torches",
                "gather boolean false: only use what is in the bag");
        tool(
                "level_ground",
                "12",
                "Make the land flat, for a village square, a field or a big building: takes hills and trees away and fills hollows up.",
                Land::level,
                "at string the middle: a named place, a mark, a building of yours, or \"x y z\"; without it where you stand",
                "width int! west to east, up to 32",
                "depth int north to south",
                "height int the height to stand at; without it the one that moves the least earth",
                "block string what hollows are filled with, dirt if you leave it out",
                "name string how it is called, to go on with it later",
                "gather boolean false: only use what is in the bag");
        tool(
                "fish",
                "12",
                "Fish in water nearby; needs a fishing rod.",
                a -> Works.fish(number(a, "count", 5, 1, 64)),
                "count int how many catches");
        tool(
                "breed",
                "12",
                "Feed animals nearby so that they have young ones; needs their food in your bag.",
                a -> Works.breed(text(a, "animal", "cow"), number(a, "pairs", 1, 1, 10)),
                "animal string! for example cow",
                "pairs int how many pairs");
        tool(
                "trade",
                "12",
                "Villagers. Empty: walks to all with a job and reads their offers, with enchantments of books. find: who trades something, for example \"efficiency\"; stops at the first and buys nothing. item: finds it and buys it, paid from your bag. Offers you have read are remembered. They only trade by day, and one without a job has no offers.",
                a -> {
                    String find = text(a, "find", ""), buy = text(a, "item", "");
                    Job j = Market.visit(buy.isEmpty() ? find : buy, buy.isEmpty() ? 0 : number(a, "times", 1, 0, 1000) == 0 ? 1000 : number(a, "times", 1, 0, 1000),
                            text(a, "again", "").equalsIgnoreCase("true"), text(a, "pay", ""));
                    return text(a, "back", "").equalsIgnoreCase("true") ? Market.back(j) : j;
                },
                "find string words to look for, for example efficiency 4, mending, or wheat",
                "item string what to buy, in the same way, for example enchanted_book efficiency",
                "times int how often to buy; 0 for as often as possible",
                "pay string only offers paid with this, for example item emerald with pay paper sells paper",
                "again boolean true to look anew although you know the answer from before",
                "back boolean true to walk back here afterwards");
        tool(
                "place_memory",
                "12",
                "Your list of what is where in your named places. Chests you open and traders whose offers you read are on it by themselves. Add by yourself whatever is worth finding again: what a chest is for, a special villager, a machine, a farm, an entrance, a way in; change it when it is no longer true, remove what is gone. go_to walks straight to any of these names.",
                a -> now(switch (text(a, "action", "read")) {
                    case "add", "edit", "change" -> Spots.add(text(a, "place", ""), text(a, "name", ""), text(a, "at", ""), text(a, "what", ""));
                    case "remove", "delete" -> Spots.remove(text(a, "name", ""));
                    default -> Spots.read(text(a, "place", ""));
                }),
                "action string read, add (also changes the one with this name) or remove; empty is read",
                "place string the named place it belongs to; empty: for read all of them, for add the nearest",
                "name string what you call it, for example mending villager or chest for ores",
                "at string x y z; empty is where you stand; for a villager words from its offers, for example mending, then it is found even after it walked on",
                "what string what is there or how to use it, short");
        tool(
                "forget",
                "12",
                "Forget in one call, when your player says so or it is no longer true: what=everything (all you ever learned; ends the conversation, so call nothing after it), what=mines (all mines at once, with their marks, places and lines in your note), what=chests, or what=villagers. Only everything if they really said everything. With ignore=true you also leave those villagers alone from now on, for example some that are shut in.",
                a -> {
                    String what = text(a, "what", "");
                    if (what.trim().matches("(?i)(absolutely |really )?(everything|all|anything|all memor(y|ies)|your (whole |entire )?memory)( you know)?[.!]?")) {
                        Multa.cur.brain.blank = true;
                        return now("ok: everything is being forgotten now");
                    }
                    if (what.matches("(?i).*\\b(mines?|quarry|quarries)\\b.*")) {
                        return now(Multa.cur.brain.forgetMines());
                    }
                    if (what.matches("(?i).*(chest|container|barrel|inventor).*")) {
                        int n = Multa.cur.chests.size();
                        Multa.cur.chests.clear();
                        Chests.save();
                        return now("ok: forgot what lies in " + n + " chests");
                    }
                    return now(Market.forget(what, text(a, "ignore", "").equalsIgnoreCase("true")));
                },
                "what string! everything, mines, chests, villagers, or only some of the villagers: a job such as farmer, or words of an offer",
                "ignore boolean true: do not go to them any more either");
        tool(
                "chests",
                "12",
                "Look into all chests around you and tell what is inside.",
                a -> {
                    BlockPos p = Acts.me().blockPosition();
                    int r = number(a, "radius", 16, 2, 48);
                    return then(Chests.look(p, r), () -> now(chests(p, r)));
                },
                "radius int up to 48");
        tool(
                "inventories",
                "12",
                "Your memory of every chest, barrel, terminal, furnace, crafting station and machine you ever opened, in this world, with position, contents, what you did there and how old that is. Costs no walking. It fills by itself whenever you use one. With refresh=true you go and look into all chests around again, also those never opened.",
                a -> {
                    if (a.has("note") && a.has("x")) {
                        return now(Used.note(pos(a), text(a, "note", "")));
                    }
                    String find = text(a, "find", "");
                    BlockPos p = Acts.me().blockPosition();
                    return text(a, "refresh", "").equalsIgnoreCase("true")
                            ? then(Chests.look(p, number(a, "radius", 32, 2, 48)), () -> now(Used.list(find)))
                            : now(Used.list(find));
                },
                "find string only those with these words: an item, a block, or what you did, for example iron_ingot or craft",
                "refresh boolean true to look into all chests around again first",
                "radius int for refresh, up to 48; usually 32",
                "note string with x y z: write down what this block is good for or how it is used",
                "x int",
                "y int",
                "z int");
        tool(
                "take",
                "12",
                "Take items out of chests, several kinds in one call. Without a position it goes to all known chests nearby that hold them.",
                a -> each(text(a, "item", ""), a.has("x") ? chest(a, true) : chests(a, true)),
                "item string! an item, several with commas such as coal,raw_iron,raw_gold, a group such as food, or all",
                "count int how many of each, else all of it",
                "x int the chest, if it must be a certain one",
                "y int",
                "z int");
        tool(
                "put",
                "12",
                "Put items from your bag into chests, several kinds in one call. Without a position each kind goes where the same lies already.",
                a -> a.has("x") ? chest(a, false) : chests(a, false),
                "item string! an item, a group such as mob_drops, or all",
                "count int how many, else all of it",
                "x int the chest",
                "y int",
                "z int");

        tool(
                "get",
                "1",
                "Get an item, whatever it takes: from known chests, by gathering, hunting, smelting or crafting, including the tools needed for it. This is the tool for \"I need ...\".",
                a -> new Works.Get(item(a), number(a, "count", 1, 1, 640), java.util.Set.of()),
                "item string! for example iron_pickaxe or bread",
                "count int how many you want to have in the bag");
        tool(
                "request",
                "12",
                "Let a storage network (AE2 or Refined Storage) make something from its patterns, wait for it and take it. Which items it can make you see in the list of chests; everything else in it you take and put like in a chest, and craft uses its crafting grid by itself.",
                a -> Net.request(item(a), number(a, "count", 1, 1, 100000)),
                "item string!",
                "count int");
        tool(
                "sort_chests",
                "1",
                "Move things between chests by kind, all in one call: \"put all ores in that chest\", \"blocks left, mob drops right\", or simply tidy up everything around a spot. Do not do this with take and put. Without rules each group ("
                        + String.join(", ", Things.GROUPS)
                        + ") gets a chest of its own: the one whose sign or note in your memory names it, else the one that already holds most of it, else an empty one, and a second one when it is too much. Rules you give are remembered for the next time.",
                Tools::sort,
                "rules array only when somebody says what goes where: a list of texts \"what -> x y z\", for example \"mob_drops -> 10 64 -5\"; what is a group, an item or a pattern like *_log",
                "radius int up to 32, else 12",
                "place string a named place; else where you stand");
        tool(
                "farm",
                "1",
                "Harvest whatever grows again, also at protected places: crops on fields, sugar cane, cactus and bamboo (the lowest block stays), pumpkins and melons (the stem stays), berries, cocoa, nether wart. The right tool for \"farm\" and \"harvest\"; do not use mine for plants, it takes the roots too.",
                a -> Works.farm(Things.clean(text(a, "crop", "all")), number(a, "radius", 32, 4, 48)),
                "crop string for example wheat, carrots, sugar_cane, cactus, pumpkin, melon, sweet_berries; or all",
                "radius int up to 48");
        tool(
                "plant",
                "12",
                "Plant seeds, sugar cane, saplings, cactus and so on, a whole stack in one call: it finds every place where they can live and goes on along a shore or a field by itself. Do not search places for them one by one with place.",
                a -> Works.plant(item(a), number(a, "count", 256, 1, 256), number(a, "radius", 24, 2, 32)),
                "item string! what to plant, for example sugar_cane, wheat_seeds, carrot or oak_sapling",
                "count int how many, else all you carry",
                "radius int up to 32");
        tool(
                "guard",
                "1",
                "Sentry: guard a place or a player. At a place you walk rounds and go for monsters before they get close; with a player you stay close and fight. It goes on until you are told to stop. To guard and farm at once use repeat with patrol.",
                a -> {
                    String at = text(a, Works.player(text(a, "player", "")) != null ? "player" : "place", ""); // some name the player beside the spot he stands on
                    boolean person = !at.isEmpty() && (Works.player(at) != null || a.has("person"));
                    BlockPos spot =
                            at.isEmpty() || person ? Acts.me().blockPosition().immutable() : place(at);
                    int s = number(a, "seconds", 0, 0, 3600);
                    if (person) {
                        a.addProperty("person", true);
                    } else if (at.isEmpty()) {
                        a.addProperty("place", Things.at(spot));
                    }
                    return s > 0
                            ? Works.guard(spot, person ? at : "", s, number(a, "patrol", 16, 0, 48))
                            : order(
                                    "guarding " + (person ? at : Things.at(spot)),
                                    "guard",
                                    a,
                                    () -> Works.guard(spot, person ? at : "", 0, number(a, "patrol", 16, 0, 48)));
                },
                "place string a named place, a player to stay with, or \"x y z\"; else here",
                "patrol int how many blocks around the place your round goes, up to 48; usually 16; 0 to stand still",
                "seconds int only if the player named a time");
        tool(
                "deliver",
                "1",
                "Bring items from your bag to a player.",
                a -> Works.deliver(
                        Things.items(text(a, "item", "")), number(a, "count", 64, 1, 2304), text(a, "player", "")),
                "item string! the item",
                "count int how many",
                "player string! the name");
        tool(
                "remember_place",
                "12",
                "Give the spot where you stand a name, so that you find it again; the name home makes it your home, where you come back after dying. The blocks around a named place are protected, so only do this when somebody asks.",
                a -> now(Talk.addPlace(text(a, "name", ""), Acts.me().blockPosition(), Settings.now.radius)),
                "name string! for example farm or home");
    }

    static List<Tool> forLevel(int level) {
        return ALL.values().stream().filter(t -> t.levels.contains("" + level)).toList();
    }

    /** What is true at some levels only. */
    private static String more(String tool, int level) {
        return switch (tool) {
            case "craft" -> level <= 2
                    ? " Makes the steps in between by itself too, for example hay_block to wheat to bread. Count 0 makes as many as the bag allows."
                    : "";
            case "smelt" -> level <= 2
                    ? " Does the whole job in one call: takes the material and coal out of known chests, fills all furnaces nearby, waits, collects everything into your bag. Item can also be ores (every ore and raw metal) or several with commas; without count all of it."
                    : "";
            case "move_item" -> level <= 2
                    ? " Not for crafting and furnaces: that is what craft and smelt are for. The answer shows all slots again."
                    : " Crafting is done by hand: lay the material into the grid (your bag has one of 2x2), then move the result out.";
            default -> "";
        };
    }

    static JsonArray schema(int level) {
        JsonArray out = new JsonArray();
        for (Tool t : forLevel(level)) {
            JsonObject props = new JsonObject();
            JsonArray must = new JsonArray();
            for (String a : t.args) {
                String[] p = a.split(" ", 3);
                JsonObject one = new JsonObject();
                String type = p[1].replace("!", "");
                one.addProperty("type", type.equals("int") ? "integer" : type);
                if (type.equals("array")) {
                    JsonObject items = new JsonObject();
                    items.addProperty("type", "string");
                    one.add("items", items);
                }
                if (p.length > 2) {
                    one.addProperty("description", p[2]);
                }
                props.add(p[0], one);
                if (p[1].endsWith("!")) {
                    must.add(p[0]);
                }
            }
            JsonObject parameters = new JsonObject();
            parameters.addProperty("type", "object");
            parameters.add("properties", props);
            parameters.add("required", must);
            JsonObject function = new JsonObject();
            function.addProperty("name", t.name);
            function.addProperty("description", t.about + more(t.name, level));
            function.add("parameters", parameters);
            JsonObject one = new JsonObject();
            one.addProperty("type", "function");
            one.add("function", function);
            out.add(one);
        }
        return out;
    }

    static Job start(String name, JsonObject args, int level) {
        Tool t = ALL.get(name);
        if (t == null || !t.levels.contains("" + level)) {
            return now(Job.FAILED + "there is no tool " + name + " here; the tools are "
                    + String.join(", ", forLevel(level).stream().map(Tool::name).toList()));
        }
        for (String a : t.args) {
            String[] p = a.split(" ", 3);
            if (p[1].endsWith("!") && !args.has(p[0]) && !(p[0].matches("[xyz]") && args.has("position"))) {
                return now(Job.FAILED + name + " needs \"" + p[0] + "\"");
            }
        }
        if (level < 3 && !name.matches("window|move_item|quick_move|close_window|press_button|trip|look|say|wait|note_.*|recipe|find_item")
                && Acts.me().containerMenu != Acts.me().inventoryMenu) {
            Acts.me().closeContainer(); // nobody walks around with an open window
        }
        Used.doing(name, args);
        try {
            return t.run.apply(args);
        } catch (Unknown e) {
            return now(Job.FAILED + e.getMessage());
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return now(Job.FAILED + "a number or position in the call is not readable");
        }
    }

    // ---- what the tools need

    /** With another way for when the first does not work. */
    static Job then(Job first, Supplier<Job> second, java.util.function.Function<String, Job> otherwise) {
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                step++;
                return step == 1 ? first : step == 2 ? Job.ok(last) ? second.get() : otherwise.apply(last) : done(last);
            }
        };
    }

    static Job then(Job first, Supplier<Job> second) {
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                step++;
                return step == 1 ? first : step == 2 && Job.ok(last) ? second.get() : done(last);
            }
        };
    }

    static String cut(String s, int n) {
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }

    static String facing() {
        float yaw = Mth.wrapDegrees(Acts.me().getYRot());
        String[] names = {"south", "southwest", "west", "northwest", "north", "northeast", "east", "southeast"};
        return names[Math.floorMod(Math.round(yaw / 45), 8)];
    }

    static String front() {
        BlockHitResult hit =
                Acts.ray(Acts.me().getEyePosition().add(Acts.me().getLookAngle().scale(24)));
        if (hit.getType() == HitResult.Type.MISS) {
            return "nothing within 24 blocks";
        }
        BlockPos p = hit.getBlockPos();
        return Things.id(Acts.level().getBlockState(p)) + " at " + Things.at(p)
                + (Acts.me().isWithinBlockInteractionRange(p, 0)
                        ? ", in reach"
                        : ", " + Math.round(Math.sqrt(p.distSqr(Acts.me().blockPosition()))) + " blocks away");
    }

    static String status() {
        long t = Acts.level().getOverworldClockTime() % 24000;
        return "[at " + Things.at(Acts.me().blockPosition()) + "; health "
                + Math.round(Acts.me().getHealth()) + "/20; food "
                + Acts.me().getFoodData().getFoodLevel() + "/20; "
                + Multa.cur.brain.post()
                + (Multa.cur.brain.trip == null || Multa.cur.brain.trip.running ? "" : Multa.cur.brain.trip.line() + "; ")
                + (Route.hush() ? "deep dark: a warden hears every noise and kills at once; I sneak here by myself; do not dig, build, fight or open chests, and leave unless you follow or guard a player; " : "")
                + (t < 12500 ? "day" : t < 23500 ? "night" : "dawn") + "]";
    }

    /** What it carries, for every new message: in the hand, on the body, in the bag. */
    static String bag() {
        List<String> worn = new ArrayList<>();
        for (var slot : List.of(
                EquipmentSlot.HEAD,
                EquipmentSlot.CHEST,
                EquipmentSlot.LEGS,
                EquipmentSlot.FEET,
                EquipmentSlot.OFFHAND)) {
            ItemStack s = Acts.me().getItemBySlot(slot);
            if (!s.isEmpty()) {
                worn.add(Things.id(s));
            }
        }
        return "In your hand: " + Things.id(Acts.me().getMainHandItem()).replace("air", "nothing") + ". Wearing: "
                + (worn.isEmpty() ? "nothing" : String.join(", ", worn)) + ". Bag: "
                + Things.list(Things.count(Acts.me().getInventory().getNonEquipmentItems())) + "; " + Acts.freeSlots()
                + " free slots; " + Acts.me().experienceLevel + " experience levels." + gear();
    }

    static String look() {
        StringBuilder out =
                new StringBuilder("ok: You are at " + Things.at(Acts.me().blockPosition()) + " in "
                        + Guard.dimension(Acts.level()).replace("minecraft:", "") + ", facing " + facing()
                        + ". In front: " + front() + ".");
        List<String> places = new ArrayList<>();
        Settings.world.places().forEach((n, p) -> {
            if (p.dimension.equals(Guard.dimension(Acts.level()))) {
                BlockPos q = new BlockPos(p.x, p.y, p.z);
                places.add((n.equals(Multa.cur.is.home) ? "your home" : n) + " at " + Things.at(q) + ", " + where(q));
            }
        });
        if (!places.isEmpty()) {
            out.append("\nPlaces: ").append(String.join("; ", places)).append('.');
        }
        List<String> people = new ArrayList<>();
        for (ServerPlayer p : Companion.server.getPlayerList().getPlayers()) {
            if (p != Acts.me()) {
                people.add(p.getGameProfile().name()
                        + (!Bond.knows(Multa.cur, p) ? " (you do not know where)" : p.level() == Acts.level() ? " " + where(p.blockPosition()) : " in another dimension"));
            }
        }
        out.append("\nPlayers: ")
                .append(people.isEmpty() ? "nobody" : String.join("; ", people))
                .append('.');
        Map<String, List<LivingEntity>> kinds = new TreeMap<>();
        for (LivingEntity e : Acts.level()
                .getEntitiesOfClass(
                        LivingEntity.class,
                        Acts.me().getBoundingBox().inflate(24),
                        e -> !(e instanceof Player) && Acts.sees(e))) {
            kinds.computeIfAbsent(Things.id(e), k -> new ArrayList<>()).add(e);
        }
        List<String> creatures = new ArrayList<>();
        kinds.forEach((k, l) -> creatures.add(l.size() + " " + k + ", nearest "
                + where(l.stream()
                        .min(Comparator.comparingDouble(e -> e.distanceToSqr(Acts.me())))
                        .orElseThrow()
                        .blockPosition())));
        out.append("\nCreatures in sight: ")
                .append(creatures.isEmpty() ? "none" : String.join("; ", creatures))
                .append('.');
        Map<String, Integer> blocks = new TreeMap<>();
        Map<String, BlockPos> nearest = new TreeMap<>();
        for (BlockPos p : Works.find(s -> !s.isAir() && !Things.id(s).matches("cave_air|void_air"), 10, 100000)) {
            String n = Things.id(Acts.level().getBlockState(p));
            blocks.merge(n, 1, Integer::sum);
            nearest.putIfAbsent(n, p);
        }
        List<String> around = new ArrayList<>();
        blocks.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(18)
                .forEach(e -> around.add(
                        e.getValue() + " " + e.getKey() + " (nearest " + Things.at(nearest.get(e.getKey())) + ")"));
        out.append("\nBlocks within 10: ").append(String.join("; ", around)).append('.');
        out.append("\n").append(bag());
        return out.toString();
    }

    private static String where(BlockPos p) {
        BlockPos d = p.subtract(Acts.me().blockPosition());
        String way = (d.getZ() < -1 ? "north" : d.getZ() > 1 ? "south" : "")
                + (d.getX() > 1 ? "east" : d.getX() < -1 ? "west" : "");
        return Math.round(Math.sqrt(d.distSqr(BlockPos.ZERO))) + " blocks" + (way.isEmpty() ? "" : " " + way);
    }

    private static Job move(String direction, int blocks) {
        Vec3 from = Acts.me().position();
        return new Job() {
            private int time, still;
            private Vec3 before = from;

            @Override
            public String tick() {
                Vec3 at = Acts.me().position();
                double gone = Math.hypot(at.x - from.x, at.z - from.z);
                still = at.distanceToSqr(before) < 0.0005 ? still + 1 : 0;
                before = at;
                if (gone >= blocks - 0.2 || still > 12 || time++ > blocks * 12 + 40) {
                    Acts.still();
                    return gone >= blocks - 0.5
                            ? "ok: moved " + Math.round(gone) + " blocks"
                            : FAILED + "moved only " + Math.round(gone * 10) / 10.0
                                    + " blocks, something is in the way: " + front();
                }
                Acts.me().zza = direction.startsWith("back")
                        ? -1
                        : direction.equals("left") || direction.equals("right") ? 0 : 1;
                Acts.me().xxa = direction.equals("left") ? 1 : direction.equals("right") ? -1 : 0;
                Acts.me().setJumping(direction.startsWith("jump") || Acts.me().isInWater());
                return null;
            }

            @Override
            public void cancel() {
                Acts.still();
            }
        };
    }

    /** What a mouse button does to the thing in front. */
    private static Job click(boolean left, int seconds) {
        return new Job() {
            private int time;
            private Job dig;
            private String did = "nothing in reach";
            private int dug;

            @Override
            public String tick() {
                if (dig != null) {
                    String r = dig.tick();
                    if (r != null) {
                        dig = null;
                        if (!Job.ok(r)) {
                            return r;
                        }
                        did = "dug " + ++dug + " blocks";
                    }
                    if (time++ < seconds * 20) {
                        return null;
                    }
                    cancel();
                    return dug > 0 ? "ok: " + did : FAILED + "not through yet; hold longer";
                }
                Vec3 eye = Acts.me().getEyePosition(),
                        far = eye.add(Acts.me().getLookAngle().scale(4.5));
                var creature = ProjectileUtil.getEntityHitResult(
                        Acts.me(),
                        eye,
                        far,
                        Acts.me().getBoundingBox().inflate(5),
                        e -> e.isPickable() && !e.isSpectator(),
                        4.5 * 4.5);
                BlockHitResult hit = Acts.ray(far);
                boolean mob = creature != null
                        && creature.getLocation().distanceToSqr(eye)
                                < hit.getLocation().distanceToSqr(eye)
                        && Acts.me().isWithinEntityInteractionRange(creature.getEntity(), 0);
                if (left && mob) {
                    String no = Guard.forbids(creature.getEntity());
                    if (no != null) {
                        return FAILED + no;
                    }
                    Acts.Fight.hit(creature.getEntity());
                    did = "hit the " + Things.id(creature.getEntity());
                } else if (left && hit.getType() == HitResult.Type.BLOCK) {
                    dig = new Acts.Dig(hit.getBlockPos(), true);
                    return null;
                } else if (!left && time == 0) {
                    ItemStack hand = Acts.me().getMainHandItem();
                    if (mob) {
                        did = Acts.me()
                                        .interactOn(
                                                creature.getEntity(),
                                                InteractionHand.MAIN_HAND,
                                                creature.getEntity()
                                                        .getBoundingBox()
                                                        .getCenter())
                                        .consumesAction()
                                ? "used it on the " + Things.id(creature.getEntity())
                                : "nothing happened";
                    } else {
                        String no = Guard.dangerous(Acts.level(), hit.getBlockPos(), Things.id(hand));
                        if (no != null) {
                            return FAILED + no;
                        }
                        boolean used = hit.getType() == HitResult.Type.BLOCK
                                        && Acts.me()
                                                .gameMode
                                                .useItemOn(
                                                        Acts.me(), Acts.level(), hand, InteractionHand.MAIN_HAND, hit)
                                                .consumesAction()
                                || !hand.isEmpty()
                                        && Acts.me()
                                                .gameMode
                                                .useItem(Acts.me(), Acts.level(), hand, InteractionHand.MAIN_HAND)
                                                .consumesAction();
                        did = used
                                ? Acts.me().containerMenu != Acts.me().inventoryMenu
                                        ? "a window opened; " + window()
                                        : "used"
                                : "nothing happened";
                    }
                    Acts.swing();
                }
                if (time++ < seconds * 20) {
                    return null;
                }
                Acts.me().releaseUsingItem();
                return did.startsWith("nothing") ? FAILED + did : "ok: " + did;
            }

            @Override
            public void cancel() {
                if (dig != null) {
                    dig.cancel();
                }
                Acts.me().stopUsingItem();
            }
        };
    }

    /** A thing with its enchantments and wear. */
    static String describe(ItemStack s) {
        List<String> more = new ArrayList<>();
        if (s.isDamageableItem()) {
            more.add((s.getMaxDamage() - s.getDamageValue()) + " of " + s.getMaxDamage() + " uses left");
        }
        var potion = s.get(net.minecraft.core.component.DataComponents.POTION_CONTENTS);
        if (potion != null) {
            potion.potion().flatMap(p -> p.unwrapKey()).ifPresent(k -> more.add(k.identifier().getPath()));
        }
        var stored = s.getOrDefault(net.minecraft.core.component.DataComponents.STORED_ENCHANTMENTS, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY); // in a book
        for (var e : java.util.stream.Stream.concat(s.getEnchantments().entrySet().stream(), stored.entrySet().stream()).toList()) {
            more.add(e.getKey().unwrapKey().map(k -> k.identifier().getPath()).orElse("enchanted") + " " + e.getIntValue());
        }
        return Things.id(s) + (more.isEmpty() ? "" : " (" + String.join(", ", more) + ")");
    }

    /** The tools in the bag that are worn or enchanted. */
    private static String gear() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 36 && out.size() < 10; i++) {
            ItemStack s = Acts.me().getInventory().getItem(i);
            if (!s.isEmpty() && (s.isDamaged() || s.isEnchanted())) {
                out.add(describe(s));
            }
        }
        return out.isEmpty() ? "" : " Tools: " + String.join("; ", out) + ".";
    }

    private static String window() {
        var menu = Acts.me().containerMenu;
        boolean own = menu == Acts.me().inventoryMenu;
        StringBuilder out = new StringBuilder("ok: "
                + (own
                        ? "your bag: " + (Settings.now.level <= 2 ? "" : "0 = crafted result, 1-4 = 2x2 grid (row by row), ") + "5-8 = armour, 9-35 = bag, 36-44 = hotbar, 45 = other hand"
                        : menu instanceof net.minecraft.world.inventory.AnvilMenu anvil
                                ? "anvil: 0 = the thing, 1 = material or second thing, 2 = result, 3-38 = your bag; costs " + anvil.getCost() + " levels, you have " + Acts.me().experienceLevel
                        : menu instanceof CraftingMenu
                                ? "crafting table: 0 = result, 1-9 = 3x3 grid (row by row), 10-45 = your bag"
                                : menu instanceof AbstractFurnaceMenu
                                        ? "furnace: 0 = what is smelted, 1 = fuel, 2 = result, 3-38 = your bag"
                                        : Things.name(net.minecraft.core.registries.BuiltInRegistries.MENU.getKey(menu.getType())) + " window, from top to bottom; you have " + Acts.me().experienceLevel + " levels." + inside(menu) + "\nYour bag")
                + (own || menu instanceof net.minecraft.world.inventory.AnvilMenu || menu instanceof CraftingMenu || menu instanceof AbstractFurnaceMenu ? ". Filled slots: " : ": "));
        List<String> full = new ArrayList<>();
        boolean known = own || menu instanceof net.minecraft.world.inventory.AnvilMenu || menu instanceof CraftingMenu || menu instanceof AbstractFurnaceMenu;
        for (Slot s : menu.slots) {
            if (s.hasItem() && (known || Acts.mine(s))) {
                full.add(s.index + ": " + s.getItem().getCount() + " " + Things.id(s.getItem()));
            }
        }
        return out.append(full.isEmpty() ? "none" : String.join(", ", full)).toString();
    }

    private static List<String> names(String list) {
        return new ArrayList<>(Arrays.stream(list.split("[,;]")).map(Things::clean).filter(s -> !s.isEmpty()).toList());
    }

    private static Job trip(JsonObject a) {
        Brain b = Multa.cur.brain;
        String action = Things.clean(text(a, "action", ""));
        boolean on = action.matches("go_on|continue|resume");
        if (action.matches("end|stop|cancel")) {
            String r = b.trip == null ? Job.FAILED + "there is no trip" : "ok: ended; " + b.trip.got + " of " + b.trip.count + " " + b.trip.goal;
            b.trip = null;
            b.save();
            return now(r);
        }
        if (on && b.trip == null) {
            return now(Job.FAILED + "there is no trip to go on with; start one with goal and count");
        }
        Trip t = on ? b.trip : new Trip();
        if (!on) {
            t.goal = Things.clean(text(a, "goal", ""));
            t.count = number(a, "count", 1, 1, 2304);
            if (t.goal.isEmpty()) {
                return now(Job.FAILED + "what is the goal?");
            }
            String full = Things.full(t.goal);
            boolean creature = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.keySet().stream()
                    .anyMatch(i -> Things.means(t.goal, Things.name(i)));
            boolean block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.stream()
                    .anyMatch(x -> Trip.source(t.goal).test(x.defaultBlockState()));
            if (!block && !creature && !t.open() && !Recipes.DROPS.containsKey(full)) {
                return now(Job.FAILED + t.goal + " is neither dug nor dropped by a creature as far as I know. Name what lies in the world, for example raw_iron instead of iron_ingot; craft and smelt make the rest");
            }
            t.how = block || t.open() ? "mine" : "hunt";
            t.way = Acts.me().getDirection().getSerializedName();
        }
        if (a.has("also")) {
            t.also = names(text(a, "also", ""));
        }
        if (a.has("style")) {
            t.style = Things.clean(text(a, "style", ""));
        }
        String wish = text(a, "mine", "").trim();
        if (wish.toLowerCase().matches("new|(mine[-_ ]?)?\\d+") && Mine.site(wish) == null) {
            t.mine = Things.clean(wish).replaceFirst("^mine_?", "");
            t.site = "";
        } else if (!wish.isEmpty() || !on) {
            BlockPos site = Mine.site(wish);
            if (site == null && !wish.isEmpty()) {
                return now(Job.FAILED + "you know no mine, place or mark called " + wish + "; give its number, its name, or a position \"x y z\"");
            }
            t.site = site == null ? "" : Things.at(site);
            t.mine = "";
        }
        if (a.has("junk")) {
            t.junk = names(text(a, "junk", ""));
        }
        if (a.has("height")) {
            t.height = number(a, "height", 999, -2048, 2048);
        }
        if (on && t.unable() instanceof String s) {
            return now(s);
        }
        String no = on || text(a, "sure", "").equalsIgnoreCase("true") && (b.briefed.equals(t.goal) || !b.busyWithModel()) ? null : t.unprepared();
        if (no != null) {
            b.briefed = t.goal; // it can only be sure once it has read this
            return now(no);
        }
        b.trip = t;
        b.save();
        armour(); // what protects belongs on the body, not into the bag
        return t.start(on);
    }

    /** The window of a mod: no tool of ours knows what it does. */
    static boolean unknown() {
        var menu = Acts.me().containerMenu;
        return menu != Acts.me().inventoryMenu
                && !net.minecraft.core.registries.BuiltInRegistries.MENU
                        .getKey(menu.getType())
                        .getNamespace()
                        .equals("minecraft");
    }

    /** Every place in the window that is not the bag, in the order one would read it, with what an empty one would take. */
    private static String inside(net.minecraft.world.inventory.AbstractContainerMenu menu) {
        List<Slot> all = new ArrayList<>(menu.slots.stream().filter(s -> !Acts.mine(s) && s.isActive()).toList());
        all.sort(java.util.Comparator.comparingInt((Slot s) -> s.y).thenComparingInt(s -> s.x));
        List<ItemStack> mine = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack s = Acts.me().getInventory().getItem(i);
            if (!s.isEmpty() && mine.stream().noneMatch(m -> m.getItem() == s.getItem())) {
                mine.add(s);
            }
        }
        StringBuilder out = new StringBuilder();
        int row = Integer.MIN_VALUE;
        String before = "";
        List<Integer> same = new ArrayList<>();
        for (Slot s : all) {
            String what = role(s);
            if (s.hasItem()) {
                what = s.getItem().getCount() + " " + Things.id(s.getItem()) + what;
            } else {
                List<String> takes = mine.stream().filter(s::mayPlace).map(Things::id).toList();
                what = "empty" + what + (takes.size() == mine.size() && !mine.isEmpty()
                        ? ""
                        : takes.isEmpty() ? ", takes nothing you carry" : ", takes " + cut(String.join("/", takes), 120));
            }
            if (s.y == row && what.equals(before) && !s.hasItem()) {
                same.add(s.index);
                continue;
            }
            out.append(more(same));
            out.append(s.y != row ? "\n" : " | ").append("slot ").append(s.index).append(": ").append(what);
            row = s.y;
            before = what;
        }
        out.append(more(same));
        List<String> numbers = new ArrayList<>();
        var data = ((multa.companion.mixin.MenuAccess) menu).multa$data();
        for (int i = 0; i < Math.min(24, data.size()); i++) {
            if (data.get(i).get() != 0) {
                numbers.add(i + "=" + data.get(i).get());
            }
        }
        String self = itself();
        if (!self.isEmpty()) {
            out.append("\nThe block itself says: ").append(self);
        }
        return out + (numbers.isEmpty() ? "" : "\nNumbers the window shows (progress, energy, settings; look again to see which change): " + String.join(", ", numbers));
    }

    private static String more(List<Integer> same) {
        String r = same.isEmpty()
                ? ""
                : same.size() == 1 ? " (slot " + same.getFirst() + " too)" : " (" + same.size() + " more: " + same.getFirst() + " to " + same.getLast() + ")";
        same.clear();
        return r;
    }

    /** What a place is for, as far as its maker says so. */
    private static String role(Slot s) {
        String n = s.getClass().getSimpleName().toLowerCase();
        return n.matches(".*(output|result).*") ? " (output)" : n.contains("upgrade") ? " (upgrades)" : n.contains("fuel") ? " (fuel)" : "";
    }

    /** The block whose window is open. */
    private static BlockPos opened;

    /** Energy, progress and the like, which the window of a machine shows as bars and the block keeps as numbers. */
    private static String itself() {
        var e = opened == null || !opened.closerThan(Acts.me().blockPosition(), 9) ? null : Acts.level().getBlockEntity(opened);
        if (e == null || !unknown()) {
            return "";
        }
        List<String> out = new ArrayList<>();
        try {
            numbers("", e.saveWithoutMetadata(Acts.level().registryAccess()), out, 0);
        } catch (RuntimeException x) { // not every mod can be asked like that
            Companion.LOG.debug("no data of {}", opened, x);
        }
        return cut(String.join(", ", out), 500);
    }

    private static void numbers(String path, net.minecraft.nbt.CompoundTag tag, List<String> out, int deep) {
        for (String k : new java.util.TreeSet<>(tag.keySet())) {
            var v = tag.get(k);
            if (v instanceof net.minecraft.nbt.CompoundTag c && deep < 2 && !k.matches("(?i).*(item|inv|slot|components).*")) {
                numbers(path + k + ".", c, out, deep + 1);
            } else if (v instanceof net.minecraft.nbt.NumericTag n
                    && (n.doubleValue() != 0 || k.matches("(?i).*(energy|power|progress|fuel|amount).*"))
                    && out.size() < 24) {
                out.add(path + k + "=" + (n.doubleValue() == Math.rint(n.doubleValue()) ? "" + n.longValue() : "" + n.doubleValue()));
            } else if (v instanceof net.minecraft.nbt.StringTag t && k.matches("(?i).*(fluid|mode|state|^id$).*") && deep > 0) {
                out.add(path + k + "=" + t.value());
            }
        }
    }

    private static final String STOCK = Job.FAILED + "not slot by slot out of a chest: call take or put with the names of all you want, for example item=iron_pickaxe,torch,bread; one call does it";

    private static boolean stock(net.minecraft.world.inventory.AbstractContainerMenu menu) {
        return Settings.now.level <= 2 && !Multa.cur.brain.manual && opened != null && menu != Acts.me().inventoryMenu && Chests.isChest(opened);
    }

    private static String quickMove(int slot) {
        var menu = Acts.me().containerMenu;
        if (menu == Acts.me().inventoryMenu) {
            return Job.FAILED + "no window is open";
        }
        if (slot < 0 || slot >= menu.slots.size() || !menu.getSlot(slot).hasItem()) {
            return Job.FAILED + "there is nothing in that slot; see window";
        }
        if (stock(menu)) {
            return STOCK;
        }
        Slot s = menu.getSlot(slot);
        String kind = Things.id(s.getItem());
        int had = s.getItem().getCount();
        Acts.click(slot, 0, ContainerInput.QUICK_MOVE);
        int left = s.hasItem() && Things.id(s.getItem()).equals(kind) ? s.getItem().getCount() : 0;
        return left == had ? Job.FAILED + "it has no place on the other side; " + window() : "ok: moved " + (had - left) + " " + kind + "; " + window().substring(4);
    }

    private static String moveItem(int from, int to, int count) {
        var menu = Acts.me().containerMenu;
        if (from < 0 || to < 0 || from >= menu.slots.size() || to >= menu.slots.size() || from == to) {
            return Job.FAILED + "there is no such slot; see window";
        }
        Slot a = menu.getSlot(from), b = menu.getSlot(to);
        if (Settings.now.level <= 2 && !Multa.cur.brain.manual && b.container instanceof net.minecraft.world.inventory.CraftingContainer) {
            return Job.FAILED + "do not craft slot by slot; call craft with the finished item, it makes any number in one call";
        }
        if (Settings.now.level <= 2 && !Multa.cur.brain.manual && menu instanceof AbstractFurnaceMenu) {
            return Job.FAILED + "do not run furnaces slot by slot; call smelt, it fills all furnaces, waits and collects in one call";
        }
        if (stock(menu)) {
            return STOCK;
        }
        if (!a.hasItem()) {
            return Job.FAILED + "slot " + from + " is empty";
        }
        if (!a.mayPickup(Acts.me())) {
            return Job.FAILED + "you cannot take that now"
                    + (menu instanceof net.minecraft.world.inventory.AnvilMenu v ? "; it costs " + v.getCost() + " levels and you have " + Acts.me().experienceLevel : "");
        }
        ItemStack kind = a.getItem().copy();
        boolean result = !a.mayPlace(kind);
        if (!b.mayPlace(kind) || b.hasItem() && !ItemStack.isSameItemSameComponents(kind, b.getItem())) {
            return Job.FAILED + "slot " + to + " cannot take " + Things.id(kind)
                    + (b.hasItem() ? ", there is " + Things.id(b.getItem()) : "");
        }
        int room = b.getMaxStackSize(kind) - (b.hasItem() ? b.getItem().getCount() : 0);
        int n = result ? kind.getCount() : Math.min(Math.min(count, kind.getCount()), room);
        if (n < 1 || result && room < n) {
            return Job.FAILED + "slot " + to + " is full";
        }
        Acts.click(from, 0, ContainerInput.PICKUP);
        for (int i = 0; i < n; i++) {
            Acts.click(to, 1, ContainerInput.PICKUP);
        }
        if (!menu.getCarried().isEmpty()) {
            Acts.click(from, 0, ContainerInput.PICKUP);
        }
        ItemStack out = menu.slots.get(0).getItem();
        boolean grid = menu instanceof AbstractCraftingMenu;
        return "ok: moved " + n + " " + Things.id(kind)
                + (grid
                        ? "; the result slot now shows "
                                + (out.isEmpty() ? "nothing" : out.getCount() + " " + Things.id(out))
                        : Settings.now.level <= 2 ? ". " + window().substring(4) : "");
    }

    /** Puts on whatever is better than what it wears. */
    static String armour() {
        List<String> order = List.of("leather", "golden", "chainmail", "copper", "turtle", "iron", "diamond", "netherite");
        java.util.function.ToIntFunction<ItemStack> worth =
                s -> s.isEmpty() ? -1 : order.indexOf(Things.id(s).replaceAll("_.*", "")) * 10 + s.getEnchantments().size();
        List<String> on = new ArrayList<>();
        for (var slot : List.of(net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
                net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET)) {
            ItemStack best = Acts.me().getInventory().getNonEquipmentItems().stream()
                    .filter(s -> s.get(DataComponents.EQUIPPABLE) != null && s.get(DataComponents.EQUIPPABLE).slot() == slot
                            && order.contains(Things.id(s).replaceAll("_.*", "")))
                    .max(java.util.Comparator.comparingInt(worth))
                    .orElse(ItemStack.EMPTY);
            if (!best.isEmpty() && worth.applyAsInt(best) > worth.applyAsInt(Acts.me().getItemBySlot(slot))) {
                String id = Things.id(best);
                if (Job.ok(equip(id))) {
                    on.add(id);
                }
            }
        }
        return on.isEmpty() ? "ok: nothing in the bag is better than what you wear" : "ok: put on " + String.join(", ", on);
    }

    private static String equip(String item) {
        int s = Acts.slot(i -> Things.id(i).equals(item));
        if (s < 0) {
            return Job.FAILED + "no " + item + " in the bag";
        }
        Acts.hold(s);
        ItemStack hand = Acts.me().getMainHandItem();
        var e = hand.get(DataComponents.EQUIPPABLE);
        if (e != null && e.slot().isArmor()) {
            Acts.me().gameMode.useItem(Acts.me(), Acts.level(), hand, InteractionHand.MAIN_HAND);
            return Things.id(Acts.me().getItemBySlot(e.slot())).equals(item)
                    ? "ok: wearing " + item
                    : Job.FAILED + "could not put it on";
        }
        return "ok: holding " + item;
    }

    private static String scan(String name, int radius) {
        if (name.toLowerCase().matches("(room|space|place|places) for .+")) {
            String item = Things.clean(name.substring(name.toLowerCase().indexOf(" for ") + 5));
            List<BlockPos> room = Works.room(item, Math.min(radius, 32));
            return room.isEmpty()
                    ? Job.FAILED + "no free place for " + item + " within " + Math.min(radius, 32) + " blocks"
                    : "ok: " + room.size() + " free places for " + item + ", the nearest: "
                            + String.join(
                                    "; ",
                                    room.subList(0, Math.min(6, room.size())).stream()
                                            .map(p -> Things.at(p) + ", " + where(p))
                                            .toList())
                            + ". The tool plant fills them";
        }
        List<String> out = new ArrayList<>();
        for (LivingEntity e : Works.near(name, radius)) {
            if (out.size() < 5) {
                out.add(Things.id(e) + " at " + Things.at(e.blockPosition()) + ", " + where(e.blockPosition()));
            }
        }
        List<BlockPos> blocks = Works.find(Works.named(name), radius, 100000);
        for (BlockPos p : blocks.subList(0, Math.min(6, blocks.size()))) {
            String no = Guard.refuses(Acts.level(), p);
            out.add(Things.id(Acts.level().getBlockState(p)) + " at " + Things.at(p) + ", " + where(p)
                    + (no == null || Works.ready(p, Acts.level().getBlockState(p)) ? "" : " (must stay: " + no + ")"));
        }
        return out.isEmpty()
                ? Job.FAILED + "no " + name + " in the open within " + radius + " blocks"
                : "ok: " + (blocks.size() > 6 ? blocks.size() + " blocks, the nearest: " : "") + String.join("; ", out);
    }

    private static String find(String wish) {
        Predicate<ItemStack> p = Things.items(wish);
        List<String> out = new ArrayList<>();
        int bag = Acts.have(p);
        if (bag > 0) {
            out.add(bag + " in your bag");
        }
        for (var c : Chests.with(i -> p.test(Recipes.stack(i)))) {
            if (out.size() < 8) {
                out.add(c.getValue() + " in the chest at " + Things.at(c.getKey()));
            }
        }
        return out.isEmpty()
                ? Job.FAILED + "no " + wish + " in any chest you have looked into" + Chests.unopened()
                : "ok: " + String.join("; ", out);
    }

    private static BlockPos place(String wish) {
        String to = Things.clean(wish).equals("home") && !Multa.cur.is.home.isEmpty() ? Multa.cur.is.home : wish;
        for (var e : Settings.world.places().entrySet()) {
            if (Things.clean(e.getKey()).equals(Things.clean(to))
                    && e.getValue().dimension.equals(Guard.dimension(Acts.level()))) {
                return new BlockPos(e.getValue().x, e.getValue().y, e.getValue().z);
            }
        }
        if (!to.trim().matches("-?[\\d.]+([ ,]+-?[\\d.]+){2}")) {
            throw new Unknown(wish);
        }
        return Things.pos(to);
    }

    /** A place nobody has told it about. */
    static final class Unknown extends RuntimeException {
        Unknown(String name) {
            super("you know no place and no player called \"" + name + "\"");
        }
    }

    static Job goTo(String to) {
        ServerPlayer p = Works.player(to);
        if (p != null && p.level() != Acts.level()) {
            if (Life.on() && !Life.active()) {
                Companion.log(Life.end());
            }
            return then(Portals.travel(Guard.dimension(p.level())), () -> goTo(to));
        }
        if (p != null && Life.on() && !Life.active()) { // called back
            Companion.log(Life.end());
        }
        BlockPos at;
        try {
            at = p != null ? p.blockPosition() : place(to.replaceAll("[^A-Za-z0-9_ .,-]", ""));
        } catch (Unknown e) {
            String there = Settings.world.places().entrySet().stream().filter(x -> Things.clean(x.getKey()).equals(Things.clean(to)) || Things.clean(to).equals("home") && x.getKey().equals(Multa.cur.is.home))
                    .map(x -> x.getValue().dimension).findFirst().orElse(null);
            if (there != null) {
                return then(Portals.travel(there), () -> goTo(to));
            }
            Job way = Spots.way(to);
            if (way == null) {
                throw e;
            }
            return way;
        }
        if (p == null && Acts.level().isLoaded(at) && !Route.stands(Acts.level(), at)) { // a place in the air, named by somebody who flew: the ground under it
            for (int i = 1; i <= 8; i++) {
                if (Route.stands(Acts.level(), at.below(i)) && Route.free(Acts.level(), at.below(i), true)) {
                    at = at.below(i);
                    break;
                }
            }
        }
        BlockPos there = at;
        return then(Trail.travel(at, 2.5, false), () -> {
            if (p != null || Math.abs(Works.here().getY() - there.getY()) < 2) {
                return new Job.Script() {
                    @Override
                    Job next() {
                        return done("ok: at " + Things.at(there));
                    }
                };
            }
            Acts.Walk rest = Acts.Walk.near(there, 1.5, false); // near enough, but above or below it, in the shaft for example
            rest.patience = 1;
            return then(rest.anyhow(), () -> new Job.Script() {
                @Override
                Job next() {
                    return done("ok: at " + Things.at(there));
                }
            });
        });
    }

    private static String chests(BlockPos p, int r) {
        List<String> out = new ArrayList<>();
        for (BlockPos c : Chests.around(p, r)) {
            out.add(Chests.describe(c));
        }
        return out.isEmpty()
                ? Job.FAILED + "no chests within " + r + " blocks"
                : "ok: " + cut(String.join("\n", out), 5000);
    }

    /** Keeps the window open for so long, then closes it and reports. */
    private static Job inWindow(int ticks, String report) {
        return new Job() {
            private int left = ticks;

            @Override
            public String tick() {
                if (left-- > 0) {
                    return null;
                }
                Acts.me().closeContainer();
                return report;
            }

            @Override
            public void cancel() {
                Acts.me().closeContainer();
            }
        };
    }

    private static Job chest(JsonObject a, boolean take) {
        BlockPos c = Chests.one(pos(a));
        if (!Chests.isChest(c) && !Chests.holds(Route.state(Acts.level(), c))) {
            return now(Job.FAILED + "there is nothing at " + Things.at(c) + " that holds items");
        }
        Predicate<ItemStack> what = Things.items(text(a, "item", ""));
        int count = number(a, "count", 99999, 1, 99999);
        return then(Acts.open(c), () -> {
            Acts.handTime();
            int n = Acts.shift(what, count, take);
            String now = Things.list(Chests.note(c).items);
            Companion.log((take ? "took " : "put ") + n + " " + text(a, "item", "") + (take ? " from" : " into")
                    + " the chest at " + Things.at(c));
            return inWindow(
                    Acts.handTime(),
                    n > 0
                            ? "ok: moved " + n + "; the chest now holds " + now
                            : Job.FAILED
                                    + (take
                                            ? Acts.freeSlots() == 0 ? "your bag is full, so nothing can be taken; to move things between chests use sort_chests, it does all of that in one call" : "the chest holds only " + now
                                            : Acts.slot(what) < 0 ? "your bag has none of it" : "this chest is full; leave x, y and z out and it goes where there is room, or use sort_chests"));
        });
    }

    /** Without a position: takes from every known chest nearby, or puts each kind where the same lies already. */
    private static Job chests(JsonObject a, boolean take) {
        Predicate<ItemStack> what = Things.items(text(a, "item", ""));
        int count = number(a, "count", 99999, 1, 99999);
        Map<String, Integer> start = Things.count(Acts.me().getInventory().getNonEquipmentItems());
        Set<BlockPos> been = new HashSet<>();
        return new Job.Script() {
            private BlockPos at;
            private String full = "";

            private Map<String, Integer> now() {
                return Things.count(Acts.me().getInventory().getNonEquipmentItems());
            }

            /** How much of this kind is still to be moved. */
            private int left(String i) {
                int moved = Math.abs(now().getOrDefault(i, 0) - start.getOrDefault(i, 0));
                return Math.min(count - moved, take ? 99999 : now().getOrDefault(i, 0));
            }

            private boolean wanted(String i) {
                return Recipes.exists(i) && what.test(Recipes.stack(i)) && left(i) > 0;
            }

            @Override
            Job next() {
                if (at != null) {
                    if (Job.ok(last)) {
                        Acts.handTime();
                        Set<String> inside = Chests.note(at).items.keySet();
                        boolean only = been.contains(null);
                        for (String i : new ArrayList<>(take ? inside : now().keySet())) {
                            if (wanted(i) && (take || only || inside.contains(i))) {
                                Acts.shift(s -> Things.id(s).equals(i), left(i), take);
                            }
                        }
                        Chests.note(at);
                    } else {
                        full = last.replace(FAILED, "");
                    }
                    Acts.me().closeContainer();
                    been.add(at);
                    at = null;
                    return Job.pause(Acts.handTime());
                }
                if (!take || Acts.freeSlots() > 0) {
                    at = Chests.with(i -> wanted(i) && (take || now().containsKey(i))).stream()
                            .map(Map.Entry::getKey)
                            .filter(p -> !been.contains(p) && p.closerThan(Acts.me().blockPosition(), 48))
                            .findFirst()
                            .orElse(null);
                }
                if (at == null && !take && now().keySet().stream().anyMatch(this::wanted)) { // nowhere the same: into the nearest with room
                    been.add(null);
                    at = Chests.around(Acts.me().blockPosition(), 24).stream()
                            .filter(p -> !been.contains(p))
                            .min(java.util.Comparator.comparingDouble(p -> p.distSqr(Acts.me().blockPosition())))
                            .orElse(null);
                }
                if (at != null) {
                    return Acts.open(at);
                }
                Map<String, Integer> moved = new HashMap<>(), now = now();
                Set<String> all = new HashSet<>(start.keySet());
                all.addAll(now.keySet());
                all.forEach(i -> {
                    int n = Math.abs(now.getOrDefault(i, 0) - start.getOrDefault(i, 0));
                    if (n > 0) {
                        moved.put(i, n);
                    }
                });
                been.remove(null);
                String where = String.join(", ", been.stream().map(Things::at).toList());
                return moved.isEmpty()
                        ? fail(take && Acts.freeSlots() == 0 ? "your bag is full, so nothing can be taken; to move things between chests use sort_chests" : take ? "no known chest within 48 blocks holds that" + Chests.unopened() : "nothing was moved; your bag has none of it or no chest has room" + (full.isEmpty() ? "" : " (" + full + ")"))
                        : done("ok: " + (take ? "took " : "put away ") + Things.list(moved) + " (chests: " + where + ")"
                                + (take && Acts.freeSlots() == 0 ? "; your bag is full" : ""));
            }

            @Override
            public String progress() {
                return take ? "taking things out of chests" : "putting things away";
            }
        };
    }

    private static Job sort(JsonObject a) {
        List<Chests.Rule> rules = new ArrayList<>();
        JsonElement given = a.get("rules");
        if (given != null && given.isJsonPrimitive() && !given.getAsString().isBlank()) {
            JsonArray one = new JsonArray();
            for (String s : given.getAsString().split("[;\n]")) {
                one.add(s);
            }
            given = one;
        }
        if (given != null && given.isJsonArray()) {
            for (JsonElement e : given.getAsJsonArray()) {
                String[] r = e.getAsString().split("->|=>");
                if (r.length != 2) {
                    return now(Job.FAILED + "a rule looks like \"mob_drops -> 10 64 -5\", not \"" + e.getAsString()
                            + "\"");
                }
                BlockPos c = Things.pos(r[1].replaceAll("[^0-9 ,.-]", ""));
                rules.add(new Chests.Rule(r[0], Chests.one(c)));
            }
        }
        String at = text(a, "place", "");
        return new Chests.Sort(
                at.isEmpty() ? Acts.me().blockPosition() : place(at), number(a, "radius", 12, 2, 32), rules);
    }
}
