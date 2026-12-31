package multa.companion;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;

/** The piece of land that is kept loaded and running around each multa, far smaller than for a person: see LandMixin. */
public final class Patch {
    /** Who asks whether there are people in a chunk, not only multas. */
    public interface People {
        boolean multa$people(long chunk);
    }

    // the last bit means nothing to the game; it only keeps them apart from its own kinds
    public static final TicketType SEES = new TicketType(0, TicketType.FLAG_LOADING | 64), RUNS = new TicketType(0, TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE | 64); // without the latter a world with only multas in it stops after 15 seconds
    private static int around = 8;

    private Patch() {}

    public static boolean small(ServerPlayer p) {
        return Body.ours(p);
    }

    /** So many chunks in each direction are running: creatures, crops, machines. */
    public static int runs(int simulation) {
        around = Math.max(2, simulation);
        return Settings.now.runs <= 0 ? around : Math.min(around, Settings.now.runs);
    }

    /** So many chunks in each direction are loaded, which is how far it can see and plan its ways. */
    public static int sees() {
        int view = Companion.server.getPlayerList().getViewDistance();
        return Math.clamp(Settings.now.sees <= 0 ? view : Math.min(view, Settings.now.sees), runs(around) + 1, 31);
    }

    /** The part of the game's limit of creatures that fits the smaller land. */
    public static double share(ServerPlayer p) {
        double mine = 2 * runs(around) + 1, theirs = 2 * Math.min(8, around) + 1;
        return small(p) ? Math.min(1, mine * mine / (theirs * theirs)) : 1;
    }
}
