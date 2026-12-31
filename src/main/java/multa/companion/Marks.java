package multa.companion;

import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Spots a player shows by standing there or looking at them: "corner one here", "put it there". Code keeps the exact position
 * of the moment in which it was said, so the model never has to guess it.
 */
final class Marks {
    private Marks() {}

    static final class Mark {
        String name = "", at = "", dimension = "", by = "", feet = "";
        /** Stood there: then a box between two such corners goes up as high as what is built there. */
        boolean stood;
    }

    /** Where a player was, and what they looked at, when they said something. */
    record Stand(BlockPos feet, BlockPos looks, String block, String facing, String dimension) {}

    private static List<Mark> all() {
        return Multa.cur.brain.marks;
    }

    private static Map<String, Stand> stands() {
        return Multa.cur.stands;
    }

    static Stand stand(ServerPlayer p) {
        HitResult h = p.pick(64, 1, false);
        BlockPos b = h instanceof BlockHitResult x && h.getType() == HitResult.Type.BLOCK ? x.getBlockPos() : null;
        return new Stand(p.blockPosition(), b, b == null ? "" : Things.id(p.level().getBlockState(b)), p.getDirection().getSerializedName(), Guard.dimension(p.level()));
    }

    /** Keeps where the player is right now, and says it in words for the model. */
    static String heard(ServerPlayer p) {
        Stand s = stand(p);
        String name = p.getGameProfile().name();
        stands().put(name, s);
        return "(Here, for " + name + ", is where they stood when saying this: " + Things.at(s.feet) + (s.looks == null || Guard.natural(p.level().getBlockState(s.looks)) && !Guard.byPeople(p.level(), s.looks) ? "" // models take any number they read: the ground one happens to look at only confuses
                : ", looking at the " + s.block + " at " + Things.at(s.looks)) + ", facing " + s.facing + ".)";
    }

    /** What is known of the player it talks with; null if there is none. */
    static Stand last() {
        if (Life.active()) { // then "me" is itself
            return null;
        }
        ServerPlayer p = Companion.server.getPlayerList().getPlayerByName(Multa.cur.partner);
        p = p == null ? Plans.near() : p;
        Stand s = stands().get(Multa.cur.partner);
        s = s != null && s.dimension.equals(Guard.dimension(Acts.level())) ? s : null;
        return s != null && Multa.cur.brain.busyWithModel() ? s : p != null && p.level() == Acts.level() ? stand(p) : null;
    }

    static BlockPos feet() {
        Stand s = last();
        return s == null ? null : s.feet;
    }

    static Mark find(String name) {
        String n = Things.clean(name), d = Guard.dimension(Acts.level());
        if (name.trim().matches("-?\\d+([ ,]+-?\\d+){2}")) {
            Mark m = new Mark();
            m.name = "";
            m.at = Things.at(Things.pos(name));
            m.dimension = d;
            return m;
        }
        return all().stream().filter(m -> m.name.equals(n)).filter(m -> m.dimension.equals(d)).findFirst().orElse(null);
    }

    static String unknown(String name) {
        return Job.FAILED + "there is no mark called " + name + " in this dimension; you have: " + (all().isEmpty() ? "none. Set one with mark" : line());
    }

    static String line() {
        return String.join(", ", all().stream().map(m -> m.name + " at " + m.at + (m.dimension.equals(Guard.dimension(Acts.level())) ? "" : " in " + m.dimension.replace("minecraft:", ""))).toList());
    }

    /** A position of a tool: a mark by its name, or three numbers. */
    static BlockPos arg(JsonObject a, String key, String numbers) {
        if (a.has(key)) {
            Mark m = find(Tools.text(a, key, ""));
            return m == null ? null : Things.pos(m.at);
        }
        return a.has("x" + numbers) && a.has("y" + numbers) && a.has("z" + numbers)
                ? new BlockPos(a.get("x" + numbers).getAsInt(), a.get("y" + numbers).getAsInt(), a.get("z" + numbers).getAsInt()) : null;
    }

    /** The box between two corners. Who stood on the ground at both means the whole building, not only the layer at the feet. */
    static BlockPos[] box(JsonObject a, BlockPos p, BlockPos q) {
        BlockPos low = BlockPos.min(p, q), high = BlockPos.max(p, q);
        Mark m = a.has("from") ? find(Tools.text(a, "from", "")) : null, n = a.has("to") ? find(Tools.text(a, "to", "")) : null;
        return m != null && n != null && m.stood && n.stood && high.getY() - low.getY() <= 2 ? new BlockPos[] {low, up(low, high)} : new BlockPos[] {low, high};
    }

    private static BlockPos up(BlockPos low, BlockPos high) {
        int top = high.getY(), empty = 0;
        for (int y = low.getY(); empty < 4 && y < low.getY() + 64; y++) {
            boolean some = false;
            for (BlockPos p : BlockPos.betweenClosed(low.atY(y), high.atY(y))) {
                if (!Acts.level().getBlockState(p).canBeReplaced()) {
                    some = true;
                    break;
                }
            }
            empty = some ? 0 : empty + 1;
            top = some ? Math.max(top, y) : top;
        }
        return high.atY(top);
    }

    private static final int MOST = 40;

    static String set(String name, BlockPos at, String dimension, String by, boolean stood) {
        String n = Things.clean(name);
        if (n.isEmpty() || n.length() > 24 || n.matches("[-\\d_]+")) {
            return Job.FAILED + "a mark needs a short name, for example corner1, corner2 or here";
        }
        Mark m = new Mark();
        m.name = n;
        m.at = Things.at(at);
        m.dimension = dimension;
        m.by = by;
        m.stood = stood;
        all().removeIf(o -> o.name.equals(n));
        all().add(m);
        while (all().size() > MOST) {
            all().removeFirst();
        }
        Multa.cur.brain.save();
        String other = n.matches(".*(1|one|a|first|from)") ? n.replaceAll("(1|one|a|first|from)$", "") : n.replaceAll("(2|two|b|second|to)$", "");
        Mark pair = all().stream().filter(o -> o != m && o.dimension.equals(dimension) && !other.isEmpty() && !other.equals(n) && o.name.startsWith(other) && Things.pos(o.at).closerThan(at, 96)).reduce((x, y) -> y).orElse(null);
        BlockPos a = pair == null ? at : BlockPos.min(at, Things.pos(pair.at)), b = pair == null ? at : BlockPos.max(at, Things.pos(pair.at));
        if (pair != null && pair.stood && stood && b.getY() - a.getY() <= 2 && Guard.dimension(Acts.level()).equals(dimension) && Acts.level().isLoaded(a) && Acts.level().isLoaded(b)) {
            b = up(a, b);
        }
        if (Guard.dimension(Acts.level()).equals(dimension)) { // everybody sees it
            Map<BlockPos, net.minecraft.world.level.block.state.BlockState> lights = new HashMap<>();
            lights.put(a, null);
            lights.put(b, null);
            Multa.cur.shown = lights;
            Multa.cur.shownFor = 600;
        }
        return "ok: marked " + n + " at " + m.at + (pair == null ? "" : ". The box between " + pair.name + " and " + n + " goes from " + Things.at(a) + " to " + Things.at(b) + " (" + (b.getX() - a.getX() + 1) + " by " + (b.getZ() - a.getZ() + 1) + ", " + (b.getY() - a.getY() + 1) + " high)")
                + "; shown with lights for half a minute";
    }

    /** The tool. */
    static String mark(JsonObject a) {
        String name = Tools.text(a, "name", ""), remove = Tools.text(a, "remove", "");
        if (remove.equalsIgnoreCase("true")) {
            boolean was = all().removeIf(m -> m.name.equals(Things.clean(name)));
            Multa.cur.brain.save();
            return was ? "ok: removed" : unknown(name);
        }
        if (name.isBlank()) {
            return "ok: " + (all().isEmpty() ? "no marks yet" : line());
        }
        String here = Guard.dimension(Acts.level());
        if (a.has("x") && a.has("y") && a.has("z")) {
            BlockPos p = Tools.pos(a);
            // the model may copy the position out of the message: that is still where the player stood
            Stand from = stands().get(Multa.cur.partner);
            String r = set(name, p, here, "", stands().values().stream().anyMatch(s -> s.feet.equals(p) && s.dimension.equals(here)));
            if (Job.ok(r) && from != null && p.equals(from.looks)) {
                find(name).feet = Things.at(from.feet);
                r += ". That is the block they looked at; they stood at " + Things.at(from.feet) + ": if they meant where they stand, call it again without a position";
            }
            return r;
        }
        String who = Tools.text(a, "player", Multa.cur.partner);
        Stand s = stands().get(who);
        if (s == null) {
            ServerPlayer p = Companion.server.getPlayerList().getPlayerByName(who);
            if (p == null) {
                return Job.FAILED + "I do not know where " + (who.isEmpty() ? "the player" : who) + " is; give x, y and z";
            }
            s = stand(p);
        }
        boolean looked = Tools.text(a, "spot", "").toLowerCase().matches("look.*");
        if (looked && s.looks == null) {
            return Job.FAILED + who + " did not look at a block; ask them to look at it, or to stand there";
        }
        String r = set(name, looked ? s.looks : s.feet, s.dimension, who, !looked);
        if (looked && Job.ok(r)) {
            find(name).feet = Things.at(s.feet);
            r += ". That is the block they looked at; they stood at " + Things.at(s.feet) + ": if they meant where they stand, call it again without spot";
        }
        return r;
    }
}
