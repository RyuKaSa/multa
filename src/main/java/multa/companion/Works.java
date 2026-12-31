package multa.companion;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import multa.companion.mixin.FishingHookAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Complete jobs: craft, smelt, mine, get, farm, fish, breed, trade, build, guard, deliver. */
final class Works {
    static BlockPos here() {
        return Acts.me().blockPosition();
    }

    static Map<String, Integer> bag() {
        return Things.count(Acts.me().getInventory().getNonEquipmentItems());
    }

    // ---- finding

    /** Blocks that lie open (not hidden in the ground), nearest first. */
    static List<BlockPos> find(Predicate<BlockState> what, int radius, int most) {
        BlockPos me = here();
        List<BlockPos> out = new ArrayList<>();
        // each kind of block is asked for once, and there are only some dozens of them around
        var kinds = new it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap<BlockState>();
        Predicate<BlockState> is = b -> kinds.computeIfAbsent(b, k -> what.test((BlockState) k));
        long far = (long) radius * radius;
        for (int cx = me.getX() - radius >> 4; cx <= me.getX() + radius >> 4; cx++) {
            for (int cz = me.getZ() - radius >> 4; cz <= me.getZ() + radius >> 4; cz++) {
                LevelChunk c = Acts.level().getChunkSource().getChunkNow(cx, cz);
                if (c == null) {
                    continue;
                }
                for (int i = 0; i < c.getSectionsCount(); i++) {
                    LevelChunkSection s = c.getSection(i);
                    int y = SectionPos.sectionToBlockCoord(c.getSectionYFromSectionIndex(i));
                    if (y > me.getY() + radius || y + 15 < me.getY() - radius || s.hasOnlyAir() || !s.maybeHas(is)) {
                        continue;
                    }
                    BlockState before = null; // the same as beside it, mostly
                    boolean yes = false;
                    for (int n = Math.max(0, me.getY() - radius - y) << 8, end = Math.min(16, me.getY() + radius - y + 1) << 8; n < end; n++) {
                        BlockState b = s.getBlockState(n & 15, n >> 8, n >> 4 & 15);
                        if (b != before) {
                            before = b;
                            yes = is.test(b);
                        }
                        if (yes) {
                            long dx = (cx << 4) + (n & 15) - me.getX(), dy = y + (n >> 8) - me.getY(), dz = (cz << 4) + (n >> 4 & 15) - me.getZ();
                            if (dx * dx + dy * dy + dz * dz >= far) {
                                continue;
                            }
                            BlockPos p = me.offset((int) dx, (int) dy, (int) dz);
                            if ( open(p) && (p.closerThan(me, 6) || !sunken(p))) {
                                out.add(p);
                            }
                        }
                    }
                }
            }
        }
        out.sort(Comparator.comparingDouble(p -> p.distSqr(me)));
        int[] looks = {400};
        out.removeIf(p -> Things.ore(Acts.level().getBlockState(p))
                && (looks[0]-- <= 0 || !Acts.seen(p))); // a cave behind the rock is open too, but nobody could know
        return out.size() > most ? out.subList(0, most) : out;
    }

    /** A log far under the ground is no tree: it holds up an old mine. */
    private static boolean prop(BlockPos p) {
        int ground = Integer.MAX_VALUE;
        for (int x = -6; x <= 6; x += 4) {
            for (int z = -6; z <= 6; z += 4) {
                LevelChunk c = Acts.level().getChunkSource().getChunkNow(p.getX() + x >> 4, p.getZ() + z >> 4);
                if (c != null) {
                    ground = Math.min(ground, c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX() + x & 15, p.getZ() + z & 15));
                }
            }
        }
        return ground != Integer.MAX_VALUE && p.getY() < ground - 6 && Acts.level().dimensionType().hasSkyLight();
    }

    /** Seven blocks of water over it and more: nobody dives there for sand, one breath does not last. */
    private static boolean sunken(BlockPos p) {
        for (int i = 1; i <= 7; i++) {
            if (!Acts.level().getFluidState(p.above(i)).is(net.minecraft.tags.FluidTags.WATER)) {
                return false;
            }
        }
        return true;
    }

    /**
     * What a player sees from far away on the land, trees or sand for example: the nearest one at the surface, so far as the land around
     * is loaded. Goes outwards chunk by chunk and stops at the first ring that has one; most sections are ruled out by what they contain.
     */
    static BlockPos afar(Predicate<BlockState> what, int chunks, Set<Long> skip) {
        BlockPos me = here();
        BlockPos best = null;
        double least = 1e9;
        int cx = me.getX() >> 4, cz = me.getZ() >> 4, asked = 0;
        for (int ring = 0; ring <= chunks; ring++) {
            for (int x = -ring; x <= ring; x++) {
                for (int z = -ring; z <= ring; z += Math.abs(x) == ring || ring == 0 ? 1 : 2 * ring) {
                    LevelChunk c = Acts.level().getChunkSource().getChunkNow(cx + x, cz + z);
                    if (c == null) {
                        continue;
                    }
                    for (int i = c.getSectionsCount() - 1; i >= 0; i--) {
                        LevelChunkSection s = c.getSection(i);
                        int y = SectionPos.sectionToBlockCoord(c.getSectionYFromSectionIndex(i));
                        if (y + 15 < Acts.level().getSeaLevel() - 8 || asked > 60) {
                            break;
                        }
                        if (s.hasOnlyAir() || !s.maybeHas(what)) {
                            continue;
                        }
                        for (int n = 0; n < 4096; n++) {
                            if (!what.test(s.getBlockState(n & 15, n >> 8, n >> 4 & 15))) {
                                continue;
                            }
                            BlockPos p = new BlockPos((cx + x << 4) + (n & 15), y + (n >> 8), (cz + z << 4) + (n >> 4 & 15));
                            if (p.getY() >= c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ()) - 12 && open(p) && !sunken(p)) {
                                double cost = Math.hypot(p.getX() - me.getX(), p.getZ() - me.getZ()) + 3 * Math.max(0, Math.abs(p.getY() - me.getY()) - 6);
                                if (cost < least && !skip.contains(p.asLong() >> 4) && asked++ < 60 && Guard.refuses(Acts.level(), p) == null) {
                                    least = cost;
                                    best = p;
                                }
                            }
                        }
                    }
                }
            }
            if (best != null && ring * 16 > least) {
                return best;
            }
        }
        return best;
    }

    static boolean open(BlockPos p) {
        for (Direction d : Direction.values()) {
            BlockState n = Route.state(Acts.level(), p.relative(d));
            if (!n.isSolidRender() && !n.is(net.minecraft.world.level.block.Blocks.BARRIER)) {
                return true;
            }
        }
        return false;
    }

    static Predicate<BlockState> named(String name) {
        String n = Things.clean(name);
        if (n.matches("wood|logs?|trees?|any_log")) {
            return s -> s.is(BlockTags.LOGS);
        }
        String one = n.endsWith("s") && !n.endsWith("ss") ? n.substring(0, n.length() - 1) : n;
        return s -> {
            String id = Things.id(s);
            return Things.means(n, id)
                    || Things.means(one, id)
                    || Things.means("deepslate_" + n, id)
                    || Things.means("deepslate_" + one, id);
        };
    }

    /** Walks some way into new land, away from protected places if it stands in one. */
    private static final String WORTH = "chest|barrel|bell|spawner|trial_spawner|vault|.*_bed|lectern|cartography_table|fletching_table|smithing_table|blast_furnace|hay_block|nether_portal|crying_obsidian|obsidian|pumpkin|melon|sugar_cane|sweet_berry_bush|cocoa|bee_nest|budding_amethyst|mossy_cobblestone|.*_ore|lava";

    /** Explores and keeps its eyes open: only what it really sees or walks through is told. */
    static Job scout(Direction wish, int distance) {
        BlockPos start = here();
        Set<Long> known = Multa.cur.known;
        Direction way = wish != null && wish.getAxis().isHorizontal() ? wish : null;
        if (way == null && Guard.place(Acts.level(), start) == null) {
            List<Direction> all = new ArrayList<>(Direction.Plane.HORIZONTAL.stream().toList());
            java.util.Collections.shuffle(all);
            way = all.stream().min(java.util.Comparator.comparingInt(d -> {
                int n = 0;
                for (int i = 32; i <= distance; i += 32) {
                    n += known.contains(cell(start.relative(d, i))) ? 1 : 0;
                }
                return n;
            })).orElse(null);
        }
        Job walk = explore(way, distance);
        return new Job() {
            private final Set<String> lands = new java.util.LinkedHashSet<>();
            private final Map<String, BlockPos> seen = new java.util.LinkedHashMap<>();
            private int time;

            private void watch() {
                known.add(cell(here()));
                Acts.level().getBiome(here()).unwrapKey().ifPresent(k -> lands.add(k.identifier().getPath()));
                for (LivingEntity e : Acts.level().getEntitiesOfClass(LivingEntity.class, Acts.me().getBoundingBox().inflate(40), e -> !(e instanceof net.minecraft.world.entity.player.Player) && Acts.sees(e))) {
                    seen.putIfAbsent(Things.id(e), e.blockPosition());
                }
                for (BlockPos p : find(s -> Things.id(s).matches(WORTH), 24, 40000)) {
                    seen.putIfAbsent(Things.id(Acts.level().getBlockState(p)), p.immutable());
                }
            }

            @Override
            public String tick() {
                if (time++ % 60 == 0) {
                    watch();
                }
                String r = walk.tick();
                if (r == null) {
                    return null;
                }
                watch();
                Village.found(seen);
                return r + "; came through " + String.join(", ", lands) + "; saw "
                        + (seen.isEmpty() ? "nothing special" : String.join("; ", seen.entrySet().stream().limit(24).map(e -> e.getKey() + " at " + Things.at(e.getValue())).toList()));
            }

            @Override
            public void cancel() {
                walk.cancel();
            }

            @Override
            public String progress() {
                return "exploring";
            }
        };
    }

    private static long cell(BlockPos p) {
        return net.minecraft.world.level.ChunkPos.pack(p.getX() >> 5, p.getZ() >> 5);
    }

    static Job explore(Direction wish, int distance) {
        return explore(wish, null, distance);
    }

    /**
     * Where to look for something: the way with the most land, for wood with forest, and not where it has been. Judged by what is in
     * sight; what is not loaded counts as unknown.
     */
    static Vec3 promising(boolean wood, Set<Long> been, Vec3 before) {
        BlockPos me = here();
        Vec3 best = null;
        double most = -1e9;
        for (int i = 0; i < 16; i++) {
            Vec3 way = new Vec3(Math.cos(i * Math.PI / 8), 0, Math.sin(i * Math.PI / 8));
            double value = Acts.me().getRandom().nextDouble() + (before == null ? 0 : 3 * way.dot(before));
            for (int far = 24; far <= 160; far += 17) {
                BlockPos p = BlockPos.containing(me.getX() + way.x * far, me.getY(), me.getZ() + way.z * far);
                LevelChunk c = Acts.level().getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                double weight = far < 90 ? 1.5 : 1;
                if (been.contains(cell(p))) {
                    value -= 1.5 * weight;
                }
                if (c == null) {
                    value += 0.3;
                    continue;
                }
                BlockPos top = p.atY(c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ()));
                boolean water = !c.getFluidState(top).isEmpty();
                value += weight * (water ? -1 : 1) - Math.min(2, Math.max(0, Math.abs(top.getY() - me.getY()) - 20) / 20.0);
                var biome = Acts.level().getBiome(top);
                if (wood && (biome.is(net.minecraft.tags.BiomeTags.IS_FOREST) || biome.is(net.minecraft.tags.BiomeTags.IS_TAIGA) || biome.is(net.minecraft.tags.BiomeTags.IS_JUNGLE) || biome.is(net.minecraft.tags.BiomeTags.IS_SAVANNA))) {
                    value += 3 * weight;
                }
            }
            if (value > most) {
                most = value;
                best = way;
            }
        }
        return best;
    }

    static Job explore(Direction wish, Vec3 there, int distance) {
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                if (step++ > 0) {
                    return Job.ok(last) || here().distSqr(start) > 400
                            ? done("ok: now at " + Things.at(here()))
                            : fail(last);
                }
                Vec3 way = there != null ? there : Vec3.atLowerCornerOf((wish == null
                                ? Direction.Plane.HORIZONTAL.getRandomDirection(
                                        Acts.me().getRandom())
                                : wish)
                        .getUnitVec3i());
                String place = Guard.place(Acts.level(), start);
                if (wish == null && there == null && place != null) {
                    Settings.Place p = Guard.at(Acts.level(), start);
                    Vec3 out = new Vec3(start.getX() - p.x, 0, start.getZ() - p.z);
                    way = out.length() < 1 ? way : out.normalize();
                }
                BlockPos to = BlockPos.containing(Vec3.atCenterOf(start).add(way.scale(distance)));
                return new Acts.Walk(
                        p -> Math.abs(p.getX() - to.getX()) + Math.abs(p.getZ() - to.getZ()) < 12,
                        p -> Acts.Walk.flat(p.atY(0), to.atY(0)),
                        false,
                        "new land")
                        .anyhow();
            }

            private final BlockPos start = here();
        };
    }

    /** On a trip it does not walk back through half the mine for a table or a furnace that it can also set down here. */
    private static int near(int usual) {
        return Multa.cur.thrift ? 5 : usual;
    }

    /** Makes some of an item with the recipe book of the crafting grid; the material has to be in the bag. */
    private record Make(String item, int count) {}

    /** The crafting steps, in order, for so many from what is there; false if it is not enough. */
    private static boolean steps(String item, int count, Map<String, Integer> left, Set<String> path, List<Make> out) {
        if (path.size() > 5 || path.contains(item)) {
            return false;
        }
        Set<String> deeper = new HashSet<>(path);
        deeper.add(item);
        for (Recipes.Way w : Recipes.ways(item).stream()
                .filter(w -> !w.furnace())
                .sorted(java.util.Comparator.comparingDouble(w -> Recipes.price(w, left)))
                .limit(4)
                .toList()) {
            Map<String, Integer> now = new HashMap<>(left);
            List<Make> list = new ArrayList<>();
            boolean fine = true;
            for (var e : Recipes.needs(w, count, now).entrySet()) {
                int missing = e.getValue() - now.getOrDefault(e.getKey(), 0);
                if (missing > 0 && !steps(e.getKey(), missing, now, deeper, list)) {
                    fine = false;
                    break;
                }
                now.merge(e.getKey(), -e.getValue(), Integer::sum);
            }
            if (fine) {
                now.merge(item, (count + w.makes() - 1) / w.makes() * w.makes(), Integer::sum);
                left.clear();
                left.putAll(now);
                out.addAll(list);
                out.add(new Make(item, count));
                return true;
            }
        }
        return false;
    }

    /** Does the bag hold all it takes? */
    static boolean enough(String item, int count) {
        return steps(item, count) != null;
    }

    private static List<Make> steps(String item, int count) {
        List<Make> out = new ArrayList<>();
        return steps(item, count, bag(), Set.of(), out) ? out : null;
    }

    /** Crafts with everything in between, for example hay to wheat to bread. Count 0: as many as the bag allows. */
    static Job make(String item, int count) {
        return new Job.Script() {
            private List<Make> list;
            private int at, before;

            @Override
            Job next() {
                if (list == null) {
                    if (!Recipes.exists(item)) {
                        return fail("there is no item called " + item);
                    }
                    Acts.emptyGrid();
                    before = Acts.have(item);
                    int most = 0;
                    if (count == 0 || steps(item, count) == null) { // how many are possible
                        for (int add = 1024; add > 0; add /= 2) {
                            most += steps(item, most + add) != null ? add : 0;
                        }
                    }
                    if (count > 0 && most > 0) {
                        return fail("your bag has material for only " + most + " " + item + "; get more, or craft with count 0 for as many as possible");
                    }
                    list = steps(item, count == 0 ? most : count);
                    if (list == null || count == 0 && most == 0) {
                        list = List.of();
                        at = -1;
                        return craft(item, Math.max(1, count)); // it says what is missing
                    }
                    boolean table = list.stream().anyMatch(m -> Recipes.best(m.item, false, bag()).table());
                    if (table && Acts.have("crafting_table") == 0 && find(s -> Things.id(s).equals("crafting_table"), near(24), 1).isEmpty()
                            && Chests.around(here(), 24).stream().noneMatch(Net::crafts)) {
                        List<Make> first = steps("crafting_table", 1);
                        if (first == null) {
                            return fail("this needs a crafting table: there is none within 24 blocks, and no planks for one in the bag");
                        }
                        list = new ArrayList<>(first); // then looks again, because that took planks
                        at = 0;
                        Job one = new Job.Script() {
                            private int i;

                            @Override
                            Job next() {
                                return i > 0 && !Job.ok(last) || i == first.size() ? done(last) : craft(first.get(i).item, first.get(i++).count);
                            }
                        };
                        return Tools.then(one, () -> make(item, count));
                    }
                } else if (at < 0 || !Job.ok(last)) {
                    return fail(last.replace(FAILED, ""));
                } else if (at == 0) {
                    return done(last);
                }
                if (at == list.size()) {
                    return done("ok: crafted " + (Acts.have(item) - before) + " " + item + "; you have " + Acts.have(item) + " now");
                }
                Make m = list.get(at++);
                return craft(m.item, m.count);
            }

            @Override
            public String progress() {
                return "crafting " + item;
            }
        };
    }

    static Job craft(String item, int count) {
        return new Job.Script() {
            private int step, made;
            private Recipes.Way way;
            private BlockPos table;
            private boolean own;

            @Override
            Job next() {
                switch (step) {
                    case 0 -> {
                        if (!Recipes.exists(item)) {
                            return fail("there is no item called " + item);
                        }
                        Map<String, Integer> have = bag();
                        way = Recipes.best(item, false, have);
                        if (way == null) {
                            return fail("there is no crafting recipe for " + item
                                    + (Recipes.best(item, true, have) != null ? "; it comes out of a furnace" : ""));
                        }
                        Map<String, Integer> need = Recipes.needs(way, count, have), missing = new HashMap<>();
                        need.forEach((k, n) -> {
                            if (n > have.getOrDefault(k, 0)) {
                                missing.put(k, n - have.getOrDefault(k, 0));
                            }
                        });
                        if (!missing.isEmpty()) {
                            return fail("for " + count + " " + item + " you need " + Things.list(need) + "; missing: "
                                    + Things.list(missing));
                        }
                        step = way.table() ? 1 : 3;
                        return Job.pause(1);
                    }
                    case 1 -> {
                        table = find(s -> Things.id(s).equals("crafting_table"), near(24), 1).stream()
                                .findFirst()
                                .orElseGet(() -> Chests.around(here(), near(24)).stream().filter(Net::crafts).findFirst().orElse(null));
                        if (table != null) {
                            step = 2;
                            return Acts.open(table);
                        }
                        step = 10;
                        return setDown("crafting_table");
                    }
                    case 10 -> {
                        if (!Job.ok(last)) {
                            return fail("this needs a crafting table; " + last.replace(FAILED, ""));
                        }
                        table = Things.pos(last.substring(4));
                        own = true;
                        step = 2;
                        return Acts.open(table);
                    }
                    case 2 -> {
                        if (!(Acts.me().containerMenu instanceof CraftingMenu) && (Net.open() == null || Net.grid(Acts.me().containerMenu).isEmpty())) {
                            if (!own && (Acts.have("crafting_table") > 0 || affords("wooden_shovel"))) { // that one stands behind rock: its own instead
                                step = 10;
                                own = true;
                                return setDown("crafting_table");
                            }
                            return fail("the crafting table did not open: " + last);
                        }
                        step = 3;
                        return Job.pause(4);
                    }
                    case 3 -> {
                        if (made < count && Acts.me().containerMenu instanceof AbstractCraftingMenu menu) {
                            menu.handlePlacement(
                                    false,
                                    false,
                                    way.recipe(),
                                    Acts.level(),
                                    Acts.me().getInventory());
                            ItemStack out = menu.getResultSlot().getItem();
                            if (Things.id(out).equals(item)) {
                                if (!Acts.room(out)) {
                                    Acts.me().closeContainer();
                                    return fail("the bag is full; crafted " + made);
                                }
                                int n = out.getCount();
                                Acts.click(menu.getResultSlot().index, 0, ContainerInput.PICKUP);
                                ItemStack got = menu.getCarried();
                                menu.setCarried(ItemStack.EMPTY);
                                Game.giveBack(Acts.me(), got);
                                made += n;
                                return Job.pause(3);
                            }
                        }
                        if (made < count && Net.open() instanceof Net net && Acts.room(Recipes.stack(item).copyWithCount(way.makes()))) {
                            int n = net.craft(way);
                            if (n > 0) {
                                made += n;
                                return Job.pause(4);
                            }
                        }
                        Acts.me().closeContainer();
                        step = 4;
                        return own ? pickUp(table) : Job.pause(1);
                    }
                    default -> {
                        return made > 0
                                ? done("ok: crafted " + made + " " + item)
                                : fail("the recipe could not be laid out");
                    }
                }
            }

            @Override
            public String progress() {
                return "crafting " + item;
            }
        };
    }

    /** Takes a table or furnace that it set down itself along again. */
    static Job pickUp(BlockPos p) {
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                return switch (step++) {
                    case 0 -> new Acts.Dig(p, false);
                    case 1 -> Acts.gather(6);
                    default -> done("ok");
                };
            }
        };
    }

    /** Sets something down next to it; "ok: x y z". Not in a protected place, because it could never be removed there. */
    private static Job setDown(String block) {
        return new Job.Script() {
            private int step;
            private BlockPos at, niche;
            private boolean dugOut, walked;

            private boolean firm(BlockPos p) {
                BlockState under = Route.state(Acts.level(), p.below());
                return under.isSolidRender() && !under.is(net.minecraft.tags.BlockTags.LOGS) && Route.state(Acts.level(), p).canBeReplaced()
                        && Acts.level().getFluidState(p).isEmpty() && Route.state(Acts.level(), p.above()).isAir();
            }

            @Override
            Job next() {
                if (step == 0) {
                    String place = Guard.place(Acts.level(), here());
                    if (place != null && !Life.active()) {
                        return fail("there is no " + block + " nearby, and inside the protected area around " + place
                                + " I do not set one down by myself");
                    }
                    step = 1;
                    return Acts.have(block) > 0 ? Job.pause(1) : craft(block, 1);
                }
                if (step == 1) {
                    if (!Job.ok(last)) {
                        return fail(last);
                    }
                    step = 2;
                    for (BlockPos p : BlockPos.betweenClosed(here().offset(-3, -1, -3), here().offset(3, 1, 3))) {
                        if (p.distManhattan(here()) >= 2
                                && Acts.level().getBlockState(p).canBeReplaced()
                                && Acts.level().getFluidState(p).isEmpty()
                                && Acts.level().getBlockState(p.below()).isSolidRender()
                                && Acts.level().getBlockState(p.above()).isAir()
                                && Acts.level().getEntities(null, new AABB(p)).isEmpty()
                                && Job.ok(Acts.place(p, s -> Things.id(s).equals(block)))) {
                            at = p.immutable();
                            return Job.pause(3);
                        }
                    }
                    if (!dugOut) { // in a corridor or behind its own walls: a niche in the wall
                        dugOut = true;
                        for (Direction d : Direction.Plane.HORIZONTAL) {
                            BlockPos p = here().relative(d).above();
                            BlockState s = Acts.level().getBlockState(p);
                            if (s.isSolidRender() && !Things.ore(s) && Acts.canHarvest(s) && Guard.refuses(Acts.level(), p) == null && !Route.wet(Acts.level(), p.relative(d))) {
                                niche = p;
                                step = 5;
                                return new Acts.Dig(p, true);
                            }
                        }
                    }
                    if (!walked) { // up in a tree for example: down to firm ground
                        walked = true;
                        dugOut = false;
                        step = 1;
                        return new Acts.Walk(
                                p -> firm(p) && Direction.Plane.HORIZONTAL.stream().anyMatch(d -> firm(p.relative(d, 2))),
                                p -> 0,
                                true,
                                "firm ground");
                    }
                    return fail("no free spot to set down a " + block);
                }
                if (step == 5) {
                    step = 2;
                    if (Job.ok(last) && Job.ok(Acts.place(niche, s -> Things.id(s).equals(block)))) {
                        at = niche;
                        return Job.pause(3);
                    }
                    return fail("no free spot to set down a " + block);
                }
                return done("ok: " + Things.at(at));
            }
        };
    }

    /** Why this cannot be repaired around there, or null if it looks possible. */
    static String mendable(ItemStack s, BlockPos spot, int reach) {
        boolean stuff = bag().keySet().stream().anyMatch(i -> s.isValidRepairItem(Recipes.stack(i)))
                || Chests.with(i -> Recipes.exists(i) && s.isValidRepairItem(Recipes.stack(i))).stream().anyMatch(c -> c.getKey().closerThan(spot, reach));
        return !stuff
                ? "no material for it in my bag or in the chests I know"
                : Acts.me().experienceLevel < 1
                        ? "I have no experience levels"
                        : find(b -> Things.id(b).matches("(chipped_|damaged_)?anvil"), 48, 1).isEmpty() ? "no anvil within 48 blocks" : null;
    }

    static Job repair(String name) {
        return repair(name, false);
    }

    /** Mends a tool or armour from the bag at an anvil with its material; enchantments and the name stay. */
    /** With "low" only what is nearly broken. */
    static Job repair(String name, boolean low) {
        return new Job.Script() {
            private int step, units;
            private int slot = -1;
            private String item = "", material = "";
            private List<BlockPos> anvils;
            private BlockPos anvil;
            private boolean tried;

            private int worn() {
                int best = -1, most = 0;
                for (int i = 0; i < 36; i++) {
                    ItemStack s = Acts.me().getInventory().getItem(i);
                    String id = Things.id(s);
                    if (s.isDamaged() && (!low || Upkeep.low(s)) && (name.isEmpty() || id.equals(name) || id.endsWith("_" + name))) {
                        int worth = s.getDamageValue() + (s.isEnchanted() ? 100000 : 0);
                        if (worth > most) {
                            most = worth;
                            best = i;
                        }
                    }
                }
                return best;
            }

            private void lay(AnvilMenu menu, int from, int to, int n) {
                int s = menu.findSlot(Acts.me().getInventory(), from).orElseThrow();
                Acts.click(s, 0, ContainerInput.PICKUP);
                for (int i = 0; i < n; i++) {
                    Acts.click(to, 1, ContainerInput.PICKUP);
                }
                if (!menu.getCarried().isEmpty()) {
                    Acts.click(s, 0, ContainerInput.PICKUP);
                }
            }

            @Override
            Job next() {
                if (step == 0) {
                    slot = worn();
                    if (slot < 0) {
                        return fail("there is no damaged " + (name.isEmpty() ? "tool" : name)
                                + " in your bag (what you wear has to be taken off first)");
                    }
                    ItemStack s = Acts.me().getInventory().getItem(slot);
                    item = Things.id(s);
                    Map<String, Integer> all = new HashMap<>();
                    bag().forEach((i, n) -> {
                        if (s.isValidRepairItem(Recipes.stack(i))) {
                            all.merge(i, n, Integer::sum);
                        }
                    });
                    for (var c : Chests.with(i -> s.isValidRepairItem(Recipes.stack(i)))) {
                        if (c.getKey().closerThan(here(), 120) && Chests.seen(c.getKey()) != null) {
                            Chests.seen(c.getKey()).items.forEach((i, n) -> {
                                if (s.isValidRepairItem(Recipes.stack(i))) {
                                    all.merge(i, n, Integer::sum);
                                }
                            });
                        }
                    }
                    var most = all.entrySet().stream().max(Map.Entry.comparingByValue()).orElse(null);
                    if (most == null) {
                        String what = BuiltInRegistries.ITEM.stream()
                                .filter(i -> s.isValidRepairItem(i.getDefaultInstance()))
                                .limit(3)
                                .map(i -> Things.id(i.getDefaultInstance()))
                                .collect(java.util.stream.Collectors.joining(" or "));
                        return fail(what.isEmpty()
                                ? item + " cannot be repaired with a material"
                                : "to repair the " + item + " you need " + what
                                        + "; there is none in your bag or in a chest you have looked into (see chests)");
                    }
                    material = most.getKey();
                    int quarter = Math.max(1, s.getMaxDamage() / 4);
                    units = Math.min(Math.min(4, (s.getDamageValue() + quarter - 1) / quarter), most.getValue());
                    anvils = find(b -> Things.id(b).matches("(chipped_|damaged_)?anvil"), 48, 8);
                    if (anvils.isEmpty()) {
                        return fail("no anvil within 48 blocks; without one the enchantments cannot be kept");
                    }
                    step = 1;
                    Get get = new Get(material, units, Set.of());
                    get.stored = true;
                    return get;
                }
                if (step == 1) {
                    units = Math.min(units, Acts.have(material));
                    if (units == 0) {
                        return fail("there is no " + material + " any more in the chests where I had seen some; look into the chests again or give me some");
                    }
                    anvil = anvils.removeFirst();
                    step = 2;
                    return Acts.open(anvil);
                }
                if (step == 2) {
                    if (!(Acts.me().containerMenu instanceof AnvilMenu menu)) {
                        if (!anvils.isEmpty()) {
                            anvil = anvils.removeFirst();
                            return Acts.open(anvil);
                        }
                        return fail("cannot use the anvil at " + Things.at(anvil) + ": " + last.replace(FAILED, ""));
                    }
                    slot = worn();
                    int stuff = Acts.slot(s -> Things.id(s).equals(material));
                    if (slot < 0 || stuff < 0) {
                        Acts.me().closeContainer();
                        return fail("the " + item + " or the " + material + " is gone");
                    }
                    ItemStack tool = Acts.me().getInventory().getItem(slot);
                    if (tool.getCustomName() != null) {
                        menu.setItemName(tool.getCustomName().getString()); // else the anvil takes the name away
                    }
                    Acts.handTime();
                    lay(menu, slot, 0, 1);
                    lay(menu, stuff, 1, units);
                    step = 3;
                    return Job.pause(10);
                }
                if (step == 3) {
                    if (!(Acts.me().containerMenu instanceof AnvilMenu menu)) {
                        return fail("the anvil closed; everything is back in the bag");
                    }
                    int have = Acts.me().experienceLevel, first = menu.getCost(), cost = first;
                    if (cost > have && cost > 0) { // fewer pieces cost less
                        while (cost > have && menu.getSlot(1).getItem().getCount() > 1) {
                            Acts.click(1, 1, ContainerInput.PICKUP); // takes half
                            int back = menu.getCarried().getCount();
                            for (int i = 1; i < back; i++) {
                                Acts.click(1, 1, ContainerInput.PICKUP);
                            }
                            for (Slot s : menu.slots) { // one piece goes back into the bag
                                if (Acts.mine(s)
                                        && !menu.getCarried().isEmpty()
                                        && (!s.hasItem()
                                                || ItemStack.isSameItemSameComponents(s.getItem(), menu.getCarried()))) {
                                    Acts.click(s.index, 0, ContainerInput.PICKUP);
                                }
                            }
                            cost = menu.getCost();
                        }
                    }
                    ItemStack out = menu.getSlot(2).getItem();
                    if (out.isEmpty() || cost > have) {
                        Acts.me().closeContainer();
                        return fail(
                                out.isEmpty() || first >= 40
                                        ? "the anvil refuses the " + item + ": it was repaired or enchanted too often, or the material does not fit"
                                        : "not enough experience: repairing the " + item + " costs at least " + cost
                                                + " levels and you have " + have
                                                + ". Nothing was used up. Tell the player; killing monsters, mining coal or ores and smelting bring experience");
                    }
                    boolean whole = out.getDamageValue() == 0;
                    int used = menu.getSlot(1).getItem().getCount();
                    String what = Tools.describe(out);
                    Acts.click(2, 0, ContainerInput.QUICK_MOVE);
                    boolean done = menu.getSlot(0).getItem().isEmpty();
                    Acts.me().closeContainer();
                    return done
                            ? done("ok: repaired: " + what + "; it cost " + cost + " levels and " + used + " " + material
                                    + (whole ? "; it is like new" : "") + ". You have "
                                    + Acts.me().experienceLevel + " levels left")
                            : fail("the anvil did not give the " + item + " back; it is in your bag as it was");
                }
                return fail("nothing was repaired");
            }

            @Override
            public void cancel() {
                super.cancel();
                Acts.me().closeContainer();
            }

            @Override
            public String progress() {
                return "repairing " + (item.isEmpty() ? name : item);
            }
        };
    }

    /** Does this kind of furnace take it? */
    private static boolean oven(BlockState s, String in, String out) {
        return switch (Things.id(s)) {
            case "furnace" -> true;
            case "blast_furnace" -> in.matches("raw_(iron|gold|copper)|.*_ore|ancient_debris");
            case "smoker" -> Recipes.stack(out).has(net.minecraft.core.component.DataComponents.FOOD);
            default -> false;
        };
    }

    /** Smelts in a furnace nearby, or in one it brings along. */
    private static final List<String> FUELS = List.of("coal", "charcoal", "coal_block", "dried_kelp_block");

    /** Everything of a kind through all furnaces nearby, with what lies in the bag and in known chests. Count 0: all of it. */
    static Job smeltAll(String wish, int count) {
        return new Job.Script() {
            private final Map<String, String> kinds = new HashMap<>();
            private final Map<String, Integer> before = bag();
            private final List<Map.Entry<BlockPos, String>> fetch = new ArrayList<>();
            private final Set<BlockPos> loaded = new HashSet<>(), closed = new HashSet<>();
            private int step, fed, idle, time;
            private boolean ending;
            private BlockPos at;
            private String why = "";

            private int in() {
                return bag().entrySet().stream().filter(e -> kinds.containsKey(e.getKey())).mapToInt(Map.Entry::getValue).sum();
            }

            private int limit() {
                return count > 0 ? count - fed : 99999;
            }

            private net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity oven(BlockPos p) {
                return Acts.level().getBlockEntity(p) instanceof net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity f ? f : null;
            }

            /** What of ours fits into this furnace now, or null. */
            private String next(BlockPos p) {
                var f = oven(p);
                if (f == null || limit() < 1) {
                    return null;
                }
                String in = Things.id(f.getItem(0)), out = f.getItem(2).isEmpty() ? "" : Things.id(f.getItem(2));
                BlockState s = Acts.level().getBlockState(p);
                return bag().keySet().stream()
                        .filter(kinds::containsKey)
                        .filter(i -> f.getItem(0).isEmpty() || i.equals(in) && f.getItem(0).getCount() < 33)
                        .filter(i -> out.isEmpty() || out.equals(kinds.get(i)))
                        .filter(i -> Works.oven(s, i, kinds.get(i)))
                        .findFirst()
                        .orElse(null);
            }

            /** Something of ours is ready and nothing more is burning on it. */
            private boolean ready(BlockPos p) {
                var f = oven(p);
                return f != null && !f.getItem(2).isEmpty() && kinds.containsValue(Things.id(f.getItem(2))) && (f.getItem(0).isEmpty() || f.getItem(2).getCount() >= 48);
            }

            private boolean needsFuel(BlockPos p) {
                var f = oven(p);
                return f != null && loaded.contains(p) && !f.getItem(0).isEmpty() && f.getItem(1).isEmpty()
                        && !Acts.level().getBlockState(p).getValue(BlockStateProperties.LIT);
            }

            private String fuel() {
                Map<String, Integer> b = bag();
                return FUELS.stream()
                        .filter(b::containsKey)
                        .findFirst()
                        .orElse(b.keySet().stream()
                                .filter(f -> !kinds.containsKey(f) && (f.endsWith("_planks") || f.endsWith("_log")))
                                .findFirst()
                                .orElse(null));
            }

            private String result() {
                Map<String, Integer> now = bag(), out = new HashMap<>();
                for (String r : new HashSet<>(kinds.values())) {
                    int n = now.getOrDefault(r, 0) - before.getOrDefault(r, 0);
                    if (n > 0 && (!FUELS.contains(r) || wish.contains(r))) { // else it is spare fuel
                        out.put(r, n);
                    }
                }
                Map<String, Integer> left = new HashMap<>(now);
                left.keySet().retainAll(kinds.keySet());
                return (out.isEmpty() ? FAILED + "nothing was smelted" : "ok: smelted, now in your bag: " + Things.list(out))
                        + (left.isEmpty() || count > 0 ? "" : "; not smelted: " + Things.list(left)) + (why.isEmpty() ? "" : "; " + why);
            }

            @Override
            Job next() {
                time++;
                if (step == 0) {
                    boolean ores = wish.matches("|all|everything|ores?|minerals|metals?");
                    var what = ores ? null : Things.items(wish);
                    Recipes.smelts().forEach((i, r) -> {
                        if (ores ? i.matches("raw_(iron|gold|copper)|.*_ore|ancient_debris")
                                : what.test(Recipes.stack(i)) || what.test(Recipes.stack(r))) {
                            kinds.put(i, r);
                        }
                    });
                    if (kinds.isEmpty()) {
                        return fail(wish + " does not go into a furnace and does not come out of one");
                    }
                    int have = in();
                    for (var c : Chests.with(kinds::containsKey)) {
                        if (c.getKey().closerThan(here(), 48) && (count == 0 || have < count)) {
                            fetch.add(Map.entry(c.getKey(), "in"));
                            have += c.getValue();
                        }
                    }
                    int need = have == 0 ? 0 : (Math.min(have, count > 0 ? count : 99999) + 7) / 8 + 4, // some spare, because every furnace needs whole pieces
                             coal = Acts.have("coal") + Acts.have("charcoal") + 9 * Acts.have("coal_block");
                    for (var c : Chests.with(FUELS::contains)) {
                        if (coal < need && c.getKey().closerThan(here(), 48)) {
                            fetch.add(Map.entry(c.getKey(), "fuel " + (need - coal)));
                            coal += c.getValue();
                        }
                    }
                    step = 1;
                }
                if (step == 2) {
                    if (Job.ok(last)) {
                        Acts.handTime();
                        String w = fetch.removeFirst().getValue();
                        if (w.equals("in")) {
                            int most = count > 0 ? count - in() : 99999;
                            for (String i : kinds.keySet()) { // some room must stay for what comes out
                                while (most > 0 && Acts.freeSlots() > 6) {
                                    int n = Acts.shift(s -> Things.id(s).equals(i), Math.min(most, 64), true);
                                    most -= n;
                                    if (n == 0) {
                                        break;
                                    }
                                }
                            }
                        } else {
                            Acts.shift(s -> FUELS.contains(Things.id(s)), Integer.parseInt(w.substring(5)), true);
                        }
                        Chests.note(at);
                    } else {
                        fetch.removeFirst();
                    }
                    Acts.me().closeContainer();
                    step = 1;
                    return Job.pause(Acts.handTime());
                }
                if (step == 1) {
                    if (!fetch.isEmpty()) {
                        at = fetch.getFirst().getKey();
                        step = 2;
                        return Acts.open(at);
                    }
                    step = 3;
                }
                if (step == 4) {
                    step = 3;
                    if (!(Acts.me().containerMenu instanceof AbstractFurnaceMenu menu)) {
                        closed.add(at);
                        return Job.pause(1);
                    }
                    if (kinds.containsValue(Things.id(menu.getSlot(2).getItem()))) {
                        Acts.click(2, 0, ContainerInput.QUICK_MOVE);
                    }
                    String in = next(at), fuel = fuel();
                    if (in != null) {
                        int free = Math.max(1, (int) ovens().stream().filter(p -> next(p) != null).count());
                        int n = Math.min(64 - menu.getSlot(0).getItem().getCount(), Math.min(limit(), Math.max(8, (Acts.have(in) + free - 1) / free)));
                        int had = Acts.have(in);
                        insert(menu, 0, in, n);
                        fed += had - Acts.have(in);
                        loaded.add(at);
                    }
                    int inside = kinds.containsKey(Things.id(menu.getSlot(0).getItem())) ? menu.getSlot(0).getItem().getCount() : 0;
                    ItemStack there = menu.getSlot(1).getItem();
                    if (inside > 0 && fuel != null && (there.isEmpty() || Things.id(there).equals(fuel))) {
                        int need = fuel.matches("coal|charcoal") ? (inside + 7) / 8 : fuel.endsWith("_block") ? 1 : (inside * 2 + 2) / 3;
                        insert(menu, 1, fuel, Math.min(64, need) - there.getCount());
                    }
                    if (ending && kinds.containsKey(Things.id(menu.getSlot(0).getItem()))) { // cold: the material comes back out
                        fed -= menu.getSlot(0).getItem().getCount();
                        Acts.click(0, 0, ContainerInput.QUICK_MOVE);
                    }
                    Acts.me().closeContainer();
                    return Job.pause(Acts.handTime());
                }
                List<BlockPos> all = ovens();
                if (all.isEmpty()) {
                    return in() == 0 ? fail("nothing to smelt in your bag or in known chests nearby") : fail("no free furnace within 24 blocks");
                }
                if (count > 0 && step == 3 && fed >= count && kinds.values().stream().distinct().mapToInt(r -> bag().getOrDefault(r, 0) - before.getOrDefault(r, 0)).sum() >= count) {
                    return done(result());
                }
                for (BlockPos p : all) { // the same lies in there already: it waits for that and adds its own
                    if (in() > 0 && !oven(p).getItem(0).isEmpty() && kinds.containsKey(Things.id(oven(p).getItem(0)))) {
                        loaded.add(p);
                    }
                }
                boolean fuel = fuel() != null;
                if (Acts.freeSlots() > 0) {
                    at = all.stream()
                            .filter(p -> ready(p) || fuel && (next(p) != null || needsFuel(p)))
                            .min(java.util.Comparator.comparingDouble(p -> p.distSqr(here())))
                            .orElse(null);
                    if (at != null) {
                        idle = 0;
                        step = 4;
                        return Acts.open(at);
                    }
                }
                boolean burning = all.stream().anyMatch(p -> loaded.contains(p) && oven(p) != null && !oven(p).getItem(0).isEmpty()
                        && (Acts.level().getBlockState(p).getValue(BlockStateProperties.LIT) || !oven(p).getItem(1).isEmpty()));
                if (burning && idle++ < 700) {
                    return Job.pause(20);
                }
                if (in() == 0 && loaded.isEmpty()) {
                    return !Job.ok(result()) ? fail("nothing to smelt in your bag or in known chests nearby") : done(result());
                }
                if (!fuel && (in() > 0 && limit() > 0 || all.stream().anyMatch(this::needsFuel))) {
                    ending = true;
                    at = all.stream().filter(this::needsFuel).findFirst().orElse(null);
                    if (at != null && Acts.freeSlots() > 0 && idle++ < 760) {
                        step = 4;
                        return Acts.open(at);
                    }
                    why = "there is no fuel left (coal, charcoal; planks and logs only if they are in your bag, ask before you take wood for that)";
                } else if (Acts.freeSlots() == 0) {
                    why = "your bag is full";
                }
                String r = result();
                return Job.ok(r) ? done(r) : fail(r.replace(FAILED, ""));
            }

            private List<BlockPos> ovens() {
                return find(s -> Things.id(s).matches("furnace|blast_furnace|smoker"), 24, 24).stream()
                        .filter(p -> !closed.contains(p))
                        .toList();
            }

            @Override
            public void cancel() {
                super.cancel();
                Acts.me().closeContainer();
            }

            @Override
            public String progress() {
                return "smelting, " + fed + " put in so far";
            }
        };
    }

    private static void insert(AbstractFurnaceMenu menu, int slot, String what, int n) {
        for (int i = 3; i < menu.slots.size() && n > 0; i++) {
            ItemStack s = menu.getSlot(i).getItem();
            if (!s.isEmpty() && Things.id(s).equals(what)) {
                int take = Math.min(n, s.getCount());
                ItemStack rest = menu.getSlot(slot).safeInsert(s.split(take));
                n -= take - rest.getCount();
                s.grow(rest.getCount());
                menu.getSlot(i).setChanged();
                if (!rest.isEmpty()) {
                    return;
                }
            }
        }
    }

    static Job smelt(String item, int count) {
        return new Job.Script() {
            private int step, got, waited;
            private String in, fuel;
            private BlockPos furnace;
            private List<BlockPos> ovens;
            private boolean own;
            private Recipes.Way way;

            private String fuel(Map<String, Integer> have) {
                for (String f : List.of("coal", "charcoal", "coal_block", "dried_kelp_block")) {
                    if (have.getOrDefault(f, 0) > 0 && !f.equals(item)) { // charcoal burnt for charcoal gives nothing
                        return f;
                    }
                }
                return have.keySet().stream()
                        .filter(f -> f.endsWith("_planks") || f.endsWith("_log") && !f.equals(in) || f.equals("stick"))
                        .findFirst()
                        .orElse(in != null && in.endsWith("_log") && have.getOrDefault(in, 0) > 1 ? in : null); // some of the wood itself
            }

            @Override
            Job next() {
                switch (step) {
                    case 0 -> {
                        Map<String, Integer> have = bag();
                        way = Recipes.ways(item).stream()
                                .filter(Recipes.Way::furnace)
                                .filter(w -> w.parts().getFirst().stream().anyMatch(have::containsKey))
                                .findFirst()
                                .orElse(null);
                        if (way == null) {
                            Recipes.Way any = Recipes.best(item, true, have);
                            return fail(
                                    any == null
                                            ? item + " does not come out of a furnace"
                                            : "nothing in the bag to smelt into " + item + "; needs "
                                                    + any.parts().getFirst());
                        }
                        in = Recipes.choose(way.parts().getFirst(), have);
                        fuel = fuel(have);
                        if (fuel == null) {
                            return fail("no fuel in the bag (coal, charcoal, wood)");
                        }
                        ovens = new ArrayList<>(find(s -> oven(s, in, item), near(32), 12));
                        furnace = ovens.isEmpty() ? null : ovens.removeFirst();
                        step = furnace == null ? 10 : 1;
                        return furnace == null ? setDown("furnace") : Job.pause(1);
                    }
                    case 10 -> {
                        if (!Job.ok(last)) {
                            return fail("this needs a furnace; " + last.replace(FAILED, ""));
                        }
                        furnace = Things.pos(last.substring(4));
                        own = true;
                        step = 1;
                        return Job.pause(1);
                    }
                    case 1 -> {
                        step = 2;
                        return Acts.open(furnace);
                    }
                    case 2 -> {
                        if (!(Acts.me().containerMenu instanceof AbstractFurnaceMenu menu)) {
                            if (!own) { // somewhere it cannot get to: then one of its own
                                step = 10;
                                return setDown("furnace");
                            }
                            return fail("the furnace did not open: " + last);
                        }
                        ItemStack there = menu.getSlot(0).getItem(),
                                out = menu.getSlot(2).getItem();
                        if (!there.isEmpty() && !Things.id(there).equals(in)
                                || !out.isEmpty() && !Things.id(out).equals(item)) {
                            Acts.me().closeContainer();
                            if (!ovens.isEmpty()) {
                                furnace = ovens.removeFirst();
                                step = 1;
                                return Job.pause(1);
                            }
                            return fail("somebody else is using the furnace at " + Things.at(furnace));
                        }
                        int burns = fuel.equals(in) ? (Math.min(count, Acts.have(in)) * 2 + 4) / 5 : 0;
                        insert(menu, 0, in, Math.min(64, Math.min(count, Acts.have(in) - burns)));
                        insert(
                                menu,
                                1,
                                fuel,
                                fuel.matches("coal|charcoal")
                                        ? (Math.min(64, count) + 7) / 8
                                        : fuel.endsWith("_block")
                                                ? 1
                                                : fuel.equals("stick") ? 2 * count : (Math.min(64, count) * 2 + 2) / 3);
                        step = 3;
                        return Job.pause(10);
                    }
                    case 3 -> {
                        if (!(Acts.me().containerMenu instanceof AbstractFurnaceMenu menu)) {
                            step = 1;
                            return waited++ > 200 ? fail("the furnace keeps closing") : Job.pause(1);
                        }
                        int n = menu.getSlot(2).getItem().getCount();
                        boolean empty = menu.getSlot(0).getItem().isEmpty(),
                                cold =
                                        !menu.isLit()
                                                && menu.getSlot(1).getItem().isEmpty()
                                                && !empty;
                        if (n > 0 && (empty || cold || got + n >= count)) {
                            int had = Acts.have(item);
                            Acts.click(2, 0, ContainerInput.QUICK_MOVE);
                            got += Acts.have(item) - had;
                        }
                        if (got >= count || empty || cold || waited++ > 1200) {
                            Acts.click(0, 0, ContainerInput.QUICK_MOVE);
                            Acts.me().closeContainer();
                            if (got < count && Acts.have(in) > 0 && fuel(bag()) != null && waited < 1200) {
                                fuel = fuel(bag());
                                step = 1;
                                return Job.pause(1);
                            }
                            step = 4;
                            return own ? pickUp(furnace) : Job.pause(1);
                        }
                        return Job.pause(10);
                    }
                    default -> {
                        return got > 0
                                ? done("ok: smelted " + got + " " + item
                                        + (got < count ? "; then material or fuel ran out" : ""))
                                : fail("nothing was smelted");
                    }
                }
            }

            @Override
            public void cancel() {
                super.cancel();
                Acts.me().closeContainer();
            }

            @Override
            public String progress() {
                return "smelting " + item + ", " + got + "/" + count;
            }
        };
    }

    /** Digs up blocks of a kind and collects what falls out. */
    /** Makes sure that this block will drop something: with a tool from the bag, or with a new one. */
    static Job ready(BlockPos p) {
        BlockState s = Route.state(Acts.level(), p);
        return s.isAir() || Acts.canHarvest(s) || Guard.refuses(Acts.level(), p) != null ? Job.pause(0) : tool(s, false);
    }

    /** Can it be crafted from the bag alone? The names of all wood count as planks. */
    private static boolean affords(String tool) {
        int planks = 0, sticks = Acts.have("stick");
        for (var e : bag().entrySet()) {
            planks += e.getKey().endsWith("_planks")
                    ? e.getValue()
                    : e.getKey().matches(".*_(log|wood|stem|hyphae)") ? 4 * e.getValue() : 0;
        }
        boolean table = Acts.have("crafting_table") > 0
                || !find(s -> Things.id(s).equals("crafting_table"), 24, 1).isEmpty();
        int head = tool.endsWith("_shovel") ? 1 : tool.matches(".*_(hoe|sword)") ? 2 : 3;
        int wood = (sticks >= 2 ? 0 : 2) + (table ? 0 : 4) + (tool.startsWith("wooden") ? head : 0);
        return planks >= wood
                && (tool.startsWith("wooden")
                        || tool.startsWith("stone") && Acts.have("cobblestone") >= head
                        || tool.startsWith("iron") && Acts.have("iron_ingot") >= head);
    }

    /** Makes a tool with which this block drops something; it asks for the simple material first, and never empties chests. */
    private static Job tool(BlockState s, boolean search) {
        String least = Acts.toolFor(s), kind = least.substring(least.indexOf('_') + 1);
        if (Settings.now.level > 1 || least.isEmpty() || least.equals("shears")) {
            return Tools.now(Job.FAILED + Acts.lacks(s));
        }
        for (String m : List.of("stone_", "iron_", "wooden_")) {
            if (Recipes.stack(m + kind).isCorrectToolForDrops(s) && affords(m + kind)) {
                return new Get(m + kind, Acts.have(m + kind) + 1, Set.of(), true);
            }
        }
        return search && least.matches("(wooden|stone)_.*")
                ? new Get(least, Acts.have(least) + 1, Set.of(), true)
                : Tools.now(Job.FAILED + Acts.lacks(s));
    }

    /** Before a big job: will the tools last? Null if so, otherwise what is missing and where there is some. */
    static String unprepared(String name, int count) {
        String n = Things.clean(name);
        BlockState s = named(name).test(net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState())
                ? net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState()
                : BuiltInRegistries.BLOCK
                        .getValue(Identifier.parse(Things.full(n)))
                        .defaultBlockState();
        String least = s.isAir() || Acts.canHarvest(s) ? "" : Acts.toolFor(s);
        if (least.matches("(wooden|stone)_.*") && List.of("stone_", "iron_", "wooden_").stream().noneMatch(m -> affords(m + least.substring(least.indexOf('_') + 1)))) {
            // it takes nothing out of chests by itself, but it need not walk far for wood that lies next door either
            String fits = ".*_" + least.substring(least.indexOf('_') + 1) + "|stick|.*_planks|.*_log";
            List<String> there = Chests.with(i -> i.matches(fits)).stream().filter(c -> c.getKey().closerThan(here(), 64)).limit(3).map(c -> {
                Map<String, Integer> in = new HashMap<>();
                if (Chests.seen(c.getKey()) != null) {
                    Chests.seen(c.getKey()).items.forEach((i, k) -> {
                        if (i.matches(fits)) {
                            in.put(i, k);
                        }
                    });
                }
                return Things.list(in) + " in the chest at " + Things.at(c.getKey());
            }).toList();
            if (there.isEmpty()) {
                there = find(named("chest"), 24, 2000).stream().filter(p -> Chests.seen(p) == null && Chests.isChest(p)).limit(3).map(p -> "a chest at " + Things.at(p) + " you have not looked into").toList();
            }
            if (!there.isEmpty()) {
                return "not started: " + n + " needs a " + least + " first, and you have none. There is " + String.join("; ", there)
                        + ". Take the wood, craft the tool first, then call this again; with unprepared=true I look for wood outside instead";
            }
        }
        if (count < 32 || count <= 64 && !s.requiresCorrectToolForDrops() || s.isAir() || s.getDestroySpeed(Acts.level(), here()) < 1) {
            return null;
        }
        int uses = 0;
        List<String> tools = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack t = Acts.me().getInventory().getItem(i);
            if (!t.isEmpty()
                    && t.isDamageableItem()
                    && t.getDestroySpeed(s) > 1.5F
                    && (!s.requiresCorrectToolForDrops() || t.isCorrectToolForDrops(s))) {
                int left = Math.max(0, t.getMaxDamage() - t.getDamageValue() - 2);
                uses += left;
                tools.add(Things.id(t) + " (" + left + " uses left)");
            }
        }
        String kind = List.of("pickaxe", "axe", "shovel").stream()
                .filter(k -> Recipes.stack("stone_" + k).getDestroySpeed(s) > 1.5F)
                .findFirst()
                .orElse("");
        if (kind.isEmpty()) {
            return null;
        }
        for (String m : List.of("iron_", "stone_", "wooden_")) {
            ItemStack t = Recipes.stack(m + kind);
            if (uses < count && affords(m + kind) && (!s.requiresCorrectToolForDrops() || t.isCorrectToolForDrops(s))) {
                uses += t.getMaxDamage() - 2; // that one is made on the way
            }
        }
        if (uses >= count) {
            return null;
        }
        Map<String, Integer> near = new HashMap<>();
        Chests.with(i -> i.matches(".*_" + kind + "|iron_ingot|cobblestone|stick|.*_planks|.*_log"))
                .forEach(c -> {
                    if (Chests.seen(c.getKey()) != null) {
                        Chests.seen(c.getKey()).items.forEach((i, k) -> {
                            if (i.matches(".*_" + kind + "|iron_ingot|cobblestone|stick|.*_planks|.*_log")) {
                                near.merge(i, k, Integer::sum);
                            }
                        });
                    }
                });
        return "not started, because your tools will not last: " + count + " " + n + " take about " + count + " uses, and you have "
                + (tools.isEmpty() ? "no " + kind : String.join(", ", tools))
                + ". Prepare first: get more of them (" + kind + "), or carry material for spares (sticks with cobblestone or iron_ingot), which I then craft on the way. In known chests: "
                + (near.isEmpty() ? "nothing for it" : Things.list(near))
                + ". If that is impossible, call it again with unprepared=true";
    }

    /** A tool that would only make it quicker, if the material for it is at hand; else null. */
    static Job quicker(BlockState s) {
        if (s.getDestroySpeed(Acts.level(), here()) < 0.4
                || Acts.slot(t -> t.getDestroySpeed(s) > 1.5F
                                && (!t.isDamageableItem() || t.getMaxDamage() - t.getDamageValue() >= 3))
                        >= 0) {
            return null;
        }
        for (String kind : List.of("axe", "shovel", "pickaxe")) {
            if (Recipes.stack("stone_" + kind).getDestroySpeed(s) > 1.5F) {
                for (String m : List.of("stone_", "iron_", "wooden_")) {
                    if (affords(m + kind)) {
                        return new Get(m + kind, Acts.have(m + kind) + 1, Set.of(), true);
                    }
                }
            }
        }
        return null;
    }

    /** equips: makes the tools it needs by itself. */
    static Job mine(String name, int count, int patience, boolean equips) {
        Predicate<BlockState> what = named(name);
        return new Job.Script() {
            private final Map<String, Integer> before = bag();
            private int dug, trips, misses, loose;
            /** A tree is always cut down completely. */
            private final boolean wood = what.test(net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState())
                    || name.endsWith("_log");
            /** What the blocks dropped. */
            private final Set<String> kinds = new HashSet<>();

            private BlockPos at;
            private String why = "";
            private final Set<BlockPos> bad = new HashSet<>();
            private int step, tools, earth;
            private int thought;
            private boolean left;
            private final Set<Long> goals = new HashSet<>();
            private final Set<Long> been = new HashSet<>();
            private Vec3 heading;

            private BlockPos from = here();

            /** Collecting costs time, so several blocks are dug first. */
            private Job collect() {
                step = 0;
                loose = 0;
                return Acts.collect(
                        20,
                        8,
                        e -> (kinds.isEmpty() || kinds.contains(Things.id(e.getItem()))) // not every sapling that falls out of the leaves
                                && (e.distanceTo(Acts.me()) < 7 || Multa.cur.loot.own(e)));
            }

            @Override
            Job next() {
                if (step == 3) { // a new tool?
                    step = 0;
                    if (!Job.ok(last)) {
                        return fail((dug > 0 ? "dug " + dug + " of " + count + "; " : "") + last.replace(FAILED, ""));
                    }
                }
                if (step == 1) { // arrived?
                    if (!Job.ok(last)) {
                        BlockPos lost = at;
                        find(what, 48, 4000).stream()
                                .filter(p -> p.closerThan(lost, 4))
                                .forEach(bad::add);
                        why = last;
                        step = 0;
                        return ++misses > 8
                                ? fail("dug " + dug + "; cannot get to the " + name + ": " + last.replace(FAILED, ""))
                                : Job.pause(1);
                    }
                    misses = 0;
                    if (Acts.level().getBlockState(at).isAir()) { // another one has taken it meanwhile
                        step = 0;
                        return Job.pause(1);
                    }
                    step = 2;
                    return new Acts.Dig(at, false);
                }
                if (step == 2) {
                    if (Job.ok(last)) {
                        dug++;
                        loose++;
                        Multa.cur.loot.watch(new AABB(at).inflate(0.7));
                        Acts.level()
                                .getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(0.7), e -> e.tickCount < 3)
                                .forEach(e -> kinds.add(Things.id(e.getItem())));
                        bad.remove(at);
                    } else {
                        bad.add(at);
                        why = last;
                    }
                    BlockPos more = dug < count || wood && dug < count + 16
                            ? BlockPos.betweenClosedStream(at.offset(-1, -1, -1), at.offset(1, 4, 1))
                                    .map(BlockPos::immutable)
                                    .filter(p -> !bad.contains(p)
                                            && what.test(Acts.level().getBlockState(p))
                                            && Acts.canHarvest(Acts.level().getBlockState(p))
                                            && Acts.sight(p) != null
                                            && Guard.refuses(Acts.level(), p) == null)
                                    .findFirst()
                                    .orElse(null)
                            : null;
                    if (more != null) {
                        at = more;
                        return new Acts.Dig(at, false);
                    }
                    step = 0;
                    return Job.pause(0);
                }
                if (dug >= count) {
                    Job tidy = Multa.cur.litter.tidy(); // down from its scaffolding, and the scaffolding with it
                    if (tidy != null) {
                        return tidy;
                    }
                }
                if (dug >= count && loose > 0) {
                    return collect();
                }
                if (dug >= count) {
                    return done("ok: dug " + dug + " " + name + "; " + gained(before));
                }
                if (Acts.freeSlots() == 0) {
                    return fail("the bag is full; dug " + dug);
                }
                List<BlockPos> all = new ArrayList<>(find(what, 48, 4000));
                if (wood) {
                    all.removeIf(Works::prop);
                }
                if (wood) { // the top of this tree comes before the foot of the next one
                    BlockPos me = here();
                    all.sort(Comparator.comparingDouble(p -> Math.hypot(p.getX() - me.getX(), p.getZ() - me.getZ())
                            + 0.3 * Math.abs(p.getY() - me.getY())));
                }
                at = null;
                String no = null;
                int asked = 0;
                if (Multa.ALL.size() > 1) { // side by side: everybody another one, if there are enough
                    List<BlockPos> free = all.stream().filter(p -> !Multa.busy(p)).toList();
                    all = free.isEmpty() ? all : new ArrayList<>(free);
                }
                for (BlockPos p : all) {
                    if (bad.contains(p) || Multa.caged(p)) {
                        continue;
                    }
                    String r = Guard.refuses(Acts.level(), p);
                    if (r == null) {
                        BlockState s = Acts.level().getBlockState(p);
                        if (!Acts.canHarvest(s)) {
                            if (loose > 0) {
                                return collect();
                            }
                            if (!equips || tools++ > 8) {
                                return fail((dug > 0 ? "dug " + dug + " of " + count + "; " : "") + Acts.lacks(s));
                            }
                            step = 3;
                            return tool(s, true);
                        }
                        if (equips && count - dug >= 12 && dug >= thought) {
                            thought = dug + 8; // after some blocks there may be material for it
                            Job better = quicker(s);
                            if (better != null) {
                                return better; // and without it, it simply takes longer
                            }
                        }
                        at = p;
                        break;
                    }
                    no = r;
                    bad.add(p);
                    if (++asked > 300) {
                        break;
                    }
                }
                double far = at == null ? 99 : Math.hypot(at.getX() - here().getX(), at.getZ() - here().getZ());
                if (wood && far > 6) {
                    Job tidy = Multa.cur.litter.tidy();
                    if (tidy != null) {
                        return tidy;
                    }
                }
                if (!wood && !left && Things.clean(name).matches("dirt|coarse_dirt|grass_block|sand|red_sand|gravel|stone|cobblestone|andesite|diorite|granite") && Litter.home(here())) { // nobody digs holes into his own garden
                    left = true;
                    Companion.log("does not dig " + name + " at home: goes further out for it");
                    return explore(null, null, 48);
                }
                if (loose > 0
                        && (far > (wood ? 6 : 4)
                                || Multa.cur.loot.behind(wood ? 8 : 5)
                                || far > 3 && loose >= Settings.now.pickup
                                || loose >= 24)) { // the tree or vein at hand is finished first
                    return collect();
                }
                if (at != null) {
                    Multa.cur.after(at);
                    int hangs = 0; // the rest of a tree somebody else has cut: it takes a few blocks to climb up there
                    while (wood && hangs < 24 && (Acts.level().getBlockState(at.below(hangs + 1)).is(BlockTags.LEAVES) || Acts.level().getBlockState(at.below(hangs + 1)).getCollisionShape(Acts.level(), at.below(hangs + 1)).isEmpty())) {
                        hangs++;
                    }
                    if (hangs > 4 && Acts.have(Acts::rubble) < hangs - 3 && earth++ < 3) {
                        return mine("dirt", Math.min(16, hangs), 1, false);
                    }
                    step = 1;
                    BlockPos aim = at;
                    Multa.cur.glow.aim(aim, () -> !Acts.level().getBlockState(aim).isAir());
                    return Acts.reach(at, true);
                }
                if (trips++ >= (wood ? patience + 4 : patience)) {
                    return fail((dug > 0 ? "dug only " + dug + " of " + count + "; " : "") + "found no "
                            + (dug > 0 ? "more " : "") + name + " that may be taken"
                            + (no != null
                                    ? " (the ones seen: " + no + ")"
                                    : why.isEmpty() ? "" : " (" + why.replace(FAILED, "") + ")"));
                }
                BlockPos sight = Things.clean(name).matches(".*ore|.*stone|.*slate") ? null : afar(what, 12, goals);
                if (sight != null && !sight.closerThan(here(), 40) && goals.add(sight.asLong() >> 4)) { // over there, as anybody would see
                    trips--;
                    Companion.log("sees " + name + " at " + Things.at(sight));
                    return Trail.travel(sight, 24, false);
                }
                bad.clear();
                return name.endsWith("_ore") || Things.clean(name).matches(".*ore") ? tunnel(name) : onward();
            }

            private Job onward() {
                boolean blocked = trips > 1 && here().closerThan(from, 25); // water or a cliff: another way
                been.add(cell(here()));
                if (blocked && heading != null) {
                    been.add(cell(BlockPos.containing(here().getX() + heading.x * 40, 0, here().getZ() + heading.z * 40)));
                }
                from = here();
                heading = promising(wood, been, blocked ? null : heading);
                return explore(null, heading, 60);
            }

            @Override
            public String progress() {
                return "mining " + name + ", " + dug + "/" + count;
            }
        };
    }

    /** Takes everything out of a box, from the top down. */
    static Job clear(BoundingBox box, String name, boolean byHand) {
        Map<String, Integer> before = bag();
        Predicate<BlockState> what = name.isEmpty() ? s -> true : named(name);
        List<BlockPos> todo = new ArrayList<>();
        if ((long) box.getXSpan() * box.getYSpan() * box.getZSpan() <= 4096) {
            BlockPos.betweenClosedStream(box).forEach(p -> {
                BlockState s = Acts.level().getBlockState(p);
                if (!s.isAir() && s.getFluidState().isEmpty() && what.test(s)) {
                    todo.add(p.immutable());
                }
            });
        }
        int all = todo.size();
        return new Job.Script() {
            private int step, dug, loose;
            private BlockPos at;
            private final Map<String, Integer> kept = new HashMap<>();
            private boolean bare, noTool;
            private int tools;

            private void keep(String why) {
                kept.merge(why.replace(FAILED, "").replaceAll(" at -?\\d+ -?\\d+ -?\\d+", ""), 1, Integer::sum);
                todo.remove(at);
                step = 0;
            }

            @Override
            Job next() {
                if (all == 0) {
                    return fail("there is nothing to dig, or the box is bigger than 4096 blocks");
                }
                if (step == 3) {
                    step = 0;
                    noTool |= !Job.ok(last);
                }
                if (step == 1) {
                    if (Job.ok(last)) {
                        step = 2;
                        bare |= !Acts.canHarvest(Acts.level().getBlockState(at));
                        Acts.Dig d = new Acts.Dig(at, false);
                        d.bare = byHand;
                        return d;
                    }
                    keep(last);
                }
                if (step == 2) {
                    if (Job.ok(last)) {
                        dug++;
                        loose++;
                        Multa.cur.loot.watch(new AABB(at).inflate(0.7));
                        todo.remove(at);
                        step = 0;
                    } else {
                        keep(last);
                    }
                }
                if (Acts.freeSlots() == 0) {
                    return fail("the bag is full; dug " + dug + " of " + all);
                }
                if (loose >= Math.max(8, Settings.now.pickup) || todo.isEmpty() && loose > 0 || loose > 0 && Multa.cur.loot.behind(5)) {
                    loose = 0;
                    return fallen(6);
                }
                if (todo.isEmpty()) {
                    String rest = kept.isEmpty()
                            ? ""
                            : "; left standing: "
                                    + Tools.cut(
                                            kept.entrySet().stream()
                                                    .map(e -> e.getValue() + " (" + e.getKey() + ")")
                                                    .collect(java.util.stream.Collectors.joining(", ")),
                                            400);
                    return dug > 0
                            ? done("ok: dug " + dug + " of " + all + " blocks; " + gained(before)
                                    + (bare
                                            ? " (some gave nothing, because the right tool for them is missing in your bag)"
                                            : "")
                                    + rest)
                            : fail("dug nothing" + rest);
                }
                BlockPos me = here();
                at = todo.stream()
                        .min(Comparator.comparingDouble(p -> p.distSqr(me) - 6 * p.getY()))
                        .orElseThrow();
                String no = Guard.refuses(Acts.level(), at);
                if (no != null) {
                    keep(no);
                    return Job.pause(0);
                }
                BlockState s = Acts.level().getBlockState(at);
                if (!byHand && !Acts.canHarvest(s)) {
                    if (loose > 0) {
                        loose = 0;
                        return fallen(6);
                    }
                    if (noTool || tools++ > 8) {
                        keep(Acts.lacks(s));
                        return Job.pause(0);
                    }
                    step = 3;
                    return tool(s, true);
                }
                step = 1;
                return Acts.reach(at, true);
            }

            @Override
            public String progress() {
                return "clearing, " + dug + "/" + all;
            }
        };
    }

    /** Digs on until ore comes into view that was not there before. */
    private static Job watching(Job way, Predicate<BlockState> what, Set<BlockPos> known) {
        return new Job() {
            private int time;

            @Override
            public String tick() {
                if (++time % 10 == 0 && !known.containsAll(find(what, 16, 50))) {
                    way.cancel();
                    return "ok: ore in sight";
                }
                return way.tick();
            }

            @Override
            public void cancel() {
                way.cancel();
            }
        };
    }

    static boolean dry(BlockPos p) {
        for (int x = -3; x <= 3; x += 3) {
            for (int z = -3; z <= 3; z += 3) {
                for (int y = -4; y <= 0; y += 2) {
                    if (!Route.state(Acts.level(), p.offset(x, y, z)).getFluidState().isEmpty()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** To a height, up or down, with stairs of its own. Out of the water first: nobody gets deep through a lake. */
    static Job toHeight(int height) {
        return new Job.Script() {
            private int tries;
            private boolean way;
            private final Direction over = Acts.me().getDirection();

            @Override
            Job next() {
                if (way) {
                    way = false;
                    if (Math.abs(here().getY() - height) <= 2) {
                        return done("ok");
                    }
                    if (tries > 14) {
                        return fail(last);
                    }
                }
                tries++;
                if (!dry(here()) && here().getY() > height && tries % 2 == 1) {
                    return new Acts.Walk(p -> dry(p) && Route.stands(Acts.level(), p), p -> 0, true, "dry ground").anyhow();
                }
                if (!dry(here()) && here().getY() > 50 && here().getY() > height) {
                    return explore(over, 100); // always the same way, or it goes round in circles on the sea
                }
                way = true;
                return new Acts.Walk(
                        p -> Math.abs(p.getY() - height) <= 1,
                        p -> Math.abs(p.getY() - height) * 3.0 + (Route.wet(Acts.level(), p) ? 300 : 0),
                        true,
                        "height " + height);
            }
        };
    }

    /** The height where this ore is most common. */
    static int depth(String ore) {
        String o = Things.clean(ore);
        return o.contains("diamond") || o.contains("redstone")
                ? -56
                : o.contains("gold")
                        ? -16
                        : o.contains("lapis")
                                ? 0
                                : o.contains("iron") ? 16 : o.contains("coal") ? 50 : o.contains("copper") ? 48 : 20;
    }

    /** Ore lies hidden, and it does not look through walls: it digs stairs to the right depth and then a corridor. */
    static Job tunnel(String ore) {
        int depth = depth(ore);
        Direction way = Direction.Plane.HORIZONTAL.getRandomDirection(Acts.me().getRandom());
        Predicate<BlockState> what = named(ore);
        Set<BlockPos> known = new HashSet<>(find(what, 48, 4000));
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                BlockPos me = here();
                if (last.equals("ok: ore in sight")) {
                    return done("ok");
                }
                if (step == 0) {
                    step = 1;
                    if (Guard.place(Acts.level(), me) != null) {
                        return explore(null, 60);
                    }
                    if (!Acts.canHarvest(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState())) {
                        return fail("a pickaxe is missing");
                    }
                    return watching(
                            me.getY() <= depth ? Job.pause(1) : toHeight(depth),
                            what,
                            known);
                }
                if (step == 1) {
                    step = 2;
                    BlockPos to = me.relative(way, 24);
                    return watching(
                            new Acts.Walk(
                                    p -> p.closerThan(to, 3),
                                    p -> Acts.Walk.flat(p, to) * 3,
                                    true,
                                    "the end of the corridor"),
                            what,
                            known);
                }
                return done("ok");
            }

            @Override
            public String progress() {
                return "digging for " + ore;
            }
        };
    }

    /** What came into the bag since then. */
    private static String gained(Map<String, Integer> before) {
        Map<String, Integer> now = bag();
        before.forEach((i, n) -> now.computeIfPresent(i, (k, m) -> m > n ? m - n : null));
        return now.isEmpty() ? "nothing was picked up" : "picked up " + Things.list(now);
    }

    /** What lies around here, and what fell because of it and lies further back. */
    private static Job fallen(double radius) {
        return Acts.collect(20, 8, e -> e.distanceTo(Acts.me()) <= radius || Multa.cur.loot.own(e));
    }

    static Job pickUp(int radius) {
        Map<String, Integer> before = bag();
        return new Job.Script() {
            private boolean went;

            @Override
            Job next() {
                if (went) {
                    String got = gained(before);
                    return got.startsWith("picked")
                            ? done("ok: " + got)
                            : fail("nothing lies within " + radius
                                    + " blocks that can be picked up; things disappear after 5 minutes");
                }
                went = true;
                return Acts.gather(radius);
            }
        };
    }

    /** Without a chestplate and leggings. */
    static boolean bare() {
        return Acts.me().getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty()
                && Acts.me().getItemBySlot(net.minecraft.world.entity.EquipmentSlot.LEGS).isEmpty();
    }

    /** Back to the place of the last death. */
    static Job fetch() {
        BlockPos spot = Multa.cur.fell;
        Map<String, Integer> before = bag();
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                if (spot == null) {
                    return fail("you have not died since the world was started");
                }
                if (!Guard.dimension(Acts.level()).equals(Multa.cur.fellIn)) {
                    return fail("you died in " + Multa.cur.fellIn + " at " + Things.at(spot)
                            + "; that is another dimension");
                }
                if (step == 0 && Multa.cur.falls >= 2 && bare()) {
                    return fail("you have died " + Multa.cur.falls + " times at " + Things.at(spot)
                            + ", the last time by: " + Multa.cur.hits + ". Without armour it will happen again. Get armour and a weapon first (chests, craft, get), ask the player for some, or give these things up and get new ones");
                }
                step++;
                if (step == 1) {
                    return Trail.travel(spot, 3, false);
                }
                if (step
                        == 2) { // also when the last steps were not possible: things roll away or can be collected from
                    // below
                    return here().closerThan(spot, 12) ? Acts.gather(12) : fail(last);
                }
                String got = gained(before);
                return got.startsWith("picked")
                        ? done("ok: " + got)
                        : fail("reached " + Things.at(here()) + ", but your things are not there or out of reach");
            }

            @Override
            public String progress() {
                return "going back to where it died";
            }
        };
    }

    /** A blow or some for a player or another multa; only the model decides that. */
    private static Job strike(net.minecraft.server.level.ServerPlayer who, int count) {
        String name = who.getGameProfile().name(), no = Guard.forbids(who);
        if (no != null) {
            return Tools.now(Job.FAILED + no);
        }
        Companion.log("decides to hit " + name + ", " + count + " times");
        return new Job() {
            private int time, hits;
            private Acts.Walk walk;

            @Override
            public String tick() {
                if (hits >= count) {
                    Acts.still();
                    return "ok: hit " + name + " " + hits + " times";
                }
                if (!who.isAlive() || who.level() != Acts.level() || time++ > 400) {
                    Acts.still();
                    return FAILED + name + " is out of reach; hit " + hits + " times";
                }
                if (Acts.Fight.clear(who)) {
                    walk = null;
                    Acts.still();
                    if (Acts.me().getAttackStrengthScale(0.5F) >= 0.95F) {
                        Acts.Fight.hit(who);
                        hits += Acts.me().getAttackStrengthScale(0.5F) < 0.5F ? 1 : 0;
                    }
                    return null;
                }
                if (walk == null) {
                    walk = Acts.Walk.near(who.blockPosition(), 1.8, false);
                }
                if (walk.tick() != null) {
                    walk = null;
                }
                return null;
            }

            @Override
            public void cancel() {
                Acts.still();
            }
        };
    }

    /** Is it a monster, and is it not ready for one? */
    private static boolean risky(String kind) {
        var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.stream().filter(t -> net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(t).getPath().equals(Things.clean(kind))).findFirst().orElse(null);
        return type != null && type.getCategory() == net.minecraft.world.entity.MobCategory.MONSTER
                && (bare() || Acts.me().getHealth() < 14 || Mine.Work.night() || Acts.have(s -> Things.id(s).matches(".*_(sword|axe)") && !Things.id(s).startsWith("wooden")) == 0);
    }

    static Job hunt(String kind, int count) {
        for (var p : Companion.server.getPlayerList().getPlayers()) {
            if (p != Acts.me() && p.getGameProfile().name().equalsIgnoreCase(kind)) {
                return strike(p, count);
            }
        }
        if (Life.active() && risky(kind)) { // a fishing rod is not worth a night among spiders
            return Tools.now(Job.FAILED + "hunting " + kind + " is too dangerous for me now: it takes a sword or an axe, some armour, good health and, except deep underground, daylight; first those, or something that needs none of it");
        }
        return new Job.Script() {
            private int killed, trips;
            private boolean fought;
            private final Map<String, Integer> before = bag();
            private final Set<Integer> skip = new HashSet<>();
            private LivingEntity target;
            private String no;

            @Override
            Job next() {
                if (fought) {
                    fought = false;
                    if (Job.ok(last)) {
                        killed++;
                    } else if (Acts.me().getHealth() <= Settings.now.weak) {
                        return fail((killed > 0 ? "killed " + killed + "; " : "") + last.replace(FAILED, ""));
                    } else {
                        skip.add(target.getId());
                    }
                    return fallen(6);
                }
                if (killed >= count) {
                    return done("ok: killed " + killed + " " + kind + "; " + gained(before));
                }
                target = near(kind, 48).stream()
                        .filter(e -> !skip.contains(e.getId()))
                        .filter(e -> {
                            String r = Guard.spares(e);
                            no = r == null ? no : r;
                            return r == null;
                        })
                        .findFirst()
                        .orElse(null);
                if (target != null) {
                    fought = true;
                    return new Acts.Fight(target);
                }
                if (no != null && Guard.farmed(Acts.level(), here(), 0) != null && killed == 0) {
                    return fail("no " + kind + " that may be attacked: " + no);
                }
                return trips++ < 4
                        ? explore(null, 60)
                        : fail((killed > 0 ? "killed only " + killed + "; " : "") + "no " + kind + " found"
                                + (no == null ? "" : " that may be attacked: " + no));
            }

            @Override
            public String progress() {
                return "hunting " + kind + ", " + killed + "/" + count;
            }
        };
    }

    static List<LivingEntity> near(String kind, double radius) {
        String k = Things.clean(kind), one = k.endsWith("s") ? k.substring(0, k.length() - 1) : k;
        return Acts.level()
                .getEntitiesOfClass(
                        LivingEntity.class,
                        Acts.me().getBoundingBox().inflate(radius),
                        e -> e != Acts.me()
                                && e.isAlive()
                                && (Things.means(k, Things.id(e)) || Things.means(one, Things.id(e))))
                .stream()
                .sorted(Comparator.comparingDouble(e -> e.distanceToSqr(Acts.me())))
                .toList();
    }

    /** Everything needed to have so many of an item: from chests, from nature, from creatures, the furnace or the crafting table. */
    static final class Get extends Job.Script {
        private final String item;
        private final int count;
        private final Set<String> above;
        private final List<BlockPos> chests = new ArrayList<>();
        private int rounds, problems;
        private BlockPos open;
        private String why = "";
        private boolean asked;

        /** Wood of any tree will do for what this is needed for. */
        private boolean any;
        private Set<String> had;
        /** Only from the bag and from nature, not out of chests. */
        private final boolean own;
        /** Only from the bag and known chests: no digging or crafting. */
        boolean stored;
        /** Crafts and smelts as well, but only from the bag and known chests: it does not go out to dig or hunt. */
        boolean home;

        Get(String item, int count, Set<String> above) {
            this(item, count, above, false);
        }

        Get(String item, int count, Set<String> above, boolean own) {
            this.own = own;
            this.item = item;
            this.count = count;
            this.above = above;
        }

        private Job sub(String what, int n) {
            Set<String> path = new HashSet<>(above);
            path.add(item);
            Get g = new Get(what, n, path, own);
            g.home = home;
            g.any = any && item.matches(Recipes.WOOD) && what.matches(Recipes.WOOD) || flexible.contains(what);
            return g;
        }

        private final Set<String> flexible = new HashSet<>();

        private int have() {
            return Acts.have(item);
        }

        @Override
        Job next() {
            if (rounds == 0) {
                Recipes.wood = find(s -> s.is(net.minecraft.tags.BlockTags.OVERWORLD_NATURAL_LOGS), 48, 1).stream().findFirst().map(p -> Things.id(Acts.level().getBlockState(p)).replaceFirst("_log$", "")).orElse("");
            }
            if (open != null) {
                if (Job.ok(last)) {
                    Acts.handTime();
                    int n = Acts.shift(s -> Things.id(s).equals(item), count - have(), true);
                    Chests.note(open);
                    Acts.me().closeContainer();
                    Companion.log("took " + n + " " + item + " from the chest at " + Things.at(open));
                    chests.add(open);
                    open = null;
                    return Job.pause(Acts.handTime());
                }
                chests.add(open);
                open = null;
            } else if (rounds > 0 && !Job.ok(last)) {
                why = last.replace(FAILED, "");
                problems++;
                if (last.contains("this needs a crafting table") && !stored && !item.equals("crafting_table") && !above.contains("crafting_table") && Acts.have("crafting_table") == 0) {
                    return sub("crafting_table", 1); // there is one somewhere, but not here
                }
                if (last.contains("this needs a furnace") && !stored && !item.equals("furnace") && !above.contains("furnace") && Acts.have("furnace") == 0) {
                    return sub("furnace", 1);
                }
            }
            int missing = count - have();
            if (any) { // other wood has come into the bag: whoever needs it chooses again
                Set<String> wood = bag().keySet().stream().filter(i -> i.matches(Recipes.WOOD)).collect(java.util.stream.Collectors.toSet());
                if (had == null) {
                    had = wood;
                } else if (missing > 0 && !had.containsAll(wood)) {
                    return done("ok: other wood will do");
                }
            }
            if (missing <= 0) {
                return done("ok: have " + have() + " " + item);
            }
            if (!Recipes.exists(item)) {
                return fail("there is no item called " + item);
            }
            if (rounds++ > 30 || problems > 2) {
                return fail("have " + have() + " of " + count + " " + item + "; " + why);
            }
            for (var c : own ? List.<Map.Entry<BlockPos, Integer>>of() : Chests.with(item::equals)) {
                if (!chests.contains(c.getKey())
                        && c.getKey().closerThan(here(), 120)
                        && Chests.isChest(c.getKey())) {
                    open = c.getKey();
                    return Acts.open(open);
                }
            }
            if (!own && !asked && above.isEmpty()) { // before it goes out: perhaps it lies in a chest nobody has shown it
                asked = true;
                if (Settings.now.level <= 2 && Chests.unknown(here(), 32)) {
                    rounds--;
                    return Chests.look(here(), 32, true);
                }
            }
            if (stored) {
                return fail("have " + have() + " of " + count + " " + item + ", and no more in known chests");
            }
            Map<String, Integer> bag = bag();
            Map<String, Integer> stock =
                    stock(bag); // what lies in our chests counts too, for example hay bales for wheat
            Recipes.Way hand = Recipes.best(item, false, stock), oven = Recipes.best(item, true, stock);
            double byHand = hand == null || loops(hand) ? 1e9 : Recipes.price(hand, stock),
                    byOven = oven == null || loops(oven) ? 1e9 : Recipes.price(oven, stock);
            double raw = Recipes.DIGS.containsKey(item) || Recipes.DROPS.containsKey(item) ? Recipes.cost(item) : 1e9;
            if (Math.min(raw, Math.min(byHand, byOven)) >= 1e8) {
                return fail("I do not know how to get " + item);
            }
            if (home && raw <= byHand && raw <= byOven) {
                return fail("have " + have() + " of " + count + " " + item + ", and no more in known chests");
            }
            if (raw <= byHand && raw <= byOven) {
                if (!Recipes.DIGS.containsKey(item)) {
                    BlockPos out = Survival.away(); // never the animals of a farm
                    String prey = Recipes.DROPS.get(item).getFirst();
                    int n = Math.min(missing, 8);
                    boolean tame = near(prey, 48).stream().anyMatch(e -> !(e instanceof net.minecraft.world.entity.monster.Enemy)) || prey.matches("cow|pig|sheep|chicken|rabbit|mooshroom");
                    return out == null || !tame || near(prey, 48).stream().anyMatch(e -> Guard.spares(e) == null) ? hunt(prey, n) : Tools.then(Trail.travel(out, 8, false), () -> hunt(prey, n));
                }
                List<String> blocks = Recipes.DIGS.get(item);
                String block = blocks.getFirst();
                for (String b : blocks) {
                    if (!find(named(b), 32, 1).isEmpty()) {
                        block = b;
                        break;
                    }
                }
                BlockState s = BuiltInRegistries.BLOCK
                        .getValue(Identifier.parse(block))
                        .defaultBlockState();
                ItemStack stone = Recipes.stack("stone_pickaxe");
                if (stone.isCorrectToolForDrops(s) && stone.getDestroySpeed(s) > 1.5F && !above.contains("stone_pickaxe") && affords("stone_pickaxe")
                        && (missing >= 16 || !Acts.canHarvest(s))
                        && Acts.have(t -> Things.id(t).matches("(stone|copper|iron|diamond|netherite)_pickaxe") && t.getMaxDamage() - t.getDamageValue() > 3) == 0) {
                    return sub("stone_pickaxe", Acts.have("stone_pickaxe") + 1); // lasts twice as long as a wooden one, and is twice as quick
                }
                if (!Acts.canHarvest(s)) {
                    for (String tool : List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe", "diamond_pickaxe")) {
                        if (Recipes.stack(tool).isCorrectToolForDrops(s)) {
                            return above.contains(tool)
                                    ? fail("a " + tool + " is needed for " + item)
                                    : sub(tool, Acts.have(tool) + 1);
                        }
                    }
                }
                int each = item.matches("redstone|lapis_lazuli|clay_ball|melon_slice|raw_copper") ? 3 : 1;
                return mine(
                        any && item.endsWith("_log") ? "log" : block,
                        Math.max(
                                1,
                                Math.min(
                                        32,
                                        missing
                                                * (item.equals("flint") ? 8 : item.equals("wheat_seeds") ? 6 : 1)
                                                / each)),
                        5,
                        false);
            }
            Recipes.Way way = byHand <= byOven ? hand : oven;
            Map<String, Integer> need = Recipes.needs(way, way.furnace() ? missing : Math.min(missing, 64), stock);
            flexible.clear();
            need.keySet().stream().filter(i -> Recipes.anyWood(way, i)).forEach(flexible::add);
            // charcoal is made to have fuel, so nobody goes for coal first: some more of the wood burns for it
            boolean wooden = item.equals("charcoal") && bag.keySet().stream().noneMatch(f -> f.matches("coal|.*_planks|stick"));
            for (var e : need.entrySet()) {
                int n = e.getValue() + (wooden ? (missing * 2 + 4) / 5 : 0);
                if (bag.getOrDefault(e.getKey(), 0) < n) {
                    return sub(e.getKey(), n);
                }
            }
            if (way.furnace()) {
                String log = stock.keySet().stream().filter(i -> i.endsWith("_log")).findFirst().orElse(null);
                if (!wooden && log != null && stock.getOrDefault("coal", 0) + stock.getOrDefault("charcoal", 0) == 0 && bag.keySet().stream().noneMatch(f -> f.matches("coal|charcoal|.*_planks|stick"))
                        && Recipes.exists(log.replace("_log", "_planks"))) { // wood burns as well
                    return sub(log.replace("_log", "_planks"), Math.max(4, missing));
                }
                if (!wooden && bag.keySet().stream().noneMatch(f -> f.matches("coal|charcoal|.*_planks|stick"))) {
                    return sub("coal", 1 + missing / 8);
                }
                return smelt(item, missing);
            }
            return craft(item, Math.min(missing, 64)); // what the material above was counted for; the rest in the next turn
        }

        private Map<String, Integer> stock(Map<String, Integer> bag) {
            Map<String, Integer> all = new HashMap<>(bag);
            for (var c : own ? List.<Map.Entry<BlockPos, Integer>>of() : Chests.with(i -> !i.equals(item))) {
                if (c.getKey().closerThan(here(), 120) && Chests.seen(c.getKey()) != null) {
                    Chests.seen(c.getKey()).items.forEach((i, n) -> all.merge(i, n, Integer::sum));
                }
            }
            all.remove(item);
            return all;
        }

        private boolean loops(Recipes.Way w) {
            Map<String, Integer> bag = bag();
            return w.parts().stream()
                    .map(p -> Recipes.choose(p, bag))
                    .anyMatch(p -> p.equals(item) || above.contains(p) && bag.getOrDefault(p, 0) == 0);
        }

        @Override
        public String progress() {
            String deeper = super.progress();
            return "getting " + item + " " + have() + "/" + count + (deeper.isEmpty() ? "" : " > " + deeper);
        }
    }

    // ---- people and places

    static ServerPlayer player(String name) {
        return Companion.server.getPlayerList().getPlayers().stream()
                .filter(p -> p != Acts.me()
                        && Things.clean(p.getGameProfile().name()).equals(Things.clean(name)) && Bond.knows(Multa.cur, p))
                .findFirst()
                .orElse(null);
    }

    /** Stays close to a player for some time, or until it gets a new message. */
    static Job follow(String name, int seconds) {
        return new Job() {
            private int time;
            private Acts.Walk walk;
            private int lost;
            private BlockPos aimed;
            /** 0: has not seen them here, 1: has, 2: they went through a portal and it goes after them. */
            private int portal, through;

            private BlockPos left, gate;

            @Override
            public String tick() {
                ServerPlayer p = player(name);
                if (p != null && p.level() != Acts.level() && portal != 0 && through++ < 600) { // through the same portal
                    if (portal == 1) {
                        portal = 2;
                        if (walk != null) {
                            walk.cancel();
                        }
                        BlockPos near = find(s -> Things.id(s).matches("nether_portal|end_portal"), 32, 200).stream()
                                .filter(b -> b.closerThan(left, 8))
                                .min(java.util.Comparator.comparingDouble(b -> b.distSqr(left)))
                                .orElse(null);
                        gate = near;
                        walk = near == null ? null : new Acts.Walk(b -> b.distSqr(near) <= 2.1, b -> Acts.Walk.flat(b, near), false, "the portal");
                    }
                    if (gate != null) {
                        if (walk != null) {
                            String r = walk.tick();
                            walk = r == null ? walk : null;
                            gate = r == null || Job.ok(r) ? gate : null;
                        } else {
                            Vec3 to = Vec3.atBottomCenterOf(gate);
                            boolean in = Math.hypot(to.x - Acts.me().getX(), to.z - Acts.me().getZ()) < 0.25;
                            Acts.face(to.add(0, 1.5, 0));
                            Acts.me().zza = in ? 0 : 0.5F;
                        }
                        return null;
                    }
                }
                if (p == null || p.level() != Acts.level()) {
                    Acts.still();
                    return FAILED + (p == null ? name + " is not on the server" : name + " is in another dimension");
                }
                left = p.blockPosition();
                through = 0;
                if (portal == 2) {
                    walk = null;
                }
                portal = 1;
                if (time++ > seconds * 20 && seconds > 0) {
                    cancel();
                    return "ok: followed " + name + " for " + seconds + " seconds";
                }
                if (walk == null && p.distanceTo(Acts.me()) < 3.5) {
                    Acts.still();
                    Acts.face(p.getEyePosition());
                    return null;
                }
                if (walk == null || aimed.distSqr(p.blockPosition()) > (walk.busy() ? 100 : 9)) {
                    if (walk != null) {
                        walk.cancel();
                    }
                    aimed = p.blockPosition();
                    walk = Acts.Walk.near(aimed, 2.5, false);
                    walk.adapts = p.onGround() && !p.getAbilities().flying; // not up into the air after somebody who flies
                }
                String r = walk.tick();
                if (r != null) {
                    walk = null;
                    lost = Job.ok(r) ? 0 : lost + 1;
                    if (lost >= 2 && p.distanceTo(Acts.me()) > 6 && p.onGround()) {
                        lost = 0;
                        Multa.cur.brain.event(
                                "You follow or guard " + name + ", who is at " + Things.at(p.blockPosition())
                                        + ", but there is no way for you any more. Get yourself out with the map: dig or place single blocks, then the order goes on by itself. If only protected blocks are in the way, ask whether you may dig them.\n"
                                        + Tools.map(),
                                name + ", I cannot get to you from here (" + Things.at(here()) + "). Something that I may not dig is in the way.");
                    }
                }
                return null;
            }

            @Override
            public void cancel() {
                if (walk != null) {
                    walk.cancel();
                }
                Acts.still();
            }

            @Override
            public String progress() {
                return "following " + name;
            }
        };
    }

    static Job deliver(Predicate<ItemStack> what, int count, String name) {
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                ServerPlayer p = player(name);
                if (p == null || p.level() != Acts.level()) {
                    return fail(name + " is not here");
                }
                if (step++ == 0) {
                    return Acts.have(what) == 0
                            ? fail("nothing like that in the bag")
                            : Acts.Walk.near(p.blockPosition(), 2.5, false).anyhow();
                }
                if (p.distanceTo(Acts.me()) > 5 && step < 8) {
                    return Acts.Walk.near(p.blockPosition(), 2.5, false).anyhow();
                }
                if (p.distanceTo(Acts.me()) > 5) {
                    return fail("could not catch up with " + name);
                }
                Acts.face(p.position()); // to the feet: thrown at the face it flies past
                return done("ok: gave " + drop(what, count) + " to " + name);
            }

            @Override
            public String progress() {
                return "bringing something to " + name;
            }
        };
    }

    /** Throws items in front of it; returns what. */
    static String drop(Predicate<ItemStack> what, int count) {
        Map<String, Integer> out = new HashMap<>();
        for (int i = 0; i < 36 && count > 0; i++) {
            ItemStack s = Acts.me().getInventory().getItem(i);
            if (!s.isEmpty() && what.test(s)) {
                ItemStack part = Acts.me().getInventory().removeItem(i, Math.min(count, s.getCount()));
                count -= part.getCount();
                out.merge(Things.id(part), part.getCount(), Integer::sum);
                Game.drop(Acts.me(), part);
            }
        }
        return Things.list(out);
    }

    // ---- land and animals

    static boolean ripe(BlockState s) {
        return s.getBlock() instanceof CropBlock c && c.isMaxAge(s)
                || s.getBlock() instanceof NetherWartBlock && s.getValue(NetherWartBlock.AGE) == 3;
    }

    /** Is there something to harvest here that grows again by itself? */
    static boolean ready(BlockPos p, BlockState s) {
        String id = Things.id(s);
        return switch (id) {
            case "sugar_cane", "cactus", "bamboo" -> // the second block from the ground; what is above falls with it
                Things.id(Route.state(Acts.level(), p.below())).equals(id)
                        && !Things.id(Route.state(Acts.level(), p.below(2))).equals(id);
            case "pumpkin", "melon" -> // only the fruit of a stem
                Direction.Plane.HORIZONTAL.stream().anyMatch(d -> {
                    BlockState stem = Route.state(Acts.level(), p.relative(d));
                    return Things.id(stem).equals("attached_" + id + "_stem")
                            && stem.getValue(BlockStateProperties.HORIZONTAL_FACING) == d.getOpposite();
                });
            case "sweet_berry_bush" -> s.getValue(BlockStateProperties.AGE_3) >= 2;
            case "cocoa" -> s.getValue(BlockStateProperties.AGE_2) == 2;
            case "cave_vines", "cave_vines_plant" -> s.getValue(BlockStateProperties.BERRIES);
            default -> ripe(s);
        };
    }

    /** Plants that are cut or picked instead of right-clicked. */
    private static final Set<String> CUT = Set.of("sugar_cane", "cactus", "bamboo", "pumpkin", "melon");

    /** What people call a crop, as the beginning of the block's name. */
    private static String plant(String crop) {
        return switch (crop.replaceAll("s$", "")) {
            case "", "all", "everything", "crop" -> "";
            case "sugarcane", "cane", "sugar_cane", "reed" -> "sugar_cane";
            case "cacti", "cactu", "cactuse" -> "cactus";
            case "berrie", "berry", "sweet_berrie", "sweet_berry" -> "sweet_berry_bush";
            case "glow_berrie", "glow_berry" -> "cave_vines";
            case "cocoa_bean", "cocoa" -> "cocoa";
            case "watermelon" -> "melon";
            default -> crop.replaceAll("(es|s)$", "");
        };
    }

    /** Could this plant live there, as things are now? */
    private static boolean lives(String item, BlockPos p) {
        return Recipes.stack(item).getItem() instanceof BlockItem b
                && Route.state(Acts.level(), p).isAir()
                && !Things.id(Route.state(Acts.level(), p.below())).equals(item)
                && b.getBlock().defaultBlockState().canSurvive(Acts.level(), p)
                && !(item.endsWith("_sapling")
                        && BlockPos.betweenClosedStream(p.offset(-2, 0, -2), p.offset(2, 1, 2))
                                .anyMatch(q -> !Acts.level().getBlockState(q).canBeReplaced()));
    }

    /** All free places for a plant around it, nearest first. */
    static List<BlockPos> room(String item, int radius) {
        BlockPos me = here();
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(me.offset(-radius, -6, -radius), me.offset(radius, 6, radius))) {
            if (Route.state(Acts.level(), p).isAir()
                    && !Route.state(Acts.level(), p.below()).isAir()
                    && lives(item, p)) {
                out.add(p.immutable());
            }
        }
        out.sort(Comparator.comparingDouble(p -> p.distSqr(me)));
        return out;
    }

    /** Sets plants or seeds wherever they can live, and goes on from there, for example along a shore, until all are set. */
    static Job plant(String item, int count, int radius) {
        return new Job.Script() {
            private List<BlockPos> spots;
            private final Set<BlockPos> bad = new HashSet<>();
            private BlockPos at;
            private int set, fresh, lost;

            private String rest() {
                long left = room(item, radius).stream().filter(p -> !bad.contains(p)).count();
                return "; " + (left == 0 ? "no" : "" + left) + " more free places within " + radius + " blocks"
                        + (bad.isEmpty() ? "" : ", and " + bad.size() + " that I cannot reach") + "; " + Acts.have(item)
                        + " left in the bag";
            }

            @Override
            Job next() {
                if (at != null) {
                    BlockPos p = at;
                    at = null;
                    if (Job.ok(last) && lives(item, p) && Job.ok(Acts.place(p, s -> Things.id(s).equals(item)))) {
                        set++;
                        fresh++;
                        lost = 0;
                        return Job.pause(4);
                    }
                    bad.add(p);
                    lost++;
                }
                if (set == 0 && Acts.have(item) == 0) {
                    return fail("no " + item + " in the bag");
                }
                if (set >= count || Acts.have(item) == 0 || lost > 15) {
                    return set > 0 ? done("ok: planted " + set + " " + item + rest()) : fail("could not reach any place for " + item + rest());
                }
                if (spots == null) {
                    spots = new ArrayList<>(room(item, radius));
                    spots.removeIf(bad::contains);
                    fresh = 0;
                }
                BlockPos me = here();
                BlockPos p = spots.stream()
                        .min(Comparator.comparingDouble(q -> q.distSqr(me)))
                        .orElse(null);
                if (p == null) {
                    if (fresh > 0) { // it has moved on meanwhile, so look around again
                        spots = null;
                        return Job.pause(1);
                    }
                    return set > 0
                            ? done("ok: planted " + set + " " + item + rest())
                            : fail("there is no place within " + radius + " blocks where " + item
                                    + " can live and that I can reach"
                                    + (item.equals("sugar_cane")
                                            ? "; it needs grass, dirt or sand with water directly beside that block"
                                            : ""));
                }
                spots.remove(p);
                if (!lives(item, p)) {
                    return Job.pause(0);
                }
                at = p;
                return new Acts.Walk(
                        q -> q.distSqr(p) <= 12 && !q.equals(p) && !q.above().equals(p) && Acts.placeable(p, q),
                        q -> Acts.Walk.flat(q, p),
                        false,
                        Things.at(p));
            }

            @Override
            public String progress() {
                return "planting " + item + ", " + set + "/" + count;
            }
        };
    }

    /** Harvests ripe crops with a right click, which leaves the plant in the ground; elsewhere it digs and plants again. */
    static Job farm(String wish, int radius) {
        String crop = plant(wish);
        return new Job.Script() {
            private final Set<BlockPos> bad = new HashSet<>();
            private BlockPos at;
            private int step, done, lost, swept;
            private String seed, why = "";

            @Override
            Job next() {
                switch (step) {
                    case 1 -> {
                        if (!Job.ok(last)) {
                            find(s -> true, 6, 100000).stream()
                                    .filter(p -> p.closerThan(at, 5) && ready(p, Acts.level().getBlockState(p)))
                                    .forEach(bad::add);
                            why = last;
                            step = 0;
                            return ++lost > 3
                                    ? done > 0
                                            ? done("ok: harvested " + done + " plants; the others cannot be reached")
                                            : fail("cannot get to the plants: " + last.replace(FAILED, ""))
                                    : Job.pause(1);
                        }
                        lost = 0;
                        String kind = Things.id(Acts.level().getBlockState(at));
                        if (CUT.contains(kind)) {
                            step = 5;
                            return Guard.harvest(at, new Acts.Dig(at, false));
                        }
                        seed = kind.equals("wheat")
                                ? "wheat_seeds"
                                : kind.equals("carrots")
                                        ? "carrot"
                                        : kind.equals("potatoes")
                                                ? "potato"
                                                : kind.equals("beetroots")
                                                        ? "beetroot_seeds"
                                                        : kind.equals("cocoa") ? "cocoa_beans" : kind;
                        Acts.hold(s -> !(s.getItem() instanceof BlockItem)
                                && !Things.id(s).equals("bone_meal"));
                        Guard.harvesting = true;
                        try {
                            Acts.use(at);
                        } finally {
                            Guard.harvesting = false;
                        }
                        step = 2;
                        return Job.pause(3);
                    }
                    case 2 -> {
                        if (!ready(at, Acts.level().getBlockState(at))) {
                            done++;
                            step = 0;
                            Multa.cur.loot.watch(new AABB(at).inflate(1));
                            return done % 8 == 0 ? fallen(6) : Job.pause(1);
                        }
                        if (Things.id(Acts.level().getBlockState(at)).matches("sweet_berry_bush|cave_vines.*")) {
                            step = 0;
                            bad.add(at); // never dug up: only the berries are taken
                            return Job.pause(1);
                        }
                        step = 3;
                        return Guard.harvest(at, new Acts.Dig(at, false));
                    }
                    case 5 -> {
                        step = 0;
                        if (!Job.ok(last)) {
                            bad.add(at);
                            why = last;
                            return Job.pause(1);
                        }
                        done++;
                        Multa.cur.loot.watch(new AABB(at).inflate(0.7).expandTowards(0, 3, 0));
                        return done % 8 == 0 ? fallen(6) : Job.pause(1);
                    }
                    case 3 -> {
                        step = 0;
                        if (!Job.ok(last)) {
                            bad.add(at);
                            why = last;
                            return Job.pause(1);
                        }
                        done++;
                        Multa.cur.loot.watch(new AABB(at).inflate(0.7));
                        step = 4;
                        return Acts.have(seed) > 0 ? Job.pause(1) : Acts.gather(6);
                    }
                    case 4 -> {
                        Acts.place(at, s -> Things.id(s).equals(seed));
                        step = 0;
                        return Job.pause(2);
                    }
                    default -> {
                        at = find(
                                        s -> (ripe(s) || CUT.contains(Things.id(s))
                                                        || Things.id(s).matches("sweet_berry_bush|cocoa|cave_vines.*"))
                                                && Things.id(s).startsWith(crop),
                                        radius,
                                        5000)
                                .stream()
                                .filter(p -> !bad.contains(p) && ready(p, Acts.level().getBlockState(p)))
                                .findFirst()
                                .orElse(null);
                        if (at == null) {
                            if (done > 0 && step == 0) {
                                step = 9;
                                return fallen(8);
                            }
                            return done > 0
                                    ? done("ok: harvested " + done + " plants; they grow again")
                                    : fail(
                                            bad.isEmpty()
                                                    ? "nothing ripe" + (crop.isEmpty() ? "" : " of " + crop) + " within " + radius + " blocks"
                                                    : "there are ripe crops, for example at "
                                                            + Things.at(bad.iterator()
                                                                    .next()) + ", but I cannot get to them: "
                                                            + why.replace(FAILED, "")
                                                            + ". The field may be closed off; a player could open it or leave a gate");
                        }
                        // the next one is somewhere else, or something lies behind: first that
                        if (done > swept && (Multa.cur.loot.behind(5) || !at.closerThan(here(), 6) && Multa.cur.loot.lies(8))) {
                            swept = done;
                            return fallen(6);
                        }
                        step = 1;
                        return Acts.reach(at, false);
                    }
                }
            }

            @Override
            public String progress() {
                return "harvesting, " + done + " plants";
            }
        };
    }

    /** The same item on one creature after the other. */
    static Job useOn(String kind, String item, int count) {
        return new Job.Script() {
            private final Set<Integer> done = new HashSet<>();
            private final Map<String, Integer> before = bag();
            private LivingEntity at;
            private int used;

            private boolean fits(LivingEntity e) {
                return !(e instanceof net.minecraft.world.entity.player.Player)
                        && !done.contains(e.getId())
                        && (!item.equals("shears") || !(e instanceof net.minecraft.world.entity.Shearable s) || s.readyForShearing())
                        && (!item.equals("bucket") || !e.isBaby());
            }

            @Override
            Job next() {
                if (at != null) {
                    LivingEntity e = at;
                    at = null;
                    done.add(e.getId());
                    if (Job.ok(last) && Acts.touches(e) && Acts.hold(s -> Things.id(s).equals(item))) {
                        var middle = e.getBoundingBox().getCenter();
                        Acts.face(middle);
                        boolean ok = Acts.me().interactOn(e, InteractionHand.MAIN_HAND, middle).consumesAction();
                        Acts.swing();
                        used += ok ? 1 : 0;
                        return ok && item.equals("shears") ? Acts.gather(6) : Job.pause(6);
                    }
                    return Job.pause(1);
                }
                if (used == 0 && Acts.slot(s -> Things.id(s).equals(item)) < 0) {
                    return fail("no " + item + " in the bag");
                }
                List<LivingEntity> all = near(kind, 24);
                at = count > 0 && used >= count || Acts.slot(s -> Things.id(s).equals(item)) < 0
                        ? null
                        : all.stream().filter(this::fits).findFirst().orElse(null);
                if (at == null) {
                    Map<String, Integer> got = bag();
                    before.forEach((i, n) -> got.computeIfPresent(i, (k, m) -> m > n ? m - n : null));
                    return used > 0
                            ? done("ok: used " + item + " on " + used + " " + kind + (got.isEmpty() ? "" : "; you got " + Things.list(got)))
                            : fail(all.isEmpty() ? "no " + kind + " within 24 blocks" : item + " did nothing on the " + kind + " here (sheep need time until their wool is back, only cows give milk)");
                }
                return Acts.Walk.to(at);
            }

            @Override
            public String progress() {
                return "using " + item + " on " + kind + ", " + used + " done";
            }
        };
    }

    static Job enchant(String item, int most) {
        return new Job.Script() {
            private int step;
            private BlockPos table;

            private String back(String why) {
                if (Acts.me().containerMenu instanceof net.minecraft.world.inventory.EnchantmentMenu) {
                    Acts.click(0, 0, ContainerInput.QUICK_MOVE);
                    Acts.click(1, 0, ContainerInput.QUICK_MOVE);
                }
                Acts.me().closeContainer();
                return why;
            }

            @Override
            Job next() {
                switch (step++) {
                    case 0 -> {
                        ItemStack s = Acts.me().getInventory().getNonEquipmentItems().stream().filter(i -> Things.id(i).equals(item)).findFirst().orElse(ItemStack.EMPTY);
                        if (s.isEmpty()) {
                            return fail("no " + item + " in the bag");
                        }
                        if (!s.isEnchantable()) {
                            return fail(s.isEnchanted() ? "the " + item + " is enchanted already" : item + " cannot be enchanted");
                        }
                        table = find(b -> Things.id(b).equals("enchanting_table"), 24, 1).stream().findFirst().orElse(null);
                        if (table == null) {
                            return fail("no enchanting table within 24 blocks");
                        }
                        if (Acts.me().experienceLevel < 1) {
                            return fail("you have no experience levels; killing monsters, mining ores and smelting bring some");
                        }
                        if (Acts.have("lapis_lazuli") >= 3) {
                            return Job.pause(1);
                        }
                        Get g = new Get("lapis_lazuli", 3, Set.of());
                        g.stored = true;
                        return g;
                    }
                    case 1 -> {
                        return Acts.have("lapis_lazuli") < 1 ? fail("no lapis lazuli in the bag or in known chests") : Acts.open(table);
                    }
                    case 2 -> {
                        if (!(Acts.me().containerMenu instanceof net.minecraft.world.inventory.EnchantmentMenu menu)) {
                            return fail("the enchanting table did not open: " + last);
                        }
                        for (String what : List.of(item, "lapis_lazuli")) {
                            for (int i = 2; i < menu.slots.size(); i++) {
                                if (Things.id(menu.getSlot(i).getItem()).equals(what)) {
                                    Acts.click(i, 0, ContainerInput.QUICK_MOVE);
                                    break;
                                }
                            }
                        }
                        return Job.pause(12);
                    }
                    case 3 -> {
                        if (!(Acts.me().containerMenu instanceof net.minecraft.world.inventory.EnchantmentMenu menu)) {
                            return fail("the enchanting table closed");
                        }
                        int had = Acts.me().experienceLevel;
                        for (int c = most - 1; c >= 0; c--) {
                            if (menu.costs[c] > 0 && had >= menu.costs[c] && menu.getSlot(1).getItem().getCount() > c && menu.clickMenuButton(Acts.me(), c)) {
                                String r = Tools.describe(menu.getSlot(0).getItem());
                                return done(back("ok: " + r + "; it cost " + (had - Acts.me().experienceLevel) + " levels, you have " + Acts.me().experienceLevel + " left"));
                            }
                        }
                        return fail(back("not possible: the choices cost " + menu.costs[0] + ", " + menu.costs[1] + " and " + menu.costs[2]
                                + " levels (0 means there is none; bookshelves around the table give better ones), and you have " + had));
                    }
                    default -> {
                        return fail("could not enchant it");
                    }
                }
            }

            @Override
            public void cancel() {
                super.cancel();
                back("");
            }

            @Override
            public String progress() {
                return "enchanting " + item;
            }
        };
    }

    static Job brew(List<String> wish, int count) {
        List<String> parts = wish.stream().map(Things::clean).filter(s -> !s.isEmpty()).toList();
        return new Job.Script() {
            private final List<String> fetch = new ArrayList<>();
            private BlockPos stand, water;
            private int step, part, wait, bottles, tries;

            private int potions() {
                return Acts.have("potion");
            }

            /** One piece from the bag into a slot of the stand. */
            private boolean put(net.minecraft.world.inventory.AbstractContainerMenu menu, String what, int to) {
                for (int i = 5; i < menu.slots.size(); i++) {
                    if (Things.id(menu.getSlot(i).getItem()).equals(what)) {
                        Acts.click(i, 0, ContainerInput.PICKUP);
                        Acts.click(to, 1, ContainerInput.PICKUP);
                        Acts.click(i, 0, ContainerInput.PICKUP);
                        return Things.id(menu.getSlot(to).getItem()).equals(what);
                    }
                }
                return false;
            }

            private String out() {
                var menu = Acts.me().containerMenu;
                List<String> got = new ArrayList<>();
                if (menu instanceof net.minecraft.world.inventory.BrewingStandMenu) {
                    for (int i = 0; i < 4; i++) {
                        ItemStack s = menu.getSlot(i).getItem();
                        if (!s.isEmpty()) {
                            if (i < 3) {
                                got.add(s.getHoverName().getString());
                            }
                            Acts.click(i, 0, ContainerInput.QUICK_MOVE);
                        }
                    }
                }
                Acts.me().closeContainer();
                return got.isEmpty() ? "nothing" : got.size() + " " + String.join(", ", new java.util.TreeSet<>(got));
            }

            @Override
            Job next() {
                if (step == 0) {
                    if (parts.isEmpty()) {
                        return fail("name the ingredients in order");
                    }
                    stand = find(b -> Things.id(b).equals("brewing_stand"), 24, 1).stream().findFirst().orElse(null);
                    if (stand == null) {
                        return fail("no brewing stand within 24 blocks");
                    }
                    fetch.addAll(parts);
                    fetch.add("blaze_powder");
                    step = 1;
                }
                if (step == 1) { // from the chests
                    while (part < fetch.size()) {
                        String what = fetch.get(part++);
                        int need = java.util.Collections.frequency(fetch, what);
                        if (Acts.have(what) < need) {
                            Get g = new Get(what, need, Set.of());
                            g.stored = true;
                            return g;
                        }
                    }
                    for (String what : parts) {
                        if (Acts.have(what) == 0) {
                            return fail("no " + what + " in the bag or in known chests");
                        }
                    }
                    step = 2;
                    if (potions() + Acts.have("glass_bottle") < count) {
                        Get g = new Get("glass_bottle", count - potions(), Set.of());
                        g.stored = true;
                        return g;
                    }
                }
                if (step == 2) { // water into the bottles
                    if (potions() < count && Acts.have("glass_bottle") > 0 && tries++ < 12) {
                        if (water == null) {
                            water = find(s -> Things.id(s).equals("water") && s.getFluidState().isSource(), 32, 4000).stream()
                                    .filter(p -> Acts.level().getBlockState(p.above()).isAir())
                                    .findFirst()
                                    .orElse(null);
                            if (water == null) {
                                return potions() > 0 ? skip() : fail("no water within 32 blocks to fill the bottles");
                            }
                            return Acts.Walk.near(water, 2, false);
                        }
                        Acts.hold(s -> Things.id(s).equals("glass_bottle"));
                        Acts.face(net.minecraft.world.phys.Vec3.atCenterOf(water).add(0, 0.3, 0));
                        Acts.me().gameMode.useItem(Acts.me(), Acts.level(), Acts.me().getMainHandItem(), InteractionHand.MAIN_HAND);
                        return Job.pause(5);
                    }
                    if (potions() == 0) {
                        return fail(Acts.have("glass_bottle") == 0 ? "no glass bottles or potions in the bag or in known chests" : "could not fill the bottles at the water");
                    }
                    step = 3;
                    return Acts.open(stand);
                }
                if (step == 3) {
                    if (!(Acts.me().containerMenu instanceof net.minecraft.world.inventory.BrewingStandMenu menu)) {
                        return fail("the brewing stand did not open: " + last);
                    }
                    for (int i = 0; i < 4; i++) { // what lies in it from before
                        if (menu.getSlot(i).hasItem()) {
                            Acts.click(i, 0, ContainerInput.QUICK_MOVE);
                        }
                    }
                    for (int i = 0; i < count; i++) {
                        bottles += put(menu, "potion", i) ? 1 : 0;
                    }
                    if (menu.getFuel() == 0 && !menu.getSlot(4).hasItem() && !put(menu, "blaze_powder", 4)) {
                        return fail("no blaze powder as fuel for the stand; you took back " + out());
                    }
                    part = 0;
                    step = 4;
                }
                if (!(Acts.me().containerMenu instanceof net.minecraft.world.inventory.BrewingStandMenu menu)) {
                    return fail("the brewing stand was closed while it was brewing");
                }
                if (wait > 0) {
                    boolean busy = menu.getBrewingTicks() > 0;
                    if (busy && wait++ < 60 || !busy && menu.getSlot(3).hasItem() && wait++ < 4) {
                        return Job.pause(10);
                    }
                    if (menu.getSlot(3).hasItem()) {
                        return fail(parts.get(part - 1) + " does nothing with these bottles; you have " + out());
                    }
                    wait = 0;
                }
                if (part == parts.size()) {
                    return done("ok: brewed " + out());
                }
                if (!put(menu, parts.get(part++), 3)) {
                    return fail(parts.get(part - 1) + " cannot go into a brewing stand; you have " + out());
                }
                wait = 1;
                return Job.pause(10);
            }

            private Job skip() {
                tries = 99;
                return Job.pause(1);
            }

            @Override
            public String progress() {
                return "brewing" + (step < 4 ? ", getting things ready" : ", step " + part + " of " + parts.size());
            }
        };
    }

    static Job light(int radius, int most) {
        return new Job.Script() {
            private final Set<BlockPos> bad = new HashSet<>();
            private final BlockPos middle = here();
            private BlockPos at;
            private int set, rows;
            private boolean made;
            private String why = "";

            private boolean dark(BlockPos p) {
                return !bad.contains(p)
                        && Acts.level().getBrightness(net.minecraft.world.level.LightLayer.BLOCK, p) == 0
                        && Acts.level().getBlockState(p).isAir()
                        && Acts.level().getBlockState(p.above()).isAir()
                        && Acts.level().getBlockState(p.below()).isFaceSturdy(Acts.level(), p.below(), Direction.UP)
                        && !Things.id(Acts.level().getBlockState(p.below())).matches("farmland|.*_bed|.*chest|barrel|.*furnace|.*path");
            }

            @Override
            Job next() {
                if (at != null) {
                    String r = Job.ok(last) ? Acts.place(at, s -> Things.id(s).equals("torch")) : last;
                    if (Job.ok(r)) {
                        set++;
                        rows = 0;
                    } else {
                        why = r.replace(FAILED, "");
                        BlockPos lost = at;
                        BlockPos.betweenClosed(lost.offset(-3, -1, -3), lost.offset(3, 1, 3)).forEach(p -> bad.add(p.immutable()));
                        rows++;
                    }
                    at = null;
                    return Job.pause(6);
                }
                BlockPos best = null;
                double least = Double.MAX_VALUE;
                if (set < most && rows < 12) {
                    for (BlockPos p : BlockPos.betweenClosed(middle.offset(-radius, -5, -radius), middle.offset(radius, 5, radius))) {
                        double d = p.distSqr(here());
                        if (d < least && dark(p)) {
                            least = d;
                            best = p.immutable();
                        }
                    }
                }
                if (best == null) {
                    return set > 0
                            ? done("ok: set " + set + " torches" + (rows >= 12 || !bad.isEmpty() ? "; some dark spots cannot be reached" : set >= most ? "" : "; no dark spot is left within " + radius + " blocks"))
                            : bad.isEmpty() ? done("ok: it is light everywhere already within " + radius + " blocks") : fail("could not set any: " + why);
                }
                if (Acts.have("torch") == 0) {
                    if (made || Acts.have("coal") + Acts.have("charcoal") == 0) {
                        return set > 0 ? done("ok: set " + set + " torches, then there were no more; it is still dark at " + Things.at(best))
                                : fail("no torches in the bag, and nothing to make them from (coal or charcoal and sticks)");
                    }
                    made = true;
                    return make("torch", 0);
                }
                made = false;
                at = best;
                return Acts.reach(best, false);
            }

            @Override
            public String progress() {
                return "lighting up, " + set + " torches set";
            }
        };
    }

    static Job breed(String kind, int pairs) {
        return new Job.Script() {
            private int fed;
            private Animal at;
            private final Set<Integer> bad = new HashSet<>();

            @Override
            Job next() {
                if (at != null) {
                    Animal a = at;
                    at = null;
                    if (Job.ok(last) && Acts.touches(a) && a.canFallInLove() && Acts.hold(a::isFood)) {
                        Acts.face(a.getBoundingBox().getCenter());
                        Acts.me()
                                .interactOn(
                                        a,
                                        InteractionHand.MAIN_HAND,
                                        a.getBoundingBox().getCenter());
                        Acts.swing();
                        fed += a.isInLove() ? 1 : 0;
                    }
                    bad.add(a.getId());
                    return Job.pause(8);
                }
                List<LivingEntity> all = near(kind, 24);
                at = fed >= pairs * 2
                        ? null
                        : (Animal) all.stream()
                                .filter(e -> e instanceof Animal a
                                        && !a.isBaby()
                                        && a.getAge() == 0
                                        && a.canFallInLove()
                                        && !bad.contains(a.getId()))
                                .findFirst()
                                .orElse(null);
                if (at == null) {
                    return fed >= 2
                            ? done("ok: fed " + fed + " " + kind + ", so " + fed / 2 + " young ones")
                            : fail(
                                    all.isEmpty()
                                            ? "no " + kind + " within 24 blocks"
                                            : "fewer than two grown " + kind + " are ready");
                }
                if (Acts.slot(at::isFood) < 0) {
                    return fail("no food for " + kind + " in the bag");
                }
                return Acts.Walk.to(at);
            }
        };
    }

    static Job fish(int count) {
        return new Job.Script() {
            private int caught, time;
            private boolean out, bites;

            @Override
            Job next() {
                if (time == 0) {
                    if (!Acts.hold(s -> Things.id(s).equals("fishing_rod"))) {
                        return fail("no fishing rod in the bag");
                    }
                    waters = find(
                                    s -> Things.id(s).equals("water")
                                            && s.getFluidState().isSource(),
                                    32,
                                    20000)
                            .stream()
                            .filter(p -> Acts.level().getBlockState(p.above()).isAir()
                                    && BlockPos.betweenClosedStream(p.offset(-1, 0, -1), p.offset(1, 0, 1))
                                            .allMatch(q -> Acts.level()
                                                    .getFluidState(q)
                                                    .is(FluidTags.WATER)))
                            .limit(60)
                            .toList();
                    if (waters.isEmpty()) {
                        return fail("no open water within 32 blocks");
                    }
                    time = 1;
                    return new Acts.Walk(
                            p -> !Route.wet(Acts.level(), p)
                                    && waters.stream().anyMatch(w -> w.distSqr(p) <= 25 && w.getY() <= p.getY()),
                            p -> waters.stream()
                                    .mapToDouble(w -> Acts.Walk.flat(p, w))
                                    .min()
                                    .orElse(0),
                            false,
                            "the water");
                }
                if (time == 1) {
                    if (!Job.ok(last)) {
                        return fail(last);
                    }
                    BlockPos w = waters.stream()
                            .filter(q -> q.getY() <= here().getY())
                            .min(Comparator.comparingDouble(q -> Math.abs(q.distSqr(here()) - 16)))
                            .orElse(waters.getFirst());
                    aim = Vec3.atCenterOf(w).add(0, 0.4, 0);
                }
                if (time++ > 12000 || caught >= count && !out) {
                    return caught > 0 ? done("ok: caught " + caught + " things") : fail("nothing was biting");
                }
                var hook = Acts.me().fishing;
                if (hook == null) {
                    if (!Acts.hold(s -> Things.id(s).equals("fishing_rod"))) {
                        return fail("the fishing rod broke; caught " + caught);
                    }
                    Acts.face(aim.add(0, 1.2, 0));
                    cast();
                    out = true;
                    return Job.pause(30);
                }
                if (((FishingHookAccess) hook).multa$nibble() > 0) {
                    if (!bites) {
                        bites = true;
                        return Job.pause(5);
                    }
                    bites = false;
                    cast();
                    caught++;
                    out = false;
                    return Job.pause(25);
                }
                return Job.pause(2);
            }

            private Vec3 aim;
            private List<BlockPos> waters;

            private void cast() {
                Acts.me()
                        .gameMode
                        .useItem(Acts.me(), Acts.level(), Acts.me().getMainHandItem(), InteractionHand.MAIN_HAND);
                Acts.swing();
            }

            @Override
            public String progress() {
                return "fishing, " + caught + "/" + count;
            }
        };
    }

    static Job sleep() {
        return sleep(null);
    }

    /** In the bed nearest to there, or to itself; in its own life rather in one it has put up itself. */
    static Job sleep(BlockPos near) {
        return sleep(near, false);
    }

    /** Exactly: in this bed and no other. */
    static Job sleep(BlockPos near, boolean exactly) {
        BlockPos middle = near == null ? here() : near;
        return new Job.Script() {
            private int step;
            private BlockPos bed;

            @Override
            Job next() {
                if (step == 0) {
                    if (!Guard.dimension(Acts.level()).equals("minecraft:overworld")) {
                        return fail("beds explode in this dimension");
                    }
                    if (near != null && !here().closerThan(near, 24)) {
                        step = -1;
                        return Trail.travel(near, 4, false);
                    }
                }
                if (step <= 0) {
                    bed = exactly ? near : find(s -> s.getBlock() instanceof BedBlock && !s.getValue(BedBlock.OCCUPIED), 48, 200).stream()
                            .min(java.util.Comparator.comparingDouble(b -> b.distSqr(middle) + (Life.active() && !Guard.own(Acts.level(), b) ? 1e6 : 0)))
                            .orElse(null);
                    if (bed == null) {
                        return fail("no free bed within 48 blocks" + (near == null ? "" : " of " + Things.at(near)));
                    }
                    step = 1;
                    return exactly ? Acts.Walk.near(bed, 2, false).anyhow() : Acts.Walk.near(bed, 2, false); // from further away the game says no
                }
                if (step == 1) {
                    if (!Job.ok(last)) {
                        return fail(last);
                    }
                    step = 2;
                    if (!Guard.dimension(Acts.level()).equals("minecraft:overworld")) {
                        return fail("beds explode in this dimension");
                    }
                    Acts.use(bed);
                    var point = Acts.me().getRespawnConfig();
                    if (point == null || !point.respawnData().pos().closerThan(bed, 2)) {
                        return fail("this bed cannot be used: something stands on it or in the way");
                    }
                    if (!Acts.me().isSleeping()) {
                        return done(
                                "ok: the bed at " + Things.at(bed) + " is now where I come back after dying, but I cannot sleep now: it is day, or monsters are near");
                    }
                }
                return Acts.me().isSleeping() && step++ < 1500
                        ? Job.pause(10)
                        : done("ok: slept; the bed at " + Things.at(bed) + " is now where I come back after dying");
            }

            @Override
            public void cancel() {
                if (Acts.me().isSleeping()) {
                    Acts.me().stopSleepInBed(true, true);
                }
            }
        };
    }

    /** Builds a simple shape from the bag, from the bottom up. */


    /** Stays around a spot and fights monsters that come near. */
    /** At a fixed spot, or around a player who may walk on. */
    /** Stays with a player or at a spot and fights what comes near; 0 seconds means without an end. */
    static Job guard(BlockPos fixed, String who, int seconds, int ring) {
        if (who.isEmpty()) {
            Sentry sentry = new Sentry(fixed, ring);
            Upkeep care = seconds > 0 ? null : new Upkeep(fixed, List.of("guard"), true);
            return new Job() {
                private int time;
                private Job child;
                private boolean sleeps;

                @Override
                public String tick() {
                    if (++time > seconds * 20 && seconds > 0) {
                        cancel();
                        return "ok: guarded for " + seconds + " seconds, killed " + sentry.killed() + " monsters";
                    }
                    if (sentry.fights()) {
                        return null;
                    }
                    if (child == null && care != null && time % 200 == 100 && Acts.me().getHealth() >= 10) {
                        child = care.next();
                        if (child != null) {
                            sentry.halt();
                        }
                    }
                    if (child == null && time % 40 == 0 && Night.wanted() && Multa.cur.nights.due()) { // a player lies in bed: with a guard on its feet the night would not end
                        sentry.halt();
                        sleeps = true;
                        child = Multa.cur.nights.job(true);
                    }
                    if (child == null) {
                        sentry.walks();
                        return null;
                    }
                    String r = child.tick();
                    if (r != null) {
                        child = null;
                        Acts.still();
                        if (!sleeps) {
                            care.ended(r);
                        }
                        sleeps = false;
                    }
                    return null;
                }

                @Override
                public void cancel() {
                    if (child != null) {
                        child.cancel();
                        child = null;
                        Acts.me().closeContainer();
                    }
                    sentry.cancel();
                }

                @Override
                public String progress() {
                    return child != null && !sentry.fighting() ? sleeps ? child.progress() : care.progress() + "; " + sentry.killed() + " monsters killed" : sentry.progress();
                }
            };
        }
        return new Job() {
            private final Job follow = who.isEmpty() ? null : follow(who, 0);
            private Job walk, pick;
            private Acts.Fight fight;
            private LivingEntity foe, skip;
            private int time, rest, skipped;
            private final int start = Sentry.slain();

            private int killed() {
                return Sentry.slain() - start;
            }

            @Override
            public String tick() {
                if (++time > seconds * 20 && seconds > 0) {
                    cancel();
                    return "ok: guarded for " + seconds + " seconds, killed " + killed() + " monsters";
                }
                ServerPlayer friend = who.isEmpty() ? null : player(who);
                if (follow != null && (friend == null || friend.level() != Acts.level())) {
                    cancel();
                    return FAILED + who + " is gone; killed " + killed() + " monsters";
                }
                BlockPos spot = friend != null ? friend.blockPosition() : fixed;
                if (fight != null) {
                    boolean far = !foe.blockPosition().closerThan(spot, Settings.now.guardRange + 8);
                    String r = far ? FAILED + "too far away" : fight.tick();
                    if (r == null) {
                        return null;
                    }
                    if (!Job.ok(r)) { // not again at once, or it would never get back to its post
                        skip = foe;
                        skipped = time + 100;
                    }
                    Acts.still();
                    fight = null;
                }
                if (time % 5 == 0
                        && Acts.me().getHealth()
                                > Settings.now.weak) { // badly hurt it stays, and the reflexes keep it out of reach
                    LivingEntity e = hostile(
                            Settings.now.guardRange,
                            m -> (m != skip || time > skipped)
                                    && m.blockPosition().closerThan(spot, Settings.now.guardRange + 4)
                                    && (!Things.id(m).equals("creeper") || Acts.Fight.dares()));
                    if (e != null) {
                        rest();
                        foe = e;
                        fight = new Acts.Fight(e);
                        return null;
                    }
                }
                if (pick != null || Acts.me().containerMenu == Acts.me().inventoryMenu && here().closerThan(spot, 12) && (pick = Multa.cur.loot.collect(8)) != null) {
                    if (pick.tick() != null || !here().closerThan(spot, 20)) {
                        pick.cancel();
                        pick = null;
                        Acts.still();
                    }
                    return null;
                }
                if (follow != null) {
                    follow.tick();
                } else if (walk != null) {
                    String r = walk.tick();
                    if (r != null) {
                        walk = null;
                        rest = Job.ok(r) ? 0 : 60;
                    }
                } else if (rest-- <= 0 && !here().closerThan(spot, 4)) {
                    walk = Acts.Walk.near(spot, 3, false).anyhow();
                }
                return null;
            }

            private void rest() {
                if (pick != null) {
                    pick.cancel();
                    pick = null;
                }
                if (walk != null) {
                    walk.cancel();
                    walk = null;
                }
                if (follow != null) {
                    follow.cancel();
                }
                Acts.still();
            }

            @Override
            public void cancel() {
                rest();
                if (fight != null) {
                    fight.cancel();
                    fight = null;
                }
            }

            @Override
            public String progress() {
                return killed() + " monsters killed";
            }
        };
    }

    static LivingEntity hostile(double radius) {
        return hostile(radius, e -> true);
    }

    /** The same job without an end: waits for new work, defends itself, comes back to its spot. */
    /** What it gained and has not stored yet is kept in "gains", also when another task comes in between. */
    /** One step of an endless list. "every" 0: each round; above 0: once in so many days; below 0: each so many rounds. "when": day, night, or empty. */
    record Step(String tool, JsonObject args, int every, String when) {}

    private static long today() {
        return Acts.level().getOverworldClockTime() / 24000;
    }

    /** "last" holds for each step the day, or the round, when it was done last; it is kept over a restart. */
    static Job repeat(List<Step> steps, int[] turn, long[] last, Runnable kept, BlockPos spot, BlockPos chest, Map<String, Integer> gains, int ring) {
        boolean list = steps.size() > 1 || steps.getFirst().every != 0 || !steps.getFirst().when.isEmpty();
        String tool = list ? "the list" : steps.getFirst().tool;
        Sentry sentry = ring > 0 ? new Sentry(spot, ring) : null;
        Upkeep care = new Upkeep(spot, steps.stream().map(Step::tool).toList(), sentry != null);
        Map<String, Integer> own = bag();
        gains.forEach((i, n) -> own.computeIfPresent(i, (k, m) -> Math.max(0, m - n)));
        return new Job() {
            private Job child;
            /** walk, work or store */
            private String part = "";

            private Acts.Fight fight;
            private LivingEntity foe, skip;
            private int time, skipped, pause, rounds, troubles, kills;
            private Job gate;
            /** In a list: something in this round has worked; it has gone somewhere on purpose. */
            private boolean useful, away;
            /** What the step works with has been fetched, as far as it is there. */
            private boolean fetched;

            private final int[] fails = new int[steps.size()];
            /** How often a daily step has failed today; after some tries it waits for tomorrow. */
            private final int[] tries = new int[steps.size()];

            private long tried = -1, slept = -1;

            private boolean due(int i) {
                Step s = steps.get(i);
                if (s.tool.equals("sleep") && !Mine.Work.night()) {
                    return false; // by day the game lets nobody sleep
                }
                if (Supply.sells(s) && s.when.isEmpty() && Acts.level().getOverworldClockTime() % 24000 >= 12000) {
                    return false; // villagers sleep; it stays due for the morning
                }
                if (list && s.tool.matches("mine|get|fish") && Upkeep.unfit()) {
                    return false; // out in the dark without armour: that waits for the morning
                }
                if (tried != today()) {
                    tried = today();
                    java.util.Arrays.fill(tries, 0);
                }
                long clock = Acts.level().getOverworldClockTime() % 24000;
                if (s.when.equals("day") && clock >= 12000 || s.when.equals("night") && clock < 12600) {
                    return false;
                }
                return s.every == 0
                        || s.every > 0 && (last[i] < 0 || last[i] > today() || today() - last[i] >= s.every) && tries[i] < (s.tool.matches("mine|attack|get|fish") ? 3 : 40)
                        || s.every < 0 && rounds % -s.every == 0;
            }

            private void advance() {
                fetched = false;
                if (++turn[0] >= steps.size()) {
                    turn[0] = 0;
                    rounds++;
                    Companion.log("repeat list, round " + rounds + " done");
                    pause = !useful ? 400 : sentry != null ? 300 : 60;
                    useful = away = false;
                }
            }

            /** A step of a list has ended: the next one, whatever came out. */
            private void stepped(String r) {
                Step now = steps.get(turn[0]);
                boolean ok = Job.ok(r);
                Companion.log("repeat list, step " + (turn[0] + 1) + " of " + steps.size() + ", " + now.tool + " -> " + Tools.cut(r, 160));
                useful |= ok && !now.tool.matches("go_to|equip|sleep|light_up");
                away |= now.tool.equals("go_to") && ok;
                boolean waits = r.matches("(?s).*(nothing ripe|nothing lies|no free place|no place within|fewer than two|nothing was biting|nothing to smelt|could not pay|asked nobody else|your bag has none of it|sold out|asleep|by day|only at night|material for only|none of it|nothing to craft|not enough).*");
                fails[turn[0]] = ok ? 0 : fails[turn[0]] + 1;
                tries[turn[0]] += ok ? 0 : 1;
                if (ok && now.every > 0) {
                    last[turn[0]] = today();
                    kept.run();
                }
                if (fails[turn[0]] == (waits ? 20 : 3)) {
                    Talk.say("In my list, the step " + now.tool + " has failed " + fails[turn[0]] + " times in a row: " + Tools.cut(r.replace(FAILED, ""), 200) + ". I go on with the other steps and keep trying.");
                }
                pause = 5;
                advance();
            }

            private Map<String, Integer> before = Map.of();

            /** What it fetched for itself is not part of the harvest. */
            private void cared() {
                Map<String, Integer> now = bag();
                Set<String> kinds = new HashSet<>(before.keySet());
                kinds.addAll(now.keySet());
                kinds.forEach(i -> own.merge(i, Math.max(0, now.getOrDefault(i, 0) - before.getOrDefault(i, 0)), Integer::sum));
            }
            private String state = "", told = "";
            private int toldAt = -99999;

            private Map<String, Integer> gained() {
                Map<String, Integer> now = bag();
                own.forEach((i, n) -> now.computeIfPresent(i, (k, m) -> m > n ? m - n : null));
                return now;
            }

            private void tell(String why) {
                if (!why.equals(told) || time - toldAt > 12000) { // the same trouble only every ten minutes
                    told = why;
                    toldAt = time;
                    Talk.say("I cannot go on with " + tool + " right now: " + Tools.cut(why, 200) + ". I will keep trying until you tell me to stop.");
                }
            }

            private Job store() {
                Map<String, Integer> got = gained();
                BlockPos to = chest;
                if (to == null) {
                    to = Chests.with(got::containsKey).stream()
                            .map(Map.Entry::getKey)
                            .filter(p -> p.closerThan(spot, 48))
                            .findFirst()
                            .orElse(null);
                }
                if (to == null) {
                    to = Chests.around(spot, 24).stream().findFirst().orElse(null);
                }
                if (to == null) {
                    return () -> FAILED + "my bag is full and there is no chest near " + Things.at(spot);
                }
                BlockPos at = to;
                return Tools.then(Acts.open(at), () -> {
                    int n = 0;
                    for (var e : got.entrySet()) {
                        n += Acts.shift(s -> Things.id(s).equals(e.getKey()), e.getValue(), false);
                    }
                    Chests.note(at);
                    Acts.me().closeContainer();
                    Companion.log("put " + n + " things into the chest at " + Things.at(at));
                    int moved = n;
                    return Tools.then(
                            Job.pause(Acts.handTime()),
                            () -> Tools.now(moved > 0 ? "ok" : FAILED + "the chest at " + Things.at(at) + " is full"));
                });
            }

            private boolean defends() {
                if (tool.equals("attack") || Acts.me().containerMenu != Acts.me().inventoryMenu) {
                    return false;
                }
                if (fight != null) {
                    String r = foe.distanceTo(Acts.me()) > 20 ? FAILED : fight.tick();
                    if (r == null) {
                        return true;
                    }
                    if (Job.ok(r)) {
                        kills++;
                    } else {
                        skip = foe;
                        skipped = time + 200;
                    }
                    Acts.still();
                    fight = null;
                }
                if (time % 5 == 0 && Acts.me().getHealth() > Settings.now.weak) {
                    LivingEntity e = hostile(
                            10, // creepers and skeletons it goes for anyway, see Multa.hunts; the others only when they come for it
                            m -> (m != skip || time > skipped) && !Things.id(m).equals("creeper") && m instanceof net.minecraft.world.entity.Mob b && b.getTarget() == Acts.me());
                    if (e != null) {
                        Acts.still();
                        foe = e;
                        fight = new Acts.Fight(e);
                        return true;
                    }
                }
                return false;
            }

            @Override
            public String tick() {
                time++;
                if (sentry != null && !tool.equals("attack") && Acts.me().containerMenu == Acts.me().inventoryMenu) { // guards the place as well
                    boolean busy = sentry.fighting();
                    if (sentry.fights()) {
                        return null;
                    }
                    if (busy) {
                        kills++;
                    }
                } else if (defends()) {
                    return null;
                }
                if (child == null) {
                    if (pause-- > 0) {
                        if (sentry != null) {
                            sentry.walks();
                        } else if (gate != null || (gate = Multa.cur.loot.collect(20)) != null || (gate = Multa.cur.doors.round(spot, 24)) != null) {
                            if (gate.tick() != null) {
                                gate = null;
                                Acts.still();
                            }
                        }
                        return null;
                    }
                    if (gate != null) {
                        gate.cancel();
                        gate = null;
                    }
                    if (sentry != null) {
                        sentry.halt();
                    }
                    int got = gained().values().stream().mapToInt(n -> n).sum();
                    Job tidy = Multa.cur.litter.tidy(), need = tidy != null ? null : care.next();
                    if (tidy != null) {
                        part = "fetch";
                        child = tidy;
                    } else if (need != null) {
                        before = bag();
                        part = "care";
                        child = need;
                    } else if (got > 0 && !part.equals("store") && (Acts.freeSlots() < 4 || !list && chest != null && got >= 32)) {
                        part = "store";
                        child = store();
                    } else if (Settings.now.level <= 2 && Mine.Work.night() && steps.stream().noneMatch(s -> s.when.equals("night")) && Multa.cur.nights.due()) { // nights are for sleeping
                        part = "fetch";
                        child = Multa.cur.nights.job(true);
                    } else if (Settings.now.level <= 2 && Mine.Work.night() && steps.stream().noneMatch(s -> s.when.equals("night")) && slept != today() && hostile(8) == null
                            && Guard.dimension(Acts.level()).equals("minecraft:overworld")) { // no bed: then a hole with a lid
                        slept = today();
                        part = "fetch";
                        child = Tools.then(here().closerThan(spot, 6) ? Job.pause(1) : Trail.travel(spot, 3, false),
                                () -> ground(here()).getY() <= here().getY() ? Mine.burrow(Mine.Work::night) : Tools.now(Job.FAILED + "indoors")); // under a roof it stays where it is
                    } else if (!due(turn[0])) {
                        advance();
                        return null;
                    } else if (!fetched) {
                        fetched = true;
                        part = "fetch";
                        child = Supply.of(steps, turn[0], spot);
                        if (child == null) {
                            return null;
                        }
                    } else if (!away && !steps.get(turn[0]).tool.equals("go_to")
                            && !here().closerThan(spot, steps.get(turn[0]).tool.matches("take|put|get|trade|sleep|equip") ? 24 : 5)) {
                        part = "walk";
                        child = here().closerThan(spot, 40) ? Acts.Walk.near(spot, 3, false).anyhow() : Trail.travel(spot, 3, false);
                    } else {
                        part = "work";
                        Step now = steps.get(turn[0]);
                        java.util.function.Supplier<Job> it = () -> Tools.start(now.tool, now.args.deepCopy(), Settings.now.level);
                        child = now.tool.matches("mine|get|fish") && Upkeep.unfit() ? Mine.byDay(it, null) : it.get(); // the dark is not for somebody without armour
                    }
                }
                if (part.equals("work") && time % 100 == 0 && Mine.Work.night() && Acts.me().onGround() && steps.stream().noneMatch(s -> s.when.equals("night"))
                        && !steps.get(turn[0]).tool.equals("sleep") && Multa.cur.nights.due()) { // a long step does not keep it up: it goes on in the morning
                    child.cancel();
                    Acts.still();
                    part = "fetch";
                    child = Multa.cur.nights.job(true);
                }
                String r = child.tick();
                if (r == null) {
                    return null;
                }
                child = null;
                Acts.still();
                if (part.equals("care")) {
                    care.ended(r);
                    cared();
                    part = "";
                    return null;
                }
                if (part.equals("fetch")) {
                    return null;
                }
                state = r;
                if (list && part.equals("work")) {
                    stepped(r);
                    return null;
                }
                if (Job.ok(r)) {
                    troubles = 0;
                    if (part.equals("work")) {
                        rounds++;
                        Companion.log("repeat " + tool + ", round " + rounds + " -> " + Tools.cut(r, 160));
                        pause = sentry != null ? 300 : 60;
                    }
                } else if (part.equals("work") && r.matches("(?s).*(nothing ripe|nothing lies|no free place|no place within|fewer than two|nothing was biting|nothing to smelt|nobody sells|I cannot reach).*")) {
                    pause = 400; // nothing to do at the moment
                } else {
                    pause = troubles == 0 ? 100 : 1200;
                    if (++troubles > 1) {
                        tell(r.replace(FAILED, ""));
                    }
                    if (part.equals("store") && Acts.freeSlots() > 0) {
                        part = "store"; // no second try before some work
                    } else if (part.equals("store")) {
                        part = "";
                    }
                }
                return null;
            }

            @Override
            public void cancel() {
                if (part.equals("care") && child != null) {
                    cared();
                }
                if (gate != null) {
                    gate.cancel();
                    gate = null;
                }
                gains.clear();
                gains.putAll(gained());
                if (child != null) {
                    child.cancel();
                    child = null;
                }
                if (fight != null) {
                    fight.cancel();
                    fight = null;
                }
                if (sentry != null) {
                    sentry.cancel();
                }
                Acts.still();
                Acts.me().closeContainer();
            }

            @Override
            public String progress() {
                return fight != null
                        ? "defending itself"
                        : child != null && part.equals("care")
                                ? care.progress()
                        : child != null && !child.progress().isEmpty()
                                ? (list && part.equals("work") ? "step " + (turn[0] + 1) + " of " + steps.size() + ", " : "") + child.progress()
                                : sentry != null ? sentry.progress() + "; " + rounds + " rounds of " + tool + " done" : "waiting, " + rounds + " rounds done";
            }
        };
    }

    static LivingEntity hostile(double radius, Predicate<LivingEntity> which) {
        return Acts.level()
                .getEntitiesOfClass(
                        LivingEntity.class,
                        Acts.me().getBoundingBox().inflate(radius, 5, radius),
                        e -> e instanceof Enemy
                                && e.isAlive()
                                && Guard.spares(e) == null
                                && !Things.id(e).matches("enderman|zombified_piglin")
                                && Acts.sees(e)
                                && which.test(e))
                .stream()
                .min(Comparator.comparingDouble(e -> e.distanceToSqr(Acts.me())))
                .orElse(null);
    }

    static final String BAD_FOOD =
            "rotten_flesh|spider_eye|poisonous_potato|pufferfish|chicken|golden_apple|enchanted_golden_apple|chorus_fruit|suspicious_stew";

    /** The place in the bag of the best food, or -1. */
    static int food() {
        int best = -1, most = 0, hunger = Acts.me().getFoodData().getFoodLevel();
        for (int i = 0; i < 36; i++) {
            ItemStack s = Acts.me().getInventory().getItem(i);
            var f = s.get(DataComponents.FOOD);
            if (f != null
                    && f.nutrition() > most
                    && (hunger <= 8 || !Survival.COOKED.containsKey(Things.id(s))) // raw only when it cannot wait
                    && !Things.id(s)
                            .matches(
                                    BAD_FOOD)) {
                most = f.nutrition();
                best = i;
            }
        }
        int level = Acts.me().getFoodData().getFoodLevel();
        if (best < 0 && (level <= 10 || level < 18 && Acts.me().getHealth() <= 12)) { // better than to starve
            for (int i = 0; i < 36; i++) {
                if (Things.id(Acts.me().getInventory().getItem(i)).equals("rotten_flesh")) {
                    return i;
                }
            }
        }
        return best;
    }

    static Job eat() {
        return new Job() {
            private int time;
            private String food;

            @Override
            public String tick() {
                if (food == null) {
                    int best = Works.food();
                    if (best < 0) {
                        return FAILED + "nothing good to eat in the bag";
                    }
                    if (!Acts.me().canEat(false)) {
                        return FAILED + "not hungry";
                    }
                    Acts.still();
                    Acts.hold(best);
                    food = Things.id(Acts.me().getMainHandItem());
                    Acts.me()
                            .gameMode
                            .useItem(Acts.me(), Acts.level(), Acts.me().getMainHandItem(), InteractionHand.MAIN_HAND);
                    return null;
                }
                return Acts.me().isUsingItem() && time++ < 100
                        ? null
                        : "ok: ate " + food + "; food is now "
                                + Acts.me().getFoodData().getFoodLevel() + " of 20";
            }

            @Override
            public void cancel() {
                Acts.me().stopUsingItem();
            }
        };
    }

    static BlockPos ground(BlockPos p) {
        return Acts.level().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p);
    }
}
