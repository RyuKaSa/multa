package multa.companion;

import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
        /** The player it goes with, its boss; Bond.NOBODY for a villager. */
        UUID player;
        /** Who brought it into the world first. */
        UUID maker;
        /** The game day it joined its boss, and when that one was here last. */
        long since, bossSeen;
        /** As a villager: for whom it does what it does now. */
        String serving = "";
        /** What it has been through with each player. */
        Map<String, Bond.Tie> ties = new HashMap<>();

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
    /** What it has seen in which chest; nobody else knows. */
    final java.util.Map<String, Chests.Seen> chests;
    Body body;
    // the talk
    String partner = "", lastSaid = "";
    long askedAt;
    boolean homeOpen;
    // the last death
    BlockPos fell;
    /** How often it has died at about the same place in a row. */
    int falls;
    String fellIn = "", grave = "";
    private int alone, dead, away;
    /** As a villager: ticks without anything to do, and ticks since the one it helps has left. */
    int idle, gone;
    private boolean afloat;
    private Job meal;
    final Combat combat = new Combat(this);
    final Trail trail = new Trail();
    final Doors doors = new Doors();
    final Loot loot = new Loot();
    final Litter litter = new Litter();
    final Glow glow = new Glow();
    /** Fetching what a creature left that it had to fight in between. */
    private Job spoils;
    private int fetching;
    private long begged;
    /** Goes up with every error and slowly down again. */
    double faults;
    /** What hurt it last, for the log. */
    String hits = "";
    /** What it hears from others, see Social. */
    final Social.Ear ear = new Social.Ear();
    /** Blocks it has broken since it came. */
    int dug;
    /** On a trip the good tools are kept for what needs them. */
    boolean thrift;
    /** From this game time on it can start on the next block. */
    long armFree;

    private Multa(Saved is) {
        this.is = is;
        brain = new Brain(this);
        brain.load();
        chests = Chests.load(chestFile());
        used = Used.load(usedFile());
        life = Life.load(lifeFile());
        portals = Portals.load(portalFile());
    }

    String chestFile() {
        return name() + "-chests.json";
    }

    /** Where each player stood when they last said something. */
    final java.util.Map<String, Marks.Stand> stands = new java.util.HashMap<>();

    String lifeFile() {
        return name() + "-life.json";
    }

    String portalFile() {
        return name() + "-portals.json";
    }

    /** The portals it knows. */
    final List<Portals.Portal> portals;
    /** Where it was a moment ago, to notice that it went through a portal. */
    String lastWorld = "";
    BlockPos lastSpot = BlockPos.ZERO;

    /** Its own life: dreams, plans and diary. */
    final Life.State life;
    /** How often it has died since the start. */
    int deaths, mourned;
    /** The block it is after at the moment, and since when: the others take another one. */
    BlockPos digs;
    int digsSince;
    private BlockPos cage;
    private int caged = -1000;

    void after(BlockPos p) {
        digs = p;
        digsSince = body.tickCount;
    }

    /** Is another multa after this block, or one right beside it? */
    static boolean busy(BlockPos p) {
        for (Multa m : ALL) {
            if (m != cur && m.body != null && m.digs != null && m.body.tickCount - m.digsSince < 300 && m.body.level() == cur.body.level() && m.digs.distSqr(p) <= 3) {
                return true;
            }
        }
        return false;
    }

    /** A cage that makes monsters, close by: each one that falls brings the next. */
    BlockPos cage() {
        if (body.tickCount - caged > 60 || body.tickCount < caged) {
            caged = body.tickCount;
            cage = null;
            BlockPos me = body.blockPosition();
            for (int x = -2; x <= 2; x++) {
                for (int z = -2; z <= 2; z++) {
                    var c = ((net.minecraft.server.level.ServerLevel) body.level()).getChunkSource().getChunkNow((me.getX() >> 4) + x, (me.getZ() >> 4) + z);
                    if (c == null) {
                        continue;
                    }
                    for (var e : c.getBlockEntities().entrySet()) {
                        if (e.getValue() instanceof net.minecraft.world.level.block.entity.SpawnerBlockEntity && (cage == null || e.getKey().distSqr(me) < cage.distSqr(me))) {
                            cage = e.getKey();
                        }
                    }
                }
            }
        }
        return cage;
    }

    /** So near to such a cage that it would wake up. */
    static boolean caged(BlockPos p) {
        BlockPos c = cur.cage();
        return c != null && c.closerThan(p, 18);
    }


    String usedFile() {
        return name() + "-used.json";
    }

    /** Every block it has opened, and what for. */
    final java.util.Map<String, Used.Place> used;
    /** What it is doing right now, for that memory. */
    String doing = "";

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
        List<Multa> own = owned(player);
        Integer n = MEANT.get(player);
        return own.stream().filter(m -> n != null && m.is.number == n).findFirst()
                .or(() -> own.stream().filter(m -> m.body != null).findFirst()).or(() -> own.stream().findFirst()).orElse(null);
    }

    /** With several of their own: the one a command without a number is for. */
    static final Map<UUID, Integer> MEANT = new HashMap<>();

    static List<Multa> owned(UUID player) {
        return ALL.stream().filter(m -> m.is.player.equals(player)).toList();
    }

    /** How many this player may have. */
    static int allowed(ServerPlayer p) {
        return Math.min(Settings.now.together, Settings.now.allow.getOrDefault(p.getGameProfile().name().toLowerCase(java.util.Locale.ROOT), Talk.admin(p) ? Settings.now.together : 1));
    }

    static Multa number(int n) {
        return ALL.stream().filter(m -> m.is.number == n).findFirst().orElse(null);
    }

    /** Null if it worked, otherwise why not. */
    static String spawn(ServerPlayer player, boolean another) {
        List<Multa> own = owned(player.getUUID());
        long made = ALL.stream().filter(x -> x.is.player.equals(player.getUUID()) || player.getUUID().equals(x.is.maker)).count();
        Multa meant = of(player.getUUID()), m = another ? null : meant != null && meant.body == null ? meant : own.stream().filter(x -> x.body == null).findFirst().orElse(meant);
        if ((another || m == null) && made >= allowed(player) && !(own.isEmpty() && Talk.admin(player))) {
            return "You have " + (own.size() == made ? "" : "brought ") + made + (made == 1 ? " multa" : " multas") + ", and no more are allowed for you. An admin can change that with /multa allow " + player.getGameProfile().name() + " <number>.";
        }
        if (m != null && m.body != null) {
            return (own.size() == 1 ? m.name() + " is already here, at " + Things.at(m.body.blockPosition()) + "." : "All your multas are here already.")
                    + (own.size() < allowed(player) ? " /multa spawn new brings another one." : "");
        }
        if (here().size() >= Settings.now.together) {
            return "There are already " + here().size()
                    + " multas in the world, and no more are allowed (rule \"together\").";
        }
        if (m == null) {
            Saved s = new Saved();
            s.number = Settings.world.next++;
            s.player = s.maker = player.getUUID();
            s.since = player.level().getServer().overworld().getOverworldClockTime() / 24000;
            s.self = UUID.nameUUIDFromBytes(("OfflinePlayer:multa-" + s.number).getBytes(StandardCharsets.UTF_8));
            Settings.world.multas.add(s);
            m = new Multa(s);
            ALL.add(m);
        }
        m.is.playerName = player.getGameProfile().name();
        m.is.here = true;
        MEANT.put(player.getUUID(), m.is.number);
        Settings.save();
        m.enter(player);
        return null;
    }

    /** A villager, that belongs to nobody: an admin puts it here. One that is away comes back first. Null if it worked. */
    static String villager(ServerPlayer at, boolean another) {
        Multa m = another ? null : ALL.stream().filter(x -> x.body == null && Bond.free(x)).findFirst().orElse(null);
        if (here().size() >= Settings.now.together) {
            return "There are already " + here().size() + " multas in the world, and no more are allowed (rule \"together\").";
        }
        if (m == null) {
            Saved s = new Saved();
            s.number = Settings.world.next++;
            s.player = Bond.NOBODY;
            s.playerName = "nobody";
            s.self = UUID.nameUUIDFromBytes(("OfflinePlayer:multa-" + s.number).getBytes(StandardCharsets.UTF_8));
            Settings.world.multas.add(s);
            m = new Multa(s);
            ALL.add(m);
        }
        m.is.here = true;
        Settings.save();
        m.enter(at);
        Multa it = m;
        it.with(() -> {
            if (!it.brain.living() && it.brain.postName.isEmpty()) {
                Bond.lives(it);
            }
        });
        return null;
    }

    private void enter(ServerPlayer player) {
        with(() -> {
            body = Body.join(Companion.server, new GameProfile(is.self, name()), player);
            dead = alone = away = 0;
            Companion.LOG.info("{} is in the world", name());
            if (is.home.isEmpty() && player != null && !Bond.free(this)) {
                homeOpen = true;
                Talk.askHome();
            }
            brain.resume();
        });
    }

    /**
     * The game forgets where one comes back when that spot is blocked just then, and from then on it is the start of the world,
     * thousands of blocks away. Its home is known, so it stays the place to come back to; a bed that still stands goes first.
     */
    private void homeward() {
        try {
            Settings.Place h = is.home.isEmpty() ? null : Settings.world.places.get(is.home);
            var point = body.getRespawnConfig();
            if (brain.living()) { // then it lives there, and nowhere else
                BlockPos b = Life.base();
                h = new Settings.Place();
                h.dimension = life.dimension;
                h.x = b.getX();
                h.y = b.getY();
                h.z = b.getZ();
                if (point != null && !(point.respawnData().dimension().identifier().toString().equals(life.dimension) && point.respawnData().pos().closerThan(b, 64))) {
                    point = null;
                }
            } else if (point != null && h != null && Things.at(point.respawnData().pos()).equals(life.respawn)) {
                point = null; // that was from its own life
            }
            if (h == null || point != null && !body.findRespawnPositionAndUseSpawnBlock(false, net.minecraft.world.level.portal.TeleportTransition.DO_NOTHING).missingRespawnBlock()) {
                return;
            }
            for (ServerLevel level : Companion.server.getAllLevels()) {
                if (!Guard.dimension(level).equals(h.dimension)) {
                    continue;
                }
                BlockPos m = new BlockPos(h.x, h.y, h.z);
                BlockPos free = BlockPos.betweenClosedStream(m.offset(-6, -3, -6), m.offset(6, 4, 6)).map(BlockPos::immutable)
                        .filter(p -> open(level, p) && open(level, p.above()) && level.getBlockState(p.below()).isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP)
                                && !Things.id(level.getBlockState(p.below())).matches("magma_block|.*campfire"))
                        .min(java.util.Comparator.comparingDouble(p -> p.distSqr(m))).orElse(null);
                Companion.log("comes back at " + (free == null ? "the start of the world, there is no room at home " : "its home ") + Things.at(free == null ? m : free));
                if (free != null) {
                    if (brain.living()) {
                        life.respawn = Things.at(free);
                        Life.save();
                    }
                    body.setRespawnPosition(new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(level.dimension(), free, 0, 0), true), false);
                }
            }
        } catch (RuntimeException e) {
            Companion.LOG.warn("could not find the way home", e);
        }
    }

    private static boolean open(ServerLevel level, BlockPos p) {
        var s = level.getBlockState(p);
        return s.getCollisionShape(level, p).isEmpty() && s.getFluidState().isEmpty() && s.getBlock().isPossibleToRespawnInThis(s) && !Things.id(s).matches(".*fire|sweet_berry_bush|wither_rose|powder_snow");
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
                doors.leave();
                Chests.save();
                Used.save();
                Life.save();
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
            if (m.is.here && (m.brain.living() || Bond.free(m) || most-- > 0)) {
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
        place.radius = Bond.free(this) ? 0 : old == null ? Settings.now.radius : old.radius; // a villager claims no land
        place.owner = is.number;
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
        alone = player || Bond.free(this) || brain.busy() || Settings.now.stay || brain.living() ? 0 : alone + 1;
        if (alone > 1200) {
            exit();
            return;
        }
        if (body.isDeadOrDying()) {
            if (dead == 0) {
                lastWorld = "";
                grave = Things.at(body.blockPosition());
                String doing = (flight > 0 ? "getting out of lava, " : hiding != null ? "walling itself in, " : defence != null ? "defending itself with " + Things.id(body.getMainHandItem()) + " against " + Things.id(defence.target) + ", " : "")
                        + "job: " + brain.doing();
                defence = null;
                hiding = null;
                String how = body.getCombatTracker().getDeathMessage().getString();
                if (brain.job != null) {
                    brain.job.cancel();
                    brain.job = () -> Job.FAILED + "you died and came back at " + Things.at(body.blockPosition())
                            + "; your things lie at " + grave;
                }
                meal = null;
                falls = fell != null && fell.closerThan(body.blockPosition(), 24) ? falls + 1 : 1;
                deaths++;
                fell = body.blockPosition();
                fellIn = Guard.dimension(body.level());
                brain.aside(
                        "you died at " + grave + " (" + how + "; " + Tools.cut(doing, 160) + ") at "
                                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
                                + "; what you carried lies there for 5 minutes while somebody is near, and longer if nobody is; fetch_my_things brings them back.");
                Companion.log("died at " + grave + ": "
                        + how + " (" + hits + "); while " + doing);
            }
            if (++dead == 40) {
                dead = 0;
                homeward();
                body = body.again();
            }
            return;
        }
        Portals.watch(this);
        Social.tick(this);
        Bond.tick(this);
        trail.tick();
        doors.tick();
        loot.tick();
        glow.tick();
        dams();
        if (!burns() && !(Settings.now.level <= 2 && sinks()) && !breathes() && !chokes() && !reflex()) {
            brain.tick();
        }
        combat.eyes();
        if (Route.hush() && !body.isInWater() && away <= 0) {
            body.setSprinting(false);
            body.setShiftKeyDown(true);
            if (body.onGround()) { // the game slows sneaking players down in their own client; here nobody else does it
                float slow = (float) body.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SNEAKING_SPEED);
                body.zza = Math.clamp(body.zza, -1, 1) * slow;
                body.xxa = Math.clamp(body.xxa, -1, 1) * slow;
            }
        }
        if (body.isInWater()
                && (brain.job == null && !brain.onDuty() || body.getAirSupply() < 100)) { // never sinks while it waits or thinks
            body.setJumping(true);
            afloat = true;
        } else if (afloat) {
            body.setJumping(false);
            afloat = false;
        }
    }

    /** What it is building right now, or null. */
    Builder.Site site;


    private Acts.Dig freeing;

    /** Caught in powder snow, or in the pull over a magma block: nothing else comes before getting out of that, to the nearest place that holds. */
    private boolean sinks() {
        var level = (net.minecraft.server.level.ServerLevel) body.level();
        BlockPos p = body.blockPosition();
        net.minecraft.world.level.block.state.BlockState in = level.getBlockState(p), below = level.getBlockState(p.below());
        boolean pull = in.is(net.minecraft.world.level.block.Blocks.BUBBLE_COLUMN) && in.getValue(net.minecraft.world.level.block.BubbleColumnBlock.DRAG_DOWN);
        if (!pull && !in.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW) && !(below.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK) && body.onGround())) {
            return false;
        }
        if (!pull && !below.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)) { // jumping does not help in snow: it goes away, and then one stands in a hole
            if (freeing == null) {
                BlockPos eye = BlockPos.containing(body.getEyePosition());
                freeing = new Acts.Dig(level.getBlockState(eye).is(net.minecraft.world.level.block.Blocks.POWDER_SNOW) ? eye : p, true);
                freeing.bare = true;
                Acts.still();
            }
            if (freeing.tick() != null) {
                freeing = null;
            }
            return true;
        }
        BlockPos out = null;
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-4, -1, -4), p.offset(4, 3, 4))) {
            if (Route.stands(level, q) && Route.free(level, q, true) && Route.free(level, q.above(), false) && !Route.lava(level, q) && (out == null || q.distSqr(p) < out.distSqr(p))) {
                out = q.immutable();
            }
        }
        if (out == null) {
            return false;
        }
        double x = out.getX() + 0.5 - body.getX(), z = out.getZ() + 0.5 - body.getZ();
        body.setYRot((float) (Math.toDegrees(Math.atan2(z, x)) - 90));
        body.setYHeadRot(body.getYRot());
        body.zza = Math.hypot(x, z) > 0.2 ? 1 : 0;
        body.xxa = 0;
        body.setJumping(true);
        return true;
    }

    /** Its head is inside a block, after gravel has fallen for example: that block goes first. */
    private int choked, chokedAt;

    private boolean chokes() {
        if (freeing == null) {
            if (Settings.now.level > 2 || !body.isInWall()) {
                return false;
            }
            var eye = BlockPos.containing(body.getEyePosition());
            if (body.level().getBlockState(eye).getCollisionShape(body.level(), eye).isEmpty()) { // the block beside it reaches into its head
                BlockPos beside = null;
                for (int i = 0; i < 4 && beside == null; i++) {
                    BlockPos q = BlockPos.containing(body.getEyePosition().add((i & 1) == 0 ? 0.24 : -0.24, 0, (i & 2) == 0 ? 0.24 : -0.24));
                    beside = body.level().getBlockState(q).getCollisionShape(body.level(), q).isEmpty() ? null : q;
                }
                if (beside == null) {
                    return false;
                }
                eye = beside;
            }
            Companion.log("digs its head out of " + Things.id(body.level().getBlockState(eye)) + " at " + Things.at(eye));
            Acts.still();
            freeing = new Acts.Dig(eye, true);
            freeing.bare = true;
        }
        String r = freeing.tick();
        if (r != null) {
            freeing = null;
            choked = body.tickCount - chokedAt < 60 ? choked + 1 : 1;
            chokedAt = body.tickCount;
            boolean aside = Job.ok(r);
            if (!aside || choked > 2) { // a tall column of gravel follows as fast as it digs; or the block must stay: then it slips out beside it, as the game pushes a player out of a block
                var in = body.blockPosition();
                net.minecraft.core.BlockPos.betweenClosedStream(in.offset(-2, -1, -2), in.offset(2, 2, 2))
                        .map(net.minecraft.core.BlockPos::immutable)
                        .filter(p -> Route.stands(Acts.level(), p) && Route.free(Acts.level(), p, true) && Route.free(Acts.level(), p.above(), false)
                                && (!aside || p.getX() != in.getX() || p.getZ() != in.getZ()))
                        .min(java.util.Comparator.comparingDouble(p -> p.distSqr(in)))
                        .ifPresent(p -> {
                            Companion.log("slips out to " + Things.at(p));
                            body.teleportTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                        });
            }
        }
        return true;
    }

    final Night nights = new Night();
    /** When it may next go out for food, and for iron. */
    long foraged, geared, bedded;
    private int flight;

    /** Lava that comes running gets a block in its way at once, before it is there; beside a lake in the open nothing happens. */
    private void dams() {
        if (Settings.now.level > 2 || body.tickCount % 3 != 0 || body.getY() > 60 && !body.isInLava() && Acts.level().canSeeSky(body.blockPosition())) {
            return;
        }
        BlockPos me = body.blockPosition();
        boolean in = body.isInLava();
        for (int y = 2; y >= 0; y--) {
            for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                BlockPos p = y == 2 ? me.above(2) : me.above(y).relative(d);
                var f = Acts.level().getFluidState(p);
                if (f.is(net.minecraft.tags.FluidTags.LAVA) && (in || !f.isSource() || !Acts.level().canSeeSky(me)) && Acts.have(Acts::rubble) > 0 && Guard.place(Acts.level(), p) == null
                        && Job.ok(Acts.place(p, Acts::rubble))) {
                    Companion.log("stops the lava at " + Things.at(p));
                    return;
                }
            }
        }
    }

    /** In lava every half second counts: out, before anything else, and a little away from it. */
    private boolean burns() {
        if (Settings.now.level > 2) {
            return false;
        }
        flight = body.isInLava() ? 30 : flight - 1;
        if (flight <= 0) {
            flight = 0;
            return false;
        }
        if (!body.isInLava() && body.onGround() && !Route.lava(Acts.level(), body.blockPosition()) || !Acts.fromLava()) {
            flight = 0;
            Acts.still();
            return false;
        }
        return true;
    }

    private Acts.Breathe air;

    /** How many blocks of open water are above its head up to the air; many when something is in between. */
    private int under() {
        BlockPos p = BlockPos.containing(body.getEyePosition());
        for (int i = 1; i < 8; i++) {
            net.minecraft.world.level.block.state.BlockState s = body.level().getBlockState(p.above(i));
            if (s.isAir()) {
                return i;
            }
            if (!s.getCollisionShape(body.level(), p.above(i)).isEmpty()) {
                return 99;
            }
        }
        return 99;
    }

    /** Before the air runs out it goes for the next breath, whatever it was doing. */
    private boolean breathes() {
        if (air == null) {
            if (Settings.now.level > 2 || !body.isUnderWater() || body.getAirSupply() > 150 || body.getAirSupply() > 60 + 12 * under()) {
                return false;
            }
            air = new Acts.Breathe();
        }
        if (body.getAirSupply() >= body.getMaxAirSupply() - 10) {
            air.cancel();
            air = null;
            Acts.still();
            return false;
        }
        if (!body.isUnderWater()) { // stays until the lungs are full; one breath would only bring it back at once
            Acts.still();
            body.setJumping(body.isInWater());
            return true;
        }
        if (air.tick() instanceof String r) {
            air.cancel();
            air = new Acts.Breathe();
        }
        return true;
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
    boolean safe(Vec3 way) {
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

    private boolean peopled(Vec3 at) {
        return !Acts.level().getEntitiesOfClass(LivingEntity.class, new net.minecraft.world.phys.AABB(at, at).inflate(4, 3, 4),
                e -> e != body && (e instanceof net.minecraft.world.entity.npc.villager.AbstractVillager || e instanceof net.minecraft.world.entity.player.Player p && !p.isSpectator())).isEmpty();
    }

    /** Turns away from something, to a side where the ground is firm. */
    private void turnFrom(LivingEntity from) {
        var way = body.position().subtract(from.position()).multiply(1, 0, 1);
        boolean found = false;
        for (int crowd = 0; crowd < 2 && !found; crowd++) { // rather not towards villagers and other players: it would lead the creeper to them
            for (float turn : new float[] {0, 0.8F, -0.8F, 1.5F, -1.5F}) {
                Vec3 to = way.yRot(turn);
                if (safe(to) && (crowd == 1 || !peopled(body.position().add(to.normalize().scale(5))))) {
                    way = to;
                    found = true;
                    break;
                }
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

    private int barred, bars;

    /** In a tunnel nobody can step aside from a creeper: it sets stones between them. A creeper that sees nobody goes out again. */
    private boolean bars(LivingEntity from) {
        if (!Things.id(from).equals("creeper") || Acts.level().canSeeSky(body.blockPosition()) || Guard.place(body.level(), body.blockPosition()) != null) {
            return false;
        }
        if (body.tickCount - barred > 200) {
            barred = body.tickCount;
            bars = 0;
        }
        if (bars >= 8) {
            return false;
        }
        net.minecraft.core.BlockPos feet = body.blockPosition();
        double dx = from.getX() - body.getX(), dz = from.getZ() - body.getZ();
        net.minecraft.core.BlockPos p = feet.offset(Math.abs(dx) >= Math.abs(dz) ? (int) Math.signum(dx) : 0, 0, Math.abs(dx) >= Math.abs(dz) ? 0 : (int) Math.signum(dz));
        for (net.minecraft.core.BlockPos q : List.of(p, p.above(), from.getY() < body.getY() - 0.5 ? p.below() : p.above(2))) {
            if (body.level().getBlockState(q).canBeReplaced() && Job.ok(Acts.place(q, Acts::rubble))) {
                bars++;
                return true;
            }
        }
        return false;
    }

    /** In its own closed mine it hits what comes close and shuts the holes; everywhere else Combat has the say. */
    private boolean below() {
        return brain.trip != null && brain.trip.running && brain.trip.enclosed() && !Acts.level().canSeeSky(body.blockPosition());
    }

    /** A fight begins: whatever else the body was busy with has to wait. */
    void leaves() {
        for (Job j : new Job[] {meal, spoils, defence, back}) {
            if (j != null) {
                j.cancel();
            }
        }
        if (back == null) {
            stood = body.blockPosition().immutable();
        }
        meal = spoils = back = null;
        defence = null;
        body.closeContainer();
        if (body.isUsingItem()) {
            body.stopUsingItem();
        }
        Acts.still();
    }

    /** It is over: back to where it stood, and what they dropped is picked up on the way. */
    void fought(net.minecraft.core.BlockPos from) {
        fetching = 160;
        boolean moves = brain.postName.matches("following.*") || brain.postName.startsWith("guarding") && !brain.postName.matches("guarding -?\\d.*");
        if (brain.job == null && moves || stood == null || stood.closerThan(body.blockPosition(), 2)) {
            return;
        }
        Acts.Walk w = Acts.Walk.near(stood, 1.5, false);
        w.patience = 2;
        back = w;
        hunting = 0;
    }

    private Acts.Fight hunt;
    private int hunting, met;
    private net.minecraft.core.BlockPos stood;
    private Job back;

    private static boolean shoots(LivingEntity e) {
        return Things.id(e).matches("skeleton|stray|bogged|parched");
    }

    /**
     * Creepers first, from as far as it can see them, then skeletons: whatever it is doing waits, and goes on afterwards from where it stood.
     * Everything else it leaves alone until it is attacked.
     */
    private boolean hunts() {
        boolean below = brain.trip != null && brain.trip.running && brain.trip.enclosed() && !Acts.level().canSeeSky(body.blockPosition());
        if (hunt == null && back == null && (below || body.tickCount % 5 != 0)) {
            return false;
        }
        if (body.tickCount % 5 == 0) {
            LivingEntity now = hunt == null ? null : hunt.target;
            LivingEntity e = below || Upkeep.shy() || body.getHealth() <= Settings.now.weak + 3 ? null : Works.hostile(24, m -> {
                boolean creeper = Things.id(m).equals("creeper");
                double far = m.distanceTo(body);
                return Acts.Fight.dares() && (creeper || shoots(m) && far < 16)
                        && unreachable.getOrDefault(m.getId(), 0) <= body.tickCount && !spares(m)
                        && (body.containerMenu == body.inventoryMenu || far < 8)
                        && !(now != null && Things.id(now).equals("creeper") && !creeper)
                        && (now == null || !now.isAlive() || m == now || creeper && !Things.id(now).equals("creeper") || far < now.distanceTo(body) - 3);
            });
            if (e != null && !Things.id(e).equals("creeper")) { // a creeper further away still comes before a skeleton close by
                LivingEntity c = Works.hostile(24, m -> Things.id(m).equals("creeper") && Acts.Fight.dares() && unreachable.getOrDefault(m.getId(), 0) <= body.tickCount && !spares(m)
                        && (body.containerMenu == body.inventoryMenu || m.distanceTo(body) < 8));
                e = c != null ? c : e;
            }
            if (e != null && e != now) {
                if (hunt != null) {
                    hunt.cancel();
                } else if (back == null) {
                    stood = body.blockPosition().immutable();
                    met = body.tickCount;
                }
                if (back != null) {
                    back.cancel();
                    back = null;
                }
                for (Job j : new Job[] {meal, spoils, defence}) {
                    if (j != null) {
                        j.cancel();
                    }
                }
                meal = spoils = null;
                defence = null;
                body.closeContainer();
                Acts.still();
                Companion.log("sees a " + Things.id(e) + ", " + Math.round(e.distanceTo(body)) + " blocks away; that comes first");
                hunt = new Acts.Fight(e);
                hunting = 0;
            }
        }
        if (hunt != null) {
            String r = hunt.tick();
            if (r == null && ++hunting < 500) {
                return true;
            }
            if (r != null && Job.ok(r)) {
                Companion.log(Things.id(hunt.target) + " gone after " + (body.tickCount - met) / 20 + " s, health " + Math.round(body.getHealth()));
                fetching = 160;
            } else {
                Companion.log("leaves the " + Things.id(hunt.target) + ": " + (r == null ? "it takes too long" : r.replace(Job.FAILED, "")));
                unreachable.put(hunt.target.getId(), body.tickCount + 300);
                int n = given.merge(hunt.target.getId(), 1, Integer::sum);
                spared.put(hunt.target.getId(), body.tickCount + Math.min(6000, 300 << Math.min(n - 1, 5)));
                hunt.cancel();
            }
            hunt = null;
            Acts.still();
            // with a player it follows, and with nothing to go on with, it need not return
            boolean moves = brain.postName.matches("following.*") || brain.postName.startsWith("guarding") && !brain.postName.matches("guarding -?\\d.*");
            if (brain.job == null && moves || stood.closerThan(body.blockPosition(), 2)) {
                return false;
            }
            Acts.Walk w = Acts.Walk.near(stood, 1.5, false);
            w.patience = 2;
            back = w;
            hunting = 0;
        }
        return returns();
    }

    private boolean returns() {
        if (back != null) {
            if (below() && (body.getHealth() <= Settings.now.weak || defence != null) || below() && body.getLastHurtByMob() != null && body.tickCount - body.getLastHurtByMobTimestamp() < 20) {
                back.cancel(); // something else bites: that first
                back = null;
                return false;
            }
            if (loot.lies(8) && fetching > 0 && fetching-- < 150) { // what it dropped, on the way back
                if (spoils == null) {
                    spoils = loot.collect(8);
                }
                if (spoils != null) {
                    if (spoils.tick() != null) {
                        spoils = null;
                    }
                    return true;
                }
            } else if (spoils != null) {
                spoils.cancel();
                spoils = null;
            }
            if (back.tick() == null && ++hunting < 300) {
                return true;
            }
            back.cancel();
            back = null;
            Acts.still();
        }
        return false;
    }

    /** What it runs from: creepers always; when badly hurt every monster. What attacks it otherwise is fought. */
    private LivingEntity danger() {
        boolean dares = Acts.Fight.dares();
        LivingEntity creeper = Works.near("creeper", dares ? 4.5 : 8).stream()
                .filter(c -> Acts.sees(c) && !(c == duel && body.tickCount - dueled < 3))
                .findFirst()
                .orElse(null);
        if (creeper != null) {
            return creeper;
        }
        return body.getHealth() <= Settings.now.weak ? Works.hostile(8) : null;
    }

    /** Where this flight began to get nowhere, for how long, and until when it runs from nobody. */
    private Vec3 ranFrom;

    private int ran, penned;

    /** Where it has been, in squares of 32 blocks, for exploring. */
    final java.util.Set<Long> known = new java.util.HashSet<>();

    private Acts.Fight defence;

    private int defended;
    private final Map<Integer, Integer> unreachable = new HashMap<>();
    /** Those it went after in vain, how often, and until when it does not go after them again. It still defends itself against them. */
    private final Map<Integer, Integer> spared = new HashMap<>(), given = new HashMap<>();

    private boolean spares(LivingEntity m) {
        return spared.getOrDefault(m.getId(), 0) > body.tickCount;
    }
    /** The last tick in which a job of its own was fighting, so that two fights never pull at the same body. */
    int fights;

    /** Attacked while it does something else or nothing: it leaves that for a moment and fights, instead of being beaten while it digs. */
    private net.minecraft.core.BlockPos defends = net.minecraft.core.BlockPos.ZERO;

    private boolean defends() {
        if (defence == null) {
            if (body.tickCount % 3 != 0 || body.tickCount - fights < 3) {
                return spoils();
            }
            LivingEntity hit = body.getLastHurtByMob();
            LivingEntity foe = Works.hostile(17, e -> {
                boolean cornered = (body.tickCount < penned || e == hit && body.tickCount - body.getLastHurtByMobTimestamp() < 40) && e.distanceTo(body) < 4; // what bites can be reached
                if (!cornered && unreachable.getOrDefault(e.getId(), 0) > body.tickCount || Things.id(e).matches("creeper|warden|ghast")) {
                    return false;
                }
                boolean after = e == hit && body.tickCount - body.getLastHurtByMobTimestamp() < 100
                        || e instanceof net.minecraft.world.entity.Mob m && m.getTarget() == body;
                boolean below = brain.trip != null && brain.trip.running && brain.trip.enclosed() && !Acts.level().canSeeSky(body.blockPosition());
                return after && e.distanceTo(body) < (Upkeep.shy() ? 5 : e == hit && !below ? 17 : below ? 4 : 5);
            });
            if (foe == null) {
                return spoils();
            }
            if (spoils != null) {
                spoils.cancel();
                spoils = null;
            }
            if (meal != null) {
                meal.cancel();
                meal = null;
            }
            defence = new Acts.Fight(foe);
            defence.desperate = body.tickCount < penned;
            defence.holds = brain.trip != null && brain.trip.running && brain.trip.enclosed() && !Acts.level().canSeeSky(body.blockPosition());
            defended = 0;
            defends = body.blockPosition().immutable();
        }
        String r = Upkeep.shy() && (defence.target.distanceTo(body) > 7 || !body.blockPosition().closerThan(defends, 6)) ? Job.FAILED + "it keeps away" : defence.tick(); // with bare hands it runs after nobody
        if (r == null && ++defended < 400) {
            return true;
        }
        if (r == null || !Job.ok(r)) {
            if (body.getHealth() > Settings.now.weak) {
                unreachable.put(defence.target.getId(), body.tickCount + 200);
            }
            defence.cancel();
        } else {
            fetching = 160;
        }
        defence = null;
        Acts.still();
        return false;
    }

    /** After a fight in the middle of something else: a few steps for what lies there, then it goes on. */
    private boolean spoils() {
        if (fetching <= 0) {
            return false;
        }
        fetching--;
        if (spoils == null) {
            if (fetching > 150) { // the things have to land first
                return false;
            }
            if (brain.job == null || brain.trip != null && brain.trip.running || body.containerMenu != body.inventoryMenu || body.getHealth() <= Settings.now.weak
                    || !body.onGround() || Works.hostile(10) != null) {
                return false;
            }
            spoils = loot.collect(7);
            if (spoils == null) {
                return false;
            }
        }
        if (spoils.tick() != null || fetching == 0) {
            spoils.cancel();
            spoils = null;
            fetching = 0;
            Acts.still();
        }
        return true;
    }

    private Job hiding;
    private int hid;

    /** It loses: with enough blocks in the bag it closes itself in, eats and waits until it is well again, whatever it was doing. */
    private boolean hides() {
        if (hiding == null) {
            if (body.getHealth() > 10 || body.getFoodData().getFoodLevel() < 18 && Works.food() < 0 && body.tickCount - body.getLastHurtByMobTimestamp() > 60 || body.tickCount % 3 != 0 || body.tickCount < hid || body.isInWater() || body.isInLava() || !body.onGround()) {
                return false;
            }
            if (!below() && !combat.losing()) {
                return false;
            }
            LivingEntity foe = Works.hostile(8);
            if (foe != null && Works.near("creeper", 10).stream().anyMatch(Acts::sees)) { // it would only sit and wait for the bang
                return false;
            }
            int gaps = Trip.gaps().size();
            if (!below() && gaps > 1 && combat.shot()) { // nor does it build a wall under arrows
                return false;
            }
            if (foe == null && body.tickCount - body.getLastHurtByMobTimestamp() > 60 || Guard.place(body.level(), body.blockPosition()) != null) {
                return false;
            }
            if (gaps > Acts.have(Acts::rubble) && Acts.level().canSeeSky(body.blockPosition())) { // no stone in the bag: a hole in the ground does as well
                var under = body.level().getBlockState(body.blockPosition().below());
                if (!Acts.canHarvest(under) || under.getDestroySpeed(body.level(), body.blockPosition().below()) > 1 || foe != null || Works.hostile(17) != null) { // with something at its heels it would only sit in a trap
                    return false;
                }
                if (defence != null) {
                    defence.cancel();
                    defence = null;
                }
                away = 0;
                Companion.log("hides in the ground, health " + Math.round(body.getHealth()));
                hiding = Mine.burrow(() -> body.getHealth() < 17 && (body.getFoodData().getFoodLevel() >= 18 || Works.food() >= 0) || Works.hostile(10) != null || Mine.Work.night() && Works.bare() && !brain.busy());
                return !(hiding.tick() instanceof String);
            }
            if (gaps > Acts.have(Acts::rubble) || gaps > 4 && foe != null && foe.distanceTo(body) < 3 && body.tickCount >= penned) { // in the open with something at its throat: rather run
                return false;
            }
            if (defence != null) {
                defence.cancel();
                defence = null;
            }
            away = 0;
            hiding = Trip.shelter();
        }
        String r = hiding.tick();
        if (r == null) {
            return true;
        }
        hid = body.tickCount + (r.equals("ok") ? 20 : 400);
        hiding = null;
        return false;
    }

    /** In the two easy levels it eats, runs away and hits back without being told. */
    private boolean reflex() {
        if (body.tickCount % 100 == 0) {
            beg();
        }
        if (Settings.now.level > 2) {
            return false;
        }
        boolean below = below();
        if (hides()) {
            return true;
        }
        if (!below && combat.tick()) {
            return true;
        }
        if (below ? hunts() : returns()) {
            return true;
        }
        if (below && body.tickCount >= penned && (away > 0 || body.tickCount % 5 == 0)) { // away from creepers, whatever else is going on
            LivingEntity from = danger();
            if (from != null && bars(from)) {
                Acts.still();
                away = 0;
                return true;
            }
            boolean was = away > 0;
            away = from != null ? 15 : away - 1;
            if (from != null) {
                turnFrom(from);
            }
            if (away > 0 && !safe(body.getLookAngle().multiply(1, 0, 1))) {
                Acts.still();
                away = 0;
                penned = body.tickCount + 100; // no way out: it fights for its life
            } else if (away > 0) {
                if (ranFrom == null || !body.position().closerThan(ranFrom, 2.5)) {
                    ranFrom = body.position();
                    ran = 0;
                }
                if (++ran > 50) { // it gets nowhere, for example in a pit: then rather go on, eat, or hit back
                    penned = body.tickCount + 200;
                    away = ran = 0;
                    Acts.still();
                    return false;
                }
                sprint();
                return true;
            }
            if (was) {
                Acts.still();
                ran = 0;
            }
            away = 0;
        }
        if (below ? defends() : spoils()) {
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
