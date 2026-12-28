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
import net.fabricmc.loader.api.FabricLoader;

/** What can be set: settings for the whole game in config/multa, places and companions inside the world they belong to. */
final class Settings {
    static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("multa");
    /** The folder "multa" in the open world. */
    static Path dir;

    static final Gson GSON =
            new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    static final class Place {
        String dimension = "minecraft:overworld";
        int x, y, z;
        /** Nothing closer than this is broken unless a player asks for it. */
        int radius;
    }

    static final class World {
        /** Numbers are never used twice. */
        int next = 1;

        Map<String, Place> places = new TreeMap<>();
        List<Multa.Saved> multas = new ArrayList<>();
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
    int radius = 100, together = 5, steps = 60, weak = 7, guardRange = 16, pickup = 3, askFood = 10, fire = 16;
    int back = 2;
    boolean plan = true, asked = true, share, stay, bell = true, command = true;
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
                    "share",
                    "everybody may give tasks to every multa, not only to their own",
                    0,
                    1,
                    s -> s.share ? 1 : 0,
                    (s, v) -> s.share = v > 0),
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
            } else {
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
            Path file = dir.resolve("world.json");
            if (Files.exists(file)) {
                world = GSON.fromJson(Files.readString(file), World.class);
            }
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
