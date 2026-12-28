package multa.companion.mixin;

import com.mojang.authlib.GameProfile;
import multa.companion.Body;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** After a death the game makes a new player; for our player it has to be a Body again. */
@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    @Redirect(method = "respawn", at = @At(value = "NEW", target = "net/minecraft/server/level/ServerPlayer"))
    private ServerPlayer multa$sameKind(
            MinecraftServer server,
            ServerLevel level,
            GameProfile profile,
            ClientInformation info,
            ServerPlayer old,
            boolean keep,
            Entity.RemovalReason reason) {
        return old instanceof Body
                ? new Body(server, level, profile, info)
                : new ServerPlayer(server, level, profile, info);
    }
}
