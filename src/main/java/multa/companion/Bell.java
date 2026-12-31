package multa.companion;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** The multa bell calls a multa or sends it away. Underneath it is an ordinary item with its own name and look, so players need no mod for it. */
final class Bell {
    static boolean is(ItemStack s) {
        var data = s.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getStringOr("multa", "").equals("bell");
    }

    /** Somebody uses what they hold; true if it was the bell. */
    static boolean used(Player player, InteractionHand hand) {
        ItemStack s = player.getItemInHand(hand);
        if (!(player instanceof ServerPlayer p) || Body.ours(p) || !is(s)) {
            return false;
        }
        if (!p.getCooldowns().isOnCooldown(s)) {
            p.getCooldowns().addCooldown(s, 20);
            p.level().playSound(null, p.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1, 1.2F);
            ring(p);
        }
        return true;
    }

    /** Come, or go when the player sneaks. */
    private static void ring(ServerPlayer p) {
        Multa m = Multa.of(p.getUUID());
        if (!Settings.now.bell) {
            Talk.tell(p, "The bell is switched off here." + (Settings.now.command ? " Use /multa spawn" : ""));
        } else if (p.isShiftKeyDown()) {
            m = m != null && m.body == null ? Multa.owned(p.getUUID()).stream().filter(x -> x.body != null).findFirst().orElse(m) : m;
            if (m == null || m.body == null) {
                Talk.tell(p, "Your multa is not in the world.");
            } else {
                m.dismiss();
                Talk.tell(p, m.name() + " has left; it keeps its things.");
            }
        } else if (m == null || m.body == null) {
            Talk.spawn(p);
        } else {
            Multa it = m;
            it.with(() -> {
                if (it.brain.busy()) {
                    Talk.tell(p, it.name() + " is busy (" + it.brain.doing() + "). Write \"multa stop\" first.");
                } else {
                    it.brain.direct(Tools.goTo(p.getGameProfile().name()));
                    Talk.tell(p, it.name() + " is coming.");
                }
            });
        }
    }
}
