package multa.companion;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * The keys for the language model: one shared by everybody, and private ones that only the multa of their player uses.
 * A key is read for every request; it is never kept, shown or logged, and nothing in the game can read it out.
 */
final class Keys {
    private static final Path SHARED = Settings.CONFIG.resolve("key"), PRIVATE = Settings.CONFIG.resolve("keys");
    /** Looks like an API key; such a chat message is never passed on. */
    private static final Pattern SECRET = Pattern.compile("\\bsk-[A-Za-z0-9_-]{16,}");

    /** Where the talk about a new key stands: first private or shared, then the key itself. */
    private record Asked(Boolean shared, long since) {}

    private static final Map<UUID, Asked> ASKED = new HashMap<>();

    private static String read(Path file) {
        try {
            return Files.readString(file).trim();
        } catch (IOException e) {
            return "";
        }
    }

    /** An empty text removes the file. Only the account that runs the game may read it. */
    private static void write(Path file, String text) throws IOException {
        Files.deleteIfExists(file);
        if (text.isEmpty()) {
            return;
        }
        Files.createDirectories(file.getParent());
        Files.createFile(file);
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException e) {
            Companion.LOG.debug("this system has no such file rights");
        }
        Files.writeString(file, text);
    }

    static String address(String url) {
        URI u = URI.create(url);
        return (u.getScheme() + "://" + u.getAuthority()).toLowerCase(Locale.ROOT);
    }

    static String shared() {
        return read(SHARED);
    }

    static void shared(String key) throws IOException {
        write(SHARED, key);
    }

    /** The private key of a player, if it was given for the address in use; it never goes to another one. */
    private static String own(UUID player) {
        String[] p = read(PRIVATE.resolve(player.toString())).split("\n", 2);
        return p.length == 2 && p[0].equals(address(Settings.now.url)) ? p[1].trim() : "";
    }

    static boolean hasOwn(UUID player) {
        return !own(player).isEmpty();
    }

    /** What the multa of this player thinks with: their private key, otherwise the shared one. */
    static String of(UUID player) {
        String own = own(player);
        return own.isEmpty() ? shared() : own;
    }

    /** Addresses out in the world want a key; a model on the own computer or network usually does not. */
    static boolean missing(UUID player) {
        return Settings.now.url.startsWith("https") && of(player).isEmpty();
    }

    static String which(UUID player) {
        return hasOwn(player) ? "the private key of its player" : shared().isEmpty() ? "no key" : "the shared key";
    }

    // ---- giving one in the chat

    private static boolean maySetShared(ServerPlayer p) {
        return shared().isEmpty()
                || Talk.admin(p)
                || Settings.now.sharedBy.equals(p.getUUID().toString());
    }

    static void ask(ServerPlayer p) {
        ASKED.put(p.getUUID(), new Asked(null, System.currentTimeMillis()));
        Talk.tell(p, "Whom is the key for? Answer A or B in the chat, or click:");
        p.sendSystemMessage(Talk.button("[A] private", "/multa key private", ChatFormatting.GREEN)
                .append(Component.literal(" - only your own multa uses it"
                                + (hasOwn(p.getUUID()) ? "; replaces your present one" : ""))
                        .withStyle(ChatFormatting.GRAY)));
        if (maySetShared(p)) {
            p.sendSystemMessage(Talk.button("[B] shared", "/multa key shared", ChatFormatting.AQUA)
                    .append(Component.literal(" - every multa without a private key uses it, and you pay"
                                    + (shared().isEmpty() ? "" : "; replaces the present one"))
                            .withStyle(ChatFormatting.GRAY)));
        } else {
            Talk.tell(p, "[B] shared - not possible: there is a shared key already, and only an admin can replace it");
        }
    }

    static void choose(ServerPlayer p, boolean shared) {
        if (shared && !maySetShared(p)) {
            Talk.tell(p, "There is a shared key already, and only an admin can replace it. Choose A, or write cancel.");
            return;
        }
        ASKED.put(p.getUUID(), new Asked(shared, System.currentTimeMillis()));
        Talk.tell(
                p,
                "Now paste your " + (shared ? "shared" : "private") + " key for " + address(Settings.now.url)
                        + " into the chat and press Enter. Nobody else sees that message, and it is not written to any log. Or write cancel.");
        Talk.tell(
                p,
                "Whoever can open the files of this server can read the key there. Use a separate key with a spending limit.");
    }

    static void gone(ServerPlayer p) {
        ASKED.remove(p.getUUID());
    }

    /** Everything written in the chat comes by here first. False: nobody else gets to see it. */
    static boolean pass(ServerPlayer p, String text) {
        String t = text.trim();
        Asked a = ASKED.get(p.getUUID());
        if (a != null && a.shared == null && System.currentTimeMillis() - a.since > 120_000) {
            gone(p);
            a = null;
        }
        if (a != null && t.equalsIgnoreCase("cancel")) {
            gone(p);
            Talk.tell(p, "Nothing was changed.");
            return false;
        }
        if (a != null && a.shared == null) {
            if (t.matches("(?i)(a|private|b|shared)[.)!]?")) {
                choose(p, t.matches("(?i)(b|shared).?"));
                return false;
            }
            if (t.matches("\\S{20,}")) {
                Talk.tell(
                        p,
                        "Nobody saw that message. First answer A (private) or B (shared), then paste the key again.");
                return false;
            }
        } else if (a != null) { // no time limit here: a late key must not land in the open chat
            if (!t.matches("[!-~]{8,}")) {
                Talk.tell(p, "That is not a key, and nobody saw the message. Paste only the key, or write cancel.");
                return false;
            }
            gone(p);
            store(p, t, a.shared);
            return false;
        }
        if (SECRET.matcher(t).find()) {
            Talk.tell(
                    p,
                    "That looked like a secret key, so your message was not shown to anybody. To give multa a key, type /multa key first.");
            return false;
        }
        return true;
    }

    private static void store(ServerPlayer p, String key, boolean shared) {
        if (shared && !maySetShared(p)) { // somebody else was faster
            Talk.tell(p, "Meanwhile there is a shared key. Nothing was changed.");
            return;
        }
        try {
            if (shared) {
                shared(key);
                Settings.now.sharedBy = p.getUUID().toString();
                Settings.save();
            } else {
                write(PRIVATE.resolve(p.getUUID().toString()), address(Settings.now.url) + "\n" + key);
            }
        } catch (IOException e) {
            Companion.LOG.error("could not store a key", e); // names the file, not the key
            Talk.tell(p, "The key could not be stored; the log of the server says why.");
            return;
        }
        Talk.tell(
                p,
                shared
                        ? "The shared key is stored. All multas without a private key use it, together at most $"
                                + Settings.now.dollarsPerDay + " a day and $" + Settings.now.dollarsPerMonth
                                + " a month (set by the admins)."
                        : "Your private key is stored. Only your own multa uses it, and only you can give it tasks now. It spends at most $"
                                + Settings.now.limit(p.getUUID()) + " a day; change that with /multa limit.");
        Talk.tell(
                p,
                "Nobody can read it in the game, not even you. It can only be removed: /multa key remove"
                        + (shared ? " shared" : ""));
        Brain.learnWindow();
        Brain.credit(key, t -> Talk.tell(p, t));
    }

    static void remove(ServerPlayer p, boolean shared, Consumer<String> out) {
        try {
            if (shared) {
                if (p != null
                        && !Talk.admin(p)
                        && !Settings.now.sharedBy.equals(p.getUUID().toString())) {
                    out.accept("Only an admin, or whoever gave the shared key, can remove it.");
                    return;
                }
                boolean had = !shared().isEmpty();
                shared("");
                Settings.now.sharedBy = "";
                Settings.save();
                out.accept(had ? "The shared key is gone." : "There is no shared key.");
            } else {
                Path file = PRIVATE.resolve(p.getUUID().toString());
                boolean had = Files.exists(file);
                write(file, "");
                out.accept(
                        had
                                ? "Your private key is gone."
                                : "You have no private key here."
                                        + (shared().isEmpty() ? "" : " For the shared one: /multa key remove shared"));
            }
        } catch (IOException e) {
            Companion.LOG.error("could not remove a key", e);
            out.accept("The key could not be removed; the log of the server says why.");
        }
    }
}
