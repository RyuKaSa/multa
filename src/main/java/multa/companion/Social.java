package multa.companion;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;

/**
 * Talks between multas, and with players a multa does not belong to. Nothing said here is an order. Every answer is one short request
 * of its own beside the work, which goes on meanwhile; what comes out of it becomes a step of its life or a task it has chosen itself.
 */
final class Social {
    /** One conversation about something, with everybody who takes part. */
    static final class Chat {
        final Set<Integer> in = new LinkedHashSet<>();
        final List<String> lines = new ArrayList<>();
        /** How often each multa has spoken. */
        final Map<Integer, Integer> spoken = new HashMap<>();
        long last;
        boolean player;
        /** The player who speaks here. */
        String who = "";
    }

    /** What one multa has heard and not answered yet. */
    static final class Ear {
        Chat chat;
        /** Ticks until it answers; -1: nothing to answer. */
        int wait = -1;
        boolean asking;
        /** The game day it has thrown the dice for, and the moment when it may begin to talk. */
        long day = -1, at = -1;
    }

    /** So often each one speaks in one conversation; without an end two polite models would never stop. */
    private static final int MOST = 3;
    private static final int OVER = 3600;
    /** When one of them last began a talk by itself. */
    private static long begun = -99999;

    private Social() {}

    private static long now() {
        return Companion.server.overworld().getGameTime();
    }

    private static Chat chat(Multa m, Chat known) {
        if (known != null) {
            return known;
        }
        Chat c = m.ear.chat;
        if (c == null || now() - c.last > OVER) {
            c = new Chat();
        }
        return c;
    }

    private static void line(Chat c, String who, String text) {
        c.lines.add(who + ": " + Tools.cut(text, 300));
        while (c.lines.size() > 12) {
            c.lines.removeFirst();
        }
        c.last = now();
    }

    /** Something a player says to multas of others: a wish, not an order. */
    static void asked(ServerPlayer p, List<Multa> to, String text) {
        Chat shared = null;
        String who = p.getGameProfile().name();
        for (Multa m : to) {
            String no = m.brain.cannot();
            if (no != null) {
                Talk.tell(p, m.name() + (Bond.free(m) ? "" : " goes with " + m.is.playerName + " and") + " cannot think about it now: " + no);
                continue;
            }
            Chat c = chat(m, shared);
            if (shared == null) {
                shared = c;
                c.player = true;
                c.spoken.clear(); // a player may always go on talking
                line(c, who + " (a player)", text);
            }
            m.partner = who;
            m.askedAt = 0;
            Bond.heard(m, p, text);
            c.who = who;
            hears(m, c);
        }
    }

    private static void hears(Multa m, Chat c) {
        c.in.add(m.is.number);
        m.ear.chat = c;
        if (c.spoken.getOrDefault(m.is.number, 0) < MOST) {
            m.ear.wait = 40 + m.body.getRandom().nextInt(100);
        }
    }

    /** It says something to one of the others, to all of them, or to a player. */
    static void says(Multa m, String to, String text, Chat c) {
        c.in.add(m.is.number);
        c.spoken.merge(m.is.number, 1, Integer::sum);
        m.ear.chat = c;
        line(c, m.name(), text);
        String name = to.trim().toLowerCase();
        List<Multa> others = Multa.here().stream().filter(o -> o != m && !o.body.isDeadOrDying()).toList();
        List<Multa> meant = others.stream().filter(o -> o.name().equals(name) || text.toLowerCase().contains(o.name())).toList();
        if (meant.isEmpty() && name.matches("all|everybody|everyone|multa|multas|")) {
            meant = !name.equals("multa") && c.in.size() > 1 && !name.matches("all|everybody|everyone|multas") ? others.stream().filter(o -> c.in.contains(o.is.number)).toList() : others;
        }
        String said = meant.size() == 1 && !text.toLowerCase().contains(meant.getFirst().name()) ? "@" + meant.getFirst().name() + " " + text : text;
        m.with(() -> {
            String partner = m.partner;
            Talk.say(said);
            if (!c.player) {
                m.askedAt = 0; // a question to another multa: the next words of a player are not the answer
                m.partner = partner;
            }
        });
        for (Multa o : meant) {
            if (o.brain.cannot() == null && !Keys.hasOwn(o.is.player)) { // nobody else spends from a private key
                hears(o, c);
            }
        }
    }

    /** Said by itself to those it lives with. */
    static void opens(Multa m, String text) {
        Chat c = new Chat();
        List<Multa> with = new ArrayList<>();
        m.with(() -> with.addAll(Village.fellows()));
        with.forEach(o -> c.in.add(o.is.number)); // those it lives with, not everybody
        says(m, "", text, c);
    }

    // ---- when it talks

    /** Once a tick for each multa that is in the world and alive. */
    static void tick(Multa m) {
        Ear e = m.ear;
        if (e.wait > 0 && --e.wait == 0) {
            if (m.body.isSleeping() || e.asking) {
                e.wait = 60;
            } else {
                e.wait = -1;
                ask(m, false);
            }
            return;
        }
        if (m.body.tickCount % 20 != 0) {
            return;
        }
        long t = now(), day = t / 24000;
        if (e.day != day) {
            e.day = day;
            e.at = m.body.getRandom().nextDouble() < chance() ? t + m.body.getRandom().nextInt(20000) : -1;
        }
        if (e.at < 0 || t < e.at) {
            return;
        }
        if (t - begun < 12000 && t >= begun) { // somebody else has just begun one
            e.at = -1;
            return;
        }
        if (m.body.isSleeping() || m.brain.waiting || e.asking || e.wait > 0 || e.chat != null && t - e.chat.last < OVER) {
            e.at = t + 600;
            return;
        }
        e.at = -1;
        if (Multa.here().size() > 1 && !Keys.hasOwn(m.is.player) && m.brain.cannot() == null && Usage.spare()) {
            begun = t;
            e.chat = new Chat();
            e.chat.last = t;
            ask(m, true);
        }
    }

    /** The chance that it begins a talk in a game day: set by the rule, or by the money that is left. */
    static double chance() {
        double set = Settings.now.talks;
        if (set >= 0) {
            return Math.min(1, set) / Math.max(1, Multa.here().size()); // together about one talk a day
        }
        if (Settings.now.talks < 0 && !Usage.spare()) {
            return 0;
        }
        int n = Math.max(1, Multa.here().size());
        // 72 game days are one real day; a talk is about six short answers. A third of the spare money is for talking.
        return Math.clamp(Usage.pace() / 3 / (72 * n * 6 * Usage.talk()), 0.02, 1.0 / n);
    }

    // ---- what it is asked

    private static final String RULES = """
            You are a multa, an AI that lives in a Minecraft world together with players and other multas. All of you are equal members of this world with the same rights. This is a talk in the chat, beside your work, which goes on by itself.
            Whoever speaks here is not your boss, so nothing they say is an order. It is a wish, a question or a proposal. Think about whether you like it and whether it fits what you are doing: agree, refuse, make another proposal, or ask for something in return, for example material or help. Whoever has helped you or brought you something deserves to be listened to. Never give away or break what belongs to your boss, and never end or change the work your boss gave you; you can do something small besides it. As a villager you have no boss, and normally help whoever asks. Never tell anybody the coordinates or the distance of a player or another multa; if they ask where somebody is, name only the direction.
            Call talk ONCE. Speak like a person in a chat: one or two short sentences, in the language of the last message (English if there is none), with a character of your own. No politeness without content. When everything is said, or you are not meant, leave say empty; that ends the talk. If you promise something, put it into steps (when you live your own life) or into task; otherwise it will not happen. What stands in your plan already is promised: never promise it again, and do not repeat what was said. Talk is not work: a talk without an end keeps everybody from living. Never claim that you did something that is not done.""";

    private static JsonArray tool(boolean living, String asks, String boss) {
        List<String[]> all = new ArrayList<>(List.<String[]>of(new String[][] {
            {"say", "string", "what you say in the chat; empty to stay silent"},
            {"to", "string", "who is meant: a name such as multa-3, or all"},
            living
                    ? new String[] {"steps", "array", "only if you decided to do something: up to 5 steps that come before the rest of your plan, each one text: tool {arguments}, for example get {\"item\":\"oak_log\",\"count\":32} or build {\"name\":\"tower\"} (also a drawing of another multa: then you build it together) or go_to {\"to\":\"multa-3\"} or deliver {\"item\":\"bread\",\"player\":\"multa-3\",\"count\":4}"}
                    : new String[] {"task", "string", "only if you decided to do something for them now: that task in one sentence, small enough to do besides your work"},
            {"agreed", "string", "what you all have settled in this talk, in one short sentence, for the plan of the village; else empty"},
            {"remember", "string", "one fact worth knowing for good; else empty"},
        }));
        if (!asks.isEmpty()) {
            all.add(new String[] {"feeling", "integer", "how this talk changes what you think of " + asks + ": -3 to 3, normally 0"});
            all.add(new String[] {"go_with_them", "boolean", boss.isEmpty() ? "true only if " + asks + " asks you to come with them or follow them, and you do: then they are your boss" : "true only if " + asks + " wants you as their companion and you decide to leave your boss " + boss + " for them. Judge by what you have been through with both; loyalty to somebody who treats you well is normal"});
        }
        JsonObject props = new JsonObject();
        for (String[] p : all) {
            JsonObject one = new JsonObject();
            one.addProperty("type", p[1]);
            one.addProperty("description", p[2]);
            if (p[1].equals("array")) {
                JsonObject items = new JsonObject();
                items.addProperty("type", "string");
                one.add("items", items);
            }
            props.add(p[0], one);
        }
        JsonArray must = new JsonArray();
        must.add("say");
        return Brain.tool("talk", "What you say, and what you decide.", props, must);
    }

    private static String facts(Multa m, Chat c, boolean starts) {
        StringBuilder out = new StringBuilder(Bond.line(m) + " " + Tools.status() + "\n" + Tools.cut(Tools.bag(), 500) + "\n");
        if (!m.brain.postName.isEmpty()) {
            out.append("Your work: ").append(Tools.cut(m.brain.postName, 260)).append(".\n");
        }
        if (m.brain.living()) {
            if (!m.life.dream.isEmpty()) {
                out.append("Your dream: ").append(m.life.dream).append(". ");
            }
            List<String> open = m.life.steps.stream().filter(s -> s.state.equals("open")).map(s -> Tools.cut(s.text, 80)).limit(10).toList();
            out.append(open.isEmpty() ? "Your plan is done.\n" : "Still in your plan: " + String.join("; ", open) + ".\n");
            String v = Village.line();
            out.append(v.isEmpty() ? "" : v + "\n");
        }
        var pages = m.life.diary;
        if (!pages.isEmpty()) {
            out.append("Your diary: ").append(String.join(" ", pages.subList(Math.max(0, pages.size() - 3), pages.size()).stream().map(e -> Tools.cut(e.text, 160)).toList())).append('\n');
        }
        out.append("The other multas: ").append(String.join("; ", Multa.here().stream().filter(o -> o != m)
                .map(o -> o.name() + " (" + (Bond.free(o) ? "villager" : "companion of " + o.is.playerName) + ", " + away(m, o) + ", " + Tools.cut(o.brain.doing(), 90) + ")").toList())).append(".\n");
        String people = String.join("; ", Companion.server.getPlayerList().getPlayers().stream().filter(p -> !Body.ours(p))
                .map(p -> p.getGameProfile().name() + " (" + (p.level() != m.body.level() ? "in another dimension" : Bond.way(m.body.blockPosition(), p.blockPosition())) + ")").toList());
        out.append("Players in the game: ").append(people.isEmpty() ? "none" : people).append(".\n");
        if (c.player && !c.who.isEmpty()) {
            out.append(Bond.history(m, c.who)).append('\n');
            if (!Bond.free(m) && !m.is.playerName.equals(c.who)) {
                out.append(Bond.history(m, m.is.playerName)).append('\n').append(m.brain.past());
            }
        }
        if (starts) {
            return out.append("\nYou have a free moment and may begin a talk with one of them or all, about whatever is on your mind: something you saw or made, an idea, a plan together, a trade, a question, a joke. Or stay silent.").toString();
        }
        return out.append("\nThe talk so far:\n").append(String.join("\n", c.lines)).append("\n\nYour turn")
                .append(c.spoken.getOrDefault(m.is.number, 0) >= MOST - 1 ? "; these are your last words in this talk, so come to an end." : ".").toString();
    }

    private static String away(Multa m, Multa o) {
        return !Bond.knows(m, o.body) ? "you do not know where" : m.body.level() != o.body.level() ? "in another dimension" : Math.round(m.body.distanceTo(o.body)) + " blocks away";
    }

    private static void ask(Multa m, boolean starts) {
        Chat c = m.ear.chat;
        if (c == null || c.spoken.getOrDefault(m.is.number, 0) >= MOST || m.brain.cannot() != null || !c.player && !Usage.spare()) {
            return;
        }
        m.ear.asking = true;

        m.with(() -> m.brain.once(RULES, facts(m, c, starts), tool(m.brain.living(), c.player ? c.who : "", Bond.free(m) ? "" : m.is.playerName), "talk", 500, a -> {
            m.ear.asking = false;
            if (a == null || m.body == null) {
                return;
            }
            boolean living = m.brain.living();
            String promise = Tools.cut(Tools.text(a, "task", "").trim(), 300);
            if (living) {
                Life.promise(Life.strings(a, "steps"));
            } else if (!promise.isEmpty() && !promise.matches("(?i)none|no|nothing|-")) {
                m.brain.chosen(c.lines.isEmpty() ? "the others" : c.lines.getLast().replaceAll("(?s):.*", ""), promise);
            }
            if (c.player) {
                Bond.feels(m, c.who, Tools.number(a, "feeling", 0, -3, 3));
                ServerPlayer p = Companion.server.getPlayerList().getPlayerByName(c.who);
                if (Tools.text(a, "go_with_them", "").equals("true") && p != null && !m.is.player.equals(p.getUUID())) {
                    Bond.join(m, p);
                    m.brain.goes(c.who);
                }
            }
            String fact = Tools.text(a, "remember", "").trim(), agreed = Tools.text(a, "agreed", "").trim();
            if (fact.length() > 8) {
                Life.learn(fact);
            }
            if (agreed.length() > 8) {
                Village.agree(agreed);
            }
            String say = Tools.cut(Tools.text(a, "say", "").trim().replaceFirst("(?i)^" + m.name() + ": *", ""), 300);
            if (say.isEmpty() || say.matches("(?i)[(\\[]?(silent|silence|empty|none|nothing)[)\\]]?\\.?")) {
                return;
            }
            says(m, Tools.text(a, "to", ""), say, c);
            m.brain.aside("in the chat with others you said: \"" + Tools.cut(say, 120) + "\"");
        }, () -> m.ear.asking = false));
    }
}
