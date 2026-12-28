package multa.companion;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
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

    private static Job order(String name, Supplier<Job> what) {
        Multa.cur.brain.order(name, what);
        return now(
                "ok: from now on you are " + name
                        + ". It starts when you have answered, goes on by itself, also after other tasks, and ends with off_duty");
    }

    private static Job now(String result) {
        return () -> result;
    }

    private static String text(JsonObject a, String key, String other) {
        JsonElement e = a.get(key);
        return e == null || e.isJsonNull()
                ? other
                : e.isJsonPrimitive() ? e.getAsString().trim() : e.toString();
    }

    private static int number(JsonObject a, String key, int other, int least, int most) {
        String t = text(a, key, "");
        return t.isEmpty() ? other : Math.clamp(Math.round(Double.parseDouble(t)), least, most);
    }

    private static BlockPos pos(JsonObject a) {
        return a.has("x") && a.has("y") && a.has("z")
                ? new BlockPos(
                        number(a, "x", 0, -30000000, 30000000),
                        number(a, "y", 0, -2048, 2048),
                        number(a, "z", 0, -30000000, 30000000))
                : Things.pos(text(a, "position", ""));
    }

    private static String item(JsonObject a) {
        return Things.clean(text(a, "item", ""));
    }

    private static final String ASKED =
            "asked boolean true only if the player explicitly told you to break protected or player-built blocks there";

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
                "Wait some seconds.",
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
                "5",
                "Shows every numbered slot of the open window, or of your own bag with its 2x2 crafting grid if nothing is open.",
                a -> now(window()));
        tool(
                "move_item",
                "5",
                "Move items from one slot to another in the open window. Crafting is done by hand: lay the material into the grid, then move the result out.",
                a -> now(moveItem(
                        number(a, "from", -1, -1, 200), number(a, "to", -1, -1, 200), number(a, "count", 64, 1, 64))),
                "from int! slot number",
                "to int! slot number",
                "count int how many, else all");
        tool("close_window", "5", "Close the open window.", a -> {
            Acts.me().closeContainer();
            return now("ok");
        });

        tool(
                "craft",
                "234",
                "Craft an item from what is in your bag. Uses a crafting table nearby, or sets one down and takes it along again.",
                a -> Works.craft(item(a), number(a, "count", 1, 1, 640)),
                "item string! for example stone_pickaxe",
                "count int how many");
        tool(
                "smelt",
                "234",
                "Smelt or cook in a furnace nearby; fuel comes from your bag.",
                a -> Works.smelt(item(a), number(a, "count", 1, 1, 256)),
                "item string! the RESULT, for example iron_ingot",
                "count int how many");
        tool("recipe", "234", "What an item is made of.", a -> now(Recipes.describe(item(a))), "item string! the item");
        tool(
                "equip",
                "1234",
                "Take something into your hand or put armour on.",
                a -> now(equip(item(a))),
                "item string! the item");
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
                "Set one block from your bag down at a position; walks there if needed.",
                a -> {
                    BlockPos p = pos(a);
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
                "z int!");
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
                "name string! for example oak_log, chest, cow, iron_ore",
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
                            then(Acts.reach(p, true), () -> then(new Acts.Dig(p, false), () -> Acts.gather(4))));
                },
                "x int!",
                "y int!",
                "z int!",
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
                    return asked(a, box::isInside, Works.clear(box, text(a, "name", "")));
                },
                "x int!",
                "y int!",
                "z int!",
                "x2 int! the opposite corner",
                "y2 int!",
                "z2 int!",
                "name string only blocks of this kind",
                ASKED);

        tool(
                "go_to",
                "12",
                "Walk to a named place such as home, to a player, or to a position. Opens doors and finds the way.",
                a -> goTo(text(a, "to", "")),
                "to string! a place, a player, or \"x y z\"");
        tool(
                "explore",
                "12",
                "Walk into land you have not seen.",
                a -> Works.explore(
                        Direction.byName(text(a, "direction", "").toLowerCase()), number(a, "blocks", 80, 10, 300)),
                "direction string north, east, south or west",
                "blocks int how far");
        tool(
                "follow",
                "12",
                "Stay with a player.",
                a -> {
                    String who = text(a, "player", "");
                    int s = number(a, "seconds", 0, 0, 1800);
                    return s > 0 || Works.player(who) == null
                            ? Works.follow(who, Math.max(s, 5))
                            : order("following " + who, () -> Works.follow(who, 0));
                },
                "player string! the name",
                "seconds int only if the player named a time; else you follow until you are told to stop");
        tool(
                "off_duty",
                "12",
                "End your standing order (guarding or following), when the player wants you to stop it, stay somewhere or go away.",
                a -> {
                    Multa.cur.brain.relieve();
                    Acts.still();
                    return now("ok: no standing order any more");
                });
        tool(
                "mine",
                "12",
                "Find, dig and collect many blocks of a kind out in the world, in one call; trees are cut down whole. Never takes anything from chests. This is the tool for \"chop wood\" or \"dig 20 sand\".",
                a -> {
                    String name = text(a, "name", "");
                    var kind = Works.named(name);
                    return asked(
                            a,
                            p -> kind.test(Acts.level().getBlockState(p)),
                            Works.mine(name, number(a, "count", 1, 1, 256), 4));
                },
                "name string! the block, for example log (any wood), oak_log, stone, iron_ore",
                "count int how many",
                ASKED);
        tool(
                "attack",
                "12",
                "Hunt creatures of a kind and collect what they drop; stops when badly hurt. Players, pets, villagers and animals at protected places are safe from you.",
                a -> Works.hunt(text(a, "creature", ""), number(a, "count", 1, 1, 30)),
                "creature string! for example zombie or cow",
                "count int how many");
        tool(
                "sleep",
                "12",
                "Walk to the nearest free bed and sleep there until the morning. From then on you come back at this bed after dying. By day you cannot sleep, but the bed counts all the same.",
                a -> Works.sleep());
        tool(
                "use_block",
                "12",
                "Right-click a block: levers, buttons, doors, bells. With an item it is used on the block.",
                a -> {
                    BlockPos p = pos(a);
                    return then(Acts.reach(p, false), () -> {
                        if (!item(a).isEmpty() && !Acts.hold(s -> Things.id(s).equals(item(a)))) {
                            return now(Job.FAILED + "no " + item(a) + " in the bag");
                        }
                        return now(Acts.use(p));
                    });
                },
                "x int!",
                "y int!",
                "z int!",
                "item string something to use on it");
        tool(
                "build",
                "12",
                "Build a simple shape from one kind of block in your bag. The position is the corner with the smallest x, y and z.",
                a -> Works.build(
                        text(a, "shape", "box").toLowerCase(),
                        pos(a),
                        number(a, "width", 1, 1, 64),
                        number(a, "height", 1, 1, 64),
                        number(a, "depth", 1, 1, 64),
                        item(a)),
                "shape string! box (solid; also wall, floor, pillar), walls (hollow with a door hole) or house (walls and roof)",
                "item string! the block",
                "x int!",
                "y int!",
                "z int!",
                "width int! along x",
                "height int! along y",
                "depth int! along z");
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
                "Without an item: what villagers nearby offer. With an item: buy it, paid from your bag.",
                a -> Works.trade(item(a), number(a, "times", 1, 1, 64)),
                "item string what to buy",
                "times int how often");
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
                "take",
                "12",
                "Take items out of a chest.",
                a -> chest(a, true),
                "item string! an item, a group such as food, or all",
                "count int how many, else all of it",
                "x int! the chest",
                "y int!",
                "z int!");
        tool(
                "put",
                "12",
                "Put items from your bag into a chest.",
                a -> chest(a, false),
                "item string! an item, a group such as mob_drops, or all",
                "count int how many, else all of it",
                "x int! the chest",
                "y int!",
                "z int!");

        tool(
                "get",
                "1",
                "Get an item, whatever it takes: from known chests, by gathering, hunting, smelting or crafting, including the tools needed for it. This is the tool for \"I need ...\".",
                a -> new Works.Get(item(a), number(a, "count", 1, 1, 640), java.util.Set.of()),
                "item string! for example iron_pickaxe or bread",
                "count int how many you want to have in the bag");
        tool(
                "sort_chests",
                "1",
                "Move things between chests by kind, all in one call: \"put all ores in that chest\", \"blocks left, mob drops right\", or simply tidy up everything around a spot. Do not do this with take and put. Without rules each group ("
                        + String.join(", ", Things.GROUPS)
                        + ") goes to the chest whose sign names it, or that already holds most of it.",
                Tools::sort,
                "rules array only when somebody says what goes where: a list of texts \"what -> x y z\", for example \"mob_drops -> 10 64 -5\"; what is a group, an item or a pattern like *_log",
                "radius int up to 32, else 12",
                "place string a named place; else where you stand");
        tool(
                "farm",
                "1",
                "Harvest everything ripe around you; it is planted again.",
                a -> Works.farm(Things.clean(text(a, "crop", "all")), number(a, "radius", 32, 4, 48)),
                "crop string wheat, carrots, potatoes, beetroots, nether_wart or all",
                "radius int up to 48");
        tool(
                "guard",
                "1",
                "Guard a spot or a player: stay there and fight monsters that come near. It goes on until you are told to stop.",
                a -> {
                    String at = text(a, "place", "");
                    boolean person = !at.isEmpty() && Works.player(at) != null;
                    BlockPos spot =
                            at.isEmpty() || person ? Acts.me().blockPosition().immutable() : place(at);
                    int s = number(a, "seconds", 0, 0, 3600);
                    return s > 0
                            ? Works.guard(spot, person ? at : "", s)
                            : order(
                                    "guarding " + (person ? at : Things.at(spot)),
                                    () -> Works.guard(spot, person ? at : "", 0));
                },
                "place string a named place, a player to stay with, or \"x y z\"; else here",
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
            function.addProperty("description", t.about);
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
        try {
            return t.run.apply(args);
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return now(Job.FAILED + "a number or position in the call is not readable");
        }
    }

    // ---- what the tools need

    private static Job then(Job first, Supplier<Job> second) {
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
                + (Multa.cur.brain.postName.isEmpty() ? "" : "standing order: " + Multa.cur.brain.postName + "; ")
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
                + " free slots.";
    }

    static String look() {
        StringBuilder out =
                new StringBuilder("ok: You are at " + Things.at(Acts.me().blockPosition()) + " in "
                        + Guard.dimension(Acts.level()).replace("minecraft:", "") + ", facing " + facing()
                        + ". In front: " + front() + ".");
        List<String> places = new ArrayList<>();
        Settings.world.places.forEach((n, p) -> {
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
                        + (p.level() == Acts.level() ? " " + where(p.blockPosition()) : " in another dimension"));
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
                    String no = Guard.spares(creature.getEntity());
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

    private static String window() {
        var menu = Acts.me().containerMenu;
        boolean own = menu == Acts.me().inventoryMenu;
        StringBuilder out = new StringBuilder("ok: "
                + (own
                        ? "your bag: 0 = crafted result, 1-4 = 2x2 grid (row by row), 5-8 = armour, 9-35 = bag, 36-44 = hotbar, 45 = other hand"
                        : menu instanceof CraftingMenu
                                ? "crafting table: 0 = result, 1-9 = 3x3 grid (row by row), 10-45 = your bag"
                                : menu instanceof AbstractFurnaceMenu
                                        ? "furnace: 0 = what is smelted, 1 = fuel, 2 = result, 3-38 = your bag"
                                        : "container: 0-" + (menu.slots.size() - 37) + " = inside, then your bag")
                + ". Filled slots: ");
        List<String> full = new ArrayList<>();
        for (Slot s : menu.slots) {
            if (s.hasItem()) {
                full.add(s.index + ": " + s.getItem().getCount() + " " + Things.id(s.getItem()));
            }
        }
        return out.append(full.isEmpty() ? "none" : String.join(", ", full)).toString();
    }

    private static String moveItem(int from, int to, int count) {
        var menu = Acts.me().containerMenu;
        if (from < 0 || to < 0 || from >= menu.slots.size() || to >= menu.slots.size() || from == to) {
            return Job.FAILED + "there is no such slot; see window";
        }
        Slot a = menu.getSlot(from), b = menu.getSlot(to);
        if (!a.hasItem()) {
            return Job.FAILED + "slot " + from + " is empty";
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
                        : "");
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
                    + (no == null || Works.ripe(Acts.level().getBlockState(p)) ? "" : " (must stay: " + no + ")"));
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
                ? Job.FAILED + "no " + wish + " in any chest you have looked into"
                : "ok: " + String.join("; ", out);
    }

    private static BlockPos place(String wish) {
        String to = Things.clean(wish).equals("home") && !Multa.cur.is.home.isEmpty() ? Multa.cur.is.home : wish;
        for (var e : Settings.world.places.entrySet()) {
            if (Things.clean(e.getKey()).equals(Things.clean(to))
                    && e.getValue().dimension.equals(Guard.dimension(Acts.level()))) {
                return new BlockPos(e.getValue().x, e.getValue().y, e.getValue().z);
            }
        }
        return Things.pos(to);
    }

    static Job goTo(String to) {
        ServerPlayer p = Works.player(to);
        if (p != null && p.level() != Acts.level()) {
            return now(Job.FAILED + to + " is in another dimension");
        }
        BlockPos at = p != null ? p.blockPosition() : place(to.replaceAll("[^A-Za-z0-9_ .,-]", ""));
        return Acts.Walk.near(at, 2.5, false);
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

    private static Job chest(JsonObject a, boolean take) {
        BlockPos c = Chests.one(pos(a));
        if (!Chests.isChest(Route.state(Acts.level(), c))) {
            return now(Job.FAILED + "there is no chest at " + Things.at(c));
        }
        Predicate<ItemStack> what = Things.items(text(a, "item", ""));
        int count = number(a, "count", 99999, 1, 99999);
        return then(Acts.open(c), () -> {
            int n = Acts.shift(what, count, take);
            String now = Things.list(Chests.note(c).items);
            Acts.me().closeContainer();
            Companion.log((take ? "took " : "put ") + n + " " + text(a, "item", "") + (take ? " from" : " into")
                    + " the chest at " + Things.at(c));
            return now(
                    n > 0
                            ? "ok: moved " + n + "; the chest now holds " + now
                            : Job.FAILED
                                    + (take
                                            ? "the chest holds only " + now
                                            : "nothing was moved; your bag has none of it or the chest is full"));
        });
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
