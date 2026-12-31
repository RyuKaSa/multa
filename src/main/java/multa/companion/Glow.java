package multa.companion;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;

/** Lights in the world that show what it means: a mark, a plan, the field it is about to make, where it is going, what it cannot get to. */
final class Glow {
    private static final int MOST = 8;

    private record Box(BlockPos low, BlockPos high, ParticleOptions light, BooleanSupplier on, int until) {}

    private final List<Box> boxes = new ArrayList<>();
    private int time;

    /** Something with a border, for so many seconds. */
    void box(BlockPos a, BlockPos b, int seconds) {
        add(a, b, ParticleTypes.END_ROD, () -> true, seconds);
    }

    /** What it is working on: as long as this holds, at most a minute. */
    void aim(BlockPos p, BooleanSupplier on) {
        add(p, p, ParticleTypes.WAX_ON, on, 20);
    }

    void area(BlockPos a, BlockPos b, BooleanSupplier on) {
        add(a, b, ParticleTypes.WAX_ON, on, 60);
    }

    /** What it cannot get to, or what stands in the way. */
    void trouble(BlockPos a, BlockPos b) {
        add(a, b, ParticleTypes.FLAME, () -> true, 20);
    }

    private void add(BlockPos a, BlockPos b, ParticleOptions light, BooleanSupplier on, int seconds) {
        BlockPos low = BlockPos.min(a, b), high = BlockPos.max(a, b);
        boxes.removeIf(x -> x.low.equals(low) && x.high.equals(high));
        boxes.add(new Box(low, high, light, on, time + 20 * seconds));
        while (boxes.size() > MOST) {
            boxes.removeFirst();
        }
    }

    void tick() {
        if (++time % 15 != 0 || boxes.isEmpty()) {
            return;
        }
        boxes.removeIf(b -> b.until < time || !b.on.getAsBoolean());
        if (Acts.level().players().stream().allMatch(p -> p instanceof Body)) { // nobody is there to see it
            return;
        }
        if (!Settings.now.lights) {
            return;
        }
        for (Box b : boxes) {
            Builder.outline(b.low, b.high, b.light);
        }
    }
}
