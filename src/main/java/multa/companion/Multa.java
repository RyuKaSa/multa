package multa.companion;

import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;

/** One companion: whose it is, its body and brain, its reflexes, and how it comes and goes. */
final class Multa {
    /** What stays on disk; the inventory and the position are saved by the game itself, as for every player. */
    static final class Saved {
        int number;
        /** The player it belongs to. */
        UUID player;

        String playerName = "";
        /** Its own identity in the world. */
        UUID self;
        /** In the world when it was last saved, so that it can come back after a restart. */
        boolean here;
        /** The name of the place that is its home, or empty. */
        String home = "";
    }

    static final List<Multa> ALL = new ArrayList<>();
    /** The one whose turn it is. The game runs all of them one after the other in the same thread. */
    static Multa cur;

    final Saved is;
    final Brain brain;
    Body body;
    // the talk
    String partner = "", lastSaid = "";
    long askedAt;
    boolean homeOpen;
    // the last death
    BlockPos fell;
    String fellIn = "", grave = "";
    private int alone, dead, away;
    private boolean afloat;
    private Job meal;
    private long begged;
    /** Goes up with every error and slowly down again. */
    double faults;
    /** From this game time on it can start on the next block. */
    long armFree;

    private Multa(Saved is) {
        this.is = is;
        brain = new Brain(this);
        brain.load();
    }

    String name() {
        return "multa-" + is.number;
    }

    void with(Runnable what) {
        Multa before = cur;
        cur = this;
        try {
            what.run();
        } finally {
            cur = before;
        }
    }

    static void open() {
        ALL.clear();
        closing = false;
        cur = null;
        Settings.world.multas.forEach(s -> ALL.add(new Multa(s)));
    }

    static List<Multa> here() {
        return ALL.stream().filter(m -> m.body != null).toList();
    }

    static Multa of(UUID player) {
        return ALL.stream().filter(m -> m.is.player.equals(player)).findFirst().orElse(null);
    }

    static Multa number(int n) {
        return ALL.stream().filter(m -> m.is.number == n).findFirst().orElse(null);
    }

    /** Null if it worked, otherwise why not. */
    static String spawn(ServerPlayer player) {
        Multa m = of(player.getUUID());
        if (m != null && m.body != null) {
            return m.name() + " is already here, at " + Things.at(m.body.blockPosition()) + ".";
        }
        if (here().size() >= Settings.now.together) {
            return "There are already " + here().size()
                    + " multas in the world, and no more are allowed (rule \"together\").";
        }
        if (m == null) {
            Saved s = new Saved();
            s.number = Settings.world.next++;
            s.player = player.getUUID();
            s.self = UUID.nameUUIDFromBytes(("OfflinePlayer:multa-" + s.number).getBytes(StandardCharsets.UTF_8));
            Settings.world.multas.add(s);
            m = new Multa(s);
            ALL.add(m);
        }
        m.is.playerName = player.getGameProfile().name();
        m.is.here = true;
        Settings.save();
        m.enter(player);
        return null;
    }

    private void enter(ServerPlayer player) {
        with(() -> {
            body = Body.join(Companion.server, new GameProfile(is.self, name()), player);
            dead = alone = away = 0;
            Companion.LOG.info("{} is in the world", name());
            if (is.home.isEmpty() && player != null) {
                homeOpen = true;
                Talk.askHome();
            }
            brain.resume();
        });
    }

    /** Sent away by somebody: then its standing order is over too. */
    void dismiss() {
        if (body != null) {
            with(() -> brain.stop());
        }
        exit();
    }

    void exit() {
        if (body != null) {
            with(() -> {
                brain.leave();
                Chests.save();
                body.leave();
                body = null;
                homeOpen = false;
            });
            if (!closing) {
                is.here = false;
                Settings.save();
            }
        }
    }

    private static boolean closing;

    static void close() {
        closing = true;
        here().forEach(Multa::exit);
    }

    /** After a start: those that should stay and were here come back by themselves, up to the limit. */
    static void comeBack() {
        int most = Settings.now.stay ? Math.min(Settings.now.back, Settings.now.together) : 0;
        for (Multa m : ALL) {
            if (m.is.here && most-- > 0) {
                m.enter(null);
            } else {
                m.is.here = false;
            }
        }
        Settings.save();
    }

    /** Makes a spot its home: a named, protected place where it comes back after dying. */
    String home(ServerLevel level, BlockPos p) {
        homeOpen = false;
        String n = is.home.isEmpty() ? "home-" + is.number : is.home;
        Settings.Place old = Settings.world.places.get(n), place = new Settings.Place();
        place.dimension = Guard.dimension(level);
        place.x = p.getX();
        place.y = p.getY();
        place.z = p.getZ();
        place.radius = old == null ? Settings.now.radius : old.radius;
        Settings.world.places.put(n, place);
        is.home = n;
        Settings.save();
        body.setRespawnPosition(
                new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(level.dimension(), p, 0, 0), true), false);
        return "This is my home now (" + n + ", " + Things.at(p) + "). I come back here when I die"
                + (place.radius > 0
                        ? ", and I leave everything within " + place.radius + " blocks alone unless you ask me."
                        : ".");
    }

    void tick() {
        boolean player = Companion.server.getPlayerList().getPlayer(is.player) != null;
        alone = player || brain.busy() || Settings.now.stay ? 0 : alone + 1;
        if (alone > 1200) {
            exit();
            return;
        }
        if (body.isDeadOrDying()) {
            if (dead == 0) {
                grave = Things.at(body.blockPosition());
                if (brain.job != null) {
                    brain.job.cancel();
                    brain.job = () -> Job.FAILED + "you died and came back at " + Things.at(body.blockPosition())
                            + "; your things lie at " + grave;
                }
                meal = null;
                fell = body.blockPosition();
                fellIn = Guard.dimension(body.level());
                brain.aside(
                        "you died at " + grave + " at "
                                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
                                + "; what you carried lies there for 5 minutes while somebody is near, and longer if nobody is; fetch_my_things brings them back.");
                Companion.log("died at " + grave + ": "
                        + body.getCombatTracker().getDeathMessage().getString());
            }
            if (++dead == 40) {
                dead = 0;
                body = body.again();
            }
            return;
        }
        if (!reflex()) {
            brain.tick();
        }
        if (body.isInWater()
                && (brain.job == null || body.getAirSupply() < 100)) { // never sinks while it waits or thinks
            body.setJumping(true);
            afloat = true;
        } else if (afloat) {
            body.setJumping(false);
            afloat = false;
        }
    }

    /** Hungry with nothing to eat: it asks the players, at most every ten minutes and without the model. */
    private void beg() {
        if (Settings.now.askFood == 0
                || body.getFoodData().getFoodLevel() > 12
                || Works.food() >= 0
                || System.currentTimeMillis() - begged < 60_000L * Settings.now.askFood
                || Companion.server.getPlayerList().getPlayers().stream().allMatch(p -> Body.ours(p))) {
            return;
        }
        begged = System.currentTimeMillis();
        String text = "I am hungry (food " + body.getFoodData().getFoodLevel()
                + " of 20) and have nothing to eat. Can someone give me food, or shall I take some from the chests?";
        Talk.ask(text);
        brain.aside("you said in the chat by yourself: \"" + text + "\"");
    }

    /** Is there firm and harmless ground two steps ahead? */
    private boolean safe(Vec3 way) {
        var level = Acts.level();
        for (double d : new double[] {1, 2}) {
            var p = BlockPos.containing(body.position().add(way.normalize().scale(d)));
            boolean ground = false;
            for (int i = 1; i >= -3 && !ground; i--) {
                var s = level.getBlockState(p.above(i));
                if (!s.getFluidState().isEmpty()
                        || Things.id(s).matches("magma_block|cactus|fire|campfire|sweet_berry_bush|powder_snow")) {
                    return false;
                }
                ground = !s.getCollisionShape(level, p.above(i)).isEmpty();
            }
            if (!ground) {
                return false;
            }
        }
        return true;
    }

    private LivingEntity duel;
    private int dueled;

    /** The creeper it is fighting right now, so that it does not simply run from that one. */
    void duel(LivingEntity creeper) {
        duel = creeper;
        dueled = body.tickCount;
    }

    /** Turns away from something, to a side where the ground is firm. */
    private void turnFrom(LivingEntity from) {
        var way = body.position().subtract(from.position()).multiply(1, 0, 1);
        for (float turn : new float[] {0, 0.8F, -0.8F, 1.5F, -1.5F}) {
            if (safe(way.yRot(turn))) {
                way = way.yRot(turn);
                break;
            }
        }
        Acts.face(body.getEyePosition().add(way));
    }

    private void sprint() {
        body.zza = 1;
        body.setSprinting(true);
        body.setJumping(body.horizontalCollision);
    }

    /** One tick of running away; false if there is nowhere to go. */
    boolean runs(LivingEntity from) {
        turnFrom(from);
        if (!safe(body.getLookAngle().multiply(1, 0, 1))) {
            return false;
        }
        sprint();
        return true;
    }

    /** What it runs from: creepers always; when badly hurt every monster; when idle whatever has just hurt it, because then it does not hit at all. */
    private LivingEntity danger() {
        LivingEntity creeper = Works.near("creeper", 4.5).stream()
                .filter(c -> Acts.sees(c) && !(c == duel && body.tickCount - dueled < 3))
                .findFirst()
                .orElse(null);
        if (creeper != null) {
            return creeper;
        }
        if (body.getHealth() <= Settings.now.weak) {
            return Works.hostile(8);
        }
        LivingEntity last = body.getLastHurtByMob();
        return !brain.busy()
                        && !brain.onDuty()
                        && last != null
                        && last.isAlive()
                        && last instanceof Enemy
                        && last.distanceTo(body) < 6
                ? last
                : null;
    }

    /** In the two easy levels it eats, runs away and hits back without being told. */
    private boolean reflex() {
        if (body.tickCount % 100 == 0) {
            beg();
        }
        if (Settings.now.level > 2) {
            return false;
        }
        if (away > 0 || body.tickCount % 5 == 0) { // away from creepers, whatever else is going on
            LivingEntity from = danger();
            boolean was = away > 0;
            away = from != null ? 15 : away - 1;
            if (from != null) {
                turnFrom(from);
            }
            if (away > 0 && !safe(body.getLookAngle().multiply(1, 0, 1))) {
                Acts.still();
                away = 0;
            } else if (away > 0) {
                sprint();
                return true;
            }
            if (was) {
                Acts.still();
            }
            away = 0;
        }
        LivingEntity e = brain.busy() || brain.onDuty()
                ? body.getLastHurtByMob()
                : null; // only hits back, and only during a task; hunting and guarding fight by themselves
        if (e != null
                && e.isAlive()
                && meal == null
                && Guard.spares(e) == null
                && Acts.sees(e)
                && !Things.id(e).equals("creeper")
                && body.isWithinEntityInteractionRange(e, 0)
                && body.getAttackStrengthScale(0.5F) >= 0.95F
                && body.containerMenu == body.inventoryMenu) {
            Acts.Fight.hit(e);
            return true;
        }
        if (meal == null
                && (body.getFoodData().getFoodLevel() <= 14
                        || body.getHealth() <= 14 && body.getFoodData().getFoodLevel() < 20)
                && body.tickCount % 40 == 0
                && Works.food() >= 0
                && body.containerMenu == body.inventoryMenu) {
            meal = Works.eat();
        }
        if (meal != null) {
            if (meal.tick() != null) {
                meal = null;
            }
            return true;
        }
        return false;
    }
}
