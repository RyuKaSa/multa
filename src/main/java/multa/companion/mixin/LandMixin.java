package multa.companion.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import multa.companion.Patch;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkTracker;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.Ticket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.TicketStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The game keeps as much land loaded and running around a multa as around a person: with a view of 16 chunks that is more than a thousand
 * chunks for each, and nobody looks at them. A multa gets tickets of its own for a smaller piece; where people are, nothing changes.
 */
@Mixin(DistanceManager.class)
abstract class LandMixin implements Patch.People {
    @Shadow
    @Final
    private Long2ObjectMap<ObjectSet<ServerPlayer>> playersPerChunk;

    @Shadow
    @Final
    private TicketStorage ticketStorage;

    @Shadow
    private int simulationDistance;

    @Shadow
    private int getPlayerTicketLevel() {
        throw new AssertionError();
    }

    /** The game's own tracker of the land people see. */
    @Unique
    private ChunkTracker multa$seen;

    @Unique
    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap multa$runs = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();

    @Override
    public boolean multa$people(long chunk) {
        ObjectSet<ServerPlayer> all = playersPerChunk.get(chunk);
        if (all != null) {
            for (ServerPlayer p : all) {
                if (!Patch.small(p)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Redirect(method = "addPlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/DistanceManager$PlayerTicketTracker;update(JIZ)V"))
    private void multa$sees(@Coerce ChunkTracker seen, long chunk, int level, boolean nearer, SectionPos at, ServerPlayer player) {
        multa$seen = seen;
        if (!Patch.small(player)) {
            seen.update(chunk, level, nearer);
        }
    }

    @Redirect(method = "addPlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/TicketStorage;addTicket(Lnet/minecraft/server/level/Ticket;Lnet/minecraft/world/level/ChunkPos;)V"))
    private void multa$runs(TicketStorage tickets, Ticket ticket, ChunkPos chunk, SectionPos at, ServerPlayer player) {
        if (!Patch.small(player)) {
            tickets.addTicket(ticket, chunk);
        } else if (!multa$runs.containsKey(chunk.pack())) {
            int runs = Patch.runs(simulationDistance), sees = Patch.sees(); // kept, since the settings may change before it leaves
            multa$runs.put(chunk.pack(), sees << 8 | runs);
            tickets.addTicket(new Ticket(Patch.SEES, 33 - sees), chunk);
            tickets.addTicket(new Ticket(Patch.RUNS, 31 - runs), chunk);
        }
    }

    @Inject(method = "removePlayer", at = @At("TAIL"))
    private void multa$leaves(SectionPos at, ServerPlayer player, CallbackInfo info) {
        ChunkPos chunk = at.chunk();
        long c = chunk.pack();
        ObjectSet<ServerPlayer> all = playersPerChunk.get(c);
        if (multa$runs.containsKey(c) && (all == null || all.stream().noneMatch(Patch::small))) {
            int packed = multa$runs.remove(c);
            ticketStorage.removeTicket(new Ticket(Patch.SEES, 33 - (packed >> 8)), chunk);
            ticketStorage.removeTicket(new Ticket(Patch.RUNS, 31 - (packed & 255)), chunk);
        }
        if (all != null && !all.isEmpty() && !Patch.small(player) && !multa$people(c) && multa$seen != null) { // the game does this only when nobody at all is left
            multa$seen.update(c, Integer.MAX_VALUE, false);
            ticketStorage.removeTicket(new Ticket(net.minecraft.server.level.TicketType.PLAYER_SIMULATION, getPlayerTicketLevel()), chunk);
        }
    }
}
