package multa.companion.mixin;

import java.util.Map;
import multa.companion.Patch;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LocalMobCapCalculator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** On a smaller piece of land as many creatures would stand close together: a multa gets its share, so that it meets as many as a person does. */
@Mixin(LocalMobCapCalculator.class)
abstract class MobCapMixin {
    @Redirect(method = "canSpawn", at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"), require = 0)
    private Object multa$share(Map<?, ?> all, Object player, MobCategory kind, ChunkPos chunk) {
        Object counts = all.get(player);
        double share = Patch.share((ServerPlayer) player);
        // null means: nothing there yet, so one more may come; a full one says no by itself
        return counts == null || share >= 1 || ((MobCountsAccess) counts).multa$counts().getOrDefault(kind, 0) < Math.max(1, kind.getMaxInstancesPerChunk() * share) ? counts : multa$full(counts, kind);
    }

    @org.spongepowered.asm.mixin.Unique
    private static Object multa$full(Object counts, MobCategory kind) {
        ((MobCountsAccess) counts).multa$counts().put(kind, Math.max(kind.getMaxInstancesPerChunk(), ((MobCountsAccess) counts).multa$counts().getInt(kind)));
        return counts;
    }
}
