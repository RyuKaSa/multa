package multa.companion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.BlankFormat;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/** The board at the side of the screen. It is sent to single players only and never becomes part of the world. */
final class Board {
    private static final Objective OBJECTIVE = new Objective(
            new Scoreboard(),
            "multa_board",
            ObjectiveCriteria.DUMMY,
            Component.literal("multa").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD),
            ObjectiveCriteria.RenderType.INTEGER,
            false,
            BlankFormat.INSTANCE);
    private static final Map<UUID, List<String>> SHOWN = new HashMap<>();

    static boolean toggle(ServerPlayer p) {
        String n = p.getGameProfile().name().toLowerCase(Locale.ROOT);
        boolean on = !Settings.now.board.remove(n);
        if (on) {
            Settings.now.board.add(n);
        } else if (SHOWN.remove(p.getUUID()) != null) {
            p.connection.send(
                    new ClientboundSetObjectivePacket(OBJECTIVE, ClientboundSetObjectivePacket.METHOD_REMOVE));
        }
        Settings.save();
        return on;
    }

    static void gone(ServerPlayer p) {
        SHOWN.remove(p.getUUID());
    }

    static void update() {
        for (ServerPlayer p : Companion.server.getPlayerList().getPlayers()) {
            if (Body.ours(p)
                    || !Settings.now.board.contains(p.getGameProfile().name().toLowerCase(Locale.ROOT))) {
                continue;
            }
            List<String> old = SHOWN.get(p.getUUID()), lines = lines(Talk.mine(p));
            if (old == null) {
                p.connection.send(
                        new ClientboundSetObjectivePacket(OBJECTIVE, ClientboundSetObjectivePacket.METHOD_ADD));
                p.connection.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, OBJECTIVE));
            }
            for (int i = 0; i < lines.size(); i++) {
                if (old == null || !old.get(i).equals(lines.get(i))) {
                    p.connection.send(new ClientboundSetScorePacket(
                            "multa_line" + i,
                            "multa_board",
                            lines.size() - i,
                            Optional.of(Component.literal(lines.get(i))),
                            Optional.empty()));
                }
            }
            SHOWN.put(p.getUUID(), lines);
        }
    }

    /** Always the same number of lines. */
    private static List<String> lines(Multa m) {
        List<String> out = new ArrayList<>();
        Usage.Sum day = Usage.today();
        if (m == null || m.body == null) {
            out.addAll(List.of(m == null ? "no multa here" : m.name() + " is not here", "-", "-"));
        } else {
            out.add((Multa.here().size() > 1 ? m.name() + ": " : "Doing: ") + Tools.cut(m.brain.doing(), 34));
            out.add("Health " + Math.round(m.body.getHealth()) + "  Food "
                    + m.body.getFoodData().getFoodLevel());
            out.add("At " + Things.at(m.body.blockPosition()));
        }
        out.add("Level " + Settings.now.level + "  Steps " + (m == null ? 0 : m.brain.calls.size()));
        out.add("Model "
                + (Settings.now.model.isEmpty() ? "not set" : Tools.cut(Settings.now.model.replaceAll(".*/", ""), 24)));
        out.add("Memory " + (m == null ? 0 : 100 * m.brain.tokens / Math.max(1, m.brain.window())) + "% full");
        out.add("Today " + day.requests + " calls, $" + String.format(Locale.ROOT, "%.4f", day.dollars));
        out.add("Month $" + String.format(Locale.ROOT, "%.3f", Usage.month().dollars) + " of $"
                + Settings.now.dollarsPerMonth);
        Runtime r = Runtime.getRuntime();
        out.add(String.format(
                Locale.ROOT,
                "RAM %.1f/%.0f GB  %.0f ms",
                (r.totalMemory() - r.freeMemory()) / 1073741824.0,
                r.maxMemory() / 1073741824.0,
                Companion.server.getAverageTickTimeNanos() / 1e6));
        return out;
    }
}
