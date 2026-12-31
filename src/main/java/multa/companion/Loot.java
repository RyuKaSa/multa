package multa.companion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** What fell because of it, from blocks and from creatures, and where that lies: so that nothing is left behind when it moves on. */
final class Loot {
    private record Drop(String item, Vec3 at) {}

    private record Watch(AABB box, int until) {}

    private final Map<Integer, Drop> lies = new HashMap<>();
    /** Places where something has just been broken or killed; the upper part of a plant for example falls a little later. */
    private final List<Watch> watches = new ArrayList<>();
    /** Things it could not get, and until when it leaves them. */
    private final Map<Integer, Integer> left = new HashMap<>();
    private int time;
    private String where = "";

    void watch(AABB box) {
        watches.add(new Watch(box, time + 12));
        look();
    }

    private static List<ItemEntity> in(AABB box) {
        return Acts.level().getEntitiesOfClass(ItemEntity.class, box, ItemEntity::isAlive);
    }

    private void look() {
        for (Watch w : watches) {
            for (ItemEntity e : in(w.box)) {
                if (e.tickCount <= 14 && !(e.getOwner() instanceof Player)) { // not what somebody has thrown to it
                    lies.putIfAbsent(e.getId(), new Drop(Things.id(e.getItem()), e.position()));
                }
            }
        }
    }

    void tick() {
        time++;
        String now = Guard.dimension(Acts.level());
        if (!now.equals(where)) {
            lies.clear();
            watches.clear();
            where = now;
        }
        if (!watches.isEmpty()) {
            look();
            watches.removeIf(w -> w.until < time);
        }
        if (time % 5 != 0 || lies.isEmpty()) {
            return;
        }
        for (var e : List.copyOf(lies.entrySet())) {
            Drop d = e.getValue();
            if (Acts.level().getEntity(e.getKey()) instanceof ItemEntity i && i.isAlive()) {
                lies.put(e.getKey(), new Drop(d.item, i.position()));
                continue;
            }
            lies.remove(e.getKey()); // picked up, gone, or one heap now with another one beside it
            in(new AABB(d.at, d.at).inflate(2)).stream()
                    .filter(i -> Things.id(i.getItem()).equals(d.item) && !(i.getOwner() instanceof Player))
                    .findFirst()
                    .ifPresent(i -> lies.putIfAbsent(i.getId(), new Drop(d.item, i.position())));
        }
        left.values().removeIf(t -> t < time);
    }

    /** Is it from its own work, and worth the way? */
    boolean own(ItemEntity e) {
        return lies.containsKey(e.getId())
                && !left.containsKey(e.getId())
                && (Acts.freeSlots() > 6 || !Things.id(e.getItem()).matches("rotten_flesh|spider_eye|poisonous_potato|.*_seeds|arrow|bone|string"));
    }

    private List<ItemEntity> near(double radius) {
        List<ItemEntity> out = new ArrayList<>();
        for (int id : lies.keySet()) {
            if (Acts.level().getEntity(id) instanceof ItemEntity e && e.isAlive() && own(e) && Acts.room(e.getItem()) && e.distanceTo(Acts.me()) <= radius
                    && Math.abs(e.getY() - Acts.me().getY()) < 10) {
                out.add(e);
            }
        }
        return out;
    }

    /** Does something lie so far away that it would soon be forgotten? */
    boolean behind(double distance) {
        return near(24).stream().anyMatch(e -> Math.hypot(e.getX() - Acts.me().getX(), e.getZ() - Acts.me().getZ()) > distance);
    }

    boolean lies(double radius) {
        return !near(radius).isEmpty();
    }

    /** Leaves alone what a try has not brought. */
    void leave(ItemEntity e) {
        left.put(e.getId(), time + 6000);
    }

    /** Fetches what lies within this distance; null when there is nothing. */
    Job collect(double radius) {
        if (!lies(radius)) {
            return null;
        }
        return Acts.collect(radius, 10, this::own);
    }
}
