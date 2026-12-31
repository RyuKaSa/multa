package multa.companion;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;

/** The chat and the /multa commands. Everybody has their own multa; the shared money and the rules belong to the admins. */
public final class Talk {
    private static final Pattern NAME = Pattern.compile("(?i)\\bmulta(?:-?(\\d{1,6}))?\\b");

    // ---- what a multa says

    static void say(String text) {
        Multa m = Multa.cur;
        m.lastSaid = text;
        String t = Bond.discreet(m, text).replaceAll("[*`#]{1,3}", "")
                .replace('_', ' ')
                .replaceAll("\\s*\\n\\s*", " ")
                .trim();
        Companion.log("says: " + t);
        for (int i = 0; i < Math.min(t.length(), 1000); i += 250) {
            Companion.server
                    .getPlayerList()
                    .broadcastSystemMessage(
                            Component.literal("<" + m.name() + "> ")
                                    .withStyle(ChatFormatting.AQUA)
                                    .append(Component.literal(t.substring(i, Math.min(t.length(), i + 250)))
                                            .withStyle(ChatFormatting.WHITE)),
                            false);
        }
        m.askedAt = t.endsWith("?") ? System.currentTimeMillis() : 0;
    }

    /** A question by itself; for a minute the answer needs no name. */
    static void ask(String text) {
        say(text);
        Multa.cur.lastSaid = "";
        Multa.cur.partner = "*";
    }

    static void askHome() {
        ask("Hello " + Multa.cur.is.playerName + "! Is this my home?");
        Multa.cur.askedAt = 0; // "yes" and "no" are understood without the model
        ServerPlayer p = Companion.server.getPlayerList().getPlayer(Multa.cur.is.player);
        if (p != null) {
            p.sendSystemMessage(button("[Yes]", "/multa home yes", ChatFormatting.GREEN)
                    .append(" ")
                    .append(button("[No]", "/multa home no", ChatFormatting.RED))
                    .append(Component.literal(" or answer in the chat").withStyle(ChatFormatting.GRAY)));
        }
    }

    static MutableComponent button(String label, String command, ChatFormatting colour) {
        return Component.literal(label)
                .withStyle(s -> s.withColor(colour).withBold(true).withClickEvent(new ClickEvent.RunCommand(command)));
    }

    private static void answerHome(Multa m, boolean yes) {
        m.with(() -> {
            if (yes) {
                say(m.home(m.body.level(), m.body.blockPosition()));
            } else {
                m.homeOpen = false;
                say("Okay. Stand where my home should be and type /multa sethome");
            }
        });
    }

    /** Only for the player it belongs to. */
    static void whisper(String text) {
        ServerPlayer p = Companion.server.getPlayerList().getPlayer(Multa.cur.is.player);
        if (p != null) {
            tell(p, "[" + Multa.cur.name() + ", only for you] " + text);
        }
    }

    // ---- what people say

    static boolean admin(ServerPlayer p) {
        var id = p.nameAndId();
        if (Body.ours(p)) {
            return false;
        }
        if (Companion.server.isSingleplayerOwner(id)
                || Companion.server.isSingleplayer()
                        && p.connection != null
                        && ((multa.companion.mixin.WireAccess) p.connection)
                                .multa$wire()
                                .isMemoryConnection()) { // played offline, the host can have another name than the
            // account
            return true;
        }
        return Settings.now.admins.isEmpty()
                ? Companion.server.getPlayerList().isOp(id)
                : Settings.now.admins.stream().anyMatch(a -> a.equalsIgnoreCase(id.name()));
    }

    private static boolean admin(CommandSourceStack s) {
        return s.getPlayer() == null
                ? s.getEntity() == null && s.permissions().hasPermission(Permissions.COMMANDS_OWNER)
                : admin(s.getPlayer());
    }

    private static boolean may(ServerPlayer p, Multa m) {
        return m.is.player.equals(p.getUUID()) || Settings.now.share || Bond.free(m) && (m.is.serving.equals(p.getGameProfile().name()) || admin(p));
    }

    static boolean admin(String name) {
        ServerPlayer p = name.isEmpty() ? null : Companion.server.getPlayerList().getPlayerByName(name);
        return p != null && admin(p);
    }

    /** Stopping and sending away; an admin may do that with every multa. */
    private static boolean manages(ServerPlayer p, Multa m) {
        return may(p, m) || admin(p);
    }

    /** The multa somebody means without saying a number: their own; or the only one here, if they may use it. */
    static Multa mine(ServerPlayer p) {
        Multa own = p == null ? null : Multa.of(p.getUUID());
        List<Multa> here = Multa.here();
        return own != null && own.body != null || here.size() != 1 || p != null && !may(p, here.getFirst())
                ? own
                : here.getFirst();
    }

    private static void chat(ServerPlayer p, String text) {
        List<Integer> numbers = new ArrayList<>();
        Matcher name = NAME.matcher(text);
        boolean called = false;
        while (name.find()) {
            called = true;
            if (name.group(1) != null) {
                numbers.add(Integer.parseInt(name.group(1)));
            }
        }
        String rest = name.replaceAll("")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L} ]", "")
                .trim();
        Multa open = Multa.owned(p.getUUID()).stream().filter(m -> m.homeOpen && m.body != null && (numbers.isEmpty() || numbers.contains(m.is.number))).findFirst().orElse(null);
        if (open != null && rest.matches("(yes|yep|yeah|y|ja|oui|si|sí|sim|да|no|nope|n|nein|non|não|нет)( .{0,24})?")) {
            answerHome(open, !rest.matches("(n|nein|non|não|нет).*"));
            return;
        }
        if (called) {
            speak(p, numbers, text);
            return;
        }
        Multa.here().stream()
                .filter(x -> x.askedAt > 0
                        && System.currentTimeMillis() - x.askedAt < 60_000
                        && (x.partner.equals("*") && may(p, x)
                                || x.partner.equals(p.getGameProfile().name())))
                .max(Comparator.comparingLong(x -> x.askedAt))
                .ifPresent(m -> speak(p, List.of(m.is.number), text));
    }

    private static final Pattern STOP = Pattern.compile("\\W*(hey |hi )?\\W*(please )?(stop|halt|stopp|arrête)( (it|that|this|now|everything|please|all))*\\W*");
    /** What every one of them does for itself when all are meant. */
    private static final Pattern EACH = Pattern.compile("\\W*(hey |hi )?\\W*(please )?(come( here| back| to me| with me)*|follow me|wait here|stay here|go home|go to sleep|sleep|eat)( now| please| all)*\\W*");

    /**
     * Without a number all multas are meant, with numbers only those. For their own player it is an order, for all others a wish.
     */
    private static void speak(ServerPlayer p, List<Integer> numbers, String text) {
        List<Multa> meant = numbers.isEmpty() ? Multa.here() : Multa.here().stream().filter(m -> numbers.contains(m.is.number)).toList();
        if (meant.isEmpty()) {
            hear(p, numbers.isEmpty() ? Multa.of(p.getUUID()) : Multa.number(numbers.getFirst()), text);
            return;
        }
        for (int n : numbers) {
            if (meant.stream().noneMatch(m -> m.is.number == n)) {
                tell(p, "multa-" + n + " is not in the world.");
            }
        }
        // a villager listens to everybody who calls it by its name; to a word for all only the nearest one, if they have none of their own
        boolean none = meant.stream().noneMatch(m -> !Bond.free(m) && may(p, m));
        Multa neighbour = !numbers.isEmpty() || !none ? null : meant.stream().filter(m -> Bond.free(m) && m.body.level() == p.level() && m.body.distanceTo(p) < 64).min(Comparator.comparingDouble(m -> m.body.distanceTo(p))).orElse(null);
        List<Multa> own = meant.stream().filter(m -> Bond.free(m) ? !numbers.isEmpty() || m == neighbour : may(p, m)).toList(), others = meant.stream().filter(m -> !own.contains(m)).toList();
        String plain = NAME.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
        boolean stop = STOP.matcher(plain).matches();
        if (own.size() == 1 || stop || EACH.matcher(plain).matches() || own.stream().anyMatch(m -> m.brain.cannot() != null)) {
            own.forEach(m -> hear(p, m, text));
        } else if (!own.isEmpty()) {
            crowd(p, own, text);
        }
        if (stop) {
            others.stream().filter(m -> !numbers.isEmpty()).forEach(m -> {
                if (manages(p, m)) {
                    hear(p, m, text);
                } else {
                    tell(p, m.name() + " only stops for " + m.is.playerName + ".");
                }
            });
        } else if (!others.isEmpty()) {
            others.stream().filter(m -> !numbers.isEmpty() && Keys.hasOwn(m.is.player)).forEach(m -> tell(p, m.name() + " thinks with the private key of " + m.is.playerName + ", so only " + m.is.playerName + " can talk to it."));
            Social.asked(p, others.stream().filter(m -> !Keys.hasOwn(m.is.player)).toList(), text);
        }
    }

    /** One of them speaks for all and shares the work out; else each would do all of it. The one with the least to do takes that on. */
    private static void crowd(ServerPlayer p, List<Multa> own, String text) {
        Multa lead = own.stream().min(Comparator.comparingInt((Multa m) -> (m.brain.busy() ? 4 : 0) + (m.brain.living() ? 1 : m.brain.postName.isEmpty() ? 0 : 2)).thenComparingInt(m -> m.is.number)).orElseThrow();
        String all = String.join("; ", own.stream().filter(m -> m != lead).map(m -> m.name() + " (" + Tools.cut(m.brain.doing(), 100) + ", at " + Things.at(m.body.blockPosition()) + ")").toList());
        hear(p, lead, text + "\n(This was said to all of you, and you speak for the group. The others: " + all
                + ". If it is work, decide who does what and hand out their parts with share_work in your first answer, then do your own part; for one building draw it first, then share it. Do not take away a standing order from anybody unless the player wants that. If it is only talk or a question, answer for all of you.)");
    }

    /** The parts that the one who speaks for the group hands out; the order stays the order of the player. */
    static String share(JsonObject a) {
        Multa me = Multa.cur;
        List<String> given = new ArrayList<>(), not = new ArrayList<>();
        for (String t : Life.strings(a, "tasks")) {
            Matcher n = Pattern.compile("(?is)^\\W*multa-?(\\d{1,6})\\W+(.+)$").matcher(t.trim());
            Multa m = n.matches() ? Multa.number(Integer.parseInt(n.group(1))) : null;
            if (m == null || m == me || m.body == null || !m.is.player.equals(me.is.player)) {
                not.add(Tools.cut(t, 60) + (n.matches() ? m == me ? " (that is you: do it yourself)" : m == null || m.body == null ? " (not here)" : " (belongs to somebody else: ask in the chat)" : " (begin with multa-x:)"));
                continue;
            }
            m.partner = me.partner;
            String part = Tools.cut(n.group(2), 500);
            m.with(() -> m.brain.hear(me.brain.wish.isEmpty() ? me.is.playerName + ": (to all of you)" : me.brain.wish.replaceAll("(?s)\n\\(This was said to all.*", ""),
                    "(" + me.name() + " shares the work out. Your part, and only that: " + part + ")", ""));
            m.brain.lead = me;
            given.add(m.name());
        }
        return (given.isEmpty() ? Job.FAILED + "nothing was handed out" : "ok: " + String.join(", ", given) + " will do it") + (not.isEmpty() ? "" : "; not: " + String.join("; ", not)) + (given.isEmpty() ? "" : ". Now do your own part");
    }

    private static void hear(ServerPlayer p, Multa m, String text) {
        if (m == null || m.body == null) {
            tell(
                    p,
                    m == null || m.is.player.equals(p.getUUID())
                            ? "Your multa is not in the world. Bring it with /multa spawn"
                            : m.name() + " is not in the world.");
            return;
        }
        if (!manages(p, m) && !Bond.free(m)) {
            tell(p, m.name() + " only listens to " + m.is.playerName + ". Get your own with /multa spawn");
            return;
        }
        m.with(() -> {
            m.partner = p.getGameProfile().name();
            m.askedAt = 0;
            Bond.heard(m, p, text);
            if (STOP.matcher(NAME.matcher(text).replaceAll("").toLowerCase(Locale.ROOT)).matches()) {
                if (Bond.free(m) && !may(p, m)) {
                    tell(p, m.name() + (m.is.serving.isEmpty() ? " is a villager and lives its own life." : " is busy for " + m.is.serving + "."));
                    return;
                }
                m.brain.stop();
                say("Stopped.");
                return;
            }
            String no = m.brain.cannot();
            if (no != null) {
                Simple.hear(m.partner, text, no);
            } else if (Keys.hasOwn(m.is.player) && !p.getUUID().equals(m.is.player)) {
                tell(
                        p,
                        m.name() + " thinks with the private key of " + m.is.playerName + ", so only " + m.is.playerName
                                + " can give it tasks.");
            } else {
                m.is.serving = Bond.free(m) ? m.partner : "";
                m.brain.hear(m.partner, text, Marks.heard(p));
            }
        });
    }

    private static void ties(CommandContext<CommandSourceStack> c) {
        Multa m = Multa.cur;
        tell(c, m.name() + " is " + (Bond.free(m) ? "a villager." : "the companion of " + m.is.playerName + "."));
        m.is.ties.values().forEach(t -> tell(c, Bond.history(m, t.name).replace("you like them", "it likes them").replace("hit you", "hit it").replace("your boss", "its boss")));
    }

    private static void lives(CommandContext<CommandSourceStack> c, String place, String wish) {
        com.google.gson.JsonObject a = new com.google.gson.JsonObject();
        a.addProperty("place", place);
        a.addProperty("wish", wish);
        if (c.getSource().getPlayer() != null) {
            Multa.cur.partner = c.getSource().getPlayer().getGameProfile().name();
        }
        String r = Life.live(a).tick();
        tell(c, Job.ok(r) ? "It lives its own life at " + place + " now, also when you are gone. It may cut trees and dig there, but leaves everything built, and all chests but its own, alone. Call it back with /multa come, /multa live stop or in the chat; /multa diary tells what it did."
                : r.replaceFirst("^failed: ", ""));
    }

    private static String marked(CommandContext<CommandSourceStack> c, boolean looked) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null) {
            return "Only a player can stand somewhere.";
        }
        Marks.Stand s = Marks.stand(p);
        return looked && s.looks() == null ? "You are not looking at a block."
                : Marks.set(StringArgumentType.getString(c, "name"), looked ? s.looks() : s.feet(), s.dimension(), p.getGameProfile().name(), !looked).replaceFirst("^(ok|failed): ", "");
    }

    // ---- places

    static String addPlace(String name, BlockPos p, int radius) {
        String n = Things.clean(name);
        if (n.isEmpty() || n.length() > 24) {
            return Job.FAILED + "a place needs a short name";
        }
        if (n.equals("home")) {
            return "ok: " + Multa.cur.home(Acts.level(), p);
        }
        if (Settings.world.places().containsKey(n)) {
            return Job.FAILED + n + " exists already; forget it first with forget_place";
        }
        put(Settings.key(n), Guard.dimension(Acts.level()), p, radius);
        Settings.world.places.get(Settings.key(n)).owner = Multa.cur.is.number;
        Settings.save();
        return "ok: " + n + " is at " + Things.at(p) + "; nothing within " + radius
                + " blocks of it will be broken unless a player asks for it";
    }

    private static void put(String n, String dimension, BlockPos p, int radius) {
        Settings.Place place = new Settings.Place();
        place.dimension = dimension;
        place.x = p.getX();
        place.y = p.getY();
        place.z = p.getZ();
        place.radius = radius;
        Settings.world.places.put(n, place);
        Settings.save();
    }

    // ---- the commands

    private static final boolean TEST = Integer.getInteger("multa.people", 0) > 0;

    static void tell(ServerPlayer p, String text) {
        if (TEST) {
            Companion.LOG.info("[tell {}] {}", p.getGameProfile().name(), text);
        }
        p.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.GRAY));
    }

    private static void tell(CommandContext<CommandSourceStack> c, String... lines) {
        for (String l : lines) {
            if (!l.isEmpty() && TEST && c.getSource().getPlayer() != null) {
                tell(c.getSource().getPlayer(), l);
            } else if (!l.isEmpty()) {
                c.getSource().sendSystemMessage(Component.literal(l).withStyle(ChatFormatting.GRAY));
            }
        }
    }

    private record Help(String use, String about, boolean admin) {}

    private static final List<Help> HELP = new ArrayList<>();

    private static LiteralArgumentBuilder<CommandSourceStack> command(
            String word, String use, String about, boolean forAdmin) {
        HELP.add(new Help("/multa " + word + (use.isEmpty() ? "" : " " + use), about, forAdmin));
        return forAdmin ? Game.shownTo(Commands.literal(word), Talk::admin) : Commands.literal(word);
    }

    private interface What {
        void run(CommandContext<CommandSourceStack> c);
    }

    private interface Quiet extends Command<CommandSourceStack> {
        @Override
        int run(CommandContext<CommandSourceStack> c);
    }

    private static Quiet open(What what) {
        return c -> {
            what.run(c);
            return 1;
        };
    }

    /** Asked again when it runs, because "execute as" changes who asks. */
    private static Quiet admins(What what) {
        return c -> {
            if (!admin(c.getSource())) {
                c.getSource().sendFailure(Component.literal("Only an admin of multa can do this."));
                return 0;
            }
            what.run(c);
            return 1;
        };
    }

    /** Runs something for the multa that is meant: with a number that one, otherwise the own one. */
    private static Quiet own(boolean present, boolean changes, What what) {
        return own(present, changes, false, what);
    }

    private static Quiet own(boolean present, boolean changes, boolean admins, What what) {
        return c -> {
            ServerPlayer p = c.getSource().getPlayer();
            boolean numbered =
                    c.getNodes().stream().anyMatch(n -> n.getNode().getName().equals("number"));
            Multa m = numbered ? Multa.number(IntegerArgumentType.getInteger(c, "number")) : mine(p);
            if (m == null || present && m.body == null) {
                tell(
                        c,
                        numbered || p == null
                                ? "That multa is not in the world; /multa list shows who is."
                                : "Your multa is not in the world. Bring it with /multa spawn");
                return 0;
            }
            if (changes && !(p == null ? admin(c.getSource()) : may(p, m) || admins && admin(p))) {
                tell(c, m.name() + (Bond.free(m) ? " is a villager: ask it in the chat." : " goes with " + m.is.playerName + "."));
                return 0;
            }
            m.with(() -> what.run(c));
            return 1;
        };
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Integer> number() {
        return Commands.argument("number", Game.whole(1));
    }

    /** Where it is exactly only its boss and admins get to read; everybody else the direction. */
    private static String seen(CommandContext<CommandSourceStack> c, Multa m, String text) {
        ServerPlayer p = c.getSource().getPlayer();
        return p == null || may(p, m) || admin(p) || m.body == null ? text
                : text.replaceAll("at -?\\d+ -?\\d+ -?\\d+", p.level() != m.body.level() ? "in another dimension" : "to the " + Bond.way(p.blockPosition(), m.body.blockPosition()));
    }

    private static final What STATUS = c -> {
        Multa m = Multa.cur;
        if (m.body == null) {
            tell(c, m.name() + " is not in the world.");
            return;
        }
        tell(
                c,
                m.name() + " " + (Bond.free(m) ? "(a villager)" : Bond.whose(m)) + " is " + seen(c, m, Tools.status()),
                "Doing: " + m.brain.doing(),
                "Bag: " + Things.list(Things.count(m.body.getInventory().getNonEquipmentItems())),
                "Level " + Settings.now.level + ", model "
                        + (Settings.now.model.isEmpty() ? "not set" : Settings.now.model) + ", "
                        + Keys.which(m.is.player) + ", conversation " + m.brain.tokens + " of " + m.brain.window()
                        + " tokens (shortened at 70%)");
    };

    /** Before every other mod, so that none of them gets to see a key: may this message be shown to everybody? */
    static boolean allow(ServerPlayer sender, String text) {
        return Body.ours(sender) || Keys.pass(sender, text);
    }

    static void said(ServerPlayer sender, String text) {
        if (!Body.ours(sender)) {
            Companion.later(1, () -> chat(sender, text)); // first everybody sees the question, then the answer
        }
    }

    static void commands(com.mojang.brigadier.CommandDispatcher<CommandSourceStack> dispatcher) {
        HELP.clear();
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("multa");
        if (Integer.getInteger("multa.people", 0) > 0) { // only for tests: chat of players without a client
            root.then(Commands.literal("test-board").executes(open(c -> person(c, p -> Board.lines(p).forEach(l -> tell(c, "|" + l))))));
            root.then(Commands.literal("test-chat")
                    .then(Commands.argument("text", Game.text())
                            .executes(open(c -> {
                                ServerPlayer p = c.getSource().getPlayer();
                                String text = StringArgumentType.getString(c, "text");
                                if (Keys.pass(p, text)) {
                                    Companion.LOG.info(
                                            "[test-chat] <{}> {}",
                                            p.getGameProfile().name(),
                                            text);
                                    Companion.later(1, () -> chat(p, text));
                                }
                            }))));
        }
        everybody(root);
        forAdmins(root);
        dispatcher.register(root.executes(
                c -> c.getSource().getPlayer() != null && mine(c.getSource().getPlayer()) == null
                        ? help(c)
                        : own(false, false, STATUS).run(c)));
    }

    static void spawn(ServerPlayer p) {
        spawn(p, false);
    }

    private static void spawn(ServerPlayer p, boolean another) {
        String no = Multa.spawn(p, another);
        if (no != null) {
            tell(p, no);
        } else if (Keys.missing(p.getUUID())) {
            tell(
                    p,
                    "It has no key for a language model, so it understands simple English orders: " + Simple.EXAMPLES
                            + ". With a key you can talk to it freely: /multa key");
        }
    }

    private static final String[] GUIDE = {
        "1. /multa spawn, or right-click with a multa bell (5 gold ingots, a stick, an iron nugget). Sneak and right-click sends it away.",
        "2. It asks if this is its home. Say yes where it should live: it comes back there after dying, and protects the place.",
        "3. Talk to it in the chat: \"multa, chop 20 wood\", \"multa, guard me\", \"multa stop\".",
        "4. Without a key it knows simple English orders. With one you can say anything: /multa key",
        "5. /multa help lists all commands."
    };

    private static int help(CommandContext<CommandSourceStack> c) {
        tell(
                c,
                "Bring your own multa with /multa spawn, then write \"multa, ...\" in the chat. \"multa stop\" stops it at once.");
        for (boolean admins : admin(c.getSource()) ? new boolean[] {false, true} : new boolean[] {false}) {
            tell(c, admins ? "For admins:" : "For everybody:");
            HELP.stream().filter(h -> h.admin == admins).forEach(h -> tell(c, h.use + " - " + h.about));
        }
        return 1;
    }

    private static void spawns(CommandContext<CommandSourceStack> c, boolean another) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null || Body.ours(p)) {
            tell(c, "Only a player can have a multa.");
        } else if (!Settings.now.command && !admin(p)) {
            tell(
                    c,
                    "Here a multa is called with a multa bell: craft it from 5 gold ingots, a stick and an iron nugget, then right-click.");
        } else {
            spawn(p, another);
        }
    }

    private static void everybody(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(command("help", "", "this list", false).executes(Talk::help));
        root.then(command("guide", "", "the first steps", false).executes(open(c -> tell(c, GUIDE))));
        root.then(command("spawn", "[new]", "bring your multa into the world, where it left and with all it had; new: another one, if you may have more", false)
                .executes(open(c -> spawns(c, false)))
                .then(Commands.literal("new").executes(open(c -> spawns(c, true)))));
        root.then(command("use", "<number>", "with several multas of your own: which one the commands without a number are for", false)
                .then(number().executes(open(c -> person(c, p -> {
                    int n = IntegerArgumentType.getInteger(c, "number");
                    Multa m = Multa.number(n);
                    if (m == null || !m.is.player.equals(p.getUUID())) {
                        tell(c, "You have no multa-" + n + ".");
                    } else {
                        Multa.MEANT.put(p.getUUID(), n);
                        tell(c, "Commands without a number are for multa-" + n + " now.");
                    }
                })))));
        What leave = c -> {
            String n = Multa.cur.name();
            Multa.cur.dismiss();
            tell(c, n + " has left; it keeps its things.");
        };
        root.then(command("despawn", "[number]", "send your multa away; it keeps its things and its place", false)
                .executes(own(true, true, true, leave))
                .then(number().executes(own(true, true, true, leave))));
        What release = c -> {
            Multa m = Multa.cur;
            if (Bond.free(m)) {
                tell(c, m.name() + " is a villager already.");
            } else {
                String name = m.is.playerName;
                Bond.release(m, name + " let me go");
                tell(c, m.name() + " is a villager now, with a life of its own. Ask it to follow you, and it is a companion again.");
            }
        };
        root.then(command("release", "[number]", "let your companion go: it becomes a villager with a life of its own", false)
                .executes(own(true, true, true, release))
                .then(number().executes(own(true, true, true, release))));
        root.then(command("ties", "[number]", "with whom it goes, and how it gets along with everybody", false)
                .executes(own(false, false, Talk::ties))
                .then(number().executes(own(false, false, Talk::ties))));
        root.then(command("list", "", "all multas and whose they are", false).executes(open(c -> {
            if (Multa.ALL.isEmpty()) {
                tell(c, "There are none yet. /multa spawn");
            }
            Multa.ALL.forEach(m -> tell(
                    c,
                    m.name() + " " + Bond.whose(m) + ": "
                            + (m.body == null
                                    ? "not here"
                                    : seen(c, m, "at " + Things.at(m.body.blockPosition()) + ", doing " + m.brain.doing()))));
        })));
        root.then(command("ask", "<text>", "talk to it without the others reading your question", false)
                .then(Commands.argument("text", Game.text())
                        .executes(open(c -> {
                            String text = StringArgumentType.getString(c, "text");
                            if (c.getSource().getPlayer() != null) {
                                List<Integer> to = new ArrayList<>();
                                Matcher n = NAME.matcher(text);
                                while (n.find()) {
                                    if (n.group(1) != null) {
                                        to.add(Integer.parseInt(n.group(1)));
                                    }
                                }
                                Multa own = Multa.of(c.getSource().getPlayer().getUUID());
                                speak(c.getSource().getPlayer(), to.isEmpty() && own != null ? List.of(own.is.number) : to, text);
                            }
                        }))));
        What stop = c -> {
            Multa.cur.brain.stop();
            tell(c, "Stopped.");
        };
        root.then(command("stop", "[number]", "stop everything it is doing", false)
                .executes(own(true, true, true, stop))
                .then(number().executes(own(true, true, true, stop))));
        root.then(command("status", "[number]", "where it is, what it does, what it carries", false)
                .executes(own(false, false, STATUS))
                .then(number().executes(own(false, false, STATUS))));
        root.then(command("come", "", "let it walk to you, without using the model", false)
                .executes(own(
                        true,
                        true,
                        c -> free(
                                c,
                                () -> Tools.goTo(
                                        c.getSource().getPlayer() == null
                                                ? ""
                                                : c.getSource()
                                                        .getPlayer()
                                                        .getGameProfile()
                                                        .name())))));
        root.then(command("home", "", "let it walk home, without using the model", false)
                .executes(own(true, true, c -> {
                    if (Multa.cur.is.home.isEmpty()) {
                        tell(c, "It has no home yet. Stand there and type /multa sethome");
                    } else {
                        free(c, () -> Tools.goTo("home"));
                    }
                }))
                .then(Commands.literal("yes").executes(own(true, true, c -> homeAnswer(true))))
                .then(Commands.literal("no").executes(own(true, true, c -> homeAnswer(false)))));
        root.then(command(
                        "sethome", "", "make the spot where you stand its home; it comes back there after dying", false)
                .executes(own(
                        true,
                        true,
                        c -> say(Multa.cur.home(
                                c.getSource().getLevel(),
                                BlockPos.containing(c.getSource().getPosition()))))));
        root.then(command("board", "", "show or hide the board at the side of your screen, only for you", false)
                .executes(open(c -> {
                    ServerPlayer p = c.getSource().getPlayer();
                    if (p != null) {
                        tell(c, Board.toggle(p) ? "The board is on for you." : "The board is off for you.");
                    }
                })));
        root.then(command(
                        "key",
                        "[remove | remove shared]",
                        "give a key for the language model, private or shared; it can never be shown, only removed",
                        false)
                .executes(open(c -> {
                    if (c.getSource().getPlayer() == null) {
                        tell(c, "Type /multa key in the game, or write the shared key into config/multa/key.");
                    } else {
                        Keys.ask(c.getSource().getPlayer());
                    }
                }))
                .then(Commands.literal("private").executes(open(c -> person(c, p -> Keys.choose(p, false)))))
                .then(Commands.literal("shared").executes(open(c -> person(c, p -> Keys.choose(p, true)))))
                .then(Commands.literal("remove")
                        .executes(open(c -> person(c, p -> Keys.remove(p, false, t -> tell(c, t)))))
                        .then(Commands.literal("shared").executes(open(c -> {
                            if (c.getSource().getPlayer() != null || admin(c.getSource())) {
                                Keys.remove(c.getSource().getPlayer(), true, t -> tell(c, t));
                            }
                        })))));
        root.then(command("limit", "<dollars a day>", "the most your private key may spend a day", false)
                .then(Commands.argument("dollars", Game.number(0, 1000))
                        .executes(open(c -> person(c, p -> {
                            Settings.now.limits.put(p.getUUID().toString(), DoubleArgumentType.getDouble(c, "dollars"));
                            Settings.save();
                            tell(c, "Your private key spends at most $" + Settings.now.limit(p.getUUID()) + " a day.");
                        })))));
        root.then(command("usage", "", "tokens and money, today and this month", false)
                .executes(open(c -> {
                    tell(c, "Today, with the shared key: " + Usage.today());
                    if (Usage.each().size() > 1) {
                        Usage.each()
                                .forEach((n, s) -> tell(
                                        c,
                                        "  " + n + ": " + s.requests + " requests, $"
                                                + String.format(Locale.ROOT, "%.4f", s.dollars)));
                    }
                    tell(
                            c,
                            "This month: " + Usage.month(),
                            "Limits: $" + Settings.now.dollarsPerDay + " a day, $" + Settings.now.dollarsPerMonth
                                    + " a month",
                            Brain.thinks.isEmpty()
                                    ? ""
                                    : "Careful: " + Brain.thinks + " is thinking although it was told not to.");
                    ServerPlayer p = c.getSource().getPlayer();
                    boolean own = p != null && Keys.hasOwn(p.getUUID());
                    if (own) {
                        tell(
                                c,
                                "Your private key today: " + Usage.own(p.getUUID()) + ". Limit: $"
                                        + Settings.now.limit(p.getUUID()) + " a day. Only you can see this.");
                    }
                    Brain.credit(own ? Keys.of(p.getUUID()) : Keys.shared(), t -> tell(c, t));
                })));
        root.then(command("server", "", "memory, processor and speed of the server", false)
                .executes(open(c -> tell(c, Usage.server().toArray(String[]::new)))));
        root.then(command("log", "[lines]", "its last calls and their results", false)
                .executes(own(false, false, c -> log(c, 8)))
                .then(Commands.argument("lines", Game.whole(1, 50))
                        .executes(own(false, false, c -> log(c, IntegerArgumentType.getInteger(c, "lines"))))));
        root.then(command("note", "", "the note it wrote for itself", false)
                .executes(own(
                        false,
                        false,
                        c -> tell(c, Multa.cur.brain.note.isBlank() ? "The note is empty." : Multa.cur.brain.note))));
        root.then(command("shorten", "", "shorten the conversation now", false).executes(own(true, true, c -> {
            Multa.cur.brain.shorten();
            tell(c, "Done.");
        })));
        root.then(command("forget", "", "empty its note and its memory of the conversation", false)
                .executes(own(false, true, c -> {
                    Multa.cur.brain.forget();
                    tell(c, "It starts afresh.");
                })));
        root.then(command("tools", "", "what it can do at the present level", false)
                .executes(open(c ->
                        Tools.forLevel(Settings.now.level).forEach(t -> tell(c, t.name() + " - " + t.about())))));
        root.then(command("places", "", "the named places and how far around them blocks are protected", false)
                .executes(open(c -> {
                    Map<String, Settings.Place> known = placesFor(c);
                    if (known.isEmpty()) {
                        tell(c, "No places yet.");
                    }
                    known.forEach((n, p) -> tell(
                            c,
                            n + ": " + p.x + " " + p.y + " " + p.z + " in " + p.dimension.replace("minecraft:", "")
                                    + ", " + p.radius + " blocks protected"));
                })));
        root.then(command("rules", "", "the rules and their present values", false)
                .executes(open(
                        c -> Settings.RULES.forEach(r -> tell(c, r.name() + " = " + r.value() + " - " + r.about())))));
    }

    /** Admins see all places, because they look after the protection; others the common ones and those of their own multa. */
    private static Map<String, Settings.Place> placesFor(CommandContext<CommandSourceStack> c) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null || admin(c.getSource())) {
            return Settings.world.places;
        }
        Map<String, Settings.Place>[] out = new Map[] {Map.of()};
        Multa m = Multa.of(p.getUUID());
        if (m == null) {
            Map<String, Settings.Place> common = new java.util.TreeMap<>(Settings.world.places);
            common.values().removeIf(x -> x.owner != 0);
            return common;
        }
        m.with(() -> out[0] = Settings.world.places());
        return out[0];
    }

    private static void person(CommandContext<CommandSourceStack> c, Consumer<ServerPlayer> what) {
        if (c.getSource().getPlayer() == null) {
            tell(c, "Only a player can do this.");
        } else {
            what.accept(c.getSource().getPlayer());
        }
    }

    private static void homeAnswer(boolean yes) {
        if (Multa.cur.homeOpen) {
            answerHome(Multa.cur, yes);
        }
    }

    private static void forAdmins(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(command("villager", "[new]", "put a villager here: a multa without a boss, with a life of its own; new: another one, even if one is away", true)
                .executes(admins(c -> person(c, p -> tell(c, java.util.Objects.requireNonNullElse(Multa.villager(p, false), "It is here and begins its own life.")))))
                .then(Commands.literal("new").executes(admins(c -> person(c, p -> tell(c, java.util.Objects.requireNonNullElse(Multa.villager(p, true), "It is here and begins its own life.")))))));
        root.then(command("boss", "<number> <player>", "say with whom a multa goes", true)
                .then(number().then(Commands.argument("player", Game.word())
                        .suggests(Game.offer(() -> Companion.server.getPlayerList().getPlayers().stream().filter(p -> !Body.ours(p)).map(p -> p.getGameProfile().name())))
                        .executes(admins(c -> own(true, true, true, x -> {
                            ServerPlayer p = Companion.server.getPlayerList().getPlayerByName(StringArgumentType.getString(x, "player"));
                            if (p == null || Body.ours(p)) {
                                tell(x, "There is no such player in the game.");
                            } else {
                                Bond.join(Multa.cur, p);
                                tell(x, Multa.cur.name() + " goes with " + p.getGameProfile().name() + " now.");
                            }
                        }).run(c))))));
        root.then(command("set", "<rule> <value>", "change a rule at once; /multa rules lists them", true)
                .then(Commands.argument("rule", Game.word())
                        .suggests(Game.offer(() -> Settings.RULES.stream().map(Settings.Rule::name)))
                        .then(Commands.argument("value", Game.word())
                                .executes(admins(c -> {
                                    String n = StringArgumentType.getString(c, "rule");
                                    Settings.Rule r = Settings.RULES.stream()
                                            .filter(x -> x.name().equals(n))
                                            .findFirst()
                                            .orElse(null);
                                    String no = r == null
                                            ? "There is no rule " + n + "; /multa rules lists them."
                                            : r.change(StringArgumentType.getString(c, "value"));
                                    tell(c, no != null ? no : r.name() + " is now " + r.value() + ".");
                                })))));
        root.then(command("live", "<place> | stop", "let it live its own life at a named place or here until you call it back; it dreams, gathers, builds and keeps a diary", false)
                .executes(own(true, true, c -> lives(c, "here", "")))
                .then(Commands.literal("stop").executes(own(true, true, c -> tell(c, Life.end().replaceFirst("^(ok|failed): ", "")))))
                .then(places().executes(own(true, true, c -> lives(c, StringArgumentType.getString(c, "name"), "")))
                        .then(Commands.argument("wish", Game.text()).executes(own(true, true, c -> lives(c, StringArgumentType.getString(c, "name"), StringArgumentType.getString(c, "wish")))))));
        root.then(command("diary", "[entries]", "what it did and thought in its own life", false)
                .executes(own(false, false, c -> tell(c, Life.diary("", 8).replaceFirst("^(ok|failed): ", "").split("\n"))))
                .then(Commands.argument("entries", Game.whole(1, 100)).executes(own(false, false, c -> tell(c, Life.diary("", IntegerArgumentType.getInteger(c, "entries")).replaceFirst("^(ok|failed): ", "").split("\n"))))));
        root.then(command("mark", "<name> [look]", "keep the spot where you stand, or the block you look at, for example as corner1 and corner2", false)
                .then(Commands.argument("name", Game.word())
                        .executes(own(true, true, c -> marked(c, false)))
                        .then(Commands.literal("look").executes(own(true, true, c -> marked(c, true))))));
        root.then(command(
                        "place",
                        "add <name> [radius] | radius <name> <blocks> | remove <name>",
                        "name and protect the spot where you stand, change how far, or forget it",
                        true)
                .then(Commands.literal("add")
                        .then(Commands.argument("name", Game.word())
                                .executes(admins(c -> place(c, Settings.now.radius)))
                                .then(Commands.argument("radius", Game.whole(0, 1000))
                                        .executes(admins(c -> place(c, IntegerArgumentType.getInteger(c, "radius")))))))
                .then(Commands.literal("radius")
                        .then(places().then(Commands.argument("radius", Game.whole(0, 1000))
                                .executes(admins(c -> {
                                    String n = StringArgumentType.getString(c, "name");
                                    Settings.Place p = Settings.world.places.get(n);
                                    if (p != null) {
                                        p.radius = IntegerArgumentType.getInteger(c, "radius");
                                        Settings.save();
                                    }
                                    tell(
                                            c,
                                            p == null
                                                    ? "There is no place called " + n + "."
                                                    : p.radius + " blocks around " + n + " are protected now.");
                                })))))
                .then(Commands.literal("remove").then(places().executes(admins(c -> {
                    String n = StringArgumentType.getString(c, "name");
                    boolean was = Settings.world.places.remove(n) != null;
                    Multa.ALL.stream().filter(m -> m.is.home.equals(n)).forEach(m -> m.is.home = "");
                    Settings.save();
                    tell(c, was ? n + " is no longer protected." : "There is no place called " + n + ".");
                })))));
        root.then(command(
                        "budget", "<dollars a day> <dollars a month>", "they stop thinking when this is used up", true)
                .then(Commands.argument("day", Game.number(0, 1000))
                        .then(Commands.argument("month", Game.number(0, 10000))
                                .executes(admins(c -> {
                                    Settings.now.dollarsPerDay = DoubleArgumentType.getDouble(c, "day");
                                    Settings.now.dollarsPerMonth = DoubleArgumentType.getDouble(c, "month");
                                    Settings.save();
                                    tell(
                                            c,
                                            "At most $"
                                                    + java.math.BigDecimal.valueOf(Settings.now.dollarsPerDay)
                                                            .toPlainString()
                                                    + " a day and $" + Settings.now.dollarsPerMonth
                                                    + " a month, all multas together.");
                                })))));
        root.then(command("credit", "", "what is spent and left this month, and how long it lasts", true)
                .executes(admins(c -> {
                    tell(c, Usage.outlook().toArray(String[]::new));
                    Brain.credit(Keys.shared(), t -> tell(c, t));
                })));
        root.then(command("allow", "<player> <number>", "how many multas a player may have; without this one, admins as many as fit", true)
                .then(Commands.argument("player", Game.word())
                        .suggests(Game.offer(() -> Companion.server.getPlayerList().getPlayers().stream().filter(p -> !Body.ours(p)).map(p -> p.getGameProfile().name())))
                        .then(Commands.argument("count", Game.whole(0, 50)).executes(admins(c -> {
                            String n = StringArgumentType.getString(c, "player");
                            int most = IntegerArgumentType.getInteger(c, "count");
                            Settings.now.allow.put(n.toLowerCase(Locale.ROOT), most);
                            Settings.save();
                            tell(c, n + " may have " + most + (most == 1 ? " multa." : " multas.") + (most > Settings.now.together ? " But only " + Settings.now.together + " may be in the world together; see /multa set together." : ""));
                        })))));
        root.then(command("model", "<name>", "which model they use, as written on openrouter.ai", true)
                .then(Commands.argument("name", Game.text())
                        .executes(admins(c -> {
                            stopAll();
                            Settings.now.model =
                                    StringArgumentType.getString(c, "name").trim();
                            Settings.save();
                            Brain.learnWindow();
                            tell(c, "The model is now " + Settings.now.model + ".");
                        }))));
        root.then(command(
                        "url",
                        "<address>",
                        "where the model runs, if not on OpenRouter; any address that speaks the OpenAI format",
                        true)
                .then(Commands.argument("url", Game.text())
                        .executes(admins(c -> url(
                                c, StringArgumentType.getString(c, "url").trim().replaceAll("/+$", ""))))));
        root.then(command("level", "<1-5>", "1 = whole jobs, the easiest; 5 = bare hands, the hardest", true)
                .then(Commands.argument("level", Game.whole(1, 5))
                        .executes(admins(c -> {
                            stopAll();
                            Settings.now.level = IntegerArgumentType.getInteger(c, "level");
                            Settings.save();
                            tell(
                                    c,
                                    "Level " + Settings.now.level + ": "
                                            + String.join(
                                                    ", ",
                                                    Tools.forLevel(Settings.now.level).stream()
                                                            .map(Tools.Tool::name)
                                                            .toList()));
                        }))));
        root.then(command("window", "<tokens>", "how long a conversation may get; it is shortened at 70%", true)
                .then(Commands.argument("tokens", Game.whole(8000, 1000000))
                        .executes(admins(c -> {
                            Settings.now.context = IntegerArgumentType.getInteger(c, "tokens");
                            Settings.save();
                            tell(c, "At most " + Settings.now.context + " tokens.");
                        }))));
        root.then(command(
                        "admin",
                        "add <player> | remove <player>",
                        "who may use these commands; with an empty list all operators may",
                        true)
                .executes(admins(c -> tell(
                        c,
                        Settings.now.admins.isEmpty()
                                ? "All operators are admins of multa."
                                : "Admins of multa: " + String.join(", ", Settings.now.admins))))
                .then(Commands.literal("add")
                        .then(Commands.argument("player", Game.word())
                                .executes(admins(c -> {
                                    ServerPlayer p = c.getSource().getPlayer();
                                    for (String n : p == null
                                            ? List.of(StringArgumentType.getString(c, "player"))
                                            : List.of(
                                                    p.getGameProfile().name(),
                                                    StringArgumentType.getString(c, "player"))) {
                                        if (Settings.now.admins.stream().noneMatch(n::equalsIgnoreCase)) {
                                            Settings.now.admins.add(n);
                                        }
                                    }
                                    adminsChanged(c);
                                }))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("player", Game.word())
                                .executes(admins(c -> {
                                    Settings.now.admins.removeIf(
                                            StringArgumentType.getString(c, "player")::equalsIgnoreCase);
                                    adminsChanged(c);
                                })))));
        root.then(command(
                        "do",
                        "<tool> <json>",
                        "let your multa run one tool directly, without the model and for free",
                        true)
                .then(Commands.argument("tool", Game.word())
                        .executes(admins(
                                c -> own(true, true, x -> direct(x, "{}")).run(c)))
                        .then(Commands.argument("json", Game.text())
                                .executes(admins(c -> own(
                                                true, true, x -> direct(x, StringArgumentType.getString(x, "json")))
                                        .run(c))))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> places() {
        return Commands.argument("name", Game.word())
                .suggests(Game.offer(() -> Settings.world.places.keySet().stream()));
    }

    private static void adminsChanged(CommandContext<CommandSourceStack> c) {
        Settings.save();
        Companion.server
                .getPlayerList()
                .getPlayers()
                .forEach(Companion.server.getCommands()::sendCommands); // so that the right commands are offered
        tell(
                c,
                Settings.now.admins.isEmpty()
                        ? "The list is empty: all operators are admins of multa."
                        : "Admins of multa: " + String.join(", ", Settings.now.admins));
    }

    private static void stopAll() {
        Multa.here().forEach(m -> m.with(m.brain::stop));
    }

    /** A key is only ever sent to the address it was given for. */
    private static void url(CommandContext<CommandSourceStack> c, String url) {
        String to;
        try {
            to = URI.create(url).getAuthority();
            if (to == null || !url.matches("https?://.*")) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            tell(c, "That is not an address; it looks like https://openrouter.ai/api/v1");
            return;
        }
        stopAll();
        boolean had = !Keys.shared().isEmpty(), other = !Keys.address(url).equals(Keys.address(Settings.now.url));
        if (had && other) {
            try {
                Keys.shared("");
            } catch (IOException e) {
                Companion.LOG.error("could not remove the key", e);
                tell(c, "The old key could not be removed, so the address stays as it was.");
                return;
            }
        }
        Settings.now.url = url;
        Settings.save();
        Brain.learnWindow();
        tell(
                c,
                "They now ask " + url + ".",
                had && other
                        ? "The shared key was removed, because it belongs to the other address. Give a new one with /multa key if this one needs it."
                        : "",
                "Private keys stay with the address they were given for and are not used for another one.");
    }

    /** A job somebody starts by command; it does not cut off a task that is already running. */
    private static void free(CommandContext<CommandSourceStack> c, Supplier<Job> job) {
        Brain brain = Multa.cur.brain;
        if (brain.busy()) {
            tell(c, "It is busy (" + brain.doing() + "). /multa stop first.");
        } else {
            brain.direct(job.get());
            tell(c, "On the way.");
        }
    }

    private static void direct(CommandContext<CommandSourceStack> c, String json) {
        try {
            JsonObject args = JsonParser.parseString(json).getAsJsonObject();
            String tool = StringArgumentType.getString(c, "tool");
            int level = 1;
            while (level < 5
                    && Tools.forLevel(level).stream().noneMatch(t -> t.name().equals(tool))) {
                level++;
            }
            Multa.cur.brain.direct(Tools.start(tool, args, level));
        } catch (RuntimeException e) {
            tell(c, "That is not readable: " + e.getMessage());
        }
    }

    private static void log(CommandContext<CommandSourceStack> c, int lines) {
        List<String> l = Multa.cur.brain.calls;
        tell(c, l.isEmpty() ? "No calls yet." : String.join("\n", l.subList(Math.max(0, l.size() - lines), l.size())));
    }

    private static void place(CommandContext<CommandSourceStack> c, int radius) {
        BlockPos at = BlockPos.containing(c.getSource().getPosition());
        String n = Things.clean(StringArgumentType.getString(c, "name"));
        put(n, Guard.dimension(c.getSource().getLevel()), at, radius);
        tell(c, n + " is at " + Things.at(at) + "; " + radius + " blocks around it are protected.");
    }
}
