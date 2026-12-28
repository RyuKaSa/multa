package multa.companion.mixin;

import net.minecraft.network.Connection;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The line to a player: the host of a solo world is the one who needs no network. */
@Mixin(ServerCommonPacketListenerImpl.class)
public interface WireAccess {
    @Accessor("connection")
    Connection multa$wire();
}
