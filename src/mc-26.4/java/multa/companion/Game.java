package multa.companion;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.DoubleArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.network.ClientDebugInfo;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;

/** What the versions of the game call differently; this one is for 26.4. */
final class Game {
    static void swing(Player p) {
        p.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
    }

    static void giveBack(Player p, ItemStack s) {
        p.getInventory().placeItemBackInInventory(s, Prediction.PREDICTED);
    }

    static void drop(Player p, ItemStack s) {
        p.drop(s, true, Prediction.PREDICTED);
    }

    static SignText back(SignBlockEntity sign) {
        return sign.getText(SignTextSlot.BACK);
    }

    /** As a player writes it: the game checks who may, and tells everybody. */
    static void write(SignBlockEntity sign, Player who, boolean front, java.util.List<String> lines) {
        java.util.List<net.minecraft.server.network.FilteredText> text = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            text.add(net.minecraft.server.network.FilteredText.passThrough(i < lines.size() ? lines.get(i) : ""));
        }
        sign.setAllowedPlayerEditor(who.getUUID());
        sign.updateSignText(who, front ? SignTextSlot.FRONT : SignTextSlot.BACK, text);
    }

    static SignText front(SignBlockEntity sign) {
        return sign.getText(SignTextSlot.FRONT);
    }

    static CommonListenerCookie cookie(GameProfile who, ClientInformation info) {
        return new CommonListenerCookie(who, 0, info, false, new ClientDebugInfo());
    }

    // what can be typed after a command

    static ArgumentType<String> word() {
        return StringArgument.word();
    }

    static ArgumentType<String> text() {
        return StringArgument.greedyString();
    }

    static ArgumentType<Integer> whole(int least) {
        return IntegerArgument.integer(least);
    }

    static ArgumentType<Integer> whole(int least, int most) {
        return IntegerArgument.integer(least, most);
    }

    static ArgumentType<Double> number(double least, double most) {
        return DoubleArgument.doubleArg(least, most);
    }

    /** This version knows only its own rules for hiding commands; so everybody sees them, and they refuse when they are used. */
    static LiteralArgumentBuilder<CommandSourceStack> shownTo(
            LiteralArgumentBuilder<CommandSourceStack> command, Predicate<CommandSourceStack> who) {
        return command;
    }

    /** What the game offers while somebody types. */
    static SuggestionProvider<CommandSourceStack> offer(Supplier<Stream<String>> words) {
        return SuggestionProviders.serverOnly((server, c, b) -> start(words, b));
    }

    private static CompletableFuture<Suggestions> start(Supplier<Stream<String>> words, SuggestionsBuilder b) {
        words.get()
                .filter(w -> w.toLowerCase(Locale.ROOT).startsWith(b.getRemainingLowerCase()))
                .forEach(b::suggest);
        return b.buildFuture();
    }

    /** The biome there, also where nothing is loaded. */
    static net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos p) {
        return level.getUncachedBiome(p.getX(), p.getY(), p.getZ());
    }
}
