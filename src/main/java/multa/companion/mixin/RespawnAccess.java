package multa.companion.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** After a respawn the server waits for the game client to say "loaded", and nothing can hurt the player until then. Ours has no client. */
@Mixin(ServerGamePacketListenerImpl.class)
public interface RespawnAccess {
    @Invoker("restartClientLoadTimerAfterRespawn")
    void multa$loaded();
}
