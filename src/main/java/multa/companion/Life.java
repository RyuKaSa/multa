package multa.companion;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/**
 * Its own life at a place, while nobody needs it. The model is asked seldom and shortly: it dreams, plans the next days as a list
 * of steps, draws what it wants to build and writes a diary. Code does all of it, looks after food and tools, and fills the time
 * between with small work. It is a standing order, so it goes on after a restart and ends when a player calls it back.
 */
final class Life {
    static final class Step {
        String text = "", result = "";
        /** open, done or failed */
        String state = "open";
        int tries;
        /** Taken on in a talk. */
        boolean promised;
    }

    static final class Entry {
        long day;
        String when = "", text = "";
    }

    /** All of it is kept in a file of its own. */
    static final class State {
        String place = "", at = "", dimension = "", wish = "", dream = "", mood = "";
        /** Where it comes back after dying while it lives here. */
        String respawn = "";
        /** Where it came back before it lived here. */
        String slept = "";
        /** Its own bed at its place, remembered while it is with somebody. */
        String bed = "";
        /** The standing order it had before, for when it is called back. */
        String before = "";
        boolean chests;
        List<String> goals = new ArrayList<>(), facts = new ArrayList<>(), troubles = new ArrayList<>();
        List<Entry> diary = new ArrayList<>();
        List<Step> steps = new ArrayList<>();
        long since = -1, planned = -1;
        /** When it was asked last, in ticks of the world. */
        long asked = -999999;
        /** The real day, and how often the model was asked on it. */
        String date = "";
        int thoughts, plans, routines;
    }

    private static final int RADIUS = 48;
    /** Where a part of a drawing begins: "walls: walls size=...". */
    private static final java.util.regex.Pattern PART = java.util.regex.Pattern.compile("(?<!\\w)\\w+\\s*:\\s*(?:" + Design.KINDS.replaceAll("\\((?:[^()]|\\([^()]*\\))*\\)", "").replaceAll("\\s*,\\s*", "|").trim() + ")\\s+\\w+=");

    private Life() {}

    static State load(String file) {
        State s = Settings.read(file, State.class);
        return s == null ? new State() : s;
    }

    static State now() {
        return Multa.cur.life;
    }

    static void save() {
        Settings.write(Settings.dir.resolve(Multa.cur.lifeFile()), Settings.GSON.toJson(now()));
    }

    /** It lives its own life right now, not only as something to go on with later. */
    static boolean on() {
        return Multa.cur != null && Multa.cur.brain != null && Multa.cur.brain.living();
    }

    /** And it is at it this moment, not busy for a player. */
    static boolean active() {
        return on() && Multa.cur.brain.onDuty();
    }

    /** In the dimension where it lives. */
    static boolean home() {
        return now().dimension.equals(Guard.dimension(Acts.level()));
    }

    /** So close to its place; far away in another dimension, whatever the numbers say. */
    private static boolean near(double blocks) {
        return home() && Works.here().closerThan(base(), blocks);
    }

    static BlockPos base() {
        return Things.pos(now().at);
    }

    /** The place it lives at is its own to use: trees and ground there, never what was built. */
    static boolean mine(Settings.Place p, String dimension) {
        return on() && p.known() && p.dimension.equals(dimension) && dimension.equals(now().dimension) && new BlockPos(p.x, p.y, p.z).closerThan(base(), Math.max(8, p.radius));
    }

    /** In its own life it leaves the chests of others alone. */
    static boolean foreign(BlockPos chest) {
        return (active() && !now().chests || Multa.cur.brain.favour()) && !Guard.own(Acts.level(), chest);
    }

    /** What it does not need itself goes into its own chests; a new one when they are full. */
    private static Job store() {
        return new Job.Script() {
            private List<BlockPos> chests;
            private BlockPos open;
            private int moved;
            private boolean more;

            private boolean keeps(net.minecraft.world.item.ItemStack s) {
                String i = Things.id(s);
                return s.isEmpty() || s.isDamageableItem() || s.get(net.minecraft.core.component.DataComponents.FOOD) != null || i.matches("torch|.*_bed|arrow|.*bucket|shield");
            }

            @Override
            Job next() {
                if (chests == null) {
                    chests = new ArrayList<>(Chests.around(base(), 40));
                }
                if (open != null) {
                    if (Job.ok(last)) {
                        moved += Acts.shift(s -> !keeps(s), 9999, false);
                        Chests.note(open);
                        Acts.me().closeContainer();
                    }
                    open = null;
                    return Job.pause(Acts.handTime());
                }
                boolean left = Acts.me().getInventory().getNonEquipmentItems().stream().anyMatch(s -> !keeps(s));
                if (!left) {
                    return done("ok: put " + moved + " things into my chests");
                }
                if (chests.isEmpty()) {
                    if (more) {
                        return moved > 0 ? done("ok: put " + moved + " things into my chests; they are full now") : fail(Job.ok(last) ? "my chests are full" : last);
                    }
                    more = true;
                    chests = null;
                    JsonObject a = new JsonObject();
                    a.addProperty("item", "chest");
                    a.addProperty("near", now().at);
                    return Signs.setUp(a);
                }
                open = chests.removeFirst();
                return Acts.open(open);
            }
        };
    }

    static long today() {
        return Acts.level().getOverworldClockTime() / 24000;
    }

    static void note(String text) {
        Entry e = new Entry();
        e.day = today();
        e.when = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        e.text = Tools.cut(text.trim().replaceAll("\\s+", " "), 400);
        now().diary.add(e);
        while (now().diary.size() > 1000) {
            now().diary.removeFirst();
        }
        save();
    }

    static String diary(String find, int most) {
        List<Entry> all = now().diary.stream().filter(e -> find.isBlank() || e.text.toLowerCase().contains(find.toLowerCase())).toList();
        if (all.isEmpty()) {
            return Job.FAILED + (now().diary.isEmpty() ? "the diary is empty" : "nothing in the diary about \"" + find + "\"");
        }
        return "ok: " + all.size() + " entries" + (all.size() > most ? ", the last " + most : "") + ":\n"
                + String.join("\n", all.subList(Math.max(0, all.size() - most), all.size()).stream().map(e -> "day " + e.day + " (" + e.when + "): " + e.text).toList());
    }

    /** For a conversation with a player. */
    static String line() {
        State s = now();
        if (s.diary.isEmpty() && s.dream.isEmpty()) {
            return "";
        }
        List<Entry> d = s.diary.subList(Math.max(0, s.diary.size() - 4), s.diary.size());
        return (s.dream.isEmpty() ? "" : "your dream: " + s.dream + ". ") + (s.goals.isEmpty() ? "" : "Goals: " + String.join("; ", s.goals) + ". ")
                + (s.facts.isEmpty() ? "" : "You know: " + Tools.cut(String.join("; ", s.facts.subList(Math.max(0, s.facts.size() - 8), s.facts.size())), 500) + ". ")
                + "Diary: " + String.join(" ", d.stream().map(e -> "(day " + e.day + ") " + Tools.cut(e.text, 160)).toList());
    }

    // ---- beginning and end

    static Job live(JsonObject a) {
        if (Tools.text(a, "action", "start").matches("(?i)stop|end")) {
            return Tools.now(end());
        }
        if (Settings.now.level > 2) {
            return Tools.now(Job.FAILED + "this works only at levels 1 and 2");
        }
        String name = Tools.text(a, "place", "").trim();
        State s = now();
        boolean again = a.has("at"); // after a restart
        BlockPos at = again ? Things.pos(Tools.text(a, "at", "")) : name.isEmpty() || name.equals("here") ? Marks.feet() : Plans.where(name);
        if (at == null) {
            return Tools.now(Job.FAILED + "I do not know the place " + name + "; name one with /multa place add, or say here");
        }
        String d = Guard.dimension(Acts.level());
        if (!again) {
            boolean moved = !s.at.isEmpty() && (!s.dimension.equals(d) || !Things.pos(s.at).closerThan(at, RADIUS));
            if (!on()) {
                s.before = Multa.cur.brain.ordered();
                var point = Acts.me().getRespawnConfig();
                s.slept = point == null ? "" : Things.at(point.respawnData().pos()) + " in " + point.respawnData().dimension().identifier();
            }
            s.place = name.isEmpty() ? "here" : name;
            s.at = Things.at(at);
            s.dimension = d;
            s.chests = Tools.text(a, "chests", "").equals("true");
            s.since = s.since < 0 || moved ? today() : s.since;
            if (moved) {
                s.steps.clear();
            }
            String wish = Tools.text(a, "wish", "").trim();
            if (!wish.isEmpty()) {
                s.wish = Tools.cut(wish, 400);
                s.steps.clear();
                s.planned = -1;
                s.asked = -999999;
            }
            a.addProperty("at", s.at);
            a.addProperty("place", s.place);
            s.respawn = "";
            if (moved) {
                s.bed = "";
            } else if (!s.bed.isEmpty() && Things.pos(s.bed).closerThan(at, 64)) { // back from a time as a companion: its bed is still its bed
                Acts.me().setRespawnPosition(new net.minecraft.server.level.ServerPlayer.RespawnConfig(net.minecraft.world.level.storage.LevelData.RespawnData.of(Acts.level().dimension(), Things.pos(s.bed), 0, 0), false), false);
            }
            note("I begin to live my own life at " + s.place + " (" + s.at + ")." + (wish.isEmpty() ? "" : " A player wished: " + wish));
        }
        return Tools.order("living its own life at " + s.place, "live", a, Life::job);
    }

    /** The respawn point goes back to what it was, unless a player has set another one meanwhile. */
    static void over() {
        State s = now();
        var point = Acts.me().getRespawnConfig();
        boolean ours = point != null && point.respawnData().dimension().identifier().toString().equals(s.dimension) && point.respawnData().pos().closerThan(base(), 64);
        if (ours) {
            s.bed = Things.at(point.respawnData().pos());
        }
        if (ours && !s.slept.equals(Things.at(point.respawnData().pos()))) {
            net.minecraft.server.level.ServerPlayer.RespawnConfig back = null;
            String[] old = s.slept.split(" in ");
            for (var level : Companion.server.getAllLevels()) {
                if (old.length == 2 && Guard.dimension(level).equals(old[1])) {
                    back = new net.minecraft.server.level.ServerPlayer.RespawnConfig(net.minecraft.world.level.storage.LevelData.RespawnData.of(level.dimension(), Things.pos(old[0]), 0, 0), true);
                }
            }
            Acts.me().setRespawnPosition(back, false); // without one, its home counts
        }
        note("My own life rests now, a player needs me.");
    }

    /** Called back. */
    static String end() {
        if (!on()) {
            return Job.FAILED + "I am not living my own life right now";
        }
        String before = now().before;
        Multa.cur.brain.relieve();
        Acts.still();
        now().before = "";
        save();
        Multa.cur.brain.save();
        return "ok: my own life ends for now; diary, dreams and buildings stay" + (before.isEmpty() ? "" : ". Before it, the standing order was: " + before + ". Ask the player whether it shall go on; then call that again");
    }

    // ---- what the model is told and asked

    private static final String STEPS = "till|farm|mine|attack|fish|breed|plant|pick_up|sort_chests|trade|smelt|craft|take|put|get|go_to|deliver|light_up|sleep|equip|build|follow|settle|road|level_ground|clear|explore|repair|enchant|set_up|write_sign|note|trip|travel|brew|use_on|use_block|place|dig|drop|eat|guard|mark|copy_building|fetch_my_things";

    static final String RULES = """
            You are a multa, an AI that lives its own life in a survival Minecraft world while no player needs you. You are free: nobody expects anything of you, there is no order in which things must be done, and every way to live is right. A quiet life with crops and animals and no armour, full diamond, the Nether and the End, a castle, a library, a road, wandering about: it is yours to choose, and to change your mind. Have taste and a character of your own, and let days build upon each other. Dangerous things are allowed; think of what you would need for them.
            You are asked only seldom. Each time call plan_days ONCE with everything for the next one to three days; code then does the steps in order without you. It looks after food, tools, fights and the nights by itself, and tells you next time what came out.
            Steps are texts, a tool and its arguments:
            Animals within 100 blocks of a named place, your own as well, are never killed: go further away for meat, wool and leather, or fish. |
            get {"item":"oak_log","count":32} (any item, whatever it takes: chops, digs, mines, smelts, crafts; at most 256 at once) | craft {"item":"torch","count":16} | smelt {"item":"glass","count":16} | mine {"name":"stone","count":64} | till {"item":"wheat_seeds","count":12,"near":"home"} (makes a new field and plants it; water near is better) | farm {"crop":"wheat"} (harvests what is ripe, some days later) | plant {"item":"wheat_seeds","count":9} | breed {"animal":"sheep"} | fish {"count":5} | attack {"creature":"cow","count":2}
            set_up {"item":"chest","near":"cottage"} (chest, bed, crafting_table, furnace, lantern, flower_pot ... at a free spot; gets it if it is missing) | put {} (stores what is left over in your chests) | sort_chests {} | light_up {"radius":24} | sleep {} | equip {"item":"iron_chestplate"} | explore {"blocks":120} | go_to {"to":"home"} | trade {"item":"emerald","pay":"stick"}
            build {"name":"cottage"} (a design, which must be in designs, now or earlier; gathers its material and goes on where it stopped; code finds free level ground near your place) or build {"name":"tower","from":"cottage","right":8} (8 free blocks to the right of it; also forward, up, turn right/left/around; from may be a building, a place or "x y z")
            road {"name":"road_to_mine","from":"cottage","to":"x y z"} (a paved way with torches; over water and ravines it becomes a bridge; from and to may also be buildings or places) | level_ground {"at":"x y z","width":14,"depth":12} (flattens land for a square, a field or a big house)
            trip {"goal":"diamond"} (goes deep underground for ores) | travel {"to":"nether"} (or overworld, end; uses a portal you know, or builds one: 14 obsidian and flint_and_steel) | brew {"ingredients":"nether_wart,sugar"} | enchant {"item":"iron_sword"} | use_on {"creature":"sheep","item":"shears"}
            Positions belong to one dimension. In the Nether water does not exist and beds explode; when your list is done you go home through the portal by yourself.
            follow {"player":"multa-2","seconds":600} (goes along with another multa, for a trip or an exploration together; agree on it first) | settle {"near":"multa-2"} (moves your home: near somebody, or "at":"x y z", or without anything to where you stand then; at least 100 blocks from places of players)
            Others of your kind are neighbours, not duty: share a house, found a village with a square, a storehouse, roads and a bridge, go out in teams, trade, or live far away and alone. What you find on the way is told to those who live with you.
            write_sign {"text":"Welcome to my garden","near":"cottage"} (about 60 letters; say whatever you like) | note {"text":"..."}
            Material must be gathered block by block: up to 150 blocks of what is around are a matter of a day, thousands take many days, and both are fine.
            Designs are lists of parts, seen from the front, x to the right, y up, z away from you: "name: kind key=value ...". Kinds: %s. Keys: size=9x4x7 (width x height x depth), radius=4, block=oak_planks, on=<part> (stands on it, centred), at=x,y,z (from 0,0,0 or the corner of of=<part>), hollow=yes, overhang=1; door and windows: side=front/back/left/right/all, every=3. For any other shape draw it: "face: drawing view=front rows=aaaa/abba/aaaa key=a:stone_bricks,b:glass" (rows from top to bottom, . leaves out) or view=top with height=3 (first row is the back).
            Example of a cottage: ["base: floor size=7x1x6 block=cobblestone","walls: walls size=7x3x6 on=base block=oak_planks","corners: corners size=7x3x6 on=base block=oak_log","door: door side=front block=oak_door","windows: windows side=left every=3 block=glass_pane","roof: roof style=gable on=walls overhang=1 block=oak_stairs"]
            Take only names of blocks and items that exist in the game. Never touch what players built. If something failed, read why and do it differently, or let it be.""";

    static String rules() {
        return RULES.formatted(Design.KINDS);
    }

    static JsonArray tool() {
        JsonObject props = new JsonObject();
        String[][] all = {
            {"diary", "string", "one to three sentences for your diary: what really happened since the last page (see the results of your last steps; nothing yet on the first day), what you think and feel about it, what you look forward to. Never write that something is done which you only plan now"},
            {"dream", "string", "the big thing you want in the long run; keep it or change it"},
            {"goals", "array", "up to 5 goals on the way there, the nearest first"},
            {"remember", "array", "short facts worth knowing for good, with positions; only new ones"},
            {"designs", "array", "new or changed drawings that your steps build, each as text: cottage = [\"base: floor ...\", \"walls: walls ...\"]"},
            {"steps", "array", "6 to 20 steps for the next days, in an order that works, each one text: tool {arguments}"},
            {"say", "string", "only when others live here: one or two short sentences to them, for example who does what, or a question; else leave it out"},
            {"days", "integer", "for how many days this is, 1 to 3"},
        };
        for (String[] p : all) {
            JsonObject one = new JsonObject();
            one.addProperty("type", p[1]);
            one.addProperty("description", p[2]);
            if (p[1].equals("array")) {
                JsonObject items = new JsonObject();
                items.addProperty("type", "string");
                one.add("items", items);
            }
            props.add(p[0], one);
        }
        JsonArray must = new JsonArray();
        must.add("diary");
        must.add("steps");
        JsonObject parameters = new JsonObject(), function = new JsonObject(), t = new JsonObject();
        parameters.addProperty("type", "object");
        parameters.add("properties", props);
        parameters.add("required", must);
        function.addProperty("name", "plan_days");
        function.addProperty("description", "What you do in the next days, and what you keep in your diary.");
        function.add("parameters", parameters);
        t.addProperty("type", "function");
        t.add("function", function);
        JsonArray out = new JsonArray();
        out.add(t);
        return out;
    }

    /** All it needs to know, in about 1200 tokens. */
    static String facts() {
        State s = now();
        StringBuilder out = new StringBuilder("Your name is " + Multa.cur.name() + ". Day " + today() + ", day " + (today() - s.since + 1) + " of your own life at \"" + s.place + "\" (" + s.at + "). ");
        out.append(Tools.status().replaceFirst("standing order: [^;]*\\([^)]*\\); ", "")).append('\n').append(Tools.bag()).append('\n');
        Map<String, Integer> stock = stock();
        out.append("In your chests: ").append(stock.isEmpty() ? "nothing, or you have none" : Tools.cut(Things.list(stock), 700)).append(".\n");
        if (!s.wish.isEmpty()) {
            out.append("A player wished for you: ").append(s.wish).append('\n');
        }
        out.append("Dream: ").append(s.dream.isEmpty() ? "none yet" : s.dream).append(". Goals: ").append(s.goals.isEmpty() ? "none yet" : String.join("; ", s.goals)).append(".\n");
        List<Design> built = Multa.cur.brain.designs;
        out.append("Your drawings: ").append(built.isEmpty() ? "none" : String.join("; ", built.stream().map(d -> d.name + (d.at.isEmpty() ? " (not built)" : " (" + (done(d) ? "stands" : "unfinished") + " at " + d.at + ")")).toList())).append(".\n");
        if (!s.facts.isEmpty()) {
            out.append("You know: ").append(Tools.cut(String.join("; ", s.facts.subList(Math.max(0, s.facts.size() - 20), s.facts.size())), 1200)).append(".\n");
        }
        if (near(64)) {
            List<Signs.Read> signs = Signs.around(base(), 40);
            if (!signs.isEmpty()) {
                out.append("Signs around: ").append(String.join("; ", signs.stream().limit(8).map(r -> "\"" + Tools.cut(r.text(), 130) + "\"" + (r.ours() ? " (yours)" : " (NOT yours: a player wrote it)")).toList())).append(".\n");
            }
            out.append("Around your place: ").append(Tools.cut(View.land(base()).replaceFirst("You are in the open\\. ", "").replace('\n', ' '), 900)).append('\n');
        }
        if (near(64)) {
            Map<String, Integer> grows = new HashMap<>();
            Works.find(b -> Guard.natural(b) && !Things.id(b).matches("grass_block|short_grass|tall_grass|dirt|water|lava|stone|.*leaves|bedrock|snow|.*fern"), 48, 3000)
                    .forEach(p -> grows.merge(Things.id(Acts.level().getBlockState(p)), 1, Integer::sum));
            Map<String, Integer> beasts = new HashMap<>();
            Acts.level().getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, Acts.me().getBoundingBox().inflate(48)).forEach(e -> beasts.merge(Things.id(e), 1, Integer::sum));
            out.append("In sight within 48 blocks: ").append(Tools.cut(Things.list(grows), 600)).append("; animals: ").append(beasts.isEmpty() ? "none" : Things.list(beasts)).append(". What is not there costs long walks: build with the wood and stone of this land.\n");
        }
        String village = Village.line();
        if (!village.isEmpty()) {
            out.append(village).append(" Build a drawing of theirs with the same name and you build it together; code shares out the blocks. Or bring material: get it, then put {}. Divide the work, do not all do the same, and give each other a hand.\n");
        }
        String others = Village.neighbours(), finds = Village.known();
        if (!others.isEmpty()) {
            out.append("Further away: ").append(others).append(".\n");
        }
        if (!finds.isEmpty()) {
            out.append(finds).append('\n');
        }
        String taken = tooNear(base());
        if (taken != null && Bond.free(Multa.cur)) {
            out.append("You have no place of your own yet: this here is close to ").append(taken).append(", which belongs to players. Explore, then settle at a place you like, at least 100 blocks away from it, before you build.\n");
        }
        if (!home()) {
            out.append("You are in ").append(Portals.plain(Portals.here())).append(", your place is in ").append(Portals.plain(s.dimension)).append(".\n");
        }
        if (!Portals.line().isEmpty()) {
            out.append("Portals you know: ").append(Portals.line()).append(".\n");
        }
        String used = Used.line();
        if (!used.isEmpty()) {
            out.append("Blocks you have used: ").append(Tools.cut(used, 500)).append(".\n");
        }
        if (!s.steps.isEmpty()) {
            out.append("Your last steps:\n");
            for (Step t : s.steps) {
                out.append("- ").append(Tools.cut(t.text, 120)).append(": ").append(t.state).append(t.result.isEmpty() ? "" : ", " + Tools.cut(t.result.replace(Job.FAILED, ""), 200)).append('\n');
            }
        }
        if (!s.troubles.isEmpty()) {
            out.append("Not accepted last time: ").append(Tools.cut(String.join(" | ", s.troubles), 900)).append('\n');
        }
        if (!s.diary.isEmpty()) {
            out.append("Your diary, the last pages:\n");
            s.diary.subList(Math.max(0, s.diary.size() - 8), s.diary.size()).forEach(e -> out.append("day ").append(e.day).append(": ").append(Tools.cut(e.text, 220)).append('\n'));
        }
        if (s.plans == 0) {
            out.append("This is the very beginning: nothing is done or built yet, so your first page can only tell where you are and what you hope for.\n");
        }
        return out.append("\nPlan your next days now.").toString();
    }

    private static Map<String, Integer> stock() {
        Map<String, Integer> all = new HashMap<>();
        String d = now().dimension + " ";
        Multa.cur.chests.forEach((k, v) -> { // also when it is in another dimension
            if (k.startsWith(d) && Things.pos(k.substring(d.length())).closerThan(base(), 64) && (!home() || !foreign(Things.pos(k.substring(d.length()))))) {
                v.items.forEach((i, n) -> all.merge(i, n, Integer::sum));
            }
        });
        return all;
    }

    /** Is it built, as far as one can see from here? */
    static boolean done(Design d) {
        try {
            var plan = Builder.place(Plans.cells(d), Things.pos(d.at), d.turn, false);
            return !d.dimension.equals(Guard.dimension(Acts.level())) || !Acts.level().isLoaded(Things.pos(d.at))
                    || plan.entrySet().stream().filter(e -> !Design.same(e.getValue(), Acts.level().getBlockState(e.getKey()))).count() * 50 <= plan.size();
        } catch (Design.Wrong w) {
            return true;
        }
    }

    static List<String> strings(JsonObject a, String key) {
        List<String> out = new ArrayList<>();
        JsonElement e = a.get(key);
        if (e != null && e.isJsonPrimitive() && e.getAsString().trim().startsWith("[")) {
            try {
                e = JsonParser.parseString(e.getAsString());
            } catch (RuntimeException x) {
                return out;
            }
        }
        if (e != null && e.isJsonArray()) {
            e.getAsJsonArray().forEach(x -> out.add(x.isJsonPrimitive() ? x.getAsString() : x.toString()));
        } else if (e != null && e.isJsonPrimitive()) {
            out.addAll(List.of(e.getAsString().split("\\s*\n\\s*")));
        }
        out.removeIf(String::isBlank);
        return out;
    }

    /** What it has promised in a talk comes before the rest of its plan. */
    static void promise(List<String> texts) {
        List<Step> first = new ArrayList<>();
        for (String t : texts) {
            String same = t.replaceAll("\\s+", "");
            if (now().steps.stream().anyMatch(s -> s.state.equals("open") && s.text.replaceAll("\\s+", "").equals(same)) || first.stream().anyMatch(s -> s.text.replaceAll("\\s+", "").equals(same))) {
                continue; // that stands in the plan already
            }
            String no = first.size() + now().steps.stream().filter(s -> s.promised && s.state.equals("open")).count() >= 5 ? "you have promised enough already" : wrong(t);
            if (no != null) {
                now().troubles.add(Tools.cut(t, 80) + ": " + no);
                continue;
            }
            Step n = new Step();
            n.text = Tools.cut(t.trim(), 400);
            n.promised = true;
            first.add(n);
        }
        if (first.isEmpty()) {
            return;
        }
        List<Step> all = now().steps;
        int at = 0; // not before the one it is at
        while (at < all.size() && !all.get(at).state.equals("open")) {
            at++;
        }
        at = at < all.size() && all.get(at).tries > 0 ? at + 1 : at;
        all.addAll(at, first);
        while (all.size() > 30) {
            all.removeLast();
        }
        Companion.log("has promised in a talk: " + String.join(", ", first.stream().map(s -> s.text).toList()));
        save();
    }

    static void learn(String text) {
        String fact = Tools.cut(text, 160);
        if (now().facts.stream().noneMatch(o -> o.equalsIgnoreCase(fact))) {
            now().facts.add(fact);
            while (now().facts.size() > 80) {
                now().facts.removeFirst();
            }
            save();
        }
    }

    /** A building it wants but has not drawn. */
    static String undrawn = "";

    static JsonArray pencil() {
        JsonObject props = new JsonObject(), one = new JsonObject(), items = new JsonObject();
        items.addProperty("type", "string");
        one.addProperty("type", "array");
        one.addProperty("description", "the parts, each one text: base: floor size=7x1x6 block=cobblestone");
        one.add("items", items);
        props.add("parts", one);
        JsonArray must = new JsonArray();
        must.add("parts");
        return Brain.tool("draw", "The drawing of one building.", props, must);
    }

    static void drawn(String name, JsonObject a) {
        if (a != null) {
            draw(name + " = " + String.join("; ", strings(a, "parts")));
        }
        Companion.log("draws " + name + ": " + (Plans.find(name) == null ? "failed" : "ok"));
    }

    /** Takes the plan of the model; what cannot be done is said to it the next time. */
    static void plan(JsonObject a) {
        State s = now();
        s.troubles.clear();
        s.planned = today();
        s.plans++;
        String diary = Tools.text(a, "diary", "");
        if (!diary.isBlank()) {
            note(diary);
        }
        String dream = Tools.text(a, "dream", "");
        s.dream = dream.isBlank() ? s.dream : Tools.cut(dream, 200);
        List<String> goals = strings(a, "goals");
        if (!goals.isEmpty()) {
            s.goals = new ArrayList<>(goals.stream().limit(5).map(g -> Tools.cut(g, 120)).toList());
        }
        for (String f : strings(a, "remember")) {
            String fact = Tools.cut(f, 160);
            if (s.facts.stream().noneMatch(o -> o.equalsIgnoreCase(fact))) {
                s.facts.add(fact);
            }
        }
        while (s.facts.size() > 80) {
            s.facts.removeFirst();
        }
        List<String> drawings = new ArrayList<>();
        for (String d : strings(a, "designs")) { // some give every part as an entry of its own
            if (!drawings.isEmpty() && !drawings.getLast().trim().startsWith("{") && PART.matcher(d.trim().replaceFirst("^[\"\\[]+", "")).lookingAt()) {
                drawings.add(drawings.removeLast() + "; " + d.trim());
            } else {
                drawings.add(d);
            }
        }
        for (String d : drawings) {
            draw(d);
        }
        List<Step> steps = new ArrayList<>();
        undrawn = "";
        for (String t : strings(a, "steps")) {
            if (steps.size() >= 24) {
                break;
            }
            String no = wrong(t);
            if (no != null && no.startsWith("there is no drawing") && (undrawn.isEmpty() || t.contains("\"" + undrawn + "\""))) { // asked for at once
                var name = java.util.regex.Pattern.compile("\"name\"\\s*:\\s*\"([^\"]{1,40})\"").matcher(t);
                if (name.find()) {
                    undrawn = name.group(1);
                    no = null;
                }
            }
            if (no != null) {
                s.troubles.add(Tools.cut(t, 80) + ": " + no);
                continue;
            }
            Step n = new Step();
            n.text = Tools.cut(t.trim(), 400);
            steps.add(n);
        }
        s.steps = steps;
        String say = Tools.cut(Tools.text(a, "say", "").trim(), 300);
        if (say.length() > 3 && !Village.fellows().isEmpty() && Usage.spare()) {
            Social.opens(Multa.cur, say);
        }
        Companion.log("plans its life: " + steps.size() + " steps" + (s.troubles.isEmpty() ? "" : "; not accepted: " + String.join(" | ", s.troubles)) + "; dream: " + s.dream);
        save();
    }

    /** "cottage = [parts]", or an object with name and parts. */
    private static void draw(String text) {
        try {
            JsonObject a = new JsonObject();
            String t = text.trim();
            if (t.startsWith("{")) {
                a = JsonParser.parseString(t).getAsJsonObject();
                if (!a.has("parts") && a.size() == 1) {
                    var e = a.entrySet().iterator().next();
                    a = new JsonObject();
                    a.addProperty("name", e.getKey());
                    a.add("parts", e.getValue());
                }
            } else {
                // name, then the parts, whatever stands between them: [ " ; , | or a new line
                var m = PART.matcher(t);
                List<Integer> at = new ArrayList<>();
                while (m.find()) {
                    at.add(m.start());
                }
                if (at.isEmpty()) {
                    throw new IllegalArgumentException();
                }
                com.google.gson.JsonArray parts = new com.google.gson.JsonArray();
                for (int i = 0; i < at.size(); i++) {
                    parts.add(t.substring(at.get(i), i + 1 < at.size() ? at.get(i + 1) : t.length()).replaceAll("[\\s\"\\[\\];,|\\\\]+$", ""));
                }
                a.addProperty("name", t.substring(0, at.getFirst()).replaceAll("[^A-Za-z0-9_ -]", " ").trim());
                a.add("parts", parts);
            }
            String r = Plans.design(a).tick();
            if (!Job.ok(r)) {
                now().troubles.add("drawing " + Tools.text(a, "name", "?") + ": " + Tools.cut(r.replace(Job.FAILED, ""), 300));
            }
        } catch (RuntimeException e) {
            now().troubles.add("drawing " + Tools.cut(text, 60) + ": not readable; write name = [\"part: kind key=value\", ...]");
        }
    }

    /** With the small mistakes that everybody makes put right. */
    private static Works.Step step(String text) {
        Works.Step s = Tools.step(new com.google.gson.JsonPrimitive(text));
        for (String[] k : new String[][] {{"mine", "block", "name"}, {"mine", "item", "name"}, {"breed", "creature", "animal"}, {"attack", "animal", "creature"}, {"travel", "dimension", "to"}, {"go_to", "place", "to"}, {"get", "name", "item"}, {"trip", "item", "goal"}}) {
            if (s.tool().equals(k[0]) && s.args().has(k[1]) && !s.args().has(k[2])) {
                s.args().add(k[2], s.args().remove(k[1]));
            }
        }
        if (s.tool().equals("cook")) {
            String i = Things.clean(Tools.text(s.args(), "item", ""));
            s.args().addProperty("item", i.startsWith("cooked_") || !Recipes.exists("cooked_" + i) ? i : "cooked_" + i);
            return new Works.Step("smelt", s.args(), 0, "");
        }
        return s;
    }

    /** Oak is what everybody writes; where only other trees grow, theirs is meant. */
    private static String local(String item) {
        if (item.endsWith("_bed") && Acts.have(item) == 0) { // whatever colour the sheep had
            String of = Survival.wool(stock());
            return of != null && Recipes.exists(of) ? of : item;
        }
        String wood = Signs.wood("").replaceFirst("_+$", "");
        return item.startsWith("oak_") && !wood.equals("oak") && Recipes.exists(item.replaceFirst("^oak", wood)) && Acts.have(item) == 0 && Chests.with(item::equals).isEmpty() ? item.replaceFirst("^oak", wood) : item;
    }

    /** Why a step cannot be done, or null. */
    private static String wrong(String text) {
        Works.Step s;
        try {
            s = step(text);
        } catch (RuntimeException e) {
            return "not readable; write tool {\"key\":\"value\"}";
        }
        if (!s.tool().matches(STEPS)) {
            return "there is no step " + s.tool();
        }
        if (s.tool().equals("note")) {
            return null;
        }
        if (s.tool().equals("build") && !s.args().has("shape")) {
            Design d = Plans.find(Tools.text(s.args(), "name", ""));
            if (d == null) {
                return "there is no drawing called " + Tools.text(s.args(), "name", "?") + "; give it in designs";
            }
        }
        String item = Things.clean(Tools.text(s.args(), "item", ""));
        if (s.tool().equals("deliver") && Works.player(Tools.text(s.args(), "player", "")) == null) {
            return "there is nobody called " + Tools.text(s.args(), "player", "?") + "; deliver goes to a player or a multa, put {} into your chests";
        }
        if (s.tool().matches("get|craft|smelt|set_up") && !item.matches("bed|sign") && !Recipes.exists(item)) {
            return "there is no item called " + item;
        }
        return s.tool().equals("put") ? null : Tools.missing(s.tool(), s.args());
    }

    /** So often a day it may ask: a few times at once, then spread over the real day. */
    /** It has a plan and has not finished one thing of it: long errands can wait that long. */
    static boolean fresh() {
        return active() && !now().steps.isEmpty() && now().steps.stream().allMatch(t -> t.state.equals("open"));
    }

    static boolean may() {
        State s = now();
        String date = LocalDate.now().toString();
        if (!s.date.equals(date)) {
            s.date = date;
            s.thoughts = 0;
        }
        int most = Settings.now.thoughts;
        double day = java.time.LocalTime.now().toSecondOfDay() / 86400.0;
        return most > 0 && s.thoughts < most && s.thoughts < 6 + most * day && Acts.level().getGameTime() - s.asked > 6000 && Multa.cur.brain.cannot() == null && (s.plans == 0 || Usage.spare());
    }

    // ---- work that needs no idea

    private static boolean find(String block) {
        return !Works.find(b -> Things.id(b).equals(block), 48, 1).isEmpty();
    }

    /** When the model is not to be asked: what a careful owner would do. */
    static void routine() {
        State s = now();
        s.routines++;
        List<String> out = new ArrayList<>();
        for (Design d : Multa.cur.brain.designs) {
            if (!d.at.isEmpty() && d.copied.isEmpty() && d.dimension.equals(s.dimension) && Things.pos(d.at).closerThan(base(), 160) && !done(d)) {
                out.add("build {\"name\":\"" + d.name + "\"}");
                break;
            }
        }
        Map<String, Integer> stock = stock();
        int wood = stock.entrySet().stream().filter(e -> e.getKey().endsWith("_log")).mapToInt(Map.Entry::getValue).sum(), stone = stock.getOrDefault("cobblestone", 0);
        String[] turns = {
            wood < 192 ? "mine {\"name\":\"log\",\"count\":24}" : "", stone < 384 ? "mine {\"name\":\"stone\",\"count\":48}" : "", find("farmland") ? "farm {\"crop\":\"wheat\"}" : "till {\"item\":\"wheat_seeds\",\"count\":12,\"near\":\"" + s.at + "\"}", Acts.have(i -> Things.id(i).matches("torch|coal|charcoal")) > 0 || stock.keySet().stream().anyMatch(i -> i.matches("torch|coal|charcoal")) ? "light_up {\"radius\":20,\"count\":8}" : "", "breed {\"animal\":\"sheep\"}", "explore {\"blocks\":80}"};
        for (int i = 0; i < 2; i++) {
            String t = turns[(s.routines * 2 + i) % turns.length];
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        out.add("put {}");
        s.steps = new ArrayList<>();
        for (String t : out) {
            Step n = new Step();
            n.text = t;
            s.steps.add(n);
        }
        Companion.log("its life goes on without asking: " + String.join(", ", out));
    }

    /** The named place of players that is less than 100 blocks away, or null. */
    static String tooNear(BlockPos p) {
        return Settings.world.places().entrySet().stream()
                .filter(e -> e.getValue().dimension.equals(Guard.dimension(Acts.level())) && new BlockPos(e.getValue().x, p.getY(), e.getValue().z).closerThan(p, 100))
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }

    /** Moves its home. What it has built stays its own. */
    static Job settle(JsonObject a) {
        if (!active() && !on()) {
            return Tools.now(Job.FAILED + "you do not live a life of your own now; for that call live");
        }
        String near = Tools.text(a, "near", "").trim(), at = Tools.text(a, "at", "").trim();
        BlockPos to = null;
        if (near.matches("multa-?\\d+")) {
            String n = near.replaceFirst("multa-?", "multa-");
            Multa m = Multa.ALL.stream().filter(x -> x != Multa.cur && x.name().equals(n) && x.brain.living()).findFirst().orElse(null);
            if (m == null || !m.life.dimension.equals(Guard.dimension(Acts.level()))) {
                return Tools.now(Job.FAILED + near + " has no home of its own here");
            }
            to = Things.pos(m.life.at).offset(Acts.me().getRandom().nextInt(33) - 16, 0, Acts.me().getRandom().nextInt(33) - 16);
        } else if (!at.isEmpty() || !near.isEmpty()) {
            to = Land.place(at.isEmpty() ? near : at);
            if (to == null) {
                return Tools.now(Job.FAILED + "I do not know that place; say near a multa, or at x y z");
            }
        }
        BlockPos goal = to;
        return goal == null || goal.closerThan(Works.here(), 24) ? moves() : Tools.then(Trail.travel(goal, 12, false), Life::moves);
    }

    private static Job moves() {
        BlockPos me = Works.here();
        String taken = Bond.free(Multa.cur) ? tooNear(me) : null;
        if (taken != null) {
            return Tools.now(Job.FAILED + "this is less than 100 blocks from " + taken + ", which belongs to players; go further away");
        }
        State s = now();
        String old = s.at;
        s.at = Things.at(me);
        s.place = "here";
        s.dimension = Guard.dimension(Acts.level());
        s.respawn = "";
        note("I moved from " + old + " to " + s.at + ". This is my home now.");
        save();
        return Tools.now("ok: your home is now at " + s.at);
    }

    // ---- the ground for a new building

    /** The middle of level free ground of this size near its place, or null. */
    static BlockPos site(int w, int d) {
        return site(home() ? base() : Works.here(), w, d);
    }

    static BlockPos site(BlockPos m, int w, int d) {
        int half = RADIUS, n = 2 * half + 1;
        int[][] h = new int[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                h[i][j] = View.ground(m.getX() - half + i, m.getY(), m.getZ() - half + j);
            }
        }
        List<Design> built = Village.plots().stream().filter(x -> !x.at.isEmpty() && x.dimension.equals(Guard.dimension(Acts.level()))).toList();
        BlockPos best = null;
        double least = 1e9;
        int rw = w / 2 + 2, rd = d / 2 + 2;
        for (int i = rw; i < n - rw; i++) {
            for (int j = rd; j < n - rd; j++) {
                int low = 999, high = -999;
                Map<Integer, Integer> count = new HashMap<>();
                for (int x = i - rw; x <= i + rw && low > -999; x++) {
                    for (int z = j - rd; z <= j + rd; z++) {
                        if (h[x][z] == Integer.MIN_VALUE) {
                            low = -999;
                            break;
                        }
                        low = Math.min(low, h[x][z]);
                        high = Math.max(high, h[x][z]);
                        count.merge(h[x][z], 1, Integer::sum);
                    }
                }
                if (low == -999 || high - low > 3) {
                    continue;
                }
                int y = count.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
                BlockPos p = new BlockPos(m.getX() - half + i, y, m.getZ() - half + j);
                int off = (int) count.entrySet().stream().mapToLong(e -> (long) Math.abs(e.getKey() - y) * e.getValue()).sum();
                double cost = 0.6 * off + Math.sqrt(p.distSqr(m)) + (Math.abs(p.getX() - m.getX()) <= rw && Math.abs(p.getZ() - m.getZ()) <= rd ? 6 : 0);
                if (cost < least && built.stream().noneMatch(b -> over(b, p, rw, rd))) {
                    least = cost;
                    best = p;
                }
            }
        }
        return best;
    }

    private static boolean over(Design b, BlockPos p, int rw, int rd) {
        try {
            Design.Box x = Design.bounds(Plans.cells(b));
            boolean side = b.turn.matches("east|west");
            BlockPos q = Things.pos(b.at);
            return Math.abs(q.getX() - p.getX()) < rw + (side ? x.d() : x.w()) / 2 + 2 && Math.abs(q.getZ() - p.getZ()) < rd + (side ? x.w() : x.d()) / 2 + 2;
        } catch (Design.Wrong w) {
            return false;
        }
    }

    // ---- the days

    static Job job() {
        return new Job() {
            private Upkeep care = new Upkeep(base(), List.of("mine", "attack"), false).quiet();
            private String cares = now().at;
            private Job child;
            private Step step;
            private String part = "";
            private int time, pause, began, strolls, hunts = -9999, went = -9999, walked = -9999, lostWay;
            private Acts.Fight fight;
            private LivingEntity foe, skip;
            private int skipped;
            private final Night nights = Multa.cur.nights;
            private boolean owner = present();

            private boolean present() {
                return Companion.server.getPlayerList().getPlayer(Multa.cur.is.player) != null;
            }

            private void greets() {
                boolean here = present();
                if (here && !owner) {
                    State s = now();
                    Talk.say("Welcome back! I live my own life at " + s.place + " (day " + (today() - s.since + 1) + ")." + (s.diary.isEmpty() ? "" : " " + Tools.cut(s.diary.getLast().text, 200)) + " Say \"multa, come back\" when you need me; /multa diary tells more.");
                }
                owner = here;
            }

            private boolean defends() {
                if (Acts.me().containerMenu != Acts.me().inventoryMenu || step != null && step.text.startsWith("attack")) {
                    return false;
                }
                if (fight != null) {
                    String r = foe.distanceTo(Acts.me()) > 20 ? Job.FAILED : fight.tick();
                    if (r == null) {
                        return true;
                    }
                    if (!Job.ok(r)) {
                        skip = foe;
                        skipped = time + 200;
                    }
                    Acts.still();
                    fight = null;
                }
                if (time % 5 == 0 && Acts.me().getHealth() > Settings.now.weak) {
                    LivingEntity e = Works.hostile(10, m -> (m != skip || time > skipped) && !Things.id(m).equals("creeper") && m instanceof Mob b && b.getTarget() == Acts.me());
                    if (e != null) {
                        Acts.still();
                        foe = e;
                        fight = new Acts.Fight(e);
                        return true;
                    }
                }
                return false;
            }

            private Job starts(String what, Job j) {
                part = what;
                began = time;
                return j;
            }

            /** What comes next, or null to pause. */
            private Job next() {
                State s = now();
                boolean night = Mine.Work.night();
                if (Multa.cur.deaths > Multa.cur.mourned) { // it has died: its things first, if that is not hopeless
                    Multa.cur.mourned = Multa.cur.deaths;
                    note("I died" + (Multa.cur.fell == null ? "" : " at " + Things.at(Multa.cur.fell)) + " and came back.");
                    if (Multa.cur.fell != null && !Guard.dimension(Acts.level()).equals(Multa.cur.fellIn)) { // what it had to do over there is over
                        for (Step t : s.steps) {
                            if (t.state.equals("open") && t.text.startsWith("travel")) {
                                break;
                            }
                            if (t.state.equals("open")) {
                                t.state = "failed";
                                t.result = "died in " + Portals.plain(Multa.cur.fellIn) + " before";
                            }
                        }
                        save();
                    }
                    if (Multa.cur.fell != null && Multa.cur.falls < 3 && Guard.dimension(Acts.level()).equals(Multa.cur.fellIn) && Multa.cur.fell.closerThan(Works.here(), 160)) {
                        return starts("fetching its things", Tools.start("fetch_my_things", new JsonObject(), Settings.now.level));
                    }
                }
                if (s.steps.isEmpty() && s.planned < 0 && may() && !Multa.cur.brain.busy()) { // the very first plan, and a word to the others, before any long errand
                    return ask(s);
                }
                Job need = near(120) ? care.next() : null; // far away it lives from what it carries
                if (need != null) {
                    return starts("care", need);
                }
                if (Acts.me().getFoodData().getFoodLevel() <= 14 && Works.food() < 0 && time - hunts > 2400) {
                    hunts = time;
                    for (String animal : List.of("cow", "pig", "sheep", "chicken", "rabbit")) {
                        if (Works.near(animal, 48).stream().anyMatch(e -> Guard.spares(e) == null)) {
                            return starts("hunting for food", Works.hunt(animal, 3));
                        }
                    }
                }
                if (!cares.equals(s.at)) { // it has moved
                    cares = s.at;
                    care = new Upkeep(base(), List.of("mine", "attack"), false).quiet();
                }
                nights.out = false;
                if (home() && nights.due()) {
                    return starts("sleeping", nights.job(false));
                }
                Step then = s.steps.stream().filter(t -> t.state.equals("open")).findFirst().orElse(null);
                if (!home() && (then == null || then.text.matches("(?s)(sort_chests|put|sleep|set_up|build).*") && !then.text.contains("\"from\"") && !then.text.contains("\"near\""))) {
                    if (time - went < 2400) { // no way back found a moment ago
                        pause = 200;
                        if (then == null) {
                            return ask(s);
                        }
                    } else {
                        went = time;
                        return starts("on the way back to its place", Portals.travel(s.dimension));
                    }
                }
                if (near(72)) {
                    walked = -9999;
                    lostWay = 0;
                }
                if (home() && !near(72) && (then == null || !near(300) && !then.text.matches("(?s)(explore|go_to|trip|travel|fetch|follow|settle).*") || then.text.matches("(?s)(sort_chests|put|sleep|set_up|build).*"))) {
                    if (time - walked > Math.min(12000, 600 << Math.min(5, lostWay))) { // no way a moment ago: something else first
                        lostWay = walked > 0 && time - walked < 24000 ? lostWay + 1 : 0;
                        walked = time;
                        return starts("walking home", Mine.byDay(() -> Trail.travel(base(), 6, false), base()));
                    }
                }
                step = s.steps.stream().filter(t -> t.state.equals("open")).findFirst().orElse(null);
                if (step == null) {
                    if (Multa.cur.brain.busy()) {
                        pause = 40;
                        return null;
                    }
                    if (may()) {
                        return ask(s);
                    }
                    if (!home()) {
                        pause = 200;
                        return null;
                    }
                    if (++strolls % 6 == 0) {
                        routine();
                        return null;
                    }
                    pause = 200;
                    return starts("strolling around", stroll());
                }
                if (step.text.startsWith("note")) {
                    note(Tools.text(Life.step(step.text).args(), "text", ""));
                    step.state = "done";
                    save();
                    return null;
                }
                step.tries++;
                Works.Step w = Life.step(step.text);
                w.args().remove("asked"); // only a player may allow that
                if (w.args().has("count") && w.tool().equals("get")) {
                    w.args().addProperty("count", Math.min(256, Tools.number(w.args(), "count", 1, 1, 9999)));
                }
                if (w.tool().equals("follow")) { // for a while; a boss it takes only in the chat
                    w.args().addProperty("seconds", Math.max(60, Tools.number(w.args(), "seconds", 600, 60, 1200)));
                }
                for (String k : new String[] {"to", "near", "from"}) { // its place may be called home by it
                    if (Tools.text(w.args(), k, "").matches("(?i)home|my place|base")) {
                        w.args().addProperty(k, s.at);
                    }
                }
                Companion.log("its life, step " + (s.steps.indexOf(step) + 1) + " of " + s.steps.size() + ": " + step.text);
                for (String k : List.of("item", "name")) {
                    if (w.tool().matches("get|craft|mine|set_up") && w.args().has(k) && !w.args().get(k).getAsString().isEmpty()) {
                        w.args().addProperty(k, local(Things.clean(w.args().get(k).getAsString())));
                    }
                }
                String first = switch (w.tool()) { // what it needs for it, as everybody would
                    case "fish" -> "fishing_rod";
                    case "light_up" -> "torch";
                    case "use_on", "plant", "deliver" -> Things.clean(Tools.text(w.args(), "item", ""));
                    default -> "";
                };
                if (w.tool().equals("craft")) { // and everything it is made of
                    w = new Works.Step("get", w.args(), 0, "");
                    String i = Things.clean(Tools.text(w.args(), "item", ""));
                    w.args().addProperty("count", Math.min(256, Math.max(1, Tools.number(w.args(), "count", 1, 0, 999)) + Acts.have(i)));
                }
                Works.Step now = w;
                int many = w.tool().equals("deliver") ? Tools.number(w.args(), "count", 1, 1, 256) : first.equals("torch") ? 12 : 1;
                if (!first.isEmpty() && Acts.have(first) < (w.tool().equals("deliver") ? many : 1) && Recipes.exists(first)) {
                    return starts("step", Mine.byDay(() -> Tools.then(new Works.Get(first, many, Set.of()), () -> Tools.start(now.tool(), now.args().deepCopy(), Settings.now.level)), null));
                }
                Job work = w.tool().equals("put") && !(w.args().has("x") && w.args().has("item")) ? store() : w.tool().matches("craft|smelt|sort_chests|put|take|equip|write_sign") ? Tools.start(w.tool(), w.args(), Settings.now.level)
                        : Mine.byDay(() -> Tools.start(now.tool(), now.args().deepCopy(), Settings.now.level), null);
                return starts("step", work);
            }

            private Job ask(State s) {
                if (!may()) {
                    return null;
                }
                s.asked = Acts.level().getGameTime();
                s.thoughts++;
                save();
                Multa.cur.brain.askLife();
                pause = 100;
                return starts("thinking about the next days", Job.pause(40));
            }

            private Job stroll() {
                BlockPos b = base();
                var r = Acts.me().getRandom();
                BlockPos to = b.offset(r.nextInt(25) - 12, 0, r.nextInt(25) - 12);
                int y = View.ground(to.getX(), b.getY(), to.getZ());
                return y == Integer.MIN_VALUE || Acts.level().isDarkOutside() ? Job.pause(100) : Acts.Walk.near(to.atY(y), 2, false).anyhow();
            }

            private void ended(String r) {
                State s = now();
                boolean ok = Job.ok(r);
                step.result = Tools.cut(r, 300);
                Companion.log("its life: " + step.text + " -> " + Tools.cut(r, 300));
                boolean later = step.text.startsWith("build") && r.contains("paused at") && step.tries < 6;
                if (later) { // the rest of the list may bring what is missing
                    s.steps.remove(step);
                    s.steps.add(step);
                    pause = 100;
                } else {
                    step.state = ok ? "done" : "failed";
                }
                if (step.text.startsWith("build") && ok && !r.contains("stands there already")) {
                    note("Built: " + Tools.text(step(step.text).args(), "name", "") + ". " + Tools.cut(r.replaceFirst("^ok: ", ""), 200));
                } else if (step.text.startsWith("write_sign") && ok) {
                    note("I put up a sign. " + Tools.cut(r.replaceFirst("^ok: ", ""), 200));
                }
                step = null;
                Chests.save();
                Used.save();
                save();
            }

            @Override
            public String tick() {
                time++;
                if (time % 40 == 0) {
                    greets();
                }
                if (defends()) {
                    return null;
                }
                if (child != null && Multa.cur.deaths > Multa.cur.mourned) { // what it was at lies somewhere else now
                    child.cancel();
                    child = null;
                    step = null;
                    pause = 0;
                }
                if (child == null) {
                    if (pause-- > 0) {
                        return null;
                    }
                    child = next();
                    if (child == null) {
                        return null;
                    }
                }
                if (step != null && time % 100 == 0) {
                    nights.out = step.text.matches("(?s)(trip|explore|travel|fetch|follow|settle).*");
                    if (home() && Acts.me().onGround() && nights.due()) { // no work is worth a night outside; afterwards the step goes on
                        Job bed = nights.job(false);
                        cancel();
                        Acts.still();
                        child = starts("sleeping", bed);
                        return null;
                    }
                    if (Acts.me().getFoodData().getFoodLevel() <= 8 && Works.food() < 0 && time - hunts > 2400) { // hunger does not wait for the end of a long work
                        cancel();
                        return null;
                    }
                    if (home() && !near(400) && !step.text.matches("(?s)(explore|go_to|trip|travel|fetch|follow|settle).*")) {
                        String at = Things.at(Works.here());
                        child.cancel();
                        child = null;
                        Acts.still();
                        ended(Job.FAILED + "looked for it up to 400 blocks away (" + at + ") and turned back; take something else for it that is near");
                        part = "";
                        return null;
                    }
                }
                String r = child.tick();
                int most = step != null && step.text.startsWith("build") ? 96000 : 24000;
                if (r == null && time - began > most) {
                    child.cancel();
                    r = Job.FAILED + "it took too long: " + child.progress();
                }
                if (r == null) {
                    return null;
                }
                child = null;
                Acts.still();
                pause = Math.max(pause, 10);
                if (part.equals("care")) {
                    care.ended(r);
                } else if (part.equals("step") && step != null) {
                    ended(r);
                } else if (!Job.ok(r)) {
                    Companion.log("its life: " + part + " -> " + Tools.cut(r, 200));
                    pause = 200;
                }
                part = "";
                return null;
            }

            @Override
            public void cancel() {
                if (fight != null) {
                    fight.cancel();
                    fight = null;
                }
                if (child != null) {
                    child.cancel();
                    child = null;
                }
                if (step != null) { // interrupted by a player: it does not count
                    step.tries = Math.max(0, step.tries - 1);
                    step = null;
                }
                save();
            }

            @Override
            public String progress() {
                String deep = child == null ? "" : child.progress();
                return (step != null ? Tools.cut(step.text, 80) : part.isEmpty() ? "resting" : part) + (deep.isEmpty() ? "" : ": " + deep);
            }
        };
    }
}
