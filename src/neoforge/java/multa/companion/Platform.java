package multa.companion;

import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.file.Path;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** The part that is only for NeoForge. */
@Mod("multa")
public final class Platform {
    static String version() {
        return net.neoforged.fml.ModList.get().getModContainerById("multa").map(m -> m.getModInfo().getVersion().toString()).orElse("?");
    }

    static Path game() {
        return FMLPaths.GAMEDIR.get();
    }

    static Path config() {
        return FMLPaths.CONFIGDIR.get();
    }

    /** NeoForge asks every player's line what it can do; this one gets the stand-in that the game's own tests use. */
    static void connect(Connection line) {
        new EmbeddedChannel(line);
        NetworkRegistry.configureMockConnection(line);
    }

    public Platform() {
        Settings.load();
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(EventPriority.HIGHEST, (ServerChatEvent e) -> { // first of all, so that no other mod sees a key
            if (!Talk.allow(e.getPlayer(), e.getRawText())) {
                e.setCanceled(true);
            }
        });
        bus.addListener(EventPriority.LOWEST, (ServerChatEvent e) -> { // not called for messages that were held back
            ServerPlayer from = e.getPlayer();
            String text = e.getRawText();
            Companion.server.execute(() -> Talk.said(from, text));
        });
        bus.addListener((RegisterCommandsEvent e) -> Talk.commands(e.getDispatcher()));
        bus.addListener((PlayerInteractEvent.RightClickItem e) -> {
            if (Bell.used(e.getEntity(), e.getHand())) {
                e.setCancellationResult(InteractionResult.SUCCESS);
                e.setCanceled(true);
            }
        });
        bus.addListener((ServerAboutToStartEvent e) -> Companion.opening(e.getServer()));
        bus.addListener((ServerStartedEvent e) -> Companion.opened(e.getServer()));
        bus.addListener((ServerStoppingEvent e) -> Companion.closing());
        bus.addListener((LevelEvent.Save e) -> {
            if (e.getLevel() instanceof ServerLevel l && l.dimension() == Level.OVERWORLD) {
                Guard.save();
            }
        });
        bus.addListener((ServerTickEvent.Post e) -> Companion.tick());
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) {
                Companion.left(p);
            }
        });
        bus.addListener((BreakBlockEvent e) -> {
            if (e.getLevel() instanceof Level l && !Companion.mayBreak(e.getPlayer(), l, e.getPos(), e.getState())) {
                e.setCanceled(true);
            }
        });
    }
}
