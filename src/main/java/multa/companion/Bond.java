package multa.companion;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/**
 * With whom a multa goes. Nobody owns one: it is a villager, free and with a life of its own, or the companion of a player, its boss.
 * Whom it follows becomes its boss; whether it leaves a boss for somebody else is its own decision, made from what the two have been
 * through. Here is also what each kind knows about where the others are, and that it never tells positions of people to others.
 */
final class Bond {
    static final UUID NOBODY = new UUID(0, 0);

    /** What it has been through with one player. */
    static final class Tie {
        String name = "";
        /** Goes up and down with what they do, from -100 to 100. */
        int trust;
        long met = -1;
        int gifts, blows, tasks, thanks;
        /** The last things that happened, for the model to judge. */
        List<String> events = new ArrayList<>();
    }

    private static final int NEAR = 48;

    private Bond() {}

    static boolean free(Multa m) {
        return NOBODY.equals(m.is.player);
    }

    /** For lists: whose it is. */
    static String whose(Multa m) {
        return free(m) ? "a villager" : "of " + m.is.playerName;
    }

    private static long day() {
        return Companion.server.overworld().getOverworldClockTime() / 24000;
    }

    static Tie tie(Multa m, UUID player, String name) {
        Tie t = m.is.ties.computeIfAbsent(player.toString(), k -> new Tie());
        t.name = name;
        t.met = t.met < 0 ? day() : t.met;
        return t;
    }

    private static Tie known(Multa m, String name) {
        return m.is.ties.values().stream().filter(t -> t.name.equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    static void event(Tie t, int trust, String what) {
        t.trust = Math.clamp(t.trust + trust, -100, 100);
        String line = "day " + day() + ": " + what;
        if (t.events.isEmpty() || !t.events.getLast().equals(line)) {
            t.events.add(line);
        }
        while (t.events.size() > 14) {
            t.events.removeFirst();
        }
        saves = true;
    }

    private static boolean saves;

    // ---- what happens between them

    static void gift(Multa m, ServerPlayer p, String what, int count) {
        if (Body.ours(p)) {
            return;
        }
        Tie t = tie(m, p.getUUID(), p.getGameProfile().name());
        t.gifts++;
        event(t, t.gifts % 4 == 1 ? 2 : 0, "gave me " + count + " " + what); // a stack thrown one by one is not a hundred gifts
    }

    static void blow(Multa m, ServerPlayer p) {
        if (Body.ours(p)) {
            return;
        }
        Tie t = tie(m, p.getUUID(), p.getGameProfile().name());
        t.blows++;
        event(t, -5, "hit me");
    }

    private static final Pattern THANKS = Pattern.compile("(?iu).*\\b(thanks?|thank you|thx|well done|good job|great job|good work|nice work|danke|gut gemacht|merci|bravo|gracias)\\b.*");

    static void heard(Multa m, ServerPlayer p, String text) {
        Tie t = tie(m, p.getUUID(), p.getGameProfile().name());
        if (THANKS.matcher(text).matches()) {
            t.thanks++;
            event(t, 1, "thanked me");
        }
    }

    static void helped(Multa m, String player, String what) {
        Tie t = known(m, player);
        if (t != null) {
            t.tasks++;
            event(t, t.trust < 20 ? 1 : 0, "I did for them: " + Tools.cut(what, 80));
        }
    }

    /** How it feels about somebody after a talk, as the model says. */
    static void feels(Multa m, String player, int change) {
        Tie t = known(m, player);
        if (t != null && change != 0) {
            event(t, Math.clamp(change, -3, 3), change > 0 ? "a talk that did me good" : "a talk that I did not like");
        }
    }

    private static String feeling(int trust) {
        return trust >= 40 ? "a close friend" : trust >= 15 ? "you like them" : trust >= 4 ? "you get along" : trust > -4 ? "no strong feeling yet" : trust > -20 ? "you are wary of them" : "you do not trust them";
    }

    /** For the model: what is between it and this player. */
    static String history(Multa m, String player) {
        Tie t = known(m, player);
        if (t == null) {
            return player + ": you hardly know them.";
        }
        boolean boss = m.is.playerName.equalsIgnoreCase(player);
        return player + (boss ? " (your boss since day " + m.is.since + ")" : "") + ": " + feeling(t.trust) + " (trust " + t.trust + "); known since day " + Math.max(0, t.met) + "; " + t.gifts + " gifts, " + t.thanks + " times thanked you, "
                + t.tasks + " tasks done for them, hit you " + t.blows + " times." + (t.events.isEmpty() ? "" : " Lately: " + String.join("; ", t.events) + ".");
    }

    /** One line for every prompt. */
    static String line(Multa m) {
        String who = free(m)
                ? "You are " + m.name() + ", a villager: free, with a life of your own, and nobody is your boss. Players are neighbours: when one asks you for something, to guard, build or mine with them for example, you normally say yes and do it with your tools, unless you have a good reason not to; afterwards your own life goes on. Only following somebody (tool follow) makes you their companion."
                : "You are " + m.name() + ", the companion of " + m.is.playerName + ", your boss. What " + m.is.playerName + " says is an order. If they let you go or hand you over to somebody, or you decide to leave them, use bond.";
        String ties = String.join(" ", m.is.ties.values().stream().filter(t -> t.events.size() > 1 || Math.abs(t.trust) > 3).sorted(java.util.Comparator.comparingInt((Tie t) -> -Math.abs(t.trust))).limit(4)
                .map(t -> t.name + ": " + feeling(t.trust) + ".").toList());
        return who + (ties.isEmpty() ? "" : " " + ties);
    }

    // ---- joining and leaving

    /** This player is its boss from now on. */
    static void join(Multa m, ServerPlayer p) {
        String before = m.is.playerName;
        boolean was = !free(m);
        if (was && m.is.player.equals(p.getUUID())) {
            return;
        }
        if (was) {
            event(tie(m, m.is.player, before), 0, "I left them and went with " + p.getGameProfile().name());
        }
        m.is.player = p.getUUID();
        m.is.playerName = p.getGameProfile().name();
        m.is.since = day();
        m.is.bossSeen = System.currentTimeMillis();
        m.is.serving = "";
        event(tie(m, p.getUUID(), p.getGameProfile().name()), 1, "I became their companion");
        Settings.save();
        Companion.log(m.name() + " is the companion of " + m.is.playerName + " now" + (was ? ", before of " + before : ""));
    }

    /** It is a villager from now on; what it was doing goes on. */
    static void release(Multa m, String why) {
        if (free(m)) {
            return;
        }
        event(tie(m, m.is.player, m.is.playerName), 0, "we parted: " + why);
        Companion.log(m.name() + " is a villager now, before of " + m.is.playerName + ": " + why);
        m.is.player = NOBODY;
        m.is.playerName = "nobody";
        m.is.serving = "";
        m.idle = 0;
        m.homeOpen = false;
        Settings.save();
    }

    /** It is about to follow somebody without an end. Null, or why not. */
    static String follows(Multa m, String who) {
        ServerPlayer p = Works.player(who);
        if (p == null || Body.ours(p) || !free(m)) {
            return null;
        }
        if (Keys.hasOwn(p.getUUID()) || !Keys.missing(p.getUUID()) || !Settings.now.url.startsWith("https")) {
            join(m, p);
            return null;
        }
        return null;
    }

    /** The tool: it goes with somebody, or with nobody. */
    static String choose(Multa m, String with, String why) {
        if (with.isBlank() || with.matches("(?i)nobody|none|no one|free|villager")) {
            if (free(m)) {
                return "ok: you are a villager already";
            }
            String before = m.is.playerName;
            release(m, why.isBlank() ? "no reason given" : Tools.cut(why, 120));
            return "ok: you are a villager now and " + before + " is no longer your boss";
        }
        ServerPlayer p = Works.player(with);
        if (p == null || Body.ours(p)) {
            return Job.FAILED + "there is no player " + with + " in the game";
        }
        if (m.is.player.equals(p.getUUID())) {
            return "ok: " + m.is.playerName + " is your boss already";
        }
        join(m, p);
        return "ok: " + m.is.playerName + " is your boss now";
    }

    // ---- once a tick

    private static final int IDLE = 1200;

    static void tick(Multa m) {
        if (m.body.tickCount % 100 != 0) {
            return;
        }
        if (saves) {
            saves = false;
            Settings.save();
        }
        long now = System.currentTimeMillis();
        if (!free(m)) {
            if (m.is.bossSeen == 0 || Companion.server.getPlayerList().getPlayer(m.is.player) != null) {
                m.is.bossSeen = now;
            } else if (Settings.now.bossDays > 0 && now - m.is.bossSeen > Settings.now.bossDays * 86_400_000) {
                m.with(() -> {
                    release(m, "they have not been here for " + Math.round(Settings.now.bossDays) + " days");
                    Talk.say(Multa.cur.name() + " goes its own way now. I waited long enough.");
                });
            }
            return;
        }
        if (!m.is.serving.isEmpty() && !m.brain.living() && !m.brain.postName.isEmpty() && Works.player(m.is.serving) == null) { // whom it does this for has left
            m.gone += 100;
            if (m.gone > 12000) {
                m.gone = 0;
                m.with(() -> {
                    Companion.log(m.is.serving + " has been away for long, so " + m.brain.postName + " ends");
                    m.brain.relieve();
                    Acts.still();
                });
            }
        } else {
            m.gone = 0;
        }
        m.idle = m.brain.living() || m.brain.busy() || !m.brain.postName.isEmpty() || m.body.isSleeping() ? 0 : m.idle + 100;
        if (m.idle > IDLE && Settings.now.level <= 2) { // nobody needs it: its own life goes on
            m.idle = 0;
            m.with(() -> lives(m));
        }
    }

    /** Takes up its own life, where it lived before or here. */
    static void lives(Multa m) {
        com.google.gson.JsonObject a = new com.google.gson.JsonObject();
        Life.State s = m.life;
        boolean back = !s.at.isEmpty() && s.dimension.equals(Guard.dimension(m.body.level())) && Things.pos(s.at).closerThan(m.body.blockPosition(), 2000);
        if (back) {
            a.addProperty("at", s.at);
            a.addProperty("place", s.place.isEmpty() ? "here" : s.place);
        } else {
            a.addProperty("place", Things.at(m.body.blockPosition()));
        }
        m.is.serving = "";
        Companion.log("nobody needs it: its own life " + (back ? "goes on" : "begins") + " -> " + Life.live(a).tick());
    }

    // ---- who knows where the others are

    /**
     * Everybody knows where the players are and where the villagers live. Where a companion goes with its boss only those know who go
     * with the same boss, and who sees it.
     */
    static boolean knows(Multa me, ServerPlayer other) {
        if (me == null || me.body == null || !Body.ours(other)) {
            return true;
        }
        Multa m = Multa.ALL.stream().filter(x -> x.body == other).findFirst().orElse(null);
        return m == null || m == me || free(m) || m.is.player.equals(me.is.player) || other.level() == me.body.level() && other.distanceTo(me.body) < NEAR;
    }

    static String way(BlockPos from, BlockPos to) {
        int x = to.getX() - from.getX(), z = to.getZ() - from.getZ();
        if (Math.hypot(x, z) < 12) {
            return "right here";
        }
        String ns = Math.abs(z) * 2.4 < Math.abs(x) ? "" : z < 0 ? "north" : "south", ew = Math.abs(x) * 2.4 < Math.abs(z) ? "" : x > 0 ? "east" : "west";
        return ns + ew;
    }

    private static final Pattern SPOT = Pattern.compile("\\(?(?:[xX] ?[=:]? ?)?(-?\\d{1,7})(?:\\.\\d+)?[ ,/;]{1,3}(?:[yY] ?[=:]? ?)?(-?\\d{1,3})(?:\\.\\d+)?[ ,/;]{1,3}(?:[zZ] ?[=:]? ?)?(-?\\d{1,7})(?:\\.\\d+)?\\)?");
    private static final Pattern FLAT = Pattern.compile("\\(?(?:[xX] ?[=:]? ?)?(-?\\d{2,7})(?:\\.\\d+)?[ ,/;]{1,3}(?:[zZ] ?[=:]? ?)?(-?\\d{2,7})(?:\\.\\d+)?\\)?");

    /** Before it says something to everybody: no positions of people, only the direction. What the listener knows anyway may stay. */
    static String discreet(Multa m, String text) {
        ServerPlayer to = m.partner.isEmpty() || m.partner.equals("*") ? null : Companion.server.getPlayerList().getPlayerByName(m.partner);
        List<ServerPlayer> people = Companion.server.getPlayerList().getPlayers().stream().filter(p -> p != to && p != m.body && (to == null || !p.blockPosition().closerThan(to.blockPosition(), 32))).toList();
        if (people.isEmpty()) {
            return text;
        }
        BlockPos from = to != null ? to.blockPosition() : m.body.blockPosition();
        String out = text;
        for (Pattern spot : List.of(SPOT, FLAT)) {
            Matcher f = spot.matcher(out);
            StringBuilder s = new StringBuilder();
            while (f.find()) {
                BlockPos at = new BlockPos(Integer.parseInt(f.group(1)), 0, Integer.parseInt(f.group(f.groupCount())));
                boolean somebody = people.stream().anyMatch(p -> Math.hypot(p.getX() - at.getX(), p.getZ() - at.getZ()) < 32);
                f.appendReplacement(s, somebody ? Matcher.quoteReplacement("somewhere " + way(from, at)) : Matcher.quoteReplacement(f.group()));
            }
            out = f.appendTail(s).toString();
        }
        return out;
    }
}
