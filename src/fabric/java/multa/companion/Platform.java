package multa.companion;

import java.nio.file.Path;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.Connection;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;

/** The part that is only for Fabric. */
public final class Platform implements ModInitializer {
    static String version() {
        return FabricLoader.getInstance().getModContainer("multa").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?");
    }

    static Path game() {
        return FabricLoader.getInstance().getGameDir();
    }

    static Path config() {
        return FabricLoader.getInstance().getConfigDir();
    }

    /** Fabric is content with a line that leads nowhere. */
    static void connect(Connection line) {}

    @Override
    public void onInitialize() {
        Settings.load();
        var first = Identifier.fromNamespaceAndPath("multa", "first");
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.addPhaseOrdering(first, Event.DEFAULT_PHASE);
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register(
                first, (message, sender, bound) -> Talk.allow(sender, message.signedContent()));
        ServerMessageEvents.CHAT_MESSAGE.register(
                (message, sender, bound) -> Talk.said(sender, message.signedContent()));
        CommandRegistrationCallback.EVENT.register((dispatcher, access, kind) -> Talk.commands(dispatcher));
        UseItemCallback.EVENT.register(
                (player, level, hand) -> Bell.used(player, hand) ? InteractionResult.SUCCESS : InteractionResult.PASS);
        ServerLifecycleEvents.SERVER_STARTING.register(Companion::opening);
        ServerLifecycleEvents.SERVER_STARTED.register(Companion::opened);
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> Companion.closing());
        ServerLifecycleEvents.AFTER_SAVE.register((s, flush, force) -> Guard.save());
        ServerTickEvents.END_SERVER_TICK.register(s -> Companion.tick());
        ServerPlayerEvents.LEAVE.register(Companion::left);
        PlayerBlockBreakEvents.BEFORE.register(
                (level, player, pos, state, entity) -> Companion.mayBreak(player, level, pos, state));
    }
}
