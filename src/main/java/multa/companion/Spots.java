package multa.companion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * What a multa knows about its named places. Chests it has opened and traders whose offers it has read belong to the nearest place by themselves;
 * everything else is written down, changed and removed by the model.
 */
final class Spots {
    private Spots() {}

    static final class Spot {
        String place = "", name = "", at = "", dimension = "", what = "";
        /** A trader walks about: then this one is looked for, and "at" is only where it was last. */
        String trader = "";

        String line() {
            return name + " at " + at + (trader.isEmpty() ? "" : " (a villager, walks about)") + (what.isEmpty() ? "" : ": " + what);
        }
    }

    private static List<Spot> all() {
        return Multa.cur.brain.spots;
    }

    private static String here() {
        return Guard.dimension(Acts.level());
    }

    /** The named place that a position belongs to, or an empty text. */
    static String placeOf(BlockPos p, String dimension) {
        return Settings.world.places().entrySet().stream()
                .filter(e -> e.getValue().dimension.equals(dimension))
                .filter(e -> Math.sqrt(p.distSqr(middle(e.getValue()))) <= Math.max(64, e.getValue().radius))
                .min(Comparator.comparingDouble(e -> p.distSqr(middle(e.getValue()))))
                .map(java.util.Map.Entry::getKey)
                .orElse("");
    }

    private static BlockPos middle(Settings.Place p) {
        return new BlockPos(p.x, p.y, p.z);
    }

    /** The name as it is written in the list, or null. */
    private static String known(String wish) {
        String w = Things.clean(wish).equals("home") && !Multa.cur.is.home.isEmpty() ? Settings.name(Multa.cur.is.home) : wish;
        return Settings.world.places().keySet().stream().filter(k -> Things.clean(k).equals(Things.clean(w))).findFirst().orElse(null);
    }

    static String add(String place, String name, String at, String what) {
        if (name.isBlank()) {
            return Job.FAILED + "it needs a name";
        }
        Spot s = all().stream().filter(x -> Things.clean(x.name).equals(Things.clean(name)) && x.dimension.equals(here())).findFirst().orElse(null);
        boolean fresh = s == null;
        BlockPos p = null;
        String trader = null;
        if (at.matches("\\s*-?[\\d.]+([ ,]+-?[\\d.]+){2}\\s*")) {
            p = Things.pos(at);
            Market.Seller m = Market.find(name); // a villager written down by its position is still that villager
            trader = m != null && Things.pos(m.at).closerThan(p, 10) ? m.id : "";
        } else if (!at.isBlank() && !at.equalsIgnoreCase("here")) {
            Market.Seller m = Market.find(at);
            if (m == null) {
                return Job.FAILED + "at must be \"x y z\", empty for where you stand, or words from the offers of a trader you have read";
            }
            p = Things.pos(m.at);
            trader = m.id;
        } else if (fresh || at.equalsIgnoreCase("here")) {
            p = Works.here();
            trader = "";
        }
        if (fresh) {
            s = new Spot();
            s.name = name.trim();
            s.dimension = here();
            all().add(s);
            while (all().size() > 100) {
                all().removeFirst();
            }
        }
        if (p != null) {
            s.at = Things.at(p);
            s.trader = trader;
        }
        if (!what.isBlank()) {
            s.what = Tools.cut(what.trim(), 200);
        }
        String in = place.isBlank() ? null : known(place);
        if (!place.isBlank() && in == null) {
            if (fresh) {
                all().remove(s);
            }
            return Job.FAILED + "there is no place called " + place + "; you know " + String.join(", ", Settings.world.places().keySet());
        }
        s.place = in != null ? in : placeOf(Things.pos(s.at), s.dimension);
        Multa.cur.brain.save();
        return "ok: " + (fresh ? "remembered" : "changed") + (s.place.isEmpty() ? "" : " for " + s.place) + ": " + s.line() + ". go_to finds it by this name";
    }

    /** How far its home is, when that is out of sight: an empty text at home. */
    static String away() {
        BlockPos me = Works.here();
        return Settings.world.places().entrySet().stream()
                .filter(e -> e.getValue().dimension.equals(here()) && !e.getKey().contains("mine") && !middle(e.getValue()).closerThan(me, 40))
                .filter(e -> Settings.world.places().values().stream().noneMatch(o -> o.dimension.equals(here()) && middle(o).closerThan(me, 40)))
                .min(Comparator.comparingDouble(e -> me.distSqr(middle(e.getValue()))))
                .map(e -> Math.round(Math.sqrt(me.distSqr(middle(e.getValue())))) + " blocks away from " + e.getKey() + ": go_to there first if that is where it should be").orElse("");
    }

    /** What it was told about a chest, in words. */
    static String about(BlockPos chest) {
        String at = Things.at(chest);
        return String.join(" ", all().stream().filter(s -> s.at.equals(at) && s.dimension.equals(here())).map(s -> s.name + " " + s.what).toList());
    }

    /** What belongs into a chest, from an order to sort. */
    static void chest(BlockPos at, String items) {
        all().removeIf(s -> s.at.equals(Things.at(at)) && s.dimension.equals(here()) && s.name.startsWith("chest for "));
        add("", "chest for " + items.trim() + " " + Things.at(at), Things.at(at), "here belongs: " + items.trim());
    }

    static String remove(String name) {
        boolean gone = all().removeIf(x -> Things.clean(x.name).equals(Things.clean(name)));
        Multa.cur.brain.save();
        return gone ? "ok: " + name + " is off the list" : Job.FAILED + "nothing on the list is called " + name;
    }

    /** Everything about one place, or about all. */
    static String read(String place) {
        String only = place.isBlank() ? null : known(place);
        if (!place.isBlank() && only == null) {
            return Job.FAILED + "there is no place called " + place + "; you know " + String.join(", ", Settings.world.places().keySet());
        }
        StringBuilder out = new StringBuilder("ok: ");
        List<String> names = new ArrayList<>(only != null ? List.of(only) : Settings.world.places().keySet());
        if (only == null) {
            names.add("");
        }
        for (String n : names) {
            String t = about(n, false);
            if (!t.isEmpty() || only != null) {
                out.append(n.isEmpty() ? "elsewhere" : n).append(": ").append(t.isEmpty() ? "nothing yet" : t).append('\n');
            }
        }
        return out.length() < 5 ? "ok: nothing remembered yet" : Tools.cut(out.toString().trim(), 5000);
    }

    private static String about(String place, boolean brief) {
        List<String> out = new ArrayList<>();
        List<String> own = all().stream().filter(s -> s.place.equals(place)).map(Spot::line).toList();
        if (!own.isEmpty()) {
            out.add("spots: " + String.join("; ", own));
        }
        List<Market.Seller> traders = Multa.cur.brain.sellers.stream().filter(s -> placeOf(Things.pos(s.at), s.dimension).equals(place)).toList();
        if (!traders.isEmpty()) {
            out.add("traders: " + String.join("; ", traders.stream().map(brief ? Market.Seller::brief : Market.Seller::line).toList()));
        }
        List<String> chests = Chests.known(p -> placeOf(p, here()).equals(place), brief ? 0 : 160);
        if (!chests.isEmpty()) {
            out.add(brief ? chests.size() + " chests you have opened" : "chests: " + String.join("; ", chests));
        }
        return String.join(". ", out);
    }

    /** For the start of a conversation: short, it is read again with every step. */
    static String line() {
        List<String> out = new ArrayList<>();
        Settings.world.places().forEach((n, p) -> {
            String t = p.dimension.equals(here()) ? about(n, true) : "";
            if (!t.isEmpty()) {
                out.add(n + ": " + t);
            }
        });
        String rest = about("", true);
        if (!rest.isEmpty()) {
            out.add("elsewhere: " + rest);
        }
        return Tools.cut(String.join("\n", out), 1800);
    }

    /** The way to a spot or a trader by its name, or null if none fits. */
    static Job way(String wish) {
        String w = wish.replaceFirst("^[^:]*:\\s*", "");
        List<String> words = Market.words(w);
        if (words.isEmpty()) {
            return null;
        }
        Spot s = all().stream().filter(x -> x.dimension.equals(here())).filter(x -> Things.clean(x.name).equals(Things.clean(w))).findFirst()
                .orElseGet(() -> all().stream().filter(x -> x.dimension.equals(here())).filter(x -> Market.fits(x.name, words)).findFirst().orElse(null));
        if (s != null && s.trader.isEmpty()) {
            return Trail.travel(Things.pos(s.at), 2.5, false);
        }
        Market.Seller m = s != null ? Multa.cur.brain.sellers.stream().filter(x -> x.id.equals(s.trader)).findFirst().orElse(null) : Market.find(w);
        return m == null ? s == null ? null : Trail.travel(Things.pos(s.at), 2.5, false) : to(m);
    }

    /** To the villager itself, wherever it has walked; from afar first to where it was. */
    static Job to(Market.Seller m) {
        LivingEntity near = entity(m.id);
        if (near != null && near.distanceTo(Acts.me()) < 40) {
            return arrive(near, m);
        }
        java.util.function.Supplier<Job> there = () -> {
            LivingEntity e = entity(m.id);
            return e == null ? Tools.now(Job.FAILED + "the " + m.job + " is not where it was, at " + m.at + "; it may have died or been moved") : arrive(e, m);
        };
        return Tools.then(Trail.travel(near != null ? near.blockPosition() : Things.pos(m.at), 4, false), there, r -> there.get());
    }

    private static Job arrive(LivingEntity e, Market.Seller m) {
        return Tools.then(Market.after(e, 600), () -> {
            m.at = Things.at(e.blockPosition());
            return Tools.now("ok: beside the " + m.job + " at " + m.at + (e.isSleeping() ? "; it is asleep and trades only by day" : ""));
        });
    }

    /** It should be close by, and is not: dead or taken away. Another one may have the same offers. */
    static boolean gone(Market.Seller m) {
        return Things.pos(m.at).closerThan(Acts.me().blockPosition(), 40) && Acts.level().isLoaded(Things.pos(m.at)) && entity(m.id) == null;
    }

    private static LivingEntity entity(String id) {
        try {
            Entity e = Acts.level().getEntity(UUID.fromString(id));
            return e instanceof LivingEntity l && l.isAlive() ? l : null;
        } catch (IllegalArgumentException x) {
            return null;
        }
    }
}
