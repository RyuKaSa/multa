package multa.companion;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;

/** The way it took under ground, from the last place under the sky; one goes back the way one came. */
final class Trail {
    private static final int GAP = 5, MOST = 600;

    /** From the daylight to here, and the last one that led down, kept after coming up again. */
    private final List<BlockPos> now = new ArrayList<>();

    private List<BlockPos> down = List.of();
    private String in = "";

    void tick() {
        var me = Acts.me();
        if (me.tickCount % 5 != 0 || !me.onGround() && !me.isInWater()) {
            return;
        }
        BlockPos p = me.blockPosition();
        String here = Guard.dimension(me.level());
        if (!here.equals(in) || !now.isEmpty() && !now.getLast().closerThan(p, 20)) { // died, or went through a portal
            now.clear();
            if (!here.equals(in)) {
                down = List.of();
            }
            in = here;
        }
        if (Acts.level().canSeeSky(p)) {
            now.clear();
            now.add(p);
            return;
        }
        for (int i = 0; i < now.size() - 2; i++) { // been here before: what came in between was a detour or is behind it
            if (now.get(i).closerThan(p, 2.5)) {
                now.subList(i + 1, now.size()).clear();
                return;
            }
        }
        if ((now.isEmpty() || !now.getLast().closerThan(p, GAP)) && now.size() < MOST) {
            now.add(p);
            if (down.stream().noneMatch(q -> q.closerThan(p, GAP + 1))) { // on the way back the old one stays whole
                down = List.copyOf(now);
            }
        }
    }

    private static int nearest(List<BlockPos> way, BlockPos to) {
        int best = -1;
        for (int i = 0; i < way.size(); i++) {
            if (way.get(i).closerThan(to, 12) && (best < 0 || way.get(i).distSqr(to) < way.get(best).distSqr(to))) {
                best = i;
            }
        }
        return best;
    }

    /** The known stretch on the way to this place; empty if there is none. */
    private List<BlockPos> known(BlockPos to) {
        BlockPos me = Acts.me().blockPosition();
        if (me.closerThan(to, 24)) {
            return List.of();
        }
        if (now.size() > 3) {
            int i = nearest(now, to);
            return new ArrayList<>(now.subList(Math.max(0, i), now.size())).reversed();
        }
        int i = nearest(down, to);
        return i > 2 ? down.subList(0, i + 1) : List.of();
    }

    /** Walks to a place, under ground along the way it knows. */
    static Job travel(BlockPos to, double distance, boolean digs) {
        return new Job.Script() {
            private List<BlockPos> way;
            private int at, failed;
            private boolean end;

            @Override
            Job next() {
                if (end) {
                    return Job.ok(last) ? done(last) : fail(last);
                }
                if (way == null) {
                    way = Multa.cur.trail.known(to);
                } else {
                    failed = Job.ok(last) ? 0 : failed + 1;
                }
                if (at < way.size() && failed < 3) {
                    return Acts.Walk.near(way.get(at++), 2, digs).anyhow();
                }
                end = true;
                return Acts.Walk.near(to, distance, digs).anyhow();
            }

            @Override
            public String progress() {
                return "on the way to " + Things.at(to) + (way == null || way.isEmpty() || end ? "" : ", along the way it knows") + "; " + super.progress();
            }
        };
    }
}
