package multa.companion.mixin;

import multa.companion.Body;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Our player never tramples a field. */
@Mixin(FarmlandBlock.class)
abstract class FarmlandMixin {
    @Inject(method = "turnToDirt", at = @At("HEAD"), cancellable = true)
    private static void multa$careful(Entity who, BlockState state, Level level, BlockPos pos, CallbackInfo stop) {
        if (Body.ours(who)) {
            stop.cancel();
        }
    }
}
