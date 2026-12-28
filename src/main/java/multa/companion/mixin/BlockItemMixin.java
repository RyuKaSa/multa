package multa.companion.mixin;

import multa.companion.Guard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Remembers which blocks were placed by people, and which by our player. */
@Mixin(BlockItem.class)
abstract class BlockItemMixin {
    @Inject(method = "placeBlock", at = @At("RETURN"))
    private void multa$remember(BlockPlaceContext context, BlockState state, CallbackInfoReturnable<Boolean> done) {
        if (done.getReturnValueZ() && context.getPlayer() instanceof ServerPlayer player) {
            Guard.placed(player, context.getClickedPos());
        }
    }
}
