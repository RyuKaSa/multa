package multa.companion;

import com.google.gson.JsonObject;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;

/** A night in a bed is a safe night: it sleeps by itself when it has nothing to do, or lives its own life. */
class Night {
    private static final int TRIES = 4, AGAIN = 1200, IDLE = 1200;
    private long day = -1;
    private int tries, last = -AGAIN;

    /** At something that leads far away: then it sleeps out there, in a bed it finds or carries. */
    boolean out;
    private static final int COMMUTE = 400;

    /** Its own bed, also far away, as long as it can walk there in the evening. */
    private static BlockPos home() {
        var point = Acts.me().getRespawnConfig();
        if (point == null || !point.respawnData().dimension().equals(Acts.level().dimension())) {
            return null;
        }
        BlockPos p = point.respawnData().pos();
        return !p.closerThan(Works.here(), Life.active() ? COMMUTE : 128) || !Life.active() && !Acts.level().isLoaded(p) || Acts.level().isLoaded(p) && !(Acts.level().getBlockState(p).getBlock() instanceof BedBlock) ? null : p;
    }

    /** Beds it did not get into, and until when it leaves them out: one in a closed house for example. */
    private final java.util.Map<BlockPos, Long> barred = new java.util.HashMap<>();

    /** A player in this world lies in bed: the night only ends when nobody keeps standing about. */
    static boolean wanted() {
        return Acts.level().players().stream().anyMatch(p -> !(p instanceof Body) && p.isSleeping());
    }

    /** For somebody with an order: not while a player is up and about here. */
    static boolean calm() {
        return wanted() || Acts.level().players().stream().noneMatch(p -> !(p instanceof Body) && !p.isSpectator() && p.closerThan(Acts.me(), 64));
    }

    /** The end of a day's work: it leaves so early that it is home when the night begins. */
    private boolean leaves() {
        long t = Acts.level().getOverworldClockTime() % 24000;
        if (out || t < 9000 || t > 12600) {
            return false;
        }
        BlockPos b = home();
        double far = b == null ? 0 : Math.sqrt(b.distSqr(Works.here()));
        return far > 48 && t > 12500 - 7 * far;
    }

    /** Is there a reason and a way to go to bed now? At most a few times a night, for example when it was woken. */
    boolean due() {
        if (Settings.now.level > 2 || !Mine.Work.night() && !leaves() || !Guard.dimension(Acts.level()).equals("minecraft:overworld")) {
            return false;
        }
        if (day != Life.today()) {
            day = Life.today();
            tries = 0;
            last = Acts.me().tickCount - AGAIN; // a new night
        }
        int t = Acts.me().tickCount;
        if (tries >= TRIES || t >= last && t - last < AGAIN) {
            return false;
        }
        if (Works.hostile(8) != null || Acts.me().containerMenu != Acts.me().inventoryMenu) {
            return false; // the game lets nobody sleep then; soon again
        }
        last = t; // looking around costs a little time too
        return bed() != null || own() != null || !out && home() != null;
    }

    /** Goes there and sleeps. By day it is back where it was, when it had only waited there. */
    Job job(boolean waiting) {
        tries++;
        BlockPos from = Works.here().immutable(), near = bed(), mine = out ? null : home(), bed = near == null || mine != null && !Mine.Work.night() ? mine : near;
        var point = Acts.me().getRespawnConfig();
        String carried = bed == null ? own() : null;
        return new Job.Script() {
            private int step;
            private BlockPos set;
            private String result = "";

            @Override
            Job next() {
                switch (step++) {
                    case 0 -> {
                        if (bed != null && !bed.closerThan(from, 48)) {
                            Companion.log("goes home for the night, to its bed at " + Things.at(bed));
                        }
                        if (carried == null) {
                            step = 2;
                            return bed == null || Mine.Work.night() ? Works.sleep(bed, true) : Tools.then(Tools.then(Acts.Walk.near(bed, 2, false), Night::evening), () -> Works.sleep(bed, true), no -> Works.sleep(bed, true));
                        }
                        JsonObject a = new JsonObject();
                        a.addProperty("item", carried);
                        a.addProperty("near", Things.at(Life.active() && Life.home() && Life.base().closerThan(from, 32) ? Life.base() : from));
                        return Signs.setUp(a);
                    }
                    case 1 -> {
                        if (!Job.ok(last)) {
                            Companion.log("no place for the bed: " + last);
                            return fail(last.replace(FAILED, ""));
                        }
                        set = bed();
                        return set == null ? fail("the bed I have set up cannot be used") : Works.sleep(set, true);
                    }
                    case 2 -> {
                        result = last;
                        if (!Job.ok(result) && set == null && bed != null && !Acts.me().isSleeping()) {
                            Companion.log("cannot sleep in the bed at " + Things.at(bed) + ": " + result.replace(FAILED, ""));
                            barred.put(bed, Acts.level().getGameTime() + 24000);
                            tries--;
                            Night.this.last = Acts.me().tickCount - AGAIN + 60; // the next one at once
                        }
                        back();
                        boolean takes = set != null && Acts.level().getBlockState(set).getBlock() instanceof BedBlock && (waiting || !Life.base().closerThan(set, 32));
                        if (takes && !Guard.own(Acts.level(), set)) { // it was placed by its other half
                            set = set.relative(Acts.level().getBlockState(set).getValue(BedBlock.FACING).getOpposite());
                        }
                        return takes ? Works.pickUp(set) : Job.pause(1); // on the way the bed comes along
                    }
                    case 3 -> {
                        return waiting && !Works.here().closerThan(from, 3) ? Acts.Walk.near(from, 1.5, false) : Job.pause(1);
                    }
                    default -> {
                        if (!waiting || rest == null) {
                            Companion.log("to bed for the night -> " + Tools.cut(result, 160));
                        }
                        return Job.ok(result) ? done(result) : fail(result.replace(FAILED, ""));
                    }
                }
            }

            /** Whoever only waited keeps the place where it comes back after dying. */
            private void back() {
                if (waiting && point != null) { // whoever had none is glad of this one: the start of the world may be far away
                    Acts.me().setRespawnPosition(point, false);
                }
            }

            @Override
            public void cancel() {
                super.cancel();
                if (step == 2 || step == 3) {
                    back();
                }
            }

            @Override
            public String progress() {
                return Acts.me().isSleeping() ? "asleep" : step > 2 ? "getting up" : "going to bed";
            }
        };
    }

    /** Home a little early: the day ends beside the bed. */
    private static Job evening() {
        return new Job() {
            private int time;

            @Override
            public String tick() {
                return Mine.Work.night() || time++ > 4000 ? "ok: it is night" : null;
            }

            @Override
            public String progress() {
                return "at home, waiting for the night";
            }
        };
    }

    /** A free bed near it that is not the bed of a player; those of other multas only if there is nothing else. */
    static BlockPos bed() {
        Set<BlockPos> players = new HashSet<>(), multas = new HashSet<>();
        for (var p : Companion.server.getPlayerList().getPlayers()) {
            var at = p == Acts.me() ? null : p.getRespawnConfig();
            if (at != null && at.respawnData().dimension().equals(Acts.level().dimension())) {
                (Body.ours(p) ? multas : players).add(at.respawnData().pos());
            }
        }
        BlockPos me = Works.here();
        return Works.find(s -> s.getBlock() instanceof BedBlock && s.getValue(BedBlock.PART) == BedPart.HEAD && !s.getValue(BedBlock.OCCUPIED), 48, 60).stream()
                .filter(b -> !players.contains(b) && Multa.cur.nights.barred.getOrDefault(b, 0L) < Acts.level().getGameTime())
                .min(Comparator.comparingDouble(b -> b.distSqr(me) + (multas.contains(b) ? 1e5 : 0) + (Life.active() && !Guard.own(Acts.level(), b) ? 1e6 : 0)))
                .map(BlockPos::immutable)
                .orElse(null);
    }

    /** A bed in its bag, or in its own life one it can make at once. */
    private static String own() {
        var bag = Works.bag();
        String has = bag.keySet().stream().filter(i -> i.endsWith("_bed")).findFirst().orElse(null);
        if (has != null || !Life.active()) {
            return has;
        }
        boolean wood = bag.entrySet().stream().anyMatch(e -> e.getKey().endsWith("_planks") && e.getValue() >= 3 || e.getKey().endsWith("_log"));
        return !wood ? null : bag.entrySet().stream().filter(e -> e.getKey().endsWith("_wool") && e.getValue() >= 3).map(e -> e.getKey().replace("_wool", "_bed")).findFirst().orElse(null);
    }

    private Job rest;
    /** Hungry with nothing to do: it looks after itself around there. */
    private Upkeep care;
    private BlockPos around = BlockPos.ZERO;
    private boolean cares, tidies;
    private int idle;

    /** With nothing to do for a minute it goes to bed; whatever comes gets it up again. */
    void waits(boolean free) {
        if (!free) {
            idle = 0;
            if (rest != null) {
                rest.cancel();
                rest = null;
                cares = tidies = false;
                Acts.still();
            }
            return;
        }
        if (rest == null) {
            if (++idle == 40 && !Settings.now.stay && Settings.now.level <= 2 && !Mine.Work.night() && Multa.cur.litter.tidy() instanceof Job tidy) { // its steps and holes, as soon as nobody wants anything
                BlockPos from = Works.here().immutable();
                tidies = true;
                rest = Tools.then(tidy, () -> Acts.Walk.near(from, 1.5, false));
                return;
            }
            if (idle < IDLE || idle % 20 != 0) {
                return;
            }
            if (due()) {
                care = null;
                rest = job(true);
            } else {
                if (care == null || !Works.here().closerThan(around, 24)) {
                    around = Works.here().immutable();
                    care = new Upkeep(around, java.util.List.of(), false);
                }
                rest = Settings.now.level <= 2 && Survival.needs() ? care.next() : null;
                if (rest == null) {
                    return;
                }
                cares = true;
            }
        }
        String r = rest.tick();
        if (r != null) {
            if (cares) {
                care.ended(r);
                cares = false;
            } else if (!tidies) {
                Companion.log("had nothing to do and went to bed -> " + Tools.cut(r, 160));
            }
            rest = null;
            tidies = false;
            Acts.still();
        }
    }

    String doing() {
        return rest == null ? "" : cares ? care.progress() + ": " + rest.progress() : rest.progress();
    }

    /** Told to stop: not in bed again this night. */
    void enough() {
        waits(false);
        if (Mine.Work.night()) {
            day = Life.today();
            tries = TRIES;
        }
    }
}
