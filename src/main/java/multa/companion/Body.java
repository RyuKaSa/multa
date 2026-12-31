package multa.companion;

import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelFutureListener;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.stats.Stats;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** A player without a computer behind it: the server itself moves it, with the same physics as everybody else. */
public final class Body extends ServerPlayer {
    /** Only in tests: a clientless stand-in for a person. */
    private boolean person;

    private @Nullable Vec3 push;
    private Nowhere line;
    private int struck = -999;

    public static boolean ours(Entity e) {
        return e instanceof Body b && !b.person;
    }

    public Body(MinecraftServer server, ServerLevel level, GameProfile profile, ClientInformation info) {
        super(server, level, profile, info);
    }

    /** Nobody listens at the other end. */
    private static final class Nowhere extends net.minecraft.network.Connection {
        private Body body;

        Nowhere() {
            super(PacketFlow.SERVERBOUND);
            Platform.connect(this);
        }

        @Override
        public void send(Packet<?> packet, @Nullable ChannelFutureListener listener, boolean flush) {
            // a hit by a player: the server leaves the push to the client of the one who was hit, and that is us
            if (body != null && packet instanceof ClientboundSetEntityMotionPacket push && push.id() == body.getId()) {
                body.push = push.movement();
            }
        }

        @Override
        public <T extends PacketListener> void setupInboundProtocol(ProtocolInfo<T> protocol, T listener) {}

        @Override
        public void flushChannel() {}

        @Override
        public void setReadOnly() {}

        @Override
        public void handleDisconnection() {}

        @Override
        public boolean isConnected() {
            return true;
        }

        @Override
        public String getLoggableAddress(boolean logIPs) {
            return "on this server";
        }
    }

    static Body person(MinecraftServer server, String name) {
        Body b = join(server, UUIDUtil.createOfflineProfile(name), null);
        b.person = true;
        return b;
    }

    /** Comes back where it left, with all it had; the first time beside the given player. */
    static Body join(MinecraftServer server, GameProfile profile, @Nullable ServerPlayer beside) {
        ClientInformation info = new ClientInformation(
                "en_us", 2, ChatVisiblity.FULL, true, 127, HumanoidArm.RIGHT, false, true, ParticleStatus.MINIMAL);
        try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(Companion.LOG)) {
            Optional<ValueInput> saved = server.getPlayerList()
                    .loadPlayerData(new NameAndId(profile.id(), profile.name()))
                    .map(tag -> TagValueInput.create(problems, server.registryAccess(), tag));
            ServerLevel level = saved.flatMap(
                            in -> in.read("Dimension", net.minecraft.world.level.Level.RESOURCE_KEY_CODEC))
                    .map(server::getLevel)
                    .orElse(beside == null ? server.overworld() : beside.level());
            Body body = new Body(server, level, profile, info);
            if (saved.isPresent()) {
                body.load(saved.get());
            } else if (beside != null) {
                body.snapTo(beside.getX(), beside.getY(), beside.getZ(), beside.getYRot(), 0);
            } else {
                BlockPos spawn = server.getRespawnData().pos();
                level.getChunkAt(spawn);
                BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, spawn);
                body.snapTo(top.getX() + 0.5, top.getY(), top.getZ() + 0.5, 0, 0);
            }
            Nowhere line = new Nowhere();
            line.body = body;
            body.line = line;
            server.getPlayerList()
                    .placeNewPlayer(line, body, Game.cookie(profile, info));
            if (saved.isEmpty()) { // also in a creative world: it lives from what it finds
                body.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
            }
            return body;
        }
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        boolean hurt = super.hurtServer(level, source, amount);
        if (hurt && !person) {
            Multa m = Multa.ALL.stream().filter(x -> x.body == this).findFirst().orElse(null);
            if (m != null) {
                if (source.getEntity() instanceof ServerPlayer who && who != this && tickCount - struck > 200) { // it may make of that what it likes
                    struck = tickCount;
                    m.brain.aside(who.getGameProfile().name() + " hit you");
                    Bond.blow(m, who);
                }
                String by = source.getEntity() == null ? "" : " by " + Things.id(source.getEntity());
                String[] old = m.hits.split(", ");
                m.hits = (m.hits.isEmpty() ? "" : String.join(", ", java.util.Arrays.copyOfRange(old, Math.max(0, old.length - 5), old.length)) + ", ")
                        + source.getMsgId() + by + " " + Math.round(amount * 10) / 10.0 + " at y " + getBlockY();
            }
        }
        return hurt;
    }

    /** Something it picks up; what a player has thrown to it is a gift. */
    @Override
    public void take(Entity what, int count) {
        super.take(what, count);
        if (!person && what instanceof net.minecraft.world.entity.item.ItemEntity i && i.getOwner() instanceof ServerPlayer who && who != this) {
            Multa.ALL.stream().filter(x -> x.body == this).findFirst().ifPresent(m -> Bond.gift(m, who, Things.id(i.getItem()), count));
        }
    }

    void leave() {
        Companion.server.getPlayerList().remove(this);
    }

    @Override
    public void tick() {
        if (tickCount % 10 == 0) {
            connection.resetPosition();
            level().getChunkSource().move(this);
        }
        if (!person && level().dimension() == net.minecraft.world.level.Level.END) {
            seenCredits = true; // it has no screen on which they could end
        }
        super.tick();
        if (person && removeTag("punch")) { // only in tests
            level().getEntitiesOfClass(Body.class, getBoundingBox().inflate(3), b -> b != this)
                    .stream()
                    .findFirst()
                    .ifPresent(this::attack);
        }
        if (person && removeTag("quit")) { // only in tests
            Companion.later(1, this::leave);
        }
        if (push != null) {
            setDeltaMovement(push);
            push = null;
        }
        double x = getX(), y = getY(), z = getZ();
        doTick();
        double dx = getX() - x, dy = getY() - y, dz = getZ() - z;
        if (dx * dx + dy * dy + dz * dz < 25) { // the game counts this only for players with a client: sprinting makes hungry
            checkMovementStatistics(dx, dy, dz);
        }
        if (tickCount % 1200 == 0) { // it does not need sleep, so nobody gets phantoms because of it
            resetStat(Stats.CUSTOM.get(Stats.TIME_SINCE_REST));
        }
    }

    /** The dead body disappears after a second and is not ticked any more, so the clock outside calls this. */
    Body again() {
        connection.player = Companion.server.getPlayerList().respawn(this, false, Entity.RemovalReason.KILLED);
        ((multa.companion.mixin.RespawnAccess) connection).multa$loaded();
        Body fresh = (Body) connection.player;
        line.body = fresh;
        fresh.line = line;
        fresh.person = person;
        return fresh;
    }

    @Override
    public void push(net.minecraft.world.entity.Entity other) {
        if (other instanceof Body && (isInWater() || !level().canSeeSky(blockPosition()))) { // in a shaft or a flooded cave they would shove each other from the only way out
            return;
        }
        super.push(other);
    }

    @Override
    public boolean isClientAuthoritative() {
        return false;
    }

    @Override
    public @Nullable ServerPlayer teleport(TeleportTransition transition) {
        ServerPlayer after = super.teleport(transition);
        if (isChangingDimension()) {
            hasChangedDimension();
        }
        return after;
    }

    @Override
    public String getIpAddress() {
        return "127.0.0.1";
    }
}
