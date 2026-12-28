package multa.companion.mixin;

import java.util.List;
import multa.companion.Body;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** People can skip the night no matter whether companions are awake or asleep, and companions alone never skip it. */
@Mixin(SleepStatus.class)
abstract class SleepStatusMixin {
    @ModifyVariable(method = "update", at = @At("HEAD"), argsOnly = true)
    private List<ServerPlayer> multa$peopleOnly(List<ServerPlayer> players) {
        return players.stream().filter(p -> !Body.ours(p)).toList();
    }
}
