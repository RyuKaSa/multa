package multa.companion;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.ObjDoubleConsumer;
import java.util.function.ToDoubleFunction;

/** What can be set: settings for the whole game in config/multa, places and companions inside the world they belong to. */
final class Settings {
    static final Path CONFIG = Platform.config().resolve("multa");
    /** The folder "multa" in the open world. */
    static Path dir;

    static final Gson GSON =
            new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    static final class Place {
        String dimension = "minecraft:overworld";
        int x, y, z;
        /** Nothing closer than this is broken unless a player asks for it. */
        int radius;
        /** The number of the multa that keeps it for itself; 0: everybody may know it. */
        int owner;

        /** All multas leave it alone, but only its owner knows the name and where it is. */
        boolean known() {
            return owner == 0 || Multa.cur != null && Multa.cur.is.number == owner;
        }
    }

    static final class World {
        /** The places with more than 50 blocks have been brought down to that once. */
        boolean closer;
        /** Numbers are never used twice. */
        int next = 1;

        Map<String, Place> places = new TreeMap<>();
        List<Multa.Saved> multas = new ArrayList<>();

        /** The places this multa may know, by the name it uses. */
        Map<String, Place> places() {
            Map<String, Place> out = new TreeMap<>();
            places.forEach((k, p) -> {
                if (p.known()) {
                    out.put(name(k), p);
                }
            });
            return out;
        }
    }

    /** Two multas may both have a "farm": the private ones are kept as "#3 farm". */
    static String name(String key) {
        return key.replaceFirst("^#\\d+ ", "");
    }

    static String key(String name) {
        return "#" + Multa.cur.is.number + " " + name;
    }

    /** Who may change settings. Empty: the host of a solo world, and all operators of a server. */
    List<String> admins = new ArrayList<>();

    String url = "https://openrouter.ai/api/v1";
    String model = "deepseek/deepseek-v4.1-flash-1214";
    /** 0: ask the provider. */
    int context;

    int level = 1;
    double dollarsPerDay = 0.20, dollarsPerMonth = 1.00;
    List<String> board = new ArrayList<>();
    /** The player who gave the shared key; empty if it was put there by hand. */
    String sharedBy = "";
    /** What the private key of a player may spend a day, where they changed it. */
    Map<String, Double> limits = new TreeMap<>();

    double limit(UUID player) {
        return limits.getOrDefault(player.toString(), 0.20);
    }

    // the rules, see RULES
    /** The radius of 100 blocks has been brought down to 50 here. */
    boolean closer;
    /** May a multa hit players and other multas, if it wants to? */
    boolean hits = true;
    /** So many days without its boss, and a companion is a villager again; 0: never. */
    double bossDays = 7;
    /** Land around each multa, in chunks: what is running and what is loaded; 0 = as around a player. */
    int runs = 4, sees = 8;
    int radius = 50, together = 5, steps = 60, weak = 7, guardRange = 16, pickup = 3, askFood = 10, fire = 16;
    int back = 2;
    /** How often a day the model is asked for its own life. */
    int thoughts = 40;
    /** How many multas a player may have, by name in small letters; others: one, admins as many as there may be together. */
    Map<String, Integer> allow = new TreeMap<>();
    /** How many talks a day each one begins; below 0: as the money allows. */
    double talks = -1;
    boolean plan = true, asked = true, lights = true, share, stay, bell = true, command = true;
    double dollarsPerPlayer;

    record Rule(
            String name,
            String about,
            double least,
            double most,
            ToDoubleFunction<Settings> get,
            ObjDoubleConsumer<Settings> set) {
        boolean onOff() {
            return least == 0 && most == 1;
        }

        String value() {
            double v = get.applyAsDouble(now);
            return onOff() ? v > 0 ? "on" : "off" : v == Math.rint(v) ? "" + (long) v : "" + v;
        }

        /** Null if it worked, otherwise what is allowed. */
        String change(String to) {
            double v;
            try {
                v = onOff()
                        ? switch (to.toLowerCase(Locale.ROOT)) {
                            case "on", "true", "yes", "1" -> 1;
                            case "off", "false", "no", "0" -> 0;
                            default -> -1;
                        }
                        : Double.parseDouble(to);
            } catch (NumberFormatException e) {
                v = Double.NaN;
            }
            if (!(v >= least && v <= most)) {
                return name + " can be " + (onOff() ? "on or off" : "from " + (long) least + " to " + (long) most);
            }
            set.accept(now, v);
            save();
            return null;
        }
    }

    static final List<Rule> RULES = List.of(
            new Rule(
                    "protect-radius",
                    "blocks protected around a new place or home; for one that exists: /multa place radius",
                    0,
                    1000,
                    s -> s.radius,
                    (s, v) -> s.radius = (int) v),
            new Rule(
                    "break-when-asked",
                    "a multa may break protected blocks if its player asks for it; never chests",
                    0,
                    1,
                    s -> s.asked ? 1 : 0,
                    (s, v) -> s.asked = v > 0),
            new Rule(
                    "hit-players",
                    "a multa may hit players and other multas if it decides to; by itself it never does",
                    0,
                    1,
                    s -> s.hits ? 1 : 0,
                    (s, v) -> s.hits = v > 0),
            new Rule(
                    "boss-days",
                    "after so many days without its boss a companion goes its own way as a villager; 0 = never",
                    0,
                    3650,
                    s -> s.bossDays,
                    (s, v) -> s.bossDays = v),
            new Rule(
                    "share",
                    "everybody may give tasks to every multa, not only to their own",
                    0,
                    1,
                    s -> s.share ? 1 : 0,
                    (s, v) -> s.share = v > 0),
            new Rule(
                    "lights",
                    "small lights show what a multa means: marks, plans, the block, chest or field it works on, and in flames what it cannot get to",
                    0,
                    1,
                    s -> s.lights ? 1 : 0,
                    (s, v) -> s.lights = v > 0),
            new Rule(
                    "stay",
                    "a multa stays when its player leaves the game",
                    0,
                    1,
                    s -> s.stay ? 1 : 0,
                    (s, v) -> s.stay = v > 0),
            new Rule(
                    "return-after-restart",
                    "with stay on: how many multas come back by themselves when the server starts; 0 = none",
                    0,
                    50,
                    s -> s.back,
                    (s, v) -> s.back = (int) v),
            new Rule(
                    "bell",
                    "the craftable multa bell calls a multa",
                    0,
                    1,
                    s -> s.bell ? 1 : 0,
                    (s, v) -> s.bell = v > 0),
            new Rule(
                    "spawn-command",
                    "everybody may use /multa spawn; if off, only admins, and the others need a bell",
                    0,
                    1,
                    s -> s.command ? 1 : 0,
                    (s, v) -> s.command = v > 0),
            new Rule("plan", "write a plan before longer tasks", 0, 1, s -> s.plan ? 1 : 0, (s, v) -> s.plan = v > 0),
            new Rule(
                    "life-thoughts",
                    "how often a day a multa that lives its own life may ask the model for a new plan; 0 = never, then it only does its daily work",
                    0,
                    500,
                    s -> s.thoughts,
                    (s, v) -> s.thoughts = (int) v),
            new Rule(
                    "talks",
                    "how likely each multa begins a talk with the others in a game day, 0 to 1; -1 = by itself, the more money is left the more",
                    -1,
                    1.0001,
                    s -> s.talks,
                    (s, v) -> s.talks = Math.min(1, v)),
            new Rule(
                    "together",
                    "how many multas may be in the world at once",
                    1,
                    50,
                    s -> s.together,
                    (s, v) -> s.together = (int) v),
            new Rule(
                    "steps",
                    "steps for one task before it asks whether to go on",
                    5,
                    1000,
                    s -> s.steps,
                    (s, v) -> s.steps = (int) v),
            new Rule(
                    "pickup-every",
                    "while mining, collect only after this many blocks",
                    1,
                    64,
                    s -> s.pickup,
                    (s, v) -> s.pickup = (int) v),
            new Rule(
                    "flee-health",
                    "stops fighting at this health (20 = full)",
                    0,
                    20,
                    s -> s.weak,
                    (s, v) -> s.weak = (int) v),
            new Rule(
                    "guard-range",
                    "how far it sees monsters while guarding",
                    4,
                    32,
                    s -> s.guardRange,
                    (s, v) -> s.guardRange = (int) v),
            new Rule("land-running", "chunks around each multa where creatures, crops and machines go on; 0 = as around a player. Less makes the server faster", 0, 32, s -> s.runs, (s, v) -> s.runs = (int) v),
            new Rule("land-loaded", "chunks around each multa that are loaded, which is how far it can see; 0 = as around a player", 0, 31, s -> s.sees, (s, v) -> s.sees = (int) v),
            new Rule(
                    "ask-food-minutes",
                    "asks for food at most this often; 0 = never",
                    0,
                    1000,
                    s -> s.askFood,
                    (s, v) -> s.askFood = (int) v),
            new Rule(
                    "fire-distance",
                    "no fire, lava or TNT this close to something a player built",
                    0,
                    32,
                    s -> s.fire,
                    (s, v) -> s.fire = (int) v),
            new Rule(
                    "dollars-per-player",
                    "most that one player's multa may spend a day; 0 = only the common budget. Private keys have their own limit",
                    0,
                    100,
                    s -> s.dollarsPerPlayer,
                    (s, v) -> s.dollarsPerPlayer = v));

    static Settings now = new Settings();
    static World world = new World();

    static void load() {
        try {
            Files.createDirectories(CONFIG);
            Path file = CONFIG.resolve("settings.json");
            if (Files.exists(file)) {
                now = GSON.fromJson(Files.readString(file), Settings.class);
                if (!now.closer) { // until 1.13 it was 100, which was too much
                    now.radius = Math.min(50, now.radius);
                    now.closer = true;
                }
            } else {
                now.closer = true;
                write(file, GSON.toJson(now));
            }
        } catch (IOException | JsonParseException e) {
            throw new IllegalStateException("config/multa/settings.json cannot be read", e);
        }
    }

    static void open(Path folder) {
        dir = folder;
        world = new World();
        try {
            Files.createDirectories(dir);
            backup();
            Path file = dir.resolve("world.json");
            if (Files.exists(file)) {
                world = GSON.fromJson(Files.readString(file), World.class);
                if (!world.closer) {
                    world.places.values().forEach(p -> p.radius = Math.min(50, p.radius));
                }
                world.multas.stream() // from before places were private
                        .filter(m -> world.places.get(m.home) instanceof Place p && p.owner == 0)
                        .forEach(m -> world.places.get(m.home).owner = m.number);
            }
            world.closer = true;
        } catch (IOException | JsonParseException e) {
            throw new IllegalStateException(dir + "/world.json cannot be read", e);
        }
    }

    static void save() {
        write(CONFIG.resolve("settings.json"), GSON.toJson(now));
        if (dir != null) {
            write(dir.resolve("world.json"), GSON.toJson(world));
        }
    }

    /**
     * Reads a memory in the folder of the world, or gives null if there is none. One that cannot be read is never lost:
     * it is put aside, and the newest copy that can be read takes its place.
     */
    static <T> T read(String name, java.lang.reflect.Type type) {
        Path file = dir.resolve(name);
        try {
            if (!Files.exists(file)) {
                return null;
            }
            T out = GSON.fromJson(Files.readString(file), type);
            if (out != null) {
                return out;
            }
        } catch (Exception e) {
            Companion.LOG.warn("{} is unreadable", file, e);
        }
        try {
            Files.move(file, file.resolveSibling(name + ".broken-" + System.currentTimeMillis()));
        } catch (IOException e) {
            Companion.LOG.warn("could not put {} aside", file, e);
        }
        for (Path b : backups()) {
            try {
                if (Files.exists(b.resolve(name))) {
                    T out = GSON.fromJson(Files.readString(b.resolve(name)), type);
                    if (out != null) {
                        Companion.LOG.warn("took {} from {}", name, b);
                        return out;
                    }
                }
            } catch (Exception e) {
                Companion.LOG.warn("{} in {} is unreadable too", name, b, e);
            }
        }
        return null;
    }

    /** Newest first. */
    private static List<Path> backups() {
        Path all = dir.resolve("backup");
        if (!Files.isDirectory(all)) {
            return List.of();
        }
        try (var s = Files.list(all)) {
            return s.filter(Files::isDirectory).sorted(java.util.Comparator.reverseOrder()).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** One copy of the memory under this name, for whoever regrets it. */
    static void keep(String name) {
        Path to = dir.resolve(name);
        try (var s = Files.list(dir)) {
            Files.createDirectories(to);
            for (Path f : s.filter(f -> f.toString().endsWith(".json")).toList()) {
                Files.copy(f, to.resolve(f.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (java.io.IOException e) {
            Companion.LOG.warn("the memory could not be copied to {}", to, e);
        }
    }

    /** Before a new version touches the memory, and once a day, everything is copied; the last ten copies stay. */
    private static void backup() {
        try {
            Path stamp = dir.resolve("version.txt");
            String now = Platform.version(), old = Files.exists(stamp) ? Files.readString(stamp).trim() : "before";
            String day = java.time.LocalDate.now().toString(), name = day + "-" + old.replaceAll("[^A-Za-z0-9.+-]", "_");
            Path to = dir.resolve("backup").resolve(name);
            if (!Files.exists(to)) {
                List<Path> files;
                try (var s = Files.list(dir)) {
                    files = s.filter(f -> f.toString().endsWith(".json")).toList();
                }
                if (!files.isEmpty()) {
                    Files.createDirectories(to);
                    for (Path f : files) {
                        Files.copy(f, to.resolve(f.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                List<Path> all = backups();
                for (Path b : all.subList(Math.min(10, all.size()), all.size())) {
                    try (var s = Files.list(b)) {
                        for (Path f : s.toList()) {
                            Files.delete(f);
                        }
                    }
                    Files.delete(b);
                }
            }
            write(stamp, now);
        } catch (IOException e) {
            Companion.LOG.warn("could not copy the memory", e);
        }
    }

    /** First a new file, then the swap: a crash never leaves half a file. */
    static void write(Path file, String text) {
        try {
            Path fresh = file.resolveSibling(file.getFileName() + ".new");
            Files.writeString(fresh, text);
            Files.move(fresh, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Companion.LOG.error("could not write {}", file, e);
        }
    }
}
