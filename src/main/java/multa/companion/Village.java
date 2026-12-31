package multa.companion;

import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Multas that live at the same place. Who belongs to it follows from where they live, so nothing has to be joined or left. They share
 * what lies in the chests they put up, their drawings and what they agreed on; several can build the same drawing at once.
 */
final class Village {
    static final class Note {
        long day;
        String who = "", text = "", at = "", dimension = "";
    }

    private static final String FILE = "village.json";
    private static final int WIDE = 96;
    private static List<Note> notes = new ArrayList<>();
    /** What stands or is being built, for each multa, so that nobody takes the house of another apart. */
    private static final Map<Integer, Map<String, LongOpenHashSet>> WALLS = new HashMap<>();
    private static long counted = -1;

    private Village() {}

    static void open() {
        List<Note> l = Settings.read(FILE, new TypeToken<ArrayList<Note>>() {}.getType());
        notes = l == null ? new ArrayList<>() : l;
        List<Find> k = Settings.read(FINDS, new TypeToken<ArrayList<Find>>() {}.getType());
        finds = k == null ? new ArrayList<>() : k;
        WALLS.clear();
        CLAIMS.clear();
        counted = -1;
    }

    /** The others that live where this one lives. Also those that are away on a walk, but not those that have left the game. */
    static List<Multa> fellows() {
        Multa me = Multa.cur;
        if (me == null || !me.brain.living()) {
            return List.of();
        }
        BlockPos b = Things.pos(me.life.at);
        return Multa.here().stream()
                .filter(m -> m != me && m.brain.living() && m.life.dimension.equals(me.life.dimension) && Things.pos(m.life.at).closerThan(b, WIDE))
                .toList();
    }

    // ---- what they have found

    /** What one of them has seen on its way, for all who live there: villages, portals, ores in the open, animals. */
    static final class Find {
        String what = "", at = "", dimension = "", who = "";
        long day;
    }

    private static final String FINDS = "finds.json";
    private static List<Find> finds = new ArrayList<>();

    /** Worth telling: each kind once within 48 blocks. Chests are left out, they may be somebody's. */
    static void found(Map<String, BlockPos> seen) {
        if (!Multa.cur.brain.living()) {
            return;
        }
        String d = Guard.dimension(Acts.level());
        boolean any = false;
        for (Map.Entry<String, BlockPos> e : seen.entrySet()) {
            String what = e.getKey().replace("deepslate_", "");
            if (!what.matches("bell|.*spawner|vault|nether_portal|lava|pumpkin|melon|sugar_cane|bee_nest|(diamond|gold|iron|coal|emerald|lapis|copper)_ore|sheep|cow|pig|chicken|horse|villager|budding_amethyst|sweet_berry_bush|cocoa")
                    || finds.stream().anyMatch(f -> f.what.equals(what) && f.dimension.equals(d) && Things.pos(f.at).closerThan(e.getValue(), 48))) {
                continue;
            }
            Find n = new Find();
            n.what = what;
            n.at = Things.at(e.getValue());
            n.dimension = d;
            n.who = Multa.cur.name();
            n.day = Life.today();
            finds.add(n);
            any = true;
        }
        while (finds.size() > 300) {
            finds.removeFirst();
        }
        if (any) {
            Settings.write(Settings.dir.resolve(FINDS), Settings.GSON.toJson(finds));
        }
    }

    /** What is known around its place, the nearest of each kind first. */
    static String known() {
        BlockPos b = Things.pos(Multa.cur.life.at);
        List<String> near = finds.stream().filter(f -> f.dimension.equals(Multa.cur.life.dimension) && Things.pos(f.at).closerThan(b, 600))
                .sorted(java.util.Comparator.comparingDouble(f -> Things.pos(f.at).distSqr(b)))
                .collect(java.util.stream.Collectors.toMap(f -> f.what, f -> f, (x, y) -> x, java.util.LinkedHashMap::new)).values().stream().limit(12)
                .map(f -> f.what + " at " + f.at + (f.who.equals(Multa.cur.name()) ? "" : " (" + f.who + ")")).toList();
        return near.isEmpty() ? "" : "Found around here: " + String.join("; ", near) + ".";
    }

    /** All others with a life of their own, wherever that is: the direction and how far. */
    static String neighbours() {
        Multa me = Multa.cur;
        BlockPos b = Things.pos(me.life.at);
        List<String> out = Multa.here().stream().filter(m -> m != me && m.brain.living() && m.life.dimension.equals(me.life.dimension) && !Things.pos(m.life.at).closerThan(b, WIDE))
                .map(m -> m.name() + " lives " + Math.round(Math.sqrt(Things.pos(m.life.at).distSqr(b))) + " blocks " + Bond.way(b, Things.pos(m.life.at)) + " (" + m.life.at + ")").toList();
        return String.join("; ", out);
    }

    // ---- what they agreed on

    static void agree(String text) {
        String t = Tools.cut(text.trim().replaceAll("\\s+", " "), 160);
        if (t.isEmpty() || !Multa.cur.brain.living() || notes.stream().anyMatch(n -> n.text.equalsIgnoreCase(t))) {
            return;
        }
        Note n = new Note();
        n.day = Life.today();
        n.who = Multa.cur.name();
        n.text = t;
        n.at = Multa.cur.life.at;
        n.dimension = Multa.cur.life.dimension;
        notes.add(n);
        while (notes.size() > 200) {
            notes.removeFirst();
        }
        Settings.write(Settings.dir.resolve(FILE), Settings.GSON.toJson(notes));
    }

    private static List<Note> agreed() {
        Multa me = Multa.cur;
        return notes.stream().filter(n -> n.dimension.equals(me.life.dimension) && Things.pos(n.at).closerThan(Things.pos(me.life.at), WIDE)).toList();
    }

    /** For its plans and its talks; empty when it lives alone. */
    static String line() {
        List<Multa> with = fellows();
        if (with.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder("You live here together with ");
        out.append(String.join("; ", with.stream().map(m -> {
            String open = String.join(", ", m.brain.designs.stream().filter(d -> !d.at.isEmpty() && d.dimension.equals(m.life.dimension) && Things.pos(d.at).closerThan(Things.pos(m.life.at), 160))
                    .map(d -> d.name + (Life.done(d) ? " (stands at " : " (unfinished, at ") + d.at + ")").toList());
            return m.name() + " (now: " + Tools.cut(m.brain.doing(), 110) + (m.life.dream.isEmpty() ? "" : "; dreams of " + Tools.cut(m.life.dream, 90)) + (open.isEmpty() ? "" : "; buildings: " + Tools.cut(open, 220)) + ")";
        }).toList())).append(". Your chests are shared.");
        List<Note> a = agreed();
        if (!a.isEmpty()) {
            out.append(" You have agreed: ").append(String.join("; ", a.stream().skip(Math.max(0, a.size() - 10)).map(n -> n.text + " (" + n.who + ", day " + n.day + ")").toList())).append('.');
        }
        return out.toString();
    }

    // ---- chests

    /** What one of them sees in a chest of theirs, all of them know. */
    static void saw(BlockPos p, String key, Chests.Seen seen) {
        if (Guard.own(Acts.level(), p)) {
            fellows().forEach(m -> m.chests.put(key, seen));
        }
    }

    // ---- drawings and building

    /** A drawing of another one: of the same village, or of the same player. */
    static Design drawing(String name) {
        Multa me = Multa.cur;
        List<Multa> with = fellows();
        for (Multa m : Multa.here()) {
            if (m != me && (with.contains(m) || m.is.player.equals(me.is.player))) {
                for (Design d : m.brain.designs) {
                    if (d.name.equals(name)) {
                        return Settings.GSON.fromJson(Settings.GSON.toJson(d), Design.class);
                    }
                }
            }
        }
        return null;
    }

    static boolean twins(Design a, Design b) {
        return a.name.equals(b.name) && a.parts.equals(b.parts) && a.copied.equals(b.copied);
    }

    private record Claim(Multa who, Design what, long time) {}

    private static final List<Claim> CLAIMS = new ArrayList<>();

    /** It begins to build this here. */
    static void begins(Design d) {
        long now = Acts.level().getGameTime();
        CLAIMS.removeIf(c -> c.who == Multa.cur && c.what.name.equals(d.name) || now - c.time > 72000);
        counted = -1;
        CLAIMS.add(new Claim(Multa.cur, Settings.GSON.fromJson(Settings.GSON.toJson(d), Design.class), now));
    }

    /** Somebody else has begun with exactly this drawing and is not done: then it is the same building, and they share the work. */
    static boolean join(Design d, String here) {
        for (Claim c : CLAIMS) {
            Design o = c.what;
            if (c.who != Multa.cur && c.who.body != null && twins(d, o) && o.dimension.equals(here) && Things.pos(o.at).closerThan(Acts.me().blockPosition(), 300)
                    && (c.who.site != null && c.who.site.key.equals(key(o)) || !Life.done(o))) {
                d.at = o.at;
                d.turn = o.turn;
                d.mirror = o.mirror;
                d.dimension = o.dimension;
                d.materials = new java.util.TreeMap<>(o.materials);
                return true;
            }
        }
        return false;
    }

    /** The one who shares the work out says where: whoever only got the name of the drawing waits for that, a minute at most. */
    static Job waits(Design d, JsonObject a) {
        Multa lead = Multa.cur.brain.lead;
        Multa.cur.brain.lead = null;
        if (lead == null || lead == Multa.cur || lead.body == null || !d.at.isEmpty()) {
            return null;
        }
        String here = Guard.dimension(Acts.level());
        return Tools.then(new Job() {
            private int time;

            @Override
            public String tick() {
                Design now = Plans.find(d.name);
                return time++ % 20 == 0 && now != null && join(now, here) || time > 1200 || !lead.brain.busy() ? "ok" : null;
            }

            @Override
            public String progress() {
                return "waiting until " + lead.name() + " has chosen the place";
            }
        }, () -> Plans.build(a));
    }

    static String key(Design d) {
        return d.name + " at " + d.at + " " + d.turn;
    }

    /** The others that build the same thing right now. */
    static List<Multa> builders(Builder.Site site) {
        return Multa.here().stream().filter(m -> m != Multa.cur && m.site != null && !m.body.isDeadOrDying() && !site.key.isEmpty() && m.site.key.equals(site.key) && m.site.dimension.equals(site.dimension)).toList();
    }

    /** Is one of the others at this block just now? */
    static boolean taken(List<Multa> others, BlockPos p) {
        for (Multa m : others) {
            if (p.equals(m.site.target) && m.body.tickCount - m.site.since < 400) {
                return true;
            }
        }
        return false;
    }

    /** Why a block belongs to a building of another multa, or null. */
    static String others(Level level, BlockPos p) {
        Multa me = Multa.cur;
        if (me == null || Multa.ALL.size() < 2) {
            return null;
        }
        long now = level.getGameTime();
        if (counted < 0 || Math.abs(now - counted) > 200) {
            counted = now;
            count();
        }
        String d = Guard.dimension(level);
        for (Multa m : Multa.ALL) {
            if (m == me || m.site != null && me.site != null && m.site.key.equals(me.site.key) || !joining.isEmpty() && m.brain.designs.stream().anyMatch(o -> key(o).equals(joining))) {
                continue;
            }
            var all = WALLS.getOrDefault(m.is.number, Map.of()).get(d);
            if (all != null && all.contains(p.asLong())) {
                return "it belongs to a building of " + m.name();
            }
        }
        return null;
    }

    /** The building it is about to help with; what stands in its way is not somebody else's then. */
    static String joining = "";

    private static int drawn;

    private static void count() {
        int now = 1; // the drawings change seldom, and to lay them all out again takes a while
        for (Multa m : Multa.ALL) {
            now = now * 31 + m.is.number;
            for (Design d : m.brain.designs) {
                now = java.util.Objects.hash(now, d.name, d.at, d.turn, d.dimension, d.mirror, d.parts, d.copied.size(), d.materials);
            }
        }
        if (now == drawn && !WALLS.isEmpty()) {
            return;
        }
        drawn = now;
        WALLS.clear();
        for (Multa m : Multa.ALL) {
            Map<String, LongOpenHashSet> out = new HashMap<>();
            for (Design d : m.brain.designs) {
                if (d.at.isEmpty()) {
                    continue;
                }
                try {
                    LongOpenHashSet set = out.computeIfAbsent(d.dimension, k -> new LongOpenHashSet());
                    for (Map.Entry<BlockPos, BlockState> e : Builder.place(Plans.cells(d), Things.pos(d.at), d.turn, false).entrySet()) {
                        if (!e.getValue().isAir()) {
                            set.add(e.getKey().asLong());
                        }
                    }
                } catch (RuntimeException x) {
                    Companion.LOG.debug("a drawing that cannot be placed any more", x);
                }
            }
            if (!out.isEmpty()) {
                WALLS.put(m.is.number, out);
            }
        }
    }

    /** For a new road, by column: how high one stands on a road or level ground that is there or planned, or null where a house or a rail is in the way. */
    static Map<Long, Integer> paved() {
        Map<Long, Integer> out = new HashMap<>();
        String here = Guard.dimension(Acts.level());
        BlockPos me = Acts.me().blockPosition();
        for (Design d : plots()) {
            if (d.at.isEmpty() || !d.dimension.equals(here) || !Things.pos(d.at).closerThan(me, 400)) {
                continue;
            }
            try {
                Map<Long, Integer> top = new HashMap<>();
                java.util.Set<Long> shut = new java.util.HashSet<>();
                for (Map.Entry<BlockPos, BlockState> e : Builder.place(Plans.cells(d), Things.pos(d.at), d.turn, false).entrySet()) {
                    BlockState s = e.getValue();
                    if (s.isAir()) {
                        continue;
                    }
                    long k = BlockPos.asLong(e.getKey().getX(), 0, e.getKey().getZ());
                    if (!d.land || !s.isCollisionShapeFullBlock(Acts.level(), e.getKey())) {
                        shut.add(k);
                    }
                    top.merge(k, e.getKey().getY() + 1, Math::max);
                }
                top.forEach((k, y) -> {
                    if (shut.contains(k)) {
                        out.put(k, null);
                    } else {
                        out.putIfAbsent(k, y);
                    }
                });
            } catch (RuntimeException x) {
                Companion.LOG.debug("a drawing that cannot be placed any more", x);
            }
        }
        return out;
    }

    /** Where the others have built or are about to: no ground for a new house. */
    static List<Design> plots() {
        List<Design> out = new ArrayList<>();
        for (Multa m : Multa.ALL) {
            out.addAll(m.brain.designs);
        }
        return out;
    }
}
