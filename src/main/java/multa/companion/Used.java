package multa.companion;

import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Every block it has ever opened or used, and what for: chests, furnaces, anvils, terminals and machines of mods.
 * It writes this down by itself, so the more it is asked to do, the more it knows. What lies in a chest is in Chests.
 */
final class Used {
    static final class Place {
        String block = "", sign = "", note = "";
        /** What kind of window it has, and whether one can craft in it. */
        String window = "";
        boolean grid;
        int times;
        /** The real time, because the time of the world can be set back. */
        long last;
        /** What it did there, the newest last, each only once. */
        List<String> deeds = new ArrayList<>();
    }

    private static final int MOST = 500;

    private Used() {}

    static Map<String, Place> load(String file) {
        Map<String, Place> m = Settings.read(file, new TypeToken<LinkedHashMap<String, Place>>() {}.getType());
        return m == null ? new LinkedHashMap<>() : m;
    }

    static void save() {
        Settings.write(Settings.dir.resolve(Multa.cur.usedFile()), Settings.GSON.toJson(all()));
    }

    private static Map<String, Place> all() {
        return Multa.cur.used;
    }

    private static String here() {
        return Guard.dimension(Acts.level()) + " ";
    }

    /** The tool at work and the word that says what about, for example "craft iron_pickaxe". */
    static void doing(String tool, JsonObject a) {
        if (tool.matches("chests|inventories|sort_chests|look|view|mark|map|window|repeat|close_window|say|wait")) {
            Multa.cur.doing = ""; // looking alone is nothing to remember
            return;
        }
        Multa.cur.doing = Stream.of("item", "goal", "name", "find", "shape")
                .filter(k -> a.has(k) && a.get(k).isJsonPrimitive())
                .findFirst()
                .map(k -> tool + " " + Tools.cut(a.get(k).getAsString(), 50))
                .orElse(tool);
    }

    /** It has just opened or used this block. */
    static void touch(BlockPos at) {
        BlockPos p = Chests.one(at);
        BlockState s = Acts.level().getBlockState(p);
        if (s.isAir() || s.getBlock() instanceof net.minecraft.world.level.block.DoorBlock) {
            return;
        }
        Place u = all().computeIfAbsent(here() + Things.at(p), k -> new Place());
        if (!u.block.isEmpty() && !u.block.equals(Things.id(s))) { // something else stands there now
            u.deeds.clear();
            u.note = u.window = "";
            u.times = 0;
        }
        u.block = Things.id(s);
        u.sign = Chests.label(p);
        u.times++;
        u.last = System.currentTimeMillis();
        var menu = Acts.me().containerMenu;
        if (menu != Acts.me().inventoryMenu) {
            try {
                u.window = Things.name(net.minecraft.core.registries.BuiltInRegistries.MENU.getKey(menu.getType()));
            } catch (UnsupportedOperationException e) { // some windows have no kind
                u.window = "";
            }
            List<net.minecraft.world.inventory.Slot> nine = Net.grid(menu); // three rows of a chest look the same
            u.grid = !nine.isEmpty() && (Net.open() != null || nine.getFirst().container instanceof net.minecraft.world.inventory.CraftingContainer);
        }
        if (!Multa.cur.doing.isEmpty()) {
            u.deeds.remove(Multa.cur.doing);
            u.deeds.add(Multa.cur.doing);
            while (u.deeds.size() > 6) {
                u.deeds.removeFirst();
            }
        }
        while (all().size() > MOST) {
            all().entrySet().stream()
                    .filter(e -> e.getValue().note.isEmpty())
                    .min(Comparator.comparingLong(e -> e.getValue().last))
                    .map(Map.Entry::getKey)
                    .ifPresentOrElse(all()::remove, () -> all().remove(all().keySet().iterator().next()));
        }
    }

    /** A word of its own about a block, for example how a machine is used. */
    static String note(BlockPos at, String text) {
        BlockPos p = Chests.one(at);
        if (Acts.level().isLoaded(p) && Acts.level().getBlockState(p).isAir()) {
            return Job.FAILED + "there is nothing at " + Things.at(p);
        }
        Place u = all().computeIfAbsent(here() + Things.at(p), k -> new Place());
        if (u.block.isEmpty() && Acts.level().isLoaded(p)) {
            u.block = Things.id(Acts.level().getBlockState(p));
        }
        u.note = Tools.cut(text.trim(), 200);
        u.last = System.currentTimeMillis();
        save();
        return "ok: noted at the " + u.block + " at " + Things.at(p) + ": " + u.note;
    }

    /** What was taken down meanwhile is forgotten, but only where the land is loaded and one can be sure. */
    private static void tidy() {
        Chests.tidy();
        all().keySet().removeIf(k -> {
            BlockPos p = k.startsWith(here()) ? Things.pos(k.substring(here().length())) : null;
            return p != null && Acts.level().isLoaded(p) && Acts.level().getBlockState(p).isAir();
        });
    }

    private static String ago(long time) {
        long minutes = (System.currentTimeMillis() - time) / 60_000;
        return minutes < 2 ? "just now" : minutes < 120 ? minutes + " minutes ago" : minutes < 2880 ? minutes / 60 + " hours ago" : minutes / 1440 + " days ago";
    }

    private static String about(Place u) {
        return (u.sign.isEmpty() ? "" : " with the sign \"" + u.sign + "\"")
                + (u.note.isEmpty() ? "" : "; " + u.note)
                + (u.grid ? "; one can craft in it" : "")
                + (u.deeds.isEmpty() ? "" : "; I did there: " + String.join(", ", u.deeds.reversed()))
                + (u.times == 0 ? "" : "; used " + u.times + " times, " + ago(u.last));
    }

    /** All it knows, nearest first; also containers in sight that it has never opened. */
    static String list(String find) {
        tidy();
        BlockPos me = Works.here();
        record Line(double far, String text, String words) {}
        List<Line> out = new ArrayList<>();
        Map<String, BlockPos> open = new HashMap<>();
        Chests.known(p -> true, 0).forEach(k -> open.put(here() + k, Things.pos(k)));
        Chests.around(me, 48).forEach(p -> open.put(here() + Things.at(p), p));
        Map<String, Place> places = new LinkedHashMap<>(all());
        open.keySet().forEach(k -> places.putIfAbsent(k, new Place()));
        int elsewhere = 0;
        for (var e : places.entrySet()) {
            Place u = e.getValue();
            String at = e.getKey().substring(e.getKey().indexOf(' ') + 1), text, words = "";
            BlockPos p = Things.pos(at);
            boolean near = e.getKey().startsWith(here());
            if (near && open.containsKey(e.getKey())) {
                boolean loaded = Acts.level().isLoaded(p);
                Chests.Seen s = Chests.seen(p);
                text = loaded ? Chests.describe(p) : (u.block.isEmpty() ? "chest" : u.block) + " at " + at + ": " + (s == null ? "not opened yet" : Tools.cut(Things.list(s.items), 300) + Chests.ago(s));
                words = s == null ? "" : String.join(" ", s.items.keySet());
                text = Tools.cut(text, 420) + about(u).replace(" with the sign \"" + u.sign + "\"", "");
            } else {
                text = u.block + " at " + at + (near ? "" : " in " + e.getKey().substring(0, e.getKey().indexOf(' ')).replace("minecraft:", "")) + about(u);
            }
            elsewhere += near ? 0 : 1;
            out.add(new Line(near ? Math.sqrt(p.distSqr(me)) : 1e6 + out.size(), text, (text + " " + words).toLowerCase()));
        }
        List<String> wish = Stream.of(find.toLowerCase().split("[\\s,]+")).filter(w -> !w.isEmpty()).toList();
        List<Line> fit = out.stream()
                .filter(l -> wish.stream().allMatch(w -> l.words.contains(w) || l.words.contains(w.replaceFirst("s$", ""))))
                .sorted(Comparator.comparingDouble(Line::far))
                .toList();
        if (fit.isEmpty()) {
            return Job.FAILED + (out.isEmpty() ? "you have not opened or used any block yet, and see no chest within 48 blocks" : "none of the " + out.size() + " you know fits \"" + find + "\"")
                    + "; refresh=true looks into all chests around";
        }
        StringBuilder text = new StringBuilder("ok: " + fit.size() + (wish.isEmpty() ? "" : " of " + out.size()) + " known" + (elsewhere > 0 ? ", " + elsewhere + " of all in other dimensions" : "") + ", nearest first");
        for (Line l : fit) {
            if (text.length() + l.text.length() > 6000) {
                text.append("\n... and more; name a word in find to see fewer");
                break;
            }
            text.append('\n').append(l.far < 1e6 ? Math.round(l.far) + " blocks away: " : "").append(l.text);
        }
        return text.toString();
    }

    /** For the start of a conversation: what it uses most, short. */
    static String line() {
        List<String> out = all().entrySet().stream()
                .filter(e -> e.getKey().startsWith(here()) && !e.getValue().block.isEmpty() && (!e.getValue().deeds.isEmpty() || !e.getValue().note.isEmpty()))
                .sorted(Comparator.comparingInt((Map.Entry<String, Place> e) -> -e.getValue().times - (e.getValue().note.isEmpty() ? 0 : 1000)))
                .limit(10)
                .map(e -> e.getValue().block + " at " + e.getKey().substring(here().length())
                        + (e.getValue().note.isEmpty() ? " (" + e.getValue().deeds.getLast() + ")" : ": " + Tools.cut(e.getValue().note, 80)))
                .toList();
        return out.isEmpty() ? "" : String.join("; ", out) + (all().size() > out.size() ? "; " + all().size() + " in all" : "");
    }
}
