package multa.companion;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;

/** Keeps a place safe: walks a ring around it and goes for monsters before they are close. Used by guard, and by repeat while nothing is ripe. */
final class Sentry {
    private static final int POINTS = 12;
    /** How far it sees, whatever the ring. */
    private static final int SIGHT = 24;

    final BlockPos spot;
    final int ring;
    private final int start = slain();

    /** Monsters it has ever killed, by whatever way: the game itself counts them. */
    static int slain() {
        var stats = Acts.me().getStats();
        int n = 0;
        for (var type : net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE) {
            n += type.getCategory() == net.minecraft.world.entity.MobCategory.MONSTER ? stats.getValue(net.minecraft.stats.Stats.ENTITY_KILLED.get(type)) : 0;
        }
        return n;
    }

    int killed() {
        return slain() - start;
    }


    private Acts.Walk walk;
    private Job gate;
    private Acts.Fight fight;
    private LivingEntity foe;
    private final Map<Integer, Integer> skipped = new HashMap<>();
    /** Points that could not be reached, and until when it leaves them out. */
    private final Map<Integer, Integer> closed = new HashMap<>();
    private int time, pause, point, turn;
    private boolean home, rests;
    private BlockPos began = BlockPos.ZERO;

    Sentry(BlockPos spot, int ring) {
        this.spot = spot;
        this.ring = ring;
        point = Math.floorMod((int) Math.round(Math.atan2(Works.here().getZ() - spot.getZ(), Works.here().getX() - spot.getX()) / (2 * Math.PI) * POINTS), POINTS);
        turn = Acts.me().getRandom().nextBoolean() ? 1 : -1;
    }

    private boolean inside(LivingEntity e, int more) {
        return Math.hypot(e.getX() - spot.getX(), e.getZ() - spot.getZ()) <= ring + more;
    }

    /** True while it is busy with a monster. */
    boolean fights() {
        time++;
        if (fight != null) {
            boolean flees = Upkeep.shy() && (foe.distanceTo(Acts.me()) > 7 || !Works.here().closerThan(began, 6)); // with bare hands it runs after nobody
            String r = inside(foe, 20) && !flees ? fight.tick() : Job.FAILED + "too far away";
            if (r == null) {
                return true;
            }
            if (Job.ok(r)) {
                Companion.log("sentry at " + Things.at(spot) + ": " + Things.id(foe) + " gone, " + killed() + " so far");
            } else { // not again at once, or it would never get on with its round
                fight.cancel();
                skipped.put(foe.getId(), time + 200);
            }
            Acts.still();
            fight = null;
        }
        if (time % 5 != 0 || Acts.me().getHealth() <= Math.max(Settings.now.weak, rests ? 14 : 0)) {
            return false;
        }
        boolean shy = Upkeep.shy();
        LivingEntity e = Works.hostile(shy ? 5 : SIGHT, m -> skipped.getOrDefault(m.getId(), 0) < time && inside(m, 12)
                && !Things.id(m).equals("creeper") // those before everything else, see Multa.hunts
                // the others only when they are a danger here: on their way to somebody, or already close to the middle
                && (m instanceof net.minecraft.world.entity.Mob b && b.getTarget() != null && (b.getTarget() != Acts.me() || m.distanceTo(Acts.me()) < 10)
                        || Math.hypot(m.getX() - spot.getX(), m.getZ() - spot.getZ()) < Math.max(8, ring * 0.7)));
        if (e == null) {
            return false;
        }
        halt();
        foe = e;
        fight = new Acts.Fight(e);
        began = Works.here().immutable();
        return true;
    }

    /** One tick of the round. */
    void walks() {
        float health = Acts.me().getHealth();
        boolean shy = Upkeep.shy();
        if (!rests && (health < 10 || shy)) { // back to the middle until it is well again
            halt();
            rests = true;
            pause = 0;
        } else if (rests && health >= 17 && !shy) {
            rests = false;
        }
        if (gate != null) {
            if (gate.tick() != null) {
                gate = null;
                Acts.still();
            }
            return;
        }
        if (!rests && walk != null && Multa.cur.loot.lies(12)) { // what the last fight has left, before it goes on
            walk.cancel();
            walk = null;
            pause = 0;
        }
        if (walk != null) {
            String r = walk.tick();
            if (Acts.me().isSprinting() && !rests) { // on a round it saves its food
                Acts.me().setSprinting(false);
            }
            if (r == null) {
                return;
            }
            walk = null;
            Acts.still();
            if (home) {
                home = false;
                pause = 60;
                return;
            }
            if (!Job.ok(r)) {
                closed.put(point, time + 6000);
                if (closed.values().stream().filter(t -> t > time).count() % 4 == 3) {
                    turn = -turn;
                }
            }
            pause = Job.ok(r) ? 15 + Acts.me().getRandom().nextInt(30) : 5;
            return;
        }
        if (pause-- > 0) {
            if (pause % 12 == 0 && !rests) { // looks outwards, to the left and to the right
                double out = Math.toDegrees(Math.atan2(Acts.me().getZ() - spot.getZ(), Acts.me().getX() - spot.getX())) - 90;
                Acts.turn((float) out + Acts.me().getRandom().nextInt(120) - 60, 5);
            }
            return;
        }
        if (!rests && (gate = Multa.cur.loot.collect(SIGHT)) != null) {
            return;
        }
        if (!rests && ring > 0 && (gate = Multa.cur.doors.round(spot, Math.min(32, ring + 4))) != null) {
            return;
        }
        if (rests || ring == 0) {
            if (!Works.here().closerThan(spot, 4)) {
                go(spot, 3, true);
            } else {
                pause = 20;
            }
            return;
        }
        for (int i = 0; i < POINTS; i++) {
            point = Math.floorMod(point + turn, POINTS);
            if (closed.getOrDefault(point, 0) > time) {
                continue;
            }
            double a = point * 2 * Math.PI / POINTS;
            BlockPos to = spot.offset((int) Math.round(Math.cos(a) * ring), 0, (int) Math.round(Math.sin(a) * ring));
            if (Acts.level().isLoaded(to)) {
                go(to, 2.5, false);
                return;
            }
        }
        if (Works.here().closerThan(spot, 4)) { // nowhere to walk to, for example in a closed room: it stands watch
            pause = 100;
        } else {
            go(spot, 3, true);
        }
    }

    private void go(BlockPos to, double near, boolean back) {
        home = back;
        walk = new Acts.Walk(
                p -> Math.hypot(p.getX() - to.getX(), p.getZ() - to.getZ()) <= near && Math.abs(p.getY() - to.getY()) <= (back ? 2 : 10),
                p -> Acts.Walk.flat(p.atY(0), to.atY(0)),
                false,
                back ? "its post" : "the next point of its round");
        walk.patience = back ? 4 : 1;
    }

    boolean fighting() {
        return fight != null;
    }

    void halt() {
        if (gate != null) {
            gate.cancel();
            gate = null;
        }
        if (walk != null) {
            walk.cancel();
            walk = null;
        }
        Acts.still();
    }

    void cancel() {
        halt();
        if (fight != null) {
            fight.cancel();
            fight = null;
        }
    }

    String progress() {
        return (fight != null ? "fighting a " + Things.id(foe) : rests ? "resting at its post, health " + Math.round(Acts.me().getHealth()) : ring > 0 ? "walking its round, " + ring + " blocks around " + Things.at(spot) : "standing at its post")
                + "; " + killed() + " monsters killed";
    }
}
