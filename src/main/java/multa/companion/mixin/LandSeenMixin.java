package multa.companion.mixin;

import multa.companion.Patch;
import net.minecraft.server.level.DistanceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The land that people see spreads from people only; the smaller tracker beside it, for the spawning of creatures, counts everybody. */
@Mixin(targets = "net.minecraft.server.level.DistanceManager$FixedPlayerDistanceChunkTracker")
abstract class LandSeenMixin {
    @Shadow
    @Final
    protected int maxDistance;

    @Shadow(aliases = "this$0")
    @Final
    DistanceManager this$0;

    @Inject(method = "havePlayer", at = @At("RETURN"), cancellable = true)
    private void multa$people(long chunk, CallbackInfoReturnable<Boolean> info) {
        if (info.getReturnValue() && maxDistance > 8 && !((Patch.People) this$0).multa$people(chunk)) {
            info.setReturnValue(false);
        }
    }
}
