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
            List<String> old = SHOWN.get(p.getUUID()), lines = lines(p);
            if (old == null) {
                p.connection.send(
                        new ClientboundSetObjectivePacket(OBJECTIVE, ClientboundSetObjectivePacket.METHOD_ADD));
                p.connection.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, OBJECTIVE));
            }
            for (int i = 0; i < lines.size(); i++) {
                if (old == null || old.size() != lines.size() || !old.get(i).equals(lines.get(i))) { // the number decides the order
                    p.connection.send(new ClientboundSetScorePacket(
                            "multa_line" + i,
                            "multa_board",
                            lines.size() - i,
                            Optional.of(Component.literal(lines.get(i))),
                            Optional.empty()));
                }
            }
            for (int i = lines.size(); old != null && i < old.size(); i++) {
                p.connection.send(new net.minecraft.network.protocol.game.ClientboundResetScorePacket("multa_line" + i, "multa_board"));
            }
            SHOWN.put(p.getUUID(), lines);
        }
    }

    /** Letters in a line; the game neither breaks lines nor makes the board narrower than its longest one. */
    private static final int WIDE = 26;
    /** More lines than this the game does not show. */
    private static final int HIGH = 15;

    /** Breaks a text at spaces; every line after the first is indented, and what does not fit into so many lines ends with dots. */
    static List<String> wrap(String text, int most) {
        List<String> out = new ArrayList<>();
        String rest = text.trim().replaceAll("\\s+", " ");
        while (!rest.isEmpty() && out.size() < most) {
            String in = out.isEmpty() ? "" : " ";
            int room = WIDE - in.length();
            if (rest.length() <= room) {
                out.add(in + rest);
                return out;
            }
            if (out.size() == most - 1) {
                out.add(in + rest.substring(0, room - 2).trim() + "..");
                return out;
            }
            int cut = rest.lastIndexOf(' ', room);
            cut = cut < room / 2 ? room : cut;
            out.add(in + rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        return out;
    }

    /** What it does in few words: the part that changes comes first, positions and arguments go. */
    static String task(Multa m) {
        if (m.body.isDeadOrDying()) {
            return "died, comes back";
        }
        if (m.body.isSleeping()) {
            return "asleep";
        }
        String t = m.brain.doing();
        t = t.replaceFirst("^repeating the list \\[[^\\]]*\\] at [-\\d ]+:? ?", "loop: ").replaceFirst("^living its own life at ([^:]*):? ?", "")
                .replaceAll("\\{([^}]*)\\}?", " $1 ").replaceAll("\"?(name|item|creature|animal|count|to|goal|text|crop|near|from|radius|blocks)\"?:", "").replaceAll("[\"\\[\\]{}]", " ")
                .replaceAll("\\ba spot for\\b", "").replaceAll(" *, *", ", ").replaceAll(" > .*", "").replace('_', ' ').replaceAll("\\s+", " ").trim();
        t = t.replaceAll("[ ,:]+$", "");
        return t.isEmpty() ? m.brain.living() ? "resting" : "nothing" : t;
    }

    private static String health(Multa m) {
        return Math.round(m.body.getHealth()) + "/" + m.body.getFoodData().getFoodLevel();
    }

    /** Everybody sees all multas, their own first. The more there are, the less is told about each. */
    static List<String> lines(ServerPlayer p) {
        List<Multa> all = new ArrayList<>(Multa.here());
        all.sort(java.util.Comparator.comparing((Multa m) -> !m.is.player.equals(p.getUUID())).thenComparing(m -> m.is.number));
        List<String> out = new ArrayList<>();
        Usage.Sum day = Usage.today();
        String today = "Today $" + String.format(Locale.ROOT, "%.3f", day.dollars) + " (" + day.requests + ")",
                month = "Month $" + String.format(Locale.ROOT, "%.2f", Usage.month().dollars) + " of $" + java.math.BigDecimal.valueOf(Settings.now.dollarsPerMonth).stripTrailingZeros().toPlainString();
        if (all.isEmpty()) {
            return List.of("no multa here", today, month);
        }
        if (all.size() == 1) {
            Multa m = all.getFirst();
            out.add(m.name() + (Bond.free(m) ? ", villager" : " of " + Tools.cut(m.is.playerName, 14)));
            out.addAll(wrap(task(m), 4));
            if (m.brain.living()) {
                m.life.steps.stream().filter(s -> s.state.equals("open")).skip(1).findFirst().ifPresent(s -> out.addAll(wrap("Next: " + s.text.replaceAll("[\"{}]", " ").replaceAll("\\w+ *:", "").replace('_', ' '), 2)));
            }
            out.add("Health " + Math.round(m.body.getHealth()) + "  Food " + m.body.getFoodData().getFoodLevel());
            out.add(m.is.player.equals(p.getUUID()) || Talk.admin(p) ? "At " + Things.at(m.body.blockPosition()) : p.level() != m.body.level() ? "in another dimension" : "Look " + Bond.way(p.blockPosition(), m.body.blockPosition()));
            out.add(today);
            out.add(month);
            out.addAll(wrap(Settings.now.model.isEmpty() ? "no model" : Settings.now.model.replaceAll(".*/", ""), 1));
            out.add("Level " + Settings.now.level + "  Memory " + 100 * m.brain.tokens / Math.max(1, m.brain.window()) + "%");
            Runtime r = Runtime.getRuntime();
            out.add(String.format(Locale.ROOT, "RAM %.1f/%.0f GB %.0f ms", (r.totalMemory() - r.freeMemory()) / 1073741824.0, r.maxMemory() / 1073741824.0, Companion.server.getAverageTickTimeNanos() / 1e6));
            return out.size() > HIGH ? out.subList(0, HIGH) : out;
        }
        int room = HIGH - 2, each = room / all.size(); // lines for each multa
        for (Multa m : all) {
            if (out.size() >= room) {
                break;
            }
            if (each >= 3) {
                out.add(Tools.cut(m.name() + " " + (Bond.free(m) ? "villager" : m.is.playerName), WIDE - 6) + " " + health(m));
                out.addAll(wrap("  " + task(m), Math.min(3, each - 1)).stream().map(l -> l.startsWith(" ") ? l : " " + l).toList());
            } else if (each == 2) {
                out.add(Tools.cut(m.name() + " " + (Bond.free(m) ? "villager" : m.is.playerName), WIDE - 6) + " " + health(m));
                out.addAll(wrap(task(m), 1).stream().map(l -> " " + l).toList());
            } else {
                out.addAll(wrap(m.is.number + " " + task(m), 1));
            }
        }
        if (all.size() > room) {
            out.set(room - 1, "and " + (all.size() - room + 1) + " more");
        }
        out.add(today);
        out.add(month);
        return out;
    }
}
