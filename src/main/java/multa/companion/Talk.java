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
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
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
        String t = text.replaceAll("[*`#]{1,3}", "")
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
        return m.is.player.equals(p.getUUID()) || Settings.now.share || admin(p);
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
        Matcher name = NAME.matcher(text);
        boolean called = name.find();
        String rest = name.replaceAll("")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L} ]", "")
                .trim();
        Multa own = Multa.of(p.getUUID());
        if (own != null
                && own.homeOpen
                && own.body != null
                && rest.matches("(yes|yep|yeah|y|ja|oui|si|sí|sim|да|no|nope|n|nein|non|não|нет)( .{0,24})?")) {
            answerHome(own, !rest.matches("(n|nein|non|não|нет).*"));
            return;
        }
        Multa m;
        if (!called) {
            m = Multa.here().stream()
                    .filter(x -> x.askedAt > 0
                            && System.currentTimeMillis() - x.askedAt < 60_000
                            && (x.partner.equals("*") && may(p, x)
                                    || x.partner.equals(p.getGameProfile().name())))
                    .max(Comparator.comparingLong(x -> x.askedAt))
                    .orElse(null);
            if (m == null) {
                return;
            }
        } else {
            m = name.reset().find() && name.group(1) != null ? Multa.number(Integer.parseInt(name.group(1))) : mine(p);
        }
        hear(p, m, text);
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
        if (!may(p, m)) {
            tell(p, m.name() + " only listens to " + m.is.playerName + ". Get your own with /multa spawn");
            return;
        }
        m.with(() -> {
            m.partner = p.getGameProfile().name();
            m.askedAt = 0;
            if (NAME.matcher(text)
                    .replaceAll("")
                    .toLowerCase(Locale.ROOT)
                    .matches("\\W*(hey |hi )?\\W*(please )?(stop|halt|stopp|arrête)( (it|that|this|now|everything|please|all))*\\W*")) {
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
                m.brain.hear(m.partner, text);
            }
        });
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
        if (Settings.world.places.containsKey(n)) {
            return Job.FAILED + n + " exists already; only an admin can move it, with /multa place";
        }
        put(n, Guard.dimension(Acts.level()), p, radius);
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

    static void tell(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.GRAY));
    }

    private static void tell(CommandContext<CommandSourceStack> c, String... lines) {
        for (String l : lines) {
            if (!l.isEmpty()) {
                c.getSource().sendSystemMessage(Component.literal(l).withStyle(ChatFormatting.GRAY));
            }
        }
    }

    private record Help(String use, String about, boolean admin) {}

    private static final List<Help> HELP = new ArrayList<>();

    private static LiteralArgumentBuilder<CommandSourceStack> command(
            String word, String use, String about, boolean forAdmin) {
        HELP.add(new Help("/multa " + word + (use.isEmpty() ? "" : " " + use), about, forAdmin));
        return Commands.literal(word).requires(s -> !forAdmin || admin(s));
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
            if (changes && !(p == null ? admin(c.getSource()) : may(p, m))) {
                tell(c, m.name() + " belongs to " + m.is.playerName + ".");
                return 0;
            }
            m.with(() -> what.run(c));
            return 1;
        };
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Integer> number() {
        return Commands.argument("number", IntegerArgumentType.integer(1));
    }

    private static final What STATUS = c -> {
        Multa m = Multa.cur;
        if (m.body == null) {
            tell(c, m.name() + " is not in the world.");
            return;
        }
        tell(
                c,
                m.name() + " of " + m.is.playerName + " is " + Tools.status(),
                "Doing: " + m.brain.doing(),
                "Bag: " + Things.list(Things.count(m.body.getInventory().getNonEquipmentItems())),
                "Level " + Settings.now.level + ", model "
                        + (Settings.now.model.isEmpty() ? "not set" : Settings.now.model) + ", "
                        + Keys.which(m.is.player) + ", conversation " + m.brain.tokens + " of " + m.brain.window()
                        + " tokens (shortened at 70%)");
    };

    static void register() {
        // before every other mod, so that none of them gets to see a key
        var first = Identifier.fromNamespaceAndPath("multa", "first");
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.addPhaseOrdering(first, Event.DEFAULT_PHASE);
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register(
                first, (message, sender, bound) -> Body.ours(sender) || Keys.pass(sender, message.signedContent()));
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, bound) -> {
            if (!Body.ours(sender)) {
                Companion.later(
                        1,
                        () -> chat(
                                sender, message.signedContent())); // first everybody sees the question, then the answer
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, access, kind) -> {
            HELP.clear();
            LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("multa");
            if (Integer.getInteger("multa.people", 0) > 0) { // only for tests: chat of players without a client
                root.then(Commands.literal("test-chat")
                        .then(Commands.argument("text", StringArgumentType.greedyString())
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
        });
    }

    static void spawn(ServerPlayer p) {
        String no = Multa.spawn(p);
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

    private static void everybody(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(command("help", "", "this list", false).executes(Talk::help));
        root.then(command("guide", "", "the first steps", false).executes(open(c -> tell(c, GUIDE))));
        root.then(command("spawn", "", "bring your multa into the world, where it left and with all it had", false)
                .executes(open(c -> {
                    ServerPlayer p = c.getSource().getPlayer();
                    if (p == null || Body.ours(p)) {
                        tell(c, "Only a player can have a multa.");
                        return;
                    }
                    if (!Settings.now.command && !admin(p)) {
                        tell(
                                c,
                                "Here a multa is called with a multa bell: craft it from 5 gold ingots, a stick and an iron nugget, then right-click.");
                        return;
                    }
                    spawn(p);
                })));
        What leave = c -> {
            String n = Multa.cur.name();
            Multa.cur.dismiss();
            tell(c, n + " has left; it keeps its things.");
        };
        root.then(command("despawn", "[number]", "send your multa away; it keeps its things and its place", false)
                .executes(own(true, true, leave))
                .then(number().executes(own(true, true, leave))));
        root.then(command("list", "", "all multas and whose they are", false).executes(open(c -> {
            if (Multa.ALL.isEmpty()) {
                tell(c, "There are none yet. /multa spawn");
            }
            Multa.ALL.forEach(m -> tell(
                    c,
                    m.name() + " of " + m.is.playerName + ": "
                            + (m.body == null
                                    ? "not here"
                                    : "at " + Things.at(m.body.blockPosition()) + ", doing " + m.brain.doing())));
        })));
        root.then(command("ask", "<text>", "talk to it without the others reading your question", false)
                .then(Commands.argument("text", StringArgumentType.greedyString())
                        .executes(open(c -> {
                            String text = StringArgumentType.getString(c, "text");
                            if (c.getSource().getPlayer() != null) {
                                Matcher n = NAME.matcher(text);
                                hear(
                                        c.getSource().getPlayer(),
                                        n.find() && n.group(1) != null
                                                ? Multa.number(Integer.parseInt(n.group(1)))
                                                : mine(c.getSource().getPlayer()),
                                        text);
                            }
                        }))));
        What stop = c -> {
            Multa.cur.brain.stop();
            tell(c, "Stopped.");
        };
        root.then(command("stop", "[number]", "stop everything it is doing", false)
                .executes(own(true, true, stop))
                .then(number().executes(own(true, true, stop))));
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
                .then(Commands.argument("dollars", DoubleArgumentType.doubleArg(0, 1000))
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
                .then(Commands.argument("lines", IntegerArgumentType.integer(1, 50))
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
                    if (Settings.world.places.isEmpty()) {
                        tell(c, "No places yet.");
                    }
                    Settings.world.places.forEach((n, p) -> tell(
                            c,
                            n + ": " + p.x + " " + p.y + " " + p.z + " in " + p.dimension.replace("minecraft:", "")
                                    + ", " + p.radius + " blocks protected"));
                })));
        root.then(command("rules", "", "the rules and their present values", false)
                .executes(open(
                        c -> Settings.RULES.forEach(r -> tell(c, r.name() + " = " + r.value() + " - " + r.about())))));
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
        root.then(command("set", "<rule> <value>", "change a rule at once; /multa rules lists them", true)
                .then(Commands.argument("rule", StringArgumentType.word())
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                Settings.RULES.stream().map(Settings.Rule::name), b))
                        .then(Commands.argument("value", StringArgumentType.word())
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
        root.then(command(
                        "place",
                        "add <name> [radius] | radius <name> <blocks> | remove <name>",
                        "name and protect the spot where you stand, change how far, or forget it",
                        true)
                .then(Commands.literal("add")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(admins(c -> place(c, Settings.now.radius)))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(0, 1000))
                                        .executes(admins(c -> place(c, IntegerArgumentType.getInteger(c, "radius")))))))
                .then(Commands.literal("radius")
                        .then(places().then(Commands.argument("radius", IntegerArgumentType.integer(0, 1000))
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
                .then(Commands.argument("day", DoubleArgumentType.doubleArg(0, 1000))
                        .then(Commands.argument("month", DoubleArgumentType.doubleArg(0, 10000))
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
        root.then(command("model", "<name>", "which model they use, as written on openrouter.ai", true)
                .then(Commands.argument("name", StringArgumentType.greedyString())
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
                .then(Commands.argument("url", StringArgumentType.greedyString())
                        .executes(admins(c -> url(
                                c, StringArgumentType.getString(c, "url").trim().replaceAll("/+$", ""))))));
        root.then(command("level", "<1-5>", "1 = whole jobs, the easiest; 5 = bare hands, the hardest", true)
                .then(Commands.argument("level", IntegerArgumentType.integer(1, 5))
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
                .then(Commands.argument("tokens", IntegerArgumentType.integer(8000, 1000000))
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
                        .then(Commands.argument("player", StringArgumentType.word())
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
                        .then(Commands.argument("player", StringArgumentType.word())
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
                .then(Commands.argument("tool", StringArgumentType.word())
                        .executes(admins(
                                c -> own(true, true, x -> direct(x, "{}")).run(c)))
                        .then(Commands.argument("json", StringArgumentType.greedyString())
                                .executes(admins(c -> own(
                                                true, true, x -> direct(x, StringArgumentType.getString(x, "json")))
                                        .run(c))))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> places() {
        return Commands.argument("name", StringArgumentType.word())
                .suggests((c, b) ->
                        net.minecraft.commands.SharedSuggestionProvider.suggest(Settings.world.places.keySet(), b));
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
