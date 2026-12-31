package multa.companion;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Works on the land itself: foundations on a slope, roads with bridges, level ground. Each becomes a plan of blocks that the builder carries out. */
final class Land {
    private Land() {}

    private static final int FAR = 220, LOOKS = 40000;

    // ---- foundations

    /** Under a building on a slope: walls down to the ground, so that nothing hangs in the air and nothing crawls in below. */
    static void footing(Map<BlockPos, BlockState> plan) {
        int low = plan.entrySet().stream().filter(e -> !e.getValue().isAir()).mapToInt(e -> e.getKey().getY()).min().orElse(0);
        List<BlockPos> floor = plan.entrySet().stream().filter(e -> e.getKey().getY() == low && !e.getValue().isAir() && e.getValue().isCollisionShapeFullBlock(Acts.level(), e.getKey())).map(Map.Entry::getKey).toList();
        Set<BlockPos> all = new HashSet<>(floor);
        Map<BlockPos, Integer> gaps = new HashMap<>();
        for (BlockPos p : floor) {
            int n = 0;
            while (n < 9 && !holds(p.below(n + 1))) {
                n++;
            }
            if (n > 0) {
                gaps.put(p, n);
            }
        }
        if (gaps.size() == floor.size() && gaps.values().stream().allMatch(n -> n > 3)) { // it is meant to hang there
            return;
        }
        gaps.forEach((p, n) -> {
            boolean edge = Direction.Plane.HORIZONTAL.stream().anyMatch(d -> !all.contains(p.relative(d)));
            if (n > 8 || !edge && n > 1) {
                return;
            }
            for (int i = 1; i <= n; i++) {
                plan.put(p.below(i), plan.get(p));
            }
        });
    }

    private static boolean holds(BlockPos p) {
        BlockState s = Route.state(Acts.level(), p);
        return !s.canBeReplaced() && !s.getCollisionShape(Acts.level(), p).isEmpty() && !s.is(net.minecraft.tags.BlockTags.LEAVES);
    }

    // ---- what a column of the land is

    private static final int NONE = Integer.MIN_VALUE;

    /** Where one would stand there: above the ground, or above the water; the second number tells whether it is water. */
    private static int[] column(Map<Long, int[]> known, int x, int z) {
        return known.computeIfAbsent(BlockPos.asLong(x, 0, z), k -> {
            BlockPos at = new BlockPos(x, 64, z);
            if (!Acts.level().hasChunkAt(at)) {
                return new int[] {NONE, 0};
            }
            BlockPos p = at.atY(Acts.level().getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1);
            for (int i = 0; i < 48; i++, p = p.below()) {
                BlockState s = Acts.level().getBlockState(p);
                if (!s.getFluidState().isEmpty()) {
                    return s.getFluidState().is(net.minecraft.tags.FluidTags.LAVA) ? new int[] {NONE, 0} : new int[] {p.getY() + 2, 1};
                }
                boolean plant = s.isAir() || s.canBeReplaced() || s.is(net.minecraft.tags.BlockTags.LEAVES) || s.getCollisionShape(Acts.level(), p).isEmpty();
                if (plant || s.is(net.minecraft.tags.BlockTags.LOGS) && !Guard.byPeople(Acts.level(), p) && !Guard.own(Acts.level(), p)) {
                    continue;
                }
                boolean free = (Guard.natural(s) || Things.id(s).equals("dirt_path")) && !Guard.byPeople(Acts.level(), p) || Guard.own(Acts.level(), p) && s.isCollisionShapeFullBlock(Acts.level(), p);
                return free && Village.others(Acts.level(), p) == null ? new int[] {p.getY() + 1, 0} : new int[] {NONE, 0};
            }
            return new int[] {NONE, 0};
        });
    }

    static BlockPos place(String name) {
        return name.trim().matches("-?\\d+[ ,]+-?\\d+[ ,]+-?\\d+") ? Things.pos(name.trim().replaceAll("[ ,]+", " ")) : Plans.where(name);
    }

    // ---- roads

    private record Step(int x, int z, Step from, double cost, double guess) {}

    /** The line of a road: no climbs where a way round is not much longer, water only where it must be. */
    private static List<int[]> line(Map<Long, int[]> known, BlockPos a, BlockPos b) {
        PriorityQueue<Step> open = new PriorityQueue<>(java.util.Comparator.comparingDouble(Step::guess));
        Map<Long, Double> best = new HashMap<>();
        open.add(new Step(a.getX(), a.getZ(), null, 0, 0));
        for (int n = 0; n < LOOKS && !open.isEmpty(); n++) {
            Step s = open.poll();
            if (s.x == b.getX() && s.z == b.getZ()) {
                List<int[]> out = new ArrayList<>();
                for (Step t = s; t != null; t = t.from) {
                    out.add(new int[] {t.x, t.z});
                }
                Collections.reverse(out);
                return out;
            }
            if (s.cost > best.getOrDefault(BlockPos.asLong(s.x, 0, s.z), 1e9)) {
                continue;
            }
            int[] here = column(known, s.x, s.z);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int x = s.x + d.getStepX(), z = s.z + d.getStepZ();
                int[] there = column(known, x, z);
                if (there[0] == NONE) {
                    continue;
                }
                boolean turns = s.from != null && (s.x - s.from.x != d.getStepX() || s.z - s.from.z != d.getStepZ());
                int up = here[0] == NONE ? 0 : Math.abs(there[0] - here[0]);
                boolean road = there.length > 2;
                if (up > 1 && (road || here.length > 2)) { // onto it only where it is as high
                    continue;
                }
                double cost = s.cost + (road ? 0.6 : 1) + (up <= 1 ? 0.7 * up : 3 * up) + 1.5 * there[1] + (turns ? 0.15 : 0);
                long k = BlockPos.asLong(x, 0, z);
                if (cost < best.getOrDefault(k, 1e9)) {
                    best.put(k, cost);
                    open.add(new Step(x, z, s, cost, cost + Math.abs(x - b.getX()) + Math.abs(z - b.getZ())));
                }
            }
        }
        return null;
    }

    static Job road(JsonObject a) {
        BlockPos from = a.has("from") ? place(Tools.text(a, "from", "")) : Works.here(), to = place(Tools.text(a, "to", ""));
        if (from == null || to == null) {
            return Tools.now(Job.FAILED + "I do not know " + (from == null ? "from" : "to") + "; both can be a named place, a mark, a building of yours or \"x y z\"");
        }
        double far = Math.hypot(from.getX() - to.getX(), from.getZ() - to.getZ());
        if (far < 4 || far > FAR) {
            return Tools.now(Job.FAILED + (far < 4 ? "that is one and the same place" : "that is " + Math.round(far) + " blocks; build it in parts of at most " + FAR));
        }
        String asked = Things.clean(Tools.text(a, "name", "road")), text = Things.clean(Tools.text(a, "block", Tools.text(a, "item", "cobblestone")));
        Design old = Tools.text(a, "again", "").equals("true") ? null : begun(asked, to, 8);
        if (old != null) { // goes on, helps with it or mends it
            JsonObject b = new JsonObject();
            b.addProperty("name", old.name);
            return Plans.build(b);
        }
        String name = unused(asked);
        int width = Tools.number(a, "width", 2, 1, 5);
        boolean lights = !Tools.text(a, "lights", "true").equalsIgnoreCase("false");
        BlockState block = Design.state(text);
        Map<Long, int[]> known = new HashMap<>();
        Village.paved().forEach((k, h) -> known.put(k, h == null ? new int[] {NONE, 0} : new int[] {h, 0, 1})); // where a road is already, this one joins it
        BlockPos s = free(known, from), e = free(known, to);
        List<int[]> way = s == null || e == null ? null : line(known, s, e);
        if (way == null) {
            return Tools.now(Job.FAILED + "I found no line for a road there: what players built, lava or land too far away to see is between");
        }
        int n = way.size();
        int[] y = new int[n];
        for (int i = 0; i < n; i++) {
            y[i] = column(known, way.get(i)[0], way.get(i)[1])[0];
        }
        for (int i = 1; i < n; i++) { // over a ravine or water it stays up: a bridge
            y[i] = Math.max(y[i], y[i - 1] - 1);
        }
        for (int i = n - 2; i >= 0; i--) {
            y[i] = Math.max(y[i], y[i + 1] - 1);
        }
        boolean wood = text.contains("plank") || text.contains("log");
        String post = wood ? text.replaceFirst("_(planks|log)$", "").replaceFirst("^stripped_", "") + "_fence" : "oak_fence";
        BlockState rail = Design.state(post), torch = Blocks.TORCH.defaultBlockState();
        Map<Long, Integer> high = new HashMap<>(), near = new HashMap<>();
        for (int i = 0; i < n; i++) {
            for (int dx = -(width - 1) / 2; dx <= width / 2; dx++) {
                for (int dz = -(width - 1) / 2; dz <= width / 2; dz++) {
                    long k = BlockPos.asLong(way.get(i)[0] + dx, 0, way.get(i)[1] + dz);
                    int off = Math.abs(dx) + Math.abs(dz);
                    int[] land = column(known, way.get(i)[0] + dx, way.get(i)[1] + dz);
                    if (off < near.getOrDefault(k, 99) && land[0] != NONE && land.length == 2) {
                        near.put(k, off);
                        high.put(k, y[i]);
                    }
                }
            }
        }
        Map<BlockPos, BlockState> plan = new HashMap<>();
        Block path = block.getBlock();
        high.forEach((k, h) -> {
            BlockPos p = BlockPos.of(k).atY(h - 1);
            plan.put(p, path.defaultBlockState());
            for (int i = 1; i <= 3; i++) {
                if (!Acts.level().getBlockState(p.above(i)).canBeReplaced()) {
                    plan.put(p.above(i), Blocks.AIR.defaultBlockState());
                }
            }
        });
        high.forEach((k, h) -> { // a step of a bridge: the block below it as well, or the two only touch at an edge
            BlockPos p = BlockPos.of(k).atY(h - 1);
            boolean step = Direction.Plane.HORIZONTAL.stream().anyMatch(d -> high.getOrDefault(BlockPos.asLong(p.getX() + d.getStepX(), 0, p.getZ() + d.getStepZ()), h) == h - 1);
            if (step && !holds(p.below())) {
                plan.putIfAbsent(p.below(), path.defaultBlockState());
            }
        });
        int bridges = 0;
        for (Map.Entry<Long, Integer> c : high.entrySet()) {
            BlockPos p = BlockPos.of(c.getKey()).atY(c.getValue() - 1);
            int[] land = column(known, p.getX(), p.getZ());
            boolean bridge = land[1] == 1 || c.getValue() - land[0] >= 3;
            bridges += bridge ? 1 : 0;
            for (Direction d : bridge ? Direction.Plane.HORIZONTAL.stream().toList() : List.<Direction>of()) {
                BlockPos q = p.relative(d);
                if (!high.containsKey(BlockPos.asLong(q.getX(), 0, q.getZ())) && column(known, q.getX(), q.getZ()).length == 2 && Acts.level().getBlockState(q.above()).canBeReplaced()) { // a rail on the edge, on a block of its own
                    plan.putIfAbsent(q, path.defaultBlockState());
                    plan.putIfAbsent(q.above(), rail);
                }
            }
        }
        for (int i = 6; lights && i < n - 2; i += 12) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos q = new BlockPos(way.get(i)[0], y[i], way.get(i)[1]).relative(d, width / 2 + 1);
                BlockPos ground = q.below();
                boolean on = plan.get(q) == rail;
                if (on || !high.containsKey(BlockPos.asLong(q.getX(), 0, q.getZ())) && column(known, q.getX(), q.getZ()).length == 2 && !plan.containsKey(q) && holds(ground) && Guard.natural(Acts.level().getBlockState(ground)) && Acts.level().getBlockState(q).canBeReplaced() && Acts.level().getBlockState(q.above()).canBeReplaced()) {
                    plan.put(q, rail);
                    plan.put(q.above(), torch);
                    break;
                }
            }
        }
        if (plan.isEmpty()) {
            return Tools.now("ok: a road goes there already, all the way");
        }
        return begin(name, plan, a, "a road of " + n + " blocks from " + Things.at(s) + " to " + Things.at(e) + (bridges > 0 ? ", with a bridge" : ""));
    }

    /** The nearest place where a road may begin. */
    private static BlockPos free(Map<Long, int[]> known, BlockPos p) {
        for (int r = 0; r <= 8; r++) {
            for (int x = -r; x <= r; x++) {
                for (int z = -r; z <= r; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) == r) {
                        int[] c = column(known, p.getX() + x, p.getZ() + z);
                        if (c[0] != NONE && c[1] == 0) {
                            return new BlockPos(p.getX() + x, c[0], p.getZ() + z);
                        }
                    }
                }
            }
        }
        return null;
    }

    // ---- level ground

    static Job level(JsonObject a) {
        String asked = Things.clean(Tools.text(a, "name", "level_ground"));
        BlockPos m = a.has("at") ? place(Tools.text(a, "at", "")) : Works.here();
        if (m == null) {
            return Tools.now(Job.FAILED + "I do not know that place; at can be a named place, a mark, a building of yours or \"x y z\"");
        }
        Design old = Tools.text(a, "again", "").equals("true") ? null : begun(asked, m, 16);
        if (old != null) {
            JsonObject b = new JsonObject();
            b.addProperty("name", old.name);
            return Plans.build(b);
        }
        String name = unused(asked);
        int w = Tools.number(a, "width", 9, 2, 32), d = Tools.number(a, "depth", w, 2, 32), x0 = m.getX() - w / 2, z0 = m.getZ() - d / 2;
        BlockState fill = Design.state(Things.clean(Tools.text(a, "block", "dirt")));
        Map<Long, int[]> known = new HashMap<>();
        Map<Integer, Integer> count = new HashMap<>();
        int no = 0, wet = 0, sea = -999;
        for (int x = x0; x < x0 + w; x++) {
            for (int z = z0; z < z0 + d; z++) {
                int[] c = column(known, x, z);
                if (c[0] == NONE) {
                    no++;
                } else {
                    count.merge(c[0] - c[1], 1, Integer::sum);
                    wet += c[1];
                    sea = c[1] == 1 ? Math.max(sea, c[0] - 1) : sea;
                }
            }
        }
        if (no > 0) {
            return Tools.now(Job.FAILED + no + " of these columns belong to what somebody built, or hold lava; choose another place or a smaller one");
        }
        if (wet * 3 > w * d) {
            return Tools.now(Job.FAILED + "that is mostly water; choose a place on land, or a road, which crosses water as a bridge");
        }
        int y = m.getY();
        if (!a.has("height")) { // where the least earth has to be moved
            long least = Long.MAX_VALUE;
            for (int h : count.keySet()) {
                long work = count.entrySet().stream().mapToLong(e -> (long) Math.abs(e.getKey() - h) * e.getValue()).sum();
                if (work < least) {
                    least = work;
                    y = h;
                }
            }
        } else {
            y = Tools.number(a, "height", y, -60, 300);
        }
        y = Math.max(y, sea);
        Map<BlockPos, BlockState> plan = new HashMap<>();
        for (int x = x0; x < x0 + w; x++) {
            for (int z = z0; z < z0 + d; z++) {
                BlockPos p = new BlockPos(x, y - 1, z);
                int deep = 0;
                while (deep < 6 && !holds(p.below(deep))) {
                    deep++;
                }
                for (int i = 0; i < (deep < 6 ? deep : 1); i++) { // over a deep hole only a lid, held by its neighbours
                    plan.put(p.below(i), fill);
                }
                int top = Math.max(y + 3, Acts.level().getHeight(Heightmap.Types.WORLD_SURFACE, x, z));
                for (BlockPos q = new BlockPos(x, y, z); q.getY() < Math.min(top, y + 24); q = q.above()) {
                    BlockState s = Acts.level().getBlockState(q);
                    if (!s.isAir() && !(s.canBeReplaced() && s.getFluidState().isEmpty())) {
                        plan.put(q, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        return plan.isEmpty() ? Tools.now("ok: it is level there already, at height " + y) : begin(name, plan, a, "level ground, " + w + " by " + d + " at height " + y);
    }

    // ---- into a drawing

    /** What was begun under this name (or this name with a number) and really lies there, by whomever; the same name far away is another road. */
    private static Design begun(String name, BlockPos there, int near) {
        for (int i = 1; i < 30; i++) {
            Design d = Plans.find(i == 1 ? name : name + "_" + i);
            if (d == null || d.copied.isEmpty() || d.at.isEmpty() || !d.dimension.equals(Guard.dimension(Acts.level()))) {
                continue;
            }
            if (Builder.place(d.cells(), Things.pos(d.at), "north", false).keySet().stream().anyMatch(p -> Math.hypot(p.getX() - there.getX(), p.getZ() - there.getZ()) <= near)) {
                return d;
            }
        }
        return null;
    }

    private static String unused(String name) {
        String n = name;
        for (int i = 2; Plans.find(n) != null; i++) {
            n = name + "_" + i;
        }
        return n;
    }

    private static Job begin(String name, Map<BlockPos, BlockState> plan, JsonObject a, String what) {
        if (plan.size() > Design.MOST) {
            return Tools.now(Job.FAILED + "that is more than " + Design.MOST + " blocks");
        }
        List<String> foreign = Builder.foreign(plan);
        if (!foreign.isEmpty()) {
            return Tools.now(Job.FAILED + "something is in the way that is not mine to break: " + String.join(", ", foreign));
        }
        Design d = new Design();
        d.name = name;
        d.turn = "north";
        d.land = true;
        d.dimension = Guard.dimension(Acts.level());
        BlockPos low = plan.keySet().stream().reduce(BlockPos::min).orElseThrow();
        plan.forEach((p, s) -> d.copied.add((p.getX() - low.getX()) + " " + (p.getY() - low.getY()) + " " + (low.getZ() - p.getZ()) + " " + Design.text(s)));
        BlockPos off = Builder.place(d.cells(), BlockPos.ZERO, "north", false).keySet().stream().reduce(BlockPos::min).orElseThrow();
        d.at = Things.at(low.subtract(off));
        Plans.keep(d);
        Village.begins(d);
        Companion.log("plans " + what + ": " + plan.size() + " blocks, y " + low.getY() + " to " + plan.keySet().stream().mapToInt(BlockPos::getY).max().orElse(0));
        Map<BlockPos, BlockState> check = Builder.place(d.cells(), Things.pos(d.at), "north", false);
        if (!check.keySet().equals(plan.keySet())) {
            return Tools.now(Job.FAILED + "the drawing does not fit the land"); // cannot be, but a road through a house would be worse
        }
        return new Builder(d, check, !Tools.text(a, "gather", "").equalsIgnoreCase("false"), false);
    }
}
