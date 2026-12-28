package multa.companion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Ties everything together: starting, stopping and the clock. */
public final class Companion implements ModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("multa");
    private static final Path FILE = FabricLoader.getInstance().getGameDir().resolve("logs/multa.log");

    static MinecraftServer server;

    private record Later(int tick, Runnable what) {}

    private static final List<Later> LATER = new ArrayList<>();
    private static int ticks;

    @Override
    public void onInitialize() {
        Settings.load();
        Talk.register();
        Bell.register();
        ServerLifecycleEvents.SERVER_STARTING.register(
                s -> { // in a solo game this happens for every world that is opened
                    server = s;
                    LATER.clear();
                    Settings.open(s.getWorldPath(LevelResource.ROOT).resolve("multa"));
                    Guard.load();
                    Chests.load();
                    Usage.load();
                    Multa.open();
                });
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            Recipes.load();
            Brain.learnWindow();
            for (int i = 1;
                    i <= Integer.getInteger("multa.people", 0);
                    i++) { // only for tests: players without a client
                Body.person(s, "Person" + i);
            }
            Multa.comeBack();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            Multa.close();
            Guard.save();
        });
        ServerLifecycleEvents.AFTER_SAVE.register((s, flush, force) -> Guard.save());
        ServerTickEvents.END_SERVER_TICK.register(s -> tick());
        ServerPlayerEvents.LEAVE.register(Board::gone);
        ServerPlayerEvents.LEAVE.register(Keys::gone);
        // the last word: whatever a tool tries, a protected block stays
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, entity) ->
                !Body.ours(player) || Guard.harvesting && Works.ripe(state) || Guard.refuses(level, pos) == null);
    }

    static void later(int in, Runnable what) {
        LATER.add(new Later(ticks + in, what));
    }

    private static void tick() {
        ticks++;
        for (Later l : List.copyOf(LATER)) {
            if (l.tick <= ticks) {
                LATER.remove(l);
                safely("something planned", l.what);
            }
        }
        if (ticks % 20 == 0) {
            safely("the board", Board::update);
        }
        for (Multa m : Multa.here()) {
            boolean fine = safely(m.name(), () -> m.with(m::tick));
            m.faults = fine ? Math.max(0, m.faults - 0.01) : m.faults + 1;
            if (!fine) {
                safely(m.name(), () -> m.with(m.brain::stop));
            }
            if (m.faults > 10) { // it cannot go on; better without it than without the server
                LOG.error("{} keeps failing and is sent away; /multa spawn brings it back", m.name());
                m.faults = 0;
                safely(m.name(), m::exit);
            }
        }
    }

    /** A mistake in this mod must never stop the game: it is written to the log and the game goes on. */
    private static boolean safely(String who, Runnable what) {
        try {
            what.run();
            return true;
        } catch (RuntimeException e) {
            LOG.error("{} broke; the game goes on", who, e);
            return false;
        }
    }

    /** One line in logs/multa.log; the file is started anew when it gets big, and the last one is kept. */
    static void log(String text) {
        try {
            Files.createDirectories(FILE.getParent());
            if (Files.exists(FILE) && Files.size(FILE) > 5_000_000) {
                Files.move(FILE, FILE.resolveSibling("multa.old.log"), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(
                    FILE,
                    LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss "))
                            + (Multa.cur == null ? "" : Multa.cur.name() + " ") + text.replace("\n", " | ") + "\n",
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            LOG.warn("could not write the log", e);
        }
    }
}
