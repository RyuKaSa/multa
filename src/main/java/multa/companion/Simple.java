package multa.companion;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/** Understands plain English orders by fixed patterns, for when there is no language model. */
final class Simple {
    static final String EXAMPLES =
            "\"chop 20 wood\", \"mine 10 iron\", \"make a stone pickaxe\", \"bring me 5 bread\", \"kill 3 zombies\", \"guard me\", \"follow me\", \"come here\", \"go home\", \"stay here\", \"farm\", \"sort the chests\", \"put everything in the chest\", \"sleep\", \"eat\"";

    /** One part of an order. With a sentence of its own it says that instead of the tool's report. */
    private record Step(String done, Supplier<Job> run, String tool, JsonObject args) {
        Step(String done, Supplier<Job> run) {
            this(done, run, null, null);
        }
    }

    private static final Map<String, Integer> WORDS = Map.ofEntries(
            Map.entry("a", 1),
            Map.entry("an", 1),
            Map.entry("one", 1),
            Map.entry("two", 2),
            Map.entry("three", 3),
            Map.entry("four", 4),
            Map.entry("five", 5),
            Map.entry("six", 6),
            Map.entry("seven", 7),
            Map.entry("eight", 8),
            Map.entry("nine", 9),
            Map.entry("ten", 10),
            Map.entry("twenty", 20),
            Map.entry("some", 0),
            Map.entry("the", 0),
            Map.entry("all", 0),
            Map.entry("more", 0));
    private static final Pattern STACKS = Pattern.compile("(\\w+) stacks?(?: of)? (.+)"),
            COUNT = Pattern.compile("(\\w+) (.+)");
    private static final Map<String, String> ORES = Map.of(
            "iron",
            "iron_ore",
            "gold",
            "gold_ore",
            "copper",
            "copper_ore",
            "coal",
            "coal_ore",
            "diamond",
            "diamond_ore",
            "redstone",
            "redstone_ore",
            "lapis",
            "lapis_ore",
            "emerald",
            "emerald_ore");
    private static final Map<String, String> ITEMS = Map.of(
            "iron",
            "iron_ingot",
            "gold",
            "gold_ingot",
            "copper",
            "copper_ingot",
            "lapis",
            "lapis_lazuli",
            "stone",
            "cobblestone",
            "pickaxe",
            "stone_pickaxe",
            "axe",
            "stone_axe",
            "sword",
            "stone_sword",
            "shovel",
            "stone_shovel",
            "food",
            "bread");

    /** How many of what; 0 if no number was said. */
    private record Wish(int count, String what) {
        static Wish of(String text) {
            Matcher m = STACKS.matcher(text);
            if (m.matches()) {
                Integer n = number(m.group(1));
                if (n != null) {
                    return new Wish(Math.min(2304, 64 * Math.max(1, n)), m.group(2));
                }
            }
            m = COUNT.matcher(text);
            Integer n = m.matches() ? number(m.group(1)) : null;
            return n == null ? new Wish(0, text) : new Wish(n, m.group(2).replaceFirst("^of ", ""));
        }

        private static Integer number(String word) {
            return word.matches("\\d{1,4}") ? (Integer) Integer.parseInt(word) : WORDS.get(word);
        }

        int or(int other) {
            return count > 0 ? count : other;
        }
    }

    private static boolean wood(String what) {
        return what.matches("(any )?(wood|logs?|trees?)");
    }

    /** The first spelling that exists: as written, then without the plural. */
    private static String real(String what, Predicate<String> exists) {
        String n = Things.clean(what);
        for (String s : new String[] {
            n, n.replaceAll("s$", ""), n.replaceAll("es$", ""), n.replaceAll("ies$", "y"), n.replaceAll("ves$", "f")
        }) {
            if (!s.isEmpty() && exists.test(s)) {
                return s;
            }
        }
        return null;
    }

    private static boolean block(String id) {
        return id.matches("([a-z0-9_.]+:)?[a-z0-9_/]+") && BuiltInRegistries.BLOCK.containsKey(Identifier.parse(id));
    }

    private static String item(String what) {
        return real(what, s -> ITEMS.containsKey(s) || Recipes.exists(Things.full(s))) instanceof String s
                ? ITEMS.getOrDefault(s, Things.full(s))
                : null;
    }

    private static Step tool(String done, String name, Object... args) {
        JsonObject a = new JsonObject();
        for (int i = 0; i < args.length; i += 2) {
            a.addProperty((String) args[i], args[i + 1].toString());
        }
        return new Step(done, () -> Tools.start(name, a.deepCopy(), 1), name, a);
    }

    private static Step walk(String done, String to) {
        return new Step(done, () -> {
            if (to.equals("home") && Multa.cur.is.home.isEmpty()) {
                return () -> Job.FAILED + "I have no home yet. Stand where it should be and type /multa sethome";
            }
            boolean known = to.equals("home")
                    || Works.player(to) != null
                    || to.matches("-?\\d+ -?\\d+ -?\\d+")
                    || Settings.world.places().keySet().stream()
                            .anyMatch(p -> Things.clean(p).equals(Things.clean(to)));
            return known
                    ? tool(null, "go_to", "to", to).run.get()
                    : () -> Job.FAILED + "I know no place called " + to + ". Say \"remember this place as " + to
                            + "\" when I stand there, or give me three numbers";
        });
    }

    /** Lets it stop guarding or following before it does something that would fight with that. */
    private static Step free(Step s) {
        return new Step(s.done, () -> {
            Multa.cur.brain.relieve();
            return s.run.get();
        });
    }

    /** Where this belongs: the nearest chest that holds some already, otherwise the nearest chest. */
    private static Job store(String items) {
        BlockPos here = Acts.me().blockPosition();
        var what = Things.items(items);
        BlockPos chest = items.equals("all")
                ? null
                : Chests.with(id -> what.test(Recipes.stack(id))).stream()
                        .map(Map.Entry::getKey)
                        .filter(p -> p.closerThan(here, 32))
                        .findFirst()
                        .orElse(null);
        if (chest == null) {
            chest = Chests.around(here, 24).stream()
                    .min(Comparator.comparingDouble(p -> p.distSqr(here)))
                    .orElse(null);
        }
        if (chest == null) {
            return () -> Job.FAILED + "I see no chest within 24 blocks";
        }
        return tool(null, "put", "item", items, "x", chest.getX(), "y", chest.getY(), "z", chest.getZ())
                .run
                .get();
    }

    /** Null if it is not understood. */
    private static List<Step> parse(String order, String who, String before) {
        Matcher m;
        m = Pattern.compile("(?:please )?forget (?:about |ab |all about )?(everything|all (?:of )?(?:your |the |my )?mines|(?:your|the) mines|(?:all )?(?:your |the )?(?:chests|villagers))(?: please)?").matcher(order);
        if (m.matches()) {
            return List.of(tool(null, "forget", "what", m.group(1)));
        }
        String once = order.replaceFirst(
                "(,? (forever|endlessly|non-?stop|all day|without (stopping|an end|end|a break)|in a loop|again and again|until (i|you hear me) (say|tell you|tell) .*))+$",
                "");
        m = Pattern.compile("(?:keep|keep on|go on) (farm|harvest|min|dig|chop|fish|hunt|kill|breed|plant)(?:p|g)?ing\\b(.*)").matcher(once);
        if (m.matches()) {
            once = (m.group(1).equals("min") ? "mine" : m.group(1)) + m.group(2);
        }
        if (!once.equals(order)) {
            List<Step> s = parse(once, who, before);
            if (s != null && s.size() > 1 && s.stream().allMatch(x -> x.tool != null)) {
                com.google.gson.JsonArray all = new com.google.gson.JsonArray();
                s.forEach(x -> {
                    com.google.gson.JsonObject o = new com.google.gson.JsonObject();
                    o.addProperty("tool", x.tool);
                    o.add("args", x.args);
                    all.add(o);
                });
                return List.of(tool("I do that in turn until you tell me to stop.", "repeat", "steps", all));
            }
            return s == null || s.size() != 1 || s.getFirst().tool == null
                    ? null
                    : List.of(tool("I do that until you tell me to stop.", "repeat", "tool", s.getFirst().tool, "args", s.getFirst().args));
        }
        String here = order.matches("(chop|cut|mine|dig|break|get|bring|gather|collect) .+")
                ? order.replaceFirst(" (from )?(right |around )?(here|nearby)$", "")
                : order;
        boolean asked = !here.equals(order); // "here" is the player's word that protected blocks may be taken too
        String t = here;
        if (t.matches("(come|come here|come to me|come back|here|over here)")) {
            return List.of(tool("Here I am.", "go_to", "to", who));
        }
        if (t.matches("(go |come |walk |run )?(back )?home")) {
            return List.of(free(walk("I am home.", "home")));
        }
        if (t.matches(
                "(stay|wait|stand still|stay here|wait here|stop (following|guarding)( me)?|(you can )?stop|relax)")) {
            return List.of(tool("I stay here.", "off_duty"));
        }
        if ((m = Pattern.compile("(?:follow|come with)(?: (.+))?").matcher(t)).matches()) {
            String p = person(m.group(1), who);
            return p == null ? null : List.of(tool("I follow " + p + ".", "follow", "player", p));
        }
        if ((m = Pattern.compile("(?:guard|protect|defend|patrol)(?: around)?(?: (.+))?").matcher(t)).matches()) {
            String at = m.group(1) == null ? "" : m.group(1).replaceAll("^(the|this|our|my) ", ""),
                    p = person(m.group(1), who);
            return p != null
                    ? List.of(tool("I guard " + p + ".", "guard", "place", p))
                    : at.matches("|here|place|spot|area")
                            ? List.of(tool("I guard this place.", "guard"))
                            : List.of(free(tool("I guard " + at + ".", "guard", "place", at)));
        }
        if ((m = Pattern.compile("(?:go|walk|run|come) to (?:the )?(.+)").matcher(t)).matches()) {
            return List.of(free(walk("I am there.", m.group(1).equals("me") ? who : m.group(1))));
        }
        if (t.matches("(go to )?(sleep|bed)|go to sleep")) {
            return List.of(free(tool(null, "sleep")));
        }
        if (t.matches("eat( something| food)?")) {
            return List.of(tool(null, "eat"));
        }
        if (t.matches("(farm|harvest)( (everything|all|the farm|the fields?|the crops?|crops?))?")) {
            return List.of(tool(null, "farm"));
        }
        if ((m = Pattern.compile("(?:farm|harvest) (?:all |the |my )*(wheat|carrots?|potato(?:es)?|beetroots?|nether warts?|sugar ?canes?|cane|cactus|cactuses|cacti|bamboo|pumpkins?|(?:water)?melons?|(?:sweet |glow )?berries|cocoa(?: beans?)?)")
                        .matcher(t))
                .matches()) {
            return List.of(tool(null, "farm", "crop", m.group(1)));
        }
        if ((m = Pattern.compile("(?:repair|fix|mend) (?:the |my |your |this )*(.+)").matcher(t)).matches()) {
            return List.of(tool(null, "repair", "item", m.group(1).trim().replace(' ', '_')));
        }
        if ((m = Pattern.compile("plant (?:all |the |some |your |my )*(?:(\\d+) )?(.+)").matcher(t)).matches()) {
            String what = m.group(2).trim().replace(' ', '_');
            what = what.matches("(sugar_?)?canes?|sugar_canes?") ? "sugar_cane" : what;
            return List.of(
                    m.group(1) == null
                            ? tool(null, "plant", "item", what)
                            : tool(null, "plant", "item", what, "count", Integer.parseInt(m.group(1))));
        }
        if (t.matches("(sort|tidy( up)?|clean up)( (the|my|our|all))*( chests?| storage)?")) {
            return List.of(tool(null, "sort_chests"));
        }
        if (t.matches("(get|fetch|collect|pick up) (your|the) (things|stuff|items)( back)?")) {
            return List.of(tool(null, t.startsWith("pick") || t.contains("the ") ? "pick_up" : "fetch_my_things"));
        }
        if (t.matches("pick (everything|it|them|that) up|pick up( everything)?")) {
            return List.of(tool(null, "pick_up"));
        }
        if ((m = Pattern.compile("(?:remember|call) (?:this )?(?:place )?(?:here )?(?:as )?(?:the )?([a-z0-9_-]{2,24})")
                        .matcher(t))
                .matches()) {
            return List.of(tool(null, "remember_place", "name", m.group(1)));
        }
        if ((m = Pattern.compile("(?:kill|attack|hunt|fight) (.+)").matcher(t)).matches()) {
            Wish w = Wish.of(m.group(1));
            return List.of(tool(
                    null,
                    "attack",
                    "creature",
                    w.what.replaceAll("(?<=[a-z]{2})s$", ""),
                    "count",
                    Math.min(30, w.or(w.what.endsWith("s") ? 5 : 1))));
        }
        if ((m = Pattern.compile("fish(?: (\\w+)(?: fish)?)?").matcher(t)).matches()) {
            Wish w = Wish.of(m.group(1) == null ? "5 fish" : m.group(1) + " fish");
            return List.of(tool(null, "fish", "count", Math.min(64, w.or(5))));
        }
        if ((m = Pattern.compile("breed (?:the |some )?(.+)").matcher(t)).matches()) {
            return List.of(tool(null, "breed", "animal", m.group(1).replaceAll("s$", "")));
        }
        if ((m = Pattern.compile(
                                "(?:put|store|drop off|bring) (.+?) (?:in|into|in to|to) (?:a |the |that |this |my |our )?(?:right |correct )?chests?|(?:put|store) (.+?)(?: away)?")
                        .matcher(t))
                .matches()) {
            String what = m.group(1) != null ? m.group(1) : m.group(2);
            String w = what.matches("(it|them|that|those)")
                    ? before
                    : named(what.replaceAll("^(all )?(the |your |my )", ""));
            return w == null ? null : List.of(new Step(null, () -> store(w)));
        }
        if ((m = Pattern.compile("(?:chop|cut|mine|dig|break)(?: down| up| out)?(?: (.+))?")
                        .matcher(t))
                .matches()) {
            Wish w = Wish.of(m.group(1) == null ? "wood" : m.group(1));
            if (wood(w.what)) {
                return List.of(tool(
                        null, "mine", "name", "log", "count", Math.min(256, w.or(16)), "asked", asked, "unprepared", true));
            }
            String b = real(w.what, s -> ORES.containsKey(s) || block(s));
            return b == null
                    ? null
                    : List.of(tool(
                            null,
                            "mine",
                            "unprepared",
                            true,
                            "name",
                            ORES.getOrDefault(b, b),
                            "count",
                            Math.min(256, w.or(16)),
                            "asked",
                            asked));
        }
        if ((m = Pattern.compile(
                                "(bring|give|get|fetch|craft|make|gather|collect|take|grab|smelt|cook|find)( me| us)? (.+)")
                        .matcher(t))
                .matches()) {
            boolean hand = m.group(1).matches("bring|give")
                    || m.group(2) != null && !m.group(1).matches("find");
            Wish w = Wish.of(m.group(3).replaceAll(" (?:from|out of) (?:the |a )?chests?$", ""));
            List<Step> out = new ArrayList<>();
            String bag;
            int n;
            if (wood(w.what)) {
                n = Math.min(256, w.or(16));
                bag = "*_log";
                out.add(new Step(null, () -> {
                    int have = Acts.me().getInventory().getNonEquipmentItems().stream()
                            .filter(Things.items("*_log"))
                            .mapToInt(s -> s.getCount())
                            .sum();
                    return hand && have >= n
                            ? () -> "ok: I have them"
                            : tool(null, "mine", "name", "log", "count", n, "asked", asked, "unprepared", true)
                                    .run
                                    .get();
                }));
            } else {
                String i = m.group(1).equals("smelt") && w.what.matches("(raw )?(iron|gold|copper).*")
                        ? w.what.replaceAll("(raw )?(iron|gold|copper).*", "$2_ingot")
                        : m.group(1).equals("smelt") && w.what.equals("sand") ? "glass" : item(w.what);
                if (i == null) {
                    return null;
                }
                if (m.group(1).equals("cook") && Recipes.exists("cooked_" + i)) {
                    i = "cooked_" + i;
                }
                String id = i;
                bag = i;
                n = Math.min(640, w.or(1));
                boolean fresh = m.group(1).matches("craft|make|smelt|cook"); // "make 4 torches" means 4 more
                out.add(new Step(
                        null,
                        () -> tool(null, "get", "item", id, "count", Math.min(640, n + (fresh ? Acts.have(id) : 0)))
                                .run
                                .get()));
            }
            if (hand) {
                out.add(tool(null, "deliver", "item", bag, "count", n, "player", who));
            }
            return out;
        }
        return null;
    }

    /** An item as the tools name it, for "put the logs in the chest". */
    private static String named(String what) {
        return what.matches("everything|all|it all|stuff|things|all (your|the) (stuff|things|items)")
                ? "all"
                : wood(what) || what.matches("logs?")
                        ? "*_log"
                        : Things.GROUPS.contains(Things.clean(what)) ? Things.clean(what) : item(what);
    }

    private static String person(String word, String who) {
        return word == null
                ? null
                : word.matches("me|us")
                        ? who
                        : Works.player(word) == null
                                ? null
                                : Works.player(word).getGameProfile().name();
    }

    /** Does what a player wrote, or says what it would understand. */
    static void hear(String who, String text, String why) {
        String t = text.toLowerCase(Locale.ROOT)
                .replaceAll("\\bmulta(-?\\d+)?\\b", " ")
                .replaceAll("(-?\\d+)\\s*,\\s*(?=-?\\d)", "$1 ")
                .replaceAll("[!?\"]|\\.(\\s|$)", " , ")
                .replaceAll("\\b(please|pls|hey|now|quickly|just|for me|thanks|thank you|okay|ok)\\b", " ")
                .replaceAll("\\b(can|could|will|would) you\\b|\\bi (want|need) you to\\b|\\byou (should|must)\\b", " ")
                .replaceAll("\\bi (need|want)\\b", "bring me")
                .replaceAll(
                        "\\b((?:dark |pale )?oak|spruce|birch|jungle|acacia|mangrove|cherry|poplar) (wood|trees?)\\b",
                        "$1 log")
                .replaceAll("\\s+", " ")
                .replaceAll("(^[ ,]+)|([ ,]+$)", "");
        Multa m = Multa.cur;
        if (why.contains("used up")) {
            Companion.log("no money: " + why);
            Talk.whisper(why + " Until then I only understand simple orders.");
        }
        if (t.isEmpty() || t.matches("(hi|hello|yo|good (morning|evening))( there)?")) {
            Talk.say("Hello " + who + "! Give me an order, for example \"multa, chop 20 wood\".");
            return;
        }
        if (t.matches("(where are you|how are you|status|what are you doing).*")) {
            Talk.say("I am at " + Things.at(m.body.blockPosition()) + ", health " + Math.round(m.body.getHealth())
                    + " of 20, food " + m.body.getFoodData().getFoodLevel() + " of 20. I am doing: " + m.brain.doing()
                    + ".");
            return;
        }
        if (t.matches(
                "(what do you have|what have you got|what are you carrying|show (me )?your (bag|inventory)|inventory|bag).*")) {
            Talk.say("I carry " + Things.list(Things.count(m.body.getInventory().getNonEquipmentItems())) + ".");
            return;
        }
        List<Step> steps = new ArrayList<>();
        String verb = "", before = null, lost = t.matches("help|what can you do|commands") ? "" : null;
        for (String part : lost != null ? new String[0] : t.split("\\s*(?:,|;|\\bthen\\b|\\band\\b)\\s*")) {
            if (part.isBlank()) {
                continue;
            }
            List<Step> s = parse(part, who, before);
            if (s == null && !verb.isEmpty()) { // "mine 10 iron and 5 coal"
                s = parse(verb + " " + part, who, before);
            } else if (s != null) {
                verb = part.split(" ")[0];
            }
            if (s == null) {
                lost = part;
                break;
            }
            Matcher what = Pattern.compile("\\w+ (?:me |us |down )?(.+)").matcher(part);
            if (what.matches() && named(Wish.of(what.group(1)).what) instanceof String n && !n.equals("all")) {
                before = n;
            }
            steps.addAll(s);
        }
        if (lost != null || steps.isEmpty()) { // half an order could do harm, so then it does nothing at all
            Talk.say(
                    lost == null || lost.isEmpty()
                            ? "I understand simple orders like these:"
                            : "I do not understand \"" + Tools.cut(lost, 60) + "\".");
            Talk.whisper(
                    (why.contains("used up") ? "" : why + " So ") + "I only understand simple English orders, such as "
                            + EXAMPLES + ". You can join them with \"and\".");
            return;
        }
        if (steps.stream().anyMatch(s -> s.done == null)) {
            Talk.say("Okay.");
        }
        m.brain.simple(new Job.Script() {
            private int at;
            private final List<String> said = new ArrayList<>();

            @Override
            Job next() {
                if (at > 0) {
                    Step s = steps.get(at - 1);
                    Companion.log("order " + at + " of " + steps.size() + " -> " + last);
                    if (!Job.ok(last)) {
                        said.add("That did not work: " + last.substring(FAILED.length())
                                + (last.matches("(?s).*[.!?]") ? "" : ".")
                                + (last.contains("protected area")
                                        ? " If I may take those too, say it with \"here\", for example: chop 10 wood here."
                                        : ""));
                        return end();
                    }
                    String r = s.done != null ? s.done : last.replaceFirst("^ok:? ?", "");
                    if (!r.isBlank() && (at == steps.size() || s.done != null)) {
                        said.add(Character.toUpperCase(r.charAt(0))
                                + r.substring(1)
                                + (r.matches("(?s).*[.!?]") ? "" : "."));
                    }
                }
                return at < steps.size() ? steps.get(at++).run.get() : end();
            }

            private Job end() {
                Talk.say(said.isEmpty() ? "Done." : Tools.cut(String.join(" ", said), 400));
                return done("");
            }
        });
    }
}
