package multa.companion;

import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;

/** The multa bell calls a multa or sends it away. Underneath it is an ordinary item with its own name and look, so players need no mod for it. */
final class Bell {
    static boolean is(ItemStack s) {
        var data = s.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getStringOr("multa", "").equals("bell");
    }

    static void register() {
        UseItemCallback.EVENT.register((player, level, hand) -> {
            ItemStack s = player.getItemInHand(hand);
            if (!(player instanceof ServerPlayer p) || Body.ours(p) || !is(s)) {
                return InteractionResult.PASS;
            }
            if (!p.getCooldowns().isOnCooldown(s)) {
                p.getCooldowns().addCooldown(s, 20);
                level.playSound(null, p.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1, 1.2F);
                ring(p);
            }
            return InteractionResult.SUCCESS;
        });
    }

    /** Come, or go when the player sneaks. */
    private static void ring(ServerPlayer p) {
        Multa m = Multa.of(p.getUUID());
        if (!Settings.now.bell) {
            Talk.tell(p, "The bell is switched off here." + (Settings.now.command ? " Use /multa spawn" : ""));
        } else if (p.isShiftKeyDown()) {
            if (m == null || m.body == null) {
                Talk.tell(p, "Your multa is not in the world.");
            } else {
                m.dismiss();
                Talk.tell(p, m.name() + " has left; it keeps its things.");
            }
        } else if (m == null || m.body == null) {
            Talk.spawn(p);
        } else {
            m.with(() -> {
                if (m.brain.busy()) {
                    Talk.tell(p, m.name() + " is busy (" + m.brain.doing() + "). Write \"multa stop\" first.");
                } else {
                    m.brain.direct(Tools.goTo(p.getGameProfile().name()));
                    Talk.tell(p, m.name() + " is coming.");
                }
            });
        }
    }
}
