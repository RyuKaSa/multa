package multa.companion.mixin;

import java.util.List;
import multa.companion.Body;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Companions do not take a seat away from a person when the server is nearly full. */
@Mixin(PlayerList.class)
abstract class SeatsMixin {
    @Redirect(method = "canPlayerLogin", at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
    private int multa$people(List<ServerPlayer> players) {
        return (int) players.stream().filter(p -> !Body.ours(p)).count();
    }
}
