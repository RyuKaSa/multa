package multa.companion;

import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Tells the model what a space is like: measured by code and said in words, because models read positions badly out of drawings
 * (docs/building.md). A room with its openings, the open ground around, or a box between two corners.
 */
final class View {
    private static final Direction[] SIDES = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    private static final int MOST = 6000, FAR = 24;
    private static final String THINGS = "chest|trapped_chest|ender_chest|barrel|.*shulker_box|.*furnace|smoker|crafting_table|.*anvil|.*_bed|lectern|.*bookshelf|loom|stonecutter|grindstone|composter|brewing_stand|enchanting_table|beacon|bell|.*_table"
            + "|.*cauldron|hopper|dropper|dispenser|crafter|.*stairs|ladder|scaffolding|.*_sign|.*banner|jukebox|note_block|spawner|trial_spawner|vault|.*portal.*|.*rail|.*button|lever|.*campfire|item_frame|decorated_pot|flower_pot|potted_.*|.*head|.*skull|armor_stand|conduit|lodestone|respawn_anchor|cake";

    private final Map<BlockPos, Boolean> free = new HashMap<>(), inside = new HashMap<>();

    /** One can be there, and it is no door. */
    private boolean free(BlockPos p) {
        Boolean f = free.get(p);
        if (f == null) {
            BlockState s = Route.state(Acts.level(), p);
            var shape = s.getCollisionShape(Acts.level(), p);
            f = !door(s) && (shape.isEmpty() || shape.max(Direction.Axis.Y) <= 0.2 || s.is(BlockTags.CLIMBABLE));
            free.put(p.immutable(), f);
        }
        return f;
    }

    private static boolean door(BlockState s) {
        return s.getBlock() instanceof DoorBlock || s.getBlock() instanceof TrapDoorBlock || s.getBlock() instanceof FenceGateBlock;
    }

    /** Blocked in at least four of six directions: so a hole in the roof or an open doorway does not turn a room into open land. */
    private boolean inside(BlockPos p) {
        Boolean known = inside.get(p);
        if (known != null) {
            return known;
        }
        int n = 0;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (Direction d : Direction.values()) {
            q.set(p);
            for (int i = 0; i < FAR; i++) {
                if (!free(q.move(d))) {
                    n++;
                    break;
                }
            }
        }
        inside.put(p.immutable(), n >= 4);
        return n >= 4;
    }

    /** An opening one block wide with something above it, and wider on at least one side: there a room ends. Not every spot of a corridor. */
    private boolean doorway(BlockPos p) {
        BlockPos low = p, high = p;
        while (free(low.below())) {
            low = low.below();
            if (p.getY() - low.getY() > 2) {
                return false;
            }
        }
        while (free(high.above())) {
            high = high.above();
            if (high.getY() - low.getY() > 2) {
                return false;
            }
        }
        for (Direction d : new Direction[] {Direction.NORTH, Direction.EAST}) {
            Direction side = d.getClockWise();
            if (!free(p.relative(d)) || !free(p.relative(d.getOpposite()))) {
                continue;
            }
            boolean narrow = true, wide = false;
            for (BlockPos q = low; q.getY() <= high.getY(); q = q.above()) {
                narrow &= !free(q.relative(side)) && !free(q.relative(side.getOpposite()));
                for (BlockPos n : new BlockPos[] {q.relative(d), q.relative(d.getOpposite())}) {
                    wide |= free(n) && (free(n.relative(side)) || free(n.relative(side.getOpposite())));
                }
            }
            if (narrow && wide) {
                return true;
            }
        }
        return false;
    }

    private record Gap(BlockPos at, Direction to, boolean out) {}

    private static final class Room {
        final Set<BlockPos> cells = new HashSet<>();
        final List<Gap> gaps = new ArrayList<>();
        /** The blocks around it, and in which direction they lie. */
        final Map<BlockPos, Direction> edge = new HashMap<>();
        boolean cut;
        int[] x, y, z;
    }

    private Room room(BlockPos start) {
        if (!free(start) || !inside(start) || doorway(start)) {
            return null;
        }
        Room r = new Room();
        ArrayDeque<BlockPos> todo = new ArrayDeque<>(List.of(start));
        r.cells.add(start);
        while (!todo.isEmpty()) {
            BlockPos p = todo.poll();
            for (Direction d : Direction.values()) {
                BlockPos q = p.relative(d);
                if (r.cells.contains(q)) {
                    continue;
                }
                if (!free(q)) {
                    r.edge.putIfAbsent(q, d);
                } else if (d.getAxis().isHorizontal() && doorway(q)) {
                    r.gaps.add(new Gap(q, d, !inside(q.relative(d))));
                } else if (!inside(q)) {
                    r.gaps.add(new Gap(p, d, true));
                } else if (r.cells.size() >= MOST) {
                    r.cut = true;
                } else {
                    r.cells.add(q);
                    todo.add(q);
                }
            }
        }
        Set<BlockPos> holes = r.gaps.stream().map(Gap::at).collect(Collectors.toSet());
        r.x = reach(r.cells, holes, BlockPos::getX);
        r.y = reach(r.cells, holes, BlockPos::getY);
        r.z = reach(r.cells, holes, BlockPos::getZ);
        return r;
    }

    /** From where to where; a niche, or the opening in a thick wall, does not make the room longer. */
    private static int[] reach(Set<BlockPos> cells, Set<BlockPos> holes, Function<BlockPos, Integer> axis) {
        TreeMap<Integer, Integer> n = new TreeMap<>();
        cells.stream().filter(p -> !holes.contains(p)).forEach(p -> n.merge(axis.apply(p), 1, Integer::sum));
        if (n.isEmpty()) {
            cells.forEach(p -> n.merge(axis.apply(p), 1, Integer::sum));
        }
        int most = n.values().stream().max(Integer::compare).orElse(1);
        n.values().removeIf(v -> v * 5 < most);
        return new int[] {n.firstKey(), n.lastKey()};
    }

    private static int long_(int[] r) {
        return r[1] - r[0] + 1;
    }

    private static String side(Direction d) {
        return d == Direction.UP ? "the ceiling" : d == Direction.DOWN ? "the floor" : "the " + d.getSerializedName() + " wall";
    }

    private static String span(Collection<BlockPos> c) {
        BlockPos a = c.stream().reduce(BlockPos::min).orElseThrow(), b = c.stream().reduce(BlockPos::max).orElseThrow();
        return a.equals(b) ? Things.at(a) : Things.at(a) + " to " + Things.at(b);
    }

    private static <T> List<List<T>> groups(Collection<T> all, Function<T, BlockPos> at, Function<T, Object> kind, int gap) {
        List<List<T>> out = new ArrayList<>();
        List<T> left = new ArrayList<>(all);
        while (!left.isEmpty()) {
            List<T> g = new ArrayList<>(List.of(left.removeFirst()));
            for (int i = 0; i < g.size(); i++) {
                T a = g.get(i);
                left.removeIf(b -> {
                    BlockPos p = at.apply(a), q = at.apply(b);
                    boolean near = kind.apply(a).equals(kind.apply(b)) && Math.abs(p.getX() - q.getX()) <= gap && Math.abs(p.getY() - q.getY()) <= gap && Math.abs(p.getZ() - q.getZ()) <= gap;
                    if (near) {
                        g.add(b);
                    }
                    return near;
                });
            }
            out.add(g);
        }
        return out;
    }

    private static String most(Map<String, Integer> n, int lines) {
        String s = n.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(lines).map(e -> e.getValue() + " " + e.getKey()).collect(Collectors.joining(", "));
        return n.size() > lines ? s + " and " + (n.size() - lines) + " other kinds" : s;
    }

    private static boolean glass(String id) {
        return id.matches(".*glass(_pane)?|.*iron_bars|.*copper_bars");
    }

    private static String things(Map<BlockPos, String> found) {
        Map<String, List<BlockPos>> by = new TreeMap<>();
        found.forEach((p, id) -> by.computeIfAbsent(id, k -> new ArrayList<>()).add(p));
        return by.entrySet().stream().map(e -> {
            List<BlockPos> l = e.getValue();
            l.sort(Comparator.comparingDouble(p -> p.distSqr(Acts.me().blockPosition())));
            return (l.size() > 1 ? l.size() + " " : "") + e.getKey() + " at " + l.stream().limit(4).map(Things::at).collect(Collectors.joining(", ")) + (l.size() > 4 ? " ..." : "");
        }).collect(Collectors.joining("; "));
    }

    private String tell(Room r) {
        StringBuilder out = new StringBuilder("free from x " + r.x[0] + " to " + r.x[1] + " (" + long_(r.x) + " blocks west to east), z " + r.z[0] + " to " + r.z[1] + " (" + long_(r.z)
                + " north to south), y " + r.y[0] + " to " + r.y[1] + " (" + long_(r.y) + " high)" + (r.cut ? "; it goes on further than I looked" : ""));
        Map<BlockPos, String> things = new HashMap<>(), doors = new HashMap<>(), windows = new HashMap<>();
        Map<String, Integer> walls = new HashMap<>(), floor = new HashMap<>(), ceiling = new HashMap<>();
        r.edge.forEach((p, d) -> {
            BlockState s = Acts.level().getBlockState(p);
            String id = Things.id(s);
            if (door(s)) {
                if (!(s.getBlock() instanceof DoorBlock) || s.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER) {
                    doors.put(p, id);
                }
            } else if (glass(id)) {
                windows.put(p, id);
            } else if (id.matches(THINGS)) {
                things.put(p, id);
            } else {
                (d == Direction.UP ? ceiling : d == Direction.DOWN ? floor : walls).merge(id, 1, Integer::sum);
            }
        });
        TreeMap<Integer, Integer> levels = new TreeMap<>();
        int water = 0;
        for (BlockPos p : r.cells) {
            BlockState s = Acts.level().getBlockState(p);
            if (Things.id(s).matches(THINGS)) {
                things.put(p, Things.id(s));
            }
            water += s.getFluidState().isEmpty() ? 0 : 1;
            if (!free(p.below())) {
                levels.merge(p.getY(), 1, Integer::sum);
            }
        }
        List<String> open = new ArrayList<>();
        doors.forEach((p, id) -> {
            Direction d = r.edge.get(p);
            open.add(id + " at " + Things.at(p) + " in " + side(d) + (free(p.relative(d)) ? inside(p.relative(d)) ? ", leads further inside" : ", leads outside" : ""));
        });
        for (List<Gap> g : groups(r.gaps, Gap::at, Gap::to, 1)) {
            Gap one = g.getFirst();
            open.add((one.to.getAxis().isVertical() ? "hole" : "opening") + " in " + side(one.to) + " at " + span(g.stream().map(Gap::at).toList())
                    + (one.to.getAxis().isVertical() ? "" : one.out ? ", leads outside" : ", leads further inside"));
        }
        out.append(".\nOpenings: ").append(open.isEmpty() ? "none, it is closed all around" : String.join("; ", open.subList(0, Math.min(14, open.size()))) + (open.size() > 14 ? "; " + (open.size() - 14) + " more" : ""));
        out.append(".\nWindows: ").append(windows.isEmpty() ? "none" : windows.size() + " blocks of glass or bars: " + groups(windows.keySet(), p -> p, r.edge::get, 1).stream()
                .limit(12).map(g -> span(g) + " in " + side(r.edge.get(g.getFirst()))).collect(Collectors.joining("; ")));
        levels.values().removeIf(v -> v < 4 && levels.size() > 1);
        if (levels.size() > 1) {
            out.append(".\nFloor to stand on at the heights: ").append(levels.entrySet().stream().map(e -> "y " + e.getKey() + " (" + e.getValue() + " blocks)").collect(Collectors.joining(", ")));
        }
        out.append(".\nIn it: ").append(things.isEmpty() ? "nothing" : things(things)).append(water > 0 ? "; " + water + " blocks of water or lava" : "");
        out.append(".\nMade of: walls ").append(most(walls, 3)).append("; floor ").append(most(floor, 3)).append("; ceiling ").append(ceiling.isEmpty() ? "none" : most(ceiling, 3)).append('.');
        return out.toString();
    }

    /** Where one stands there in the open, or the smallest number if it is built on, wet or unknown. */
    static int ground(int x, int y, int z) {
        if (!Acts.level().isLoaded(new BlockPos(x, y, z))) {
            return Integer.MIN_VALUE;
        }
        BlockPos p = top(x, y, z);
        for (int k = 0; k < 48; k++, p = p.below()) {
            BlockState s = Acts.level().getBlockState(p);
            if (!s.getFluidState().isEmpty()) {
                return Integer.MIN_VALUE;
            }
            if (s.isAir() || s.is(BlockTags.LEAVES) || s.canBeReplaced() || s.getCollisionShape(Acts.level(), p).isEmpty() || s.is(BlockTags.LOGS) && !Guard.byPeople(Acts.level(), p) && !Guard.own(Acts.level(), p)) {
                continue;
            }
            return Guard.natural(s) && !Guard.byPeople(Acts.level(), p) && !Guard.own(Acts.level(), p) || !built(s) ? p.getY() + 1 : Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    /** Where to look down from. Under the roof of the Nether that is not the top of the world, but the open space around this height. */
    private static BlockPos top(int x, int y, int z) {
        if (!Acts.level().dimensionType().hasCeiling()) {
            return new BlockPos(x, Acts.level().getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, z);
        }
        BlockPos p = new BlockPos(x, y, z);
        for (int i = 0; i < 12 && !Acts.level().getBlockState(p).canBeReplaced(); i++) {
            p = p.above();
        }
        for (int i = 0; i < 6 && Acts.level().getBlockState(p.above()).canBeReplaced(); i++) {
            p = p.above();
        }
        return p;
    }

    static String land(BlockPos p) {
        return new View().land(p, 24);
    }

    // ---- the open ground

    private String land(BlockPos me, int radius) {
        int n = 2 * radius + 1;
        int[][] height = new int[n][n];
        boolean[][] clear = new boolean[n][n];
        Map<BlockPos, String> built = new HashMap<>();
        List<BlockPos> trees = new ArrayList<>(), water = new ArrayList<>(), lava = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                int x = me.getX() - radius + i, z = me.getZ() - radius + j;
                if (!Acts.level().isLoaded(new BlockPos(x, me.getY(), z))) {
                    height[i][j] = Integer.MIN_VALUE;
                    continue;
                }
                BlockPos p = top(x, me.getY(), z);
                boolean tree = false, house = false;
                for (int k = 0; k < 64; k++, p = p.below()) {
                    BlockState s = Acts.level().getBlockState(p);
                    if (s.is(BlockTags.LOGS) && !Guard.byPeople(Acts.level(), p)) {
                        tree = true;
                    } else if (s.is(BlockTags.LEAVES) || s.getFluidState().isEmpty() && s.canBeReplaced()) {
                        continue;
                    } else if (!s.getFluidState().isEmpty() && s.getCollisionShape(Acts.level(), p).isEmpty()) {
                        (s.getFluidState().is(FluidTags.LAVA) ? lava : water).add(p);
                        break;
                    } else if (Guard.natural(s) && !Guard.byPeople(Acts.level(), p) || !built(s)) {
                        break;
                    } else if (p.getY() < me.getY() - 12) {
                        break;
                    } else {
                        house = true;
                        built.put(p, Things.id(s));
                    }
                }
                if (tree) {
                    trees.add(p.above());
                }
                height[i][j] = p.getY() + 1;
                clear[i][j] = !tree && !house && Acts.level().getFluidState(p).isEmpty();
            }
        }
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        double[] sum = new double[4];
        int[] count = new int[4];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (height[i][j] == Integer.MIN_VALUE) {
                    continue;
                }
                low = Math.min(low, height[i][j]);
                high = Math.max(high, height[i][j]);
                int third = n / 3, h = height[i][j];
                for (int s = 0; s < 4; s++) {
                    if (s == 0 && j < third || s == 1 && j >= n - third || s == 2 && i >= n - third || s == 3 && i < third) {
                        sum[s] += h;
                        count[s]++;
                    }
                }
            }
        }
        StringBuilder out = new StringBuilder("You are in the open. Seen " + radius + " blocks each way from " + Things.at(me) + ": one stands at y " + low + (high > low ? " to " + high + ", on average " : " everywhere"));
        if (high > low) {
            for (int s = 0; s < 4; s++) {
                out.append(s > 0 ? ", " : "").append(Math.round(sum[s] / Math.max(1, count[s]))).append(" in the ").append(SIDES[s].getSerializedName());
            }
        }
        // the largest level rectangle with nothing on it
        int[] best = new int[5], down = new int[n];
        int[][] run = new int[n][n];
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                run[i][j] = !clear[i][j] ? 0 : j > 0 && clear[i][j - 1] && height[i][j - 1] == height[i][j] ? run[i][j - 1] + 1 : 1;
            }
            for (int i = 0; i < n; i++) {
                int least = Integer.MAX_VALUE;
                for (int k = i; k < n && clear[k][j] && height[k][j] == height[i][j]; k++) {
                    least = Math.min(least, run[k][j]);
                    int w = k - i + 1;
                    if (Math.min(w, least) * 1000 + w * least > Math.min(best[2], best[3]) * 1000 + best[2] * best[3]) {
                        best = new int[] {i, j - least + 1, w, least, height[i][j]};
                    }
                }
            }
        }
        int x0 = me.getX() - radius + best[0], z0 = me.getZ() - radius + best[1];
        out.append(".\nLargest level free ground: ").append(best[2] < 2 || best[3] < 2 ? "none" : "x " + x0 + " to " + (x0 + best[2] - 1) + ", z " + z0 + " to " + (z0 + best[3] - 1) + " (" + best[2] + " by " + best[3] + "), blocks go to y " + best[4]
                + ", middle " + (x0 + best[2] / 2) + " " + best[4] + " " + (z0 + best[3] / 2));
        out.append(".\nBuilt: ");
        List<List<BlockPos>> houses = groups(built.keySet(), p -> p, p -> 0, 2);
        houses.sort(Comparator.comparingDouble(g -> g.stream().mapToDouble(p -> p.distSqr(me)).min().orElse(0)));
        out.append(houses.isEmpty() ? "nothing" : houses.stream().limit(8).map(g -> {
            Map<String, Integer> k = new HashMap<>();
            g.forEach(p -> k.merge(built.get(p), 1, Integer::sum));
            BlockPos near = g.stream().min(Comparator.comparingDouble(p -> p.distSqr(me))).orElseThrow();
            return span(g) + " (" + most(k, 3) + ", " + Math.round(Math.sqrt(near.distSqr(me))) + " blocks " + way(me, near) + ")";
        }).collect(Collectors.joining("; "))).append(houses.size() > 8 ? "; " + (houses.size() - 8) + " more" : "");
        nearest(out, "Trees", groups(trees, p -> p, p -> 0, 1).stream().map(List::getFirst).toList(), me, "");
        nearest(out, "Water", water, me, " blocks of surface");
        nearest(out, "Lava", lava, me, " blocks of surface");
        return out.append('.').toString();
    }

    private static boolean built(BlockState s) {
        return !s.isAir() && !Guard.natural(s) && !s.canBeReplaced() && !s.is(BlockTags.LEAVES) && !Things.id(s).matches("bedrock|.*mushroom.*|cactus|sugar_cane|bamboo|pumpkin|melon|.*_ice|snow.*|.*terracotta|.*sandstone|clay|gravel|obsidian|dripstone.*|pointed_dripstone|.*moss.*|vine|bee_nest");
    }

    private static void nearest(StringBuilder out, String what, List<BlockPos> all, BlockPos me, String unit) {
        all.stream().min(Comparator.comparingDouble(p -> p.distSqr(me))).ifPresent(p ->
                out.append(".\n").append(what).append(": ").append(all.size()).append(unit).append(", nearest at ").append(Things.at(p)).append(" (").append(way(me, p)).append(')'));
    }

    private static String way(BlockPos a, BlockPos b) {
        int x = b.getX() - a.getX(), z = b.getZ() - a.getZ();
        String ns = z < 0 ? "north" : "south", ew = x < 0 ? "west" : "east";
        return Math.abs(x) > 2 * Math.abs(z) ? ew : Math.abs(z) > 2 * Math.abs(x) ? x == 0 && z == 0 ? "here" : ns : x == 0 ? "here" : ns + "-" + ew;
    }

    // ---- a box

    /** Closed in on all sides by solid blocks: nobody could see it, so it is not told. */
    private static boolean hidden(BlockPos p) {
        for (Direction d : Direction.values()) {
            if (!Route.state(Acts.level(), p.relative(d)).isSolidRender()) {
                return false;
            }
        }
        return true;
    }

    private String box(BlockPos a, BlockPos b) {
        Map<String, Integer> made = new HashMap<>(), ground = new HashMap<>();
        Map<BlockPos, String> things = new HashMap<>();
        TreeMap<Integer, List<BlockPos>> layers = new TreeMap<>();
        List<BlockPos> all = new ArrayList<>(), floor = new ArrayList<>();
        int air = 0, volume = (b.getX() - a.getX() + 1) * (b.getY() - a.getY() + 1) * (b.getZ() - a.getZ() + 1);
        for (BlockPos m : BlockPos.betweenClosed(a, b)) {
            BlockPos p = m.immutable();
            BlockState s = Acts.level().getBlockState(p);
            String id = Things.id(s);
            if (free(p) && !free(p.below())) {
                floor.add(p);
            }
            if (s.isAir()) {
                air++;
            } else if (Guard.natural(s) && !Guard.byPeople(Acts.level(), p)) {
                if (!hidden(p)) {
                    ground.merge(id, 1, Integer::sum);
                }
            } else {
                made.merge(id, 1, Integer::sum);
                all.add(p);
                layers.computeIfAbsent(p.getY(), k -> new ArrayList<>()).add(p);
                if (id.matches(THINGS) || door(s) && (!(s.getBlock() instanceof DoorBlock) || s.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER)) {
                    things.put(p, id);
                }
            }
        }
        StringBuilder out = new StringBuilder("The box from " + Things.at(a) + " to " + Things.at(b) + " is " + (b.getX() - a.getX() + 1) + " blocks west to east, " + (b.getZ() - a.getZ() + 1) + " north to south and " + (b.getY() - a.getY() + 1)
                + " high; " + (air == volume ? "it is empty." : air + " of " + volume + " blocks are air."));
        if (!ground.isEmpty()) {
            out.append("\nGround and plants in sight: ").append(most(ground, 5)).append('.');
        }
        if (all.isEmpty()) {
            return out.append(air == volume ? "" : "\nNothing in it was built.").toString();
        }
        out.append("\nBuilt: ").append(all.size()).append(" blocks from ").append(span(all)).append(": ").append(most(made, 10)).append(".\nDoors and things in it: ").append(things.isEmpty() ? "none" : things(things)).append('.');
        List<String> lines = new ArrayList<>();
        String before = "";
        int from = 0;
        for (var e : layers.entrySet()) {
            Map<String, Integer> k = new HashMap<>();
            e.getValue().forEach(p -> k.merge(Things.id(Acts.level().getBlockState(p)), 1, Integer::sum));
            BlockPos l = e.getValue().stream().reduce(BlockPos::min).orElseThrow(), h = e.getValue().stream().reduce(BlockPos::max).orElseThrow();
            String text = "x " + l.getX() + " to " + h.getX() + ", z " + l.getZ() + " to " + h.getZ() + ": " + most(k, 4);
            if (text.equals(before) && !lines.isEmpty()) {
                lines.set(lines.size() - 1, "y " + from + " to " + e.getKey() + " each: " + text);
            } else {
                from = e.getKey();
                lines.add("y " + from + ": " + text);
            }
            before = text;
        }
        out.append("\nHeight by height: ").append(String.join("; ", lines.subList(0, Math.min(14, lines.size())))).append(lines.size() > 14 ? "; and so on" : "").append('.');
        Set<BlockPos> seen = new HashSet<>();
        int rooms = 0;
        if (floor.size() <= 4000) {
            for (BlockPos p : floor) {
                if (seen.contains(p)) {
                    continue;
                }
                Room r = room(p);
                if (r == null) {
                    continue;
                }
                seen.addAll(r.cells);
                if (r.cells.size() < 4 || r.edge.keySet().stream().filter(q -> built(Acts.level().getBlockState(q)) || Guard.byPeople(Acts.level(), q)).count() * 2 < r.edge.size()) {
                    continue; // a cave or a dip in the ground
                }
                if (++rooms <= 5) {
                    out.append("\nRoom ").append(rooms).append(": ").append(tell(r));
                }
            }
            out.append(rooms == 0 ? "\nThere is no room in it." : rooms > 5 ? "\n" + (rooms - 5) + " more rooms." : "");
        }
        return out.toString();
    }

    /** Only when somebody wants the exact shape. */
    private static String drawn(BlockPos a, BlockPos b) {
        if (b.getX() - a.getX() > 31 || b.getZ() - a.getZ() > 31 || b.getY() - a.getY() > 23) {
            return "\n(Too big to draw: at most 32 by 32 and 24 high; give a smaller box.)";
        }
        Map<String, Character> letters = new LinkedHashMap<>();
        String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder out = new StringBuilder(), ruler = new StringBuilder("       ");
        for (int x = a.getX(); x <= b.getX(); x++) {
            ruler.append(Math.abs(x) % 10);
        }
        String before = "";
        for (int y = a.getY(); y <= b.getY(); y++) {
            StringBuilder layer = new StringBuilder();
            for (int z = a.getZ(); z <= b.getZ(); z++) {
                layer.append(String.format("z %4d ", z));
                for (int x = a.getX(); x <= b.getX(); x++) {
                    BlockPos p = new BlockPos(x, y, z);
                    BlockState s = Acts.level().getBlockState(p);
                    layer.append(s.isAir() ? '.' : Guard.natural(s) && hidden(p) ? '#' : letters.computeIfAbsent(Things.id(s), k -> letters.size() < abc.length() ? abc.charAt(letters.size()) : '*'));
                }
                layer.append('\n');
            }
            String now = layer.toString();
            out.append("y ").append(y).append(now.equals(before) ? ": the same as below it\n" : ":\n" + now);
            before = now;
            if (out.length() > 6000) {
                out.append("(cut here; give a smaller box)\n");
                break;
            }
        }
        return "\nLayers from above, x " + a.getX() + " to " + b.getX() + " from left to right, north at the top. . air, # inside the ground, "
                + letters.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).collect(Collectors.joining(", ")) + "\n" + ruler + "\n" + out.toString().trim();
    }

    // ---- the tool

    static String look(JsonObject a) {
        View v = new View();
        BlockPos me = Acts.me().blockPosition(), from = Marks.arg(a, "from", ""), to = Marks.arg(a, "to", "2");
        boolean draw = Tools.text(a, "layers", "").equalsIgnoreCase("true");
        for (String k : new String[] {"from", "to"}) {
            if (a.has(k) && Marks.find(Tools.text(a, k, "")) == null) {
                return Marks.unknown(Tools.text(a, k, ""));
            }
        }
        BlockPos at = from == null ? me : from;
        if (!at.closerThan(me, 96) || !Acts.level().isLoaded(at) || to != null && (!to.closerThan(me, 96) || !Acts.level().isLoaded(to))) {
            return Job.FAILED + "that is too far away to see it; go there first";
        }
        if (to != null) {
            BlockPos[] b = Marks.box(a, from == null ? me : from, to);
            if ((long) (b[1].getX() - b[0].getX() + 1) * (b[1].getY() - b[0].getY() + 1) * (b[1].getZ() - b[0].getZ() + 1) > 100_000) {
                return Job.FAILED + "that box is too big; at most 100000 blocks, for example 46 by 46 by 46";
            }
            return "ok: " + v.box(b[0], b[1]) + (draw ? drawn(b[0], b[1]) : "");
        }
        Room r = null;
        for (BlockPos p : new BlockPos[] {at, at.above(), at.north(), at.south(), at.east(), at.west()}) { // in a doorway, or on a slab
            r = v.room(p);
            if (r != null) {
                break;
            }
        }
        if (r != null) {
            return "ok: " + (from == null ? "You are" : Things.at(at) + " is") + " in a room or closed place: " + v.tell(r)
                    + (draw ? drawn(new BlockPos(r.x[0] - 1, r.y[0] - 1, r.z[0] - 1), new BlockPos(r.x[1] + 1, r.y[1] + 1, r.z[1] + 1)) : "");
        }
        int radius = Tools.number(a, "radius", 16, 4, 32);
        String text = v.land(at, radius);
        return "ok: " + (from == null ? text : text.replaceFirst("You are in the open", Things.at(at) + " is in the open"))
                + (draw ? drawn(at.offset(-Math.min(radius, 12), -2, -Math.min(radius, 12)), at.offset(Math.min(radius, 12), 6, Math.min(radius, 12))) : "");
    }
}
