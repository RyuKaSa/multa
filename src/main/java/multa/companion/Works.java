package multa.companion;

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
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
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
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Complete jobs: craft, smelt, mine, get, farm, fish, breed, trade, build, guard, deliver. */
final class Works {
    private static BlockPos here() {
        return Acts.me().blockPosition();
    }

    private static Map<String, Integer> bag() {
        return Things.count(Acts.me().getInventory().getNonEquipmentItems());
    }

    // ---- finding

    /** Blocks that lie open (not hidden in the ground), nearest first. */
    static List<BlockPos> find(Predicate<BlockState> what, int radius, int most) {
        BlockPos me = here();
        List<BlockPos> out = new ArrayList<>();
        for (int cx = me.getX() - radius >> 4; cx <= me.getX() + radius >> 4; cx++) {
            for (int cz = me.getZ() - radius >> 4; cz <= me.getZ() + radius >> 4; cz++) {
                LevelChunk c = Acts.level().getChunkSource().getChunkNow(cx, cz);
                if (c == null) {
                    continue;
                }
                for (int i = 0; i < c.getSectionsCount(); i++) {
                    LevelChunkSection s = c.getSection(i);
                    int y = SectionPos.sectionToBlockCoord(c.getSectionYFromSectionIndex(i));
                    if (y > me.getY() + radius || y + 15 < me.getY() - radius || s.hasOnlyAir() || !s.maybeHas(what)) {
                        continue;
                    }
                    for (int n = 0; n < 4096; n++) {
                        if (what.test(s.getBlockState(n & 15, n >> 8, n >> 4 & 15))) {
                            BlockPos p = new BlockPos((cx << 4) + (n & 15), y + (n >> 8), (cz << 4) + (n >> 4 & 15));
                            if (p.closerThan(me, radius) && open(p)) {
                                out.add(p);
                            }
                        }
                    }
                }
            }
        }
        out.sort(Comparator.comparingDouble(p -> p.distSqr(me)));
        return out.size() > most ? out.subList(0, most) : out;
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
            return id.equals(n) || id.equals(one) || id.equals("deepslate_" + n) || id.equals("deepslate_" + one);
        };
    }

    /** Walks some way into new land, away from protected places if it stands in one. */
    static Job explore(Direction wish, int distance) {
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                if (step++ > 0) {
                    return Job.ok(last) || here().distSqr(start) > 400
                            ? done("ok: now at " + Things.at(here()))
                            : fail(last);
                }
                Vec3 way = Vec3.atLowerCornerOf((wish == null
                                ? Direction.Plane.HORIZONTAL.getRandomDirection(
                                        Acts.me().getRandom())
                                : wish)
                        .getUnitVec3i());
                String place = Guard.place(Acts.level(), start);
                if (wish == null && place != null) {
                    Settings.Place p = Settings.world.places.get(place);
                    Vec3 out = new Vec3(start.getX() - p.x, 0, start.getZ() - p.z);
                    way = out.length() < 1 ? way : out.normalize();
                }
                BlockPos to = BlockPos.containing(Vec3.atCenterOf(start).add(way.scale(distance)));
                return new Acts.Walk(
                        p -> Math.abs(p.getX() - to.getX()) + Math.abs(p.getZ() - to.getZ()) < 12,
                        p -> Acts.Walk.flat(p.atY(0), to.atY(0)),
                        false,
                        "new land");
            }

            private final BlockPos start = here();
        };
    }

    /** Makes some of an item with the recipe book of the crafting grid; the material has to be in the bag. */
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
                        table = find(s -> Things.id(s).equals("crafting_table"), 24, 1).stream()
                                .findFirst()
                                .orElse(null);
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
                        if (!(Acts.me().containerMenu instanceof CraftingMenu)) {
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
                                Acts.me().getInventory().placeItemBackInInventory(got, Prediction.PREDICTED);
                                made += n;
                                return Job.pause(3);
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
    private static Job pickUp(BlockPos p) {
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                return switch (step++) {
                    case 0 -> new Acts.Dig(p, false);
                    case 1 -> Acts.gather(4);
                    default -> done("ok");
                };
            }
        };
    }

    /** Sets something down next to it; "ok: x y z". Not in a protected place, because it could never be removed there. */
    private static Job setDown(String block) {
        return new Job.Script() {
            private int step;
            private BlockPos at;

            @Override
            Job next() {
                if (step == 0) {
                    String place = Guard.place(Acts.level(), here());
                    if (place != null) {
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
                    return fail("no free spot to set down a " + block);
                }
                return done("ok: " + Things.at(at));
            }
        };
    }

    /** Smelts in a furnace nearby, or in one it brings along. */
    static Job smelt(String item, int count) {
        return new Job.Script() {
            private int step, got, waited;
            private String in, fuel;
            private BlockPos furnace;
            private boolean own;
            private Recipes.Way way;

            private String fuel(Map<String, Integer> have) {
                for (String f : List.of("coal", "charcoal", "coal_block", "dried_kelp_block")) {
                    if (have.getOrDefault(f, 0) > 0) {
                        return f;
                    }
                }
                return have.keySet().stream()
                        .filter(f -> f.endsWith("_planks") || f.endsWith("_log") && !f.equals(in) || f.equals("stick"))
                        .findFirst()
                        .orElse(null);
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
                        furnace = find(s -> Things.id(s).equals("furnace"), 24, 1).stream()
                                .findFirst()
                                .orElse(null);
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
                            return fail("the furnace did not open: " + last);
                        }
                        ItemStack there = menu.getSlot(0).getItem(),
                                out = menu.getSlot(2).getItem();
                        if (!there.isEmpty() && !Things.id(there).equals(in)
                                || !out.isEmpty() && !Things.id(out).equals(item)) {
                            Acts.me().closeContainer();
                            return fail("somebody else is using the furnace at " + Things.at(furnace));
                        }
                        put(menu, 0, in, Math.min(64, Math.min(count, Acts.have(in))));
                        put(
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

            private void put(AbstractFurnaceMenu menu, int slot, String what, int n) {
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
    static Job mine(String name, int count, int patience) {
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
            private int step;

            /** Collecting costs time, so several blocks are dug first. */
            private Job collect() {
                step = 0;
                loose = 0;
                return Acts.gather(
                        6,
                        i -> kinds.isEmpty()
                                || kinds.contains(Things.id(i))); // not every sapling that falls out of the leaves
            }

            @Override
            Job next() {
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
                    step = 2;
                    return new Acts.Dig(at, false);
                }
                if (step == 2) {
                    if (Job.ok(last)) {
                        dug++;
                        loose++;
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
                if (wood) { // the top of this tree comes before the foot of the next one
                    BlockPos me = here();
                    all.sort(Comparator.comparingDouble(p -> Math.hypot(p.getX() - me.getX(), p.getZ() - me.getZ())
                            + 0.3 * Math.abs(p.getY() - me.getY())));
                }
                at = null;
                String no = null;
                int asked = 0;
                for (BlockPos p : all) {
                    if (bad.contains(p)) {
                        continue;
                    }
                    String r = Guard.refuses(Acts.level(), p);
                    if (r == null) {
                        if (!Acts.canHarvest(Acts.level().getBlockState(p))) {
                            return fail("the tool for " + name + " is missing" + (dug > 0 ? "; dug " + dug : ""));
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
                if (loose > 0
                        && (far > 8
                                || far > 3 && loose >= Settings.now.pickup
                                || loose >= 24)) { // the tree or vein at hand is finished first
                    return collect();
                }
                if (at != null) {
                    step = 1;
                    return Acts.reach(at, true);
                }
                if (trips++ >= patience) {
                    return fail((dug > 0 ? "dug only " + dug + " of " + count + "; " : "") + "found no "
                            + (dug > 0 ? "more " : "") + name + " that may be taken"
                            + (no != null
                                    ? " (the ones seen: " + no + ")"
                                    : why.isEmpty() ? "" : " (" + why.replace(FAILED, "") + ")"));
                }
                bad.clear();
                return name.endsWith("_ore") || Things.clean(name).matches(".*ore") ? tunnel(name) : explore(null, 60);
            }

            @Override
            public String progress() {
                return "mining " + name + ", " + dug + "/" + count;
            }
        };
    }

    /** Takes everything out of a box, from the top down. */
    static Job clear(BoundingBox box, String name) {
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
            private boolean bare;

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
                if (step == 1) {
                    if (Job.ok(last)) {
                        step = 2;
                        bare |= !Acts.canHarvest(Acts.level().getBlockState(at));
                        return new Acts.Dig(at, false);
                    }
                    keep(last);
                }
                if (step == 2) {
                    if (Job.ok(last)) {
                        dug++;
                        loose++;
                        todo.remove(at);
                        step = 0;
                    } else {
                        keep(last);
                    }
                }
                if (Acts.freeSlots() == 0) {
                    return fail("the bag is full; dug " + dug + " of " + all);
                }
                if (loose >= Math.max(8, Settings.now.pickup) || todo.isEmpty() && loose > 0) {
                    loose = 0;
                    return Acts.gather(6);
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
                step = 1;
                return Acts.reach(at, true);
            }

            @Override
            public String progress() {
                return "clearing, " + dug + "/" + all;
            }
        };
    }

    /** Ore lies hidden, and it does not look through walls: it digs stairs to the right depth and then a corridor. */
    static Job tunnel(String ore) {
        String o = Things.clean(ore);
        int depth = o.contains("diamond") || o.contains("redstone")
                ? -56
                : o.contains("gold")
                        ? -16
                        : o.contains("lapis")
                                ? 0
                                : o.contains("iron") ? 16 : o.contains("coal") ? 60 : o.contains("copper") ? 48 : 20;
        Direction way = Direction.Plane.HORIZONTAL.getRandomDirection(Acts.me().getRandom());
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                BlockPos me = here();
                if (step == 0) {
                    step = 1;
                    if (Guard.place(Acts.level(), me) != null) {
                        return explore(null, 60);
                    }
                    if (!Acts.canHarvest(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState())) {
                        return fail("a pickaxe is missing");
                    }
                    return new Acts.Walk(
                            p -> p.getY() <= depth, p -> Math.max(0, p.getY() - depth) * 3.0, true, "height " + depth);
                }
                if (step == 1) {
                    step = 2;
                    BlockPos to = me.relative(way, 24);
                    return new Acts.Walk(
                            p -> p.closerThan(to, 3), p -> Acts.Walk.flat(p, to) * 3, true, "the end of the corridor");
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
                step++;
                if (step == 1) {
                    return Acts.Walk.near(spot, 3, false);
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

    static Job hunt(String kind, int count) {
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
                    return Acts.gather(6);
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
                                && (Things.id(e).equals(k) || Things.id(e).equals(one)))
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

        Get(String item, int count, Set<String> above) {
            this.item = item;
            this.count = count;
            this.above = above;
        }

        private Job sub(String what, int n) {
            Set<String> path = new HashSet<>(above);
            path.add(item);
            return new Get(what, n, path);
        }

        private int have() {
            return Acts.have(item);
        }

        @Override
        Job next() {
            if (open != null) {
                if (Job.ok(last)) {
                    int n = Acts.shift(s -> Things.id(s).equals(item), count - have(), true);
                    Chests.note(open);
                    Acts.me().closeContainer();
                    Companion.log("took " + n + " " + item + " from the chest at " + Things.at(open));
                }
                chests.add(open);
                open = null;
            } else if (rounds > 0 && !Job.ok(last)) {
                why = last.replace(FAILED, "");
                problems++;
            }
            int missing = count - have();
            if (missing <= 0) {
                return done("ok: have " + have() + " " + item);
            }
            if (!Recipes.exists(item)) {
                return fail("there is no item called " + item);
            }
            if (rounds++ > 30 || problems > 2) {
                return fail("have " + have() + " of " + count + " " + item + "; " + why);
            }
            for (var c : Chests.with(item::equals)) {
                if (!chests.contains(c.getKey())
                        && c.getKey().closerThan(here(), 120)
                        && Chests.isChest(Route.state(Acts.level(), c.getKey()))) {
                    open = c.getKey();
                    return Acts.open(open);
                }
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
            if (raw <= byHand && raw <= byOven) {
                if (!Recipes.DIGS.containsKey(item)) {
                    return hunt(Recipes.DROPS.get(item).getFirst(), Math.min(missing, 8));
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
                        .getValue(Identifier.withDefaultNamespace(block))
                        .defaultBlockState();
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
                        block,
                        Math.max(
                                1,
                                Math.min(
                                        32,
                                        missing
                                                * (item.equals("flint") ? 8 : item.equals("wheat_seeds") ? 6 : 1)
                                                / each)),
                        5);
            }
            Recipes.Way way = byHand <= byOven ? hand : oven;
            Map<String, Integer> need = Recipes.needs(way, way.furnace() ? missing : Math.min(missing, 64), stock);
            for (var e : need.entrySet()) {
                if (bag.getOrDefault(e.getKey(), 0) < e.getValue()) {
                    return sub(e.getKey(), e.getValue());
                }
            }
            if (way.furnace()) {
                if (bag.keySet().stream().noneMatch(f -> f.matches("coal|charcoal|.*_planks|stick"))) {
                    return sub("coal", 1 + missing / 8);
                }
                return smelt(item, missing);
            }
            return craft(item, missing);
        }

        private Map<String, Integer> stock(Map<String, Integer> bag) {
            Map<String, Integer> all = new HashMap<>(bag);
            for (var c : Chests.with(i -> !i.equals(item))) {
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
                        && Things.clean(p.getGameProfile().name()).equals(Things.clean(name)))
                .findFirst()
                .orElse(null);
    }

    /** Stays close to a player for some time, or until it gets a new message. */
    static Job follow(String name, int seconds) {
        return new Job() {
            private int time;
            private Acts.Walk walk;
            private BlockPos aimed;

            @Override
            public String tick() {
                ServerPlayer p = player(name);
                if (p == null || p.level() != Acts.level()) {
                    Acts.still();
                    return FAILED + (p == null ? name + " is not on the server" : name + " is in another dimension");
                }
                if (time++ > seconds * 20 && seconds > 0) {
                    cancel();
                    return "ok: followed " + name + " for " + seconds + " seconds";
                }
                if (walk == null && p.distanceTo(Acts.me()) < 3.5) {
                    Acts.still();
                    Acts.face(p.getEyePosition());
                    return null;
                }
                if (walk == null || aimed.distSqr(p.blockPosition()) > 9) {
                    if (walk != null) {
                        walk.cancel();
                    }
                    aimed = p.blockPosition();
                    walk = Acts.Walk.near(aimed, 2.5, false);
                }
                if (walk.tick() != null) {
                    walk = null;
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
                            : Acts.Walk.near(p.blockPosition(), 2.5, false);
                }
                if (p.distanceTo(Acts.me()) > 5 && step < 8) {
                    return Acts.Walk.near(p.blockPosition(), 2.5, false);
                }
                if (p.distanceTo(Acts.me()) > 5) {
                    return fail("could not catch up with " + name);
                }
                Acts.face(p.getEyePosition());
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
                Acts.me().drop(part, true, Prediction.PREDICTED);
            }
        }
        return Things.list(out);
    }

    // ---- land and animals

    static boolean ripe(BlockState s) {
        return s.getBlock() instanceof CropBlock c && c.isMaxAge(s)
                || s.getBlock() instanceof NetherWartBlock && s.getValue(NetherWartBlock.AGE) == 3;
    }

    /** Harvests ripe crops with a right click, which leaves the plant in the ground; elsewhere it digs and plants again. */
    static Job farm(String crop, int radius) {
        return new Job.Script() {
            private final Set<BlockPos> bad = new HashSet<>();
            private BlockPos at;
            private int step, done, lost;
            private String seed, why = "";

            @Override
            Job next() {
                switch (step) {
                    case 1 -> {
                        if (!Job.ok(last)) {
                            find(Works::ripe, radius, 2000).stream()
                                    .filter(p -> p.closerThan(at, 5))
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
                        seed = kind.equals("wheat")
                                ? "wheat_seeds"
                                : kind.equals("carrots")
                                        ? "carrot"
                                        : kind.equals("potatoes")
                                                ? "potato"
                                                : kind.equals("beetroots") ? "beetroot_seeds" : kind;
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
                        if (!ripe(Acts.level().getBlockState(at))) {
                            done++;
                            step = 0;
                            return done % 8 == 0 ? Acts.gather(5) : Job.pause(1);
                        }
                        step = 3;
                        return new Acts.Dig(at, false);
                    }
                    case 3 -> {
                        step = 0;
                        if (!Job.ok(last)) {
                            bad.add(at);
                            why = last;
                            return Job.pause(1);
                        }
                        done++;
                        step = 4;
                        return Acts.have(seed) > 0 ? Job.pause(1) : Acts.gather(3);
                    }
                    case 4 -> {
                        Acts.place(at, s -> Things.id(s).equals(seed));
                        step = 0;
                        return Job.pause(2);
                    }
                    default -> {
                        at = find(
                                        s -> ripe(s)
                                                && (crop.isEmpty()
                                                        || crop.equals("all")
                                                        || Things.id(s).startsWith(crop.replaceAll("(es|s)$", ""))),
                                        radius,
                                        2000)
                                .stream()
                                .filter(p -> !bad.contains(p))
                                .findFirst()
                                .orElse(null);
                        if (at == null) {
                            if (done > 0 && step == 0) {
                                step = 9;
                                return Acts.gather(8);
                            }
                            return done > 0
                                    ? done("ok: harvested " + done + " plants, all planted again")
                                    : fail(
                                            bad.isEmpty()
                                                    ? "nothing ripe within " + radius + " blocks"
                                                    : "there are ripe crops, for example at "
                                                            + Things.at(bad.iterator()
                                                                    .next()) + ", but I cannot get to them: "
                                                            + why.replace(FAILED, "")
                                                            + ". The field may be closed off; a player could open it or leave a gate");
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
                    if (Job.ok(last) && a.isAlive() && a.canFallInLove() && Acts.hold(a::isFood)) {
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
                return Acts.Walk.near(at.blockPosition(), 2, false);
            }
        };
    }

    static Job fish(int count) {
        return new Job.Script() {
            private int caught, time;
            private boolean out;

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

    /** Without a wish it tells what a villager offers; with one it buys. */
    static Job trade(String item, int times) {
        return new Job.Script() {
            private LivingEntity at;
            private boolean asked;
            private final Set<Integer> bad = new HashSet<>();
            private final List<String> offers = new ArrayList<>();

            @Override
            Job next() {
                if (at == null) {
                    at = Stream.concat(near("villager", 32).stream(), near("wandering_trader", 32).stream())
                            .filter(e -> !bad.contains(e.getId()) && !e.isBaby())
                            .findFirst()
                            .orElse(null);
                    if (at == null) {
                        return offers.isEmpty()
                                ? fail("no trader within 32 blocks")
                                : item.isEmpty()
                                        ? done("ok: " + String.join(" | ", offers))
                                        : fail("nobody sells " + item + ". Offers: " + String.join(" | ", offers));
                    }
                    return Acts.Walk.near(at.blockPosition(), 2.2, false);
                }
                if (!asked) {
                    asked = true;
                    Acts.hold(s ->
                            !Things.id(s).equals("name_tag") && !Things.id(s).endsWith("spawn_egg"));
                    Acts.face(at.getEyePosition());
                    Acts.me()
                            .interactOn(
                                    at,
                                    InteractionHand.MAIN_HAND,
                                    at.getBoundingBox().getCenter());
                    return Job.pause(5);
                }
                asked = false;
                bad.add(at.getId());
                at = null;
                if (!(Acts.me().containerMenu instanceof MerchantMenu menu)) {
                    return Job.pause(1);
                }
                int bought = 0;
                for (int i = 0; i < menu.getOffers().size(); i++) {
                    MerchantOffer o = menu.getOffers().get(i);
                    String text = o.getCostA().getCount() + " " + Things.id(o.getCostA())
                            + (o.getCostB().isEmpty()
                                    ? ""
                                    : " + " + o.getCostB().getCount() + " " + Things.id(o.getCostB()))
                            + " -> " + o.getResult().getCount() + " " + Things.id(o.getResult())
                            + (o.isOutOfStock() ? " (sold out)" : "");
                    offers.add(text);
                    if (!item.isEmpty() && Things.id(o.getResult()).equals(item)) {
                        while (bought < times && !o.isOutOfStock()) {
                            menu.setSelectionHint(i);
                            menu.tryMoveItems(i);
                            int had = Acts.have(item);
                            Acts.click(2, 0, ContainerInput.QUICK_MOVE);
                            if (Acts.have(item) <= had) {
                                break;
                            }
                            bought++;
                        }
                    }
                }
                Acts.me().closeContainer();
                return bought > 0 ? done("ok: traded; now have " + Acts.have(item) + " " + item) : Job.pause(5);
            }

            @Override
            public void cancel() {
                super.cancel();
                Acts.me().closeContainer();
            }
        };
    }

    static Job sleep() {
        return new Job.Script() {
            private int step;
            private BlockPos bed;

            @Override
            Job next() {
                if (step == 0) {
                    bed = find(s -> s.getBlock() instanceof BedBlock && !s.getValue(BedBlock.OCCUPIED), 48, 1).stream()
                            .findFirst()
                            .orElse(null);
                    if (bed == null) {
                        return fail("no free bed within 48 blocks");
                    }
                    step = 1;
                    return Acts.Walk.near(bed, 2, false); // from further away the game says no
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
                                "ok: this bed is now where I come back after dying, but I cannot sleep now: it is day, or monsters are near");
                    }
                }
                return Acts.me().isSleeping() && step++ < 1500
                        ? Job.pause(10)
                        : done("ok: slept; this bed is now where I come back after dying");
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
    static Job build(String shape, BlockPos from, int w, int h, int d, String block) {
        List<BlockPos> plan = new ArrayList<>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                for (int z = 0; z < d; z++) {
                    boolean edge = x == 0 || z == 0 || x == w - 1 || z == d - 1;
                    if (switch (shape) {
                        case "walls" -> edge && !(x == w / 2 && z == 0 && y < 2);
                        case "house" -> (edge || y == h - 1) && !(x == w / 2 && z == 0 && y < 2);
                        default -> true;
                    }) {
                        plan.add(from.offset(x, y, z));
                    }
                }
            }
        }
        return new Job.Script() {
            private int set, tries, all;
            private BlockPos at;
            private String why = "";

            @Override
            Job next() {
                if (all == 0) {
                    all = plan.size();
                    if (all > 1500) {
                        return fail("that is " + all + " blocks; at most 1500 at once");
                    }
                    long there = plan.stream()
                            .filter(p -> !Acts.level().getBlockState(p).canBeReplaced())
                            .count();
                    plan.removeIf(p -> !Acts.level().getBlockState(p).canBeReplaced());
                    if (plan.isEmpty()) {
                        return fail("every position is already filled");
                    }
                    if (Acts.have(block) < plan.size()) {
                        return fail("this needs " + plan.size() + " " + block + " and the bag has " + Acts.have(block)
                                + (there > 0 ? " (" + there + " positions are already filled)" : ""));
                    }
                }
                if (at != null) {
                    BlockPos p = at;
                    at = null;
                    if (Acts.me().getBoundingBox().intersects(new AABB(p))) {
                        plan.addLast(p);
                        tries++;
                        return explore1(p);
                    }
                    String r = Job.ok(last) ? Acts.place(p, s -> Things.id(s).equals(block)) : last;
                    if (Job.ok(r)) {
                        set++;
                        tries = 0;
                        return Job.pause(3);
                    }
                    why = r;
                    plan.addLast(p);
                    tries++;
                }
                if (plan.isEmpty()) {
                    return done("ok: placed " + set + " " + block);
                }
                if (tries > plan.size() + 2) {
                    return fail("placed " + set + " of " + all + "; " + why.replace(FAILED, ""));
                }
                plan.sort(Comparator.comparingInt(BlockPos::getY));
                at = tries == 0 ? plan.removeFirst() : plan.remove(Math.min(tries, plan.size() - 1));
                BlockPos p = at;
                return Acts.me().isWithinBlockInteractionRange(p, -0.3)
                        ? Job.pause(0)
                        : new Acts.Walk(
                                q -> q.distSqr(p) <= 12
                                        && !q.equals(p)
                                        && !q.above().equals(p),
                                q -> Acts.Walk.flat(q, p),
                                false,
                                Things.at(p));
            }

            private Job explore1(BlockPos p) {
                return new Acts.Walk(
                        q -> q.distSqr(p) >= 4 && q.distSqr(p) <= 14,
                        q -> Math.max(0, 3 - Math.sqrt(q.distSqr(p))),
                        false,
                        "a spot beside it");
            }

            @Override
            public String progress() {
                return "building, " + set + "/" + all;
            }
        };
    }

    /** Stays around a spot and fights monsters that come near. */
    /** At a fixed spot, or around a player who may walk on. */
    /** Stays with a player or at a spot and fights what comes near; 0 seconds means without an end. */
    static Job guard(BlockPos fixed, String who, int seconds) {
        return new Job() {
            private final Job follow = who.isEmpty() ? null : follow(who, 0);
            private Job walk;
            private Acts.Fight fight;
            private LivingEntity foe, skip;
            private int time, killed, rest, skipped;

            @Override
            public String tick() {
                if (++time > seconds * 20 && seconds > 0) {
                    cancel();
                    return "ok: guarded for " + seconds + " seconds, killed " + killed + " monsters";
                }
                ServerPlayer friend = who.isEmpty() ? null : player(who);
                if (follow != null && (friend == null || friend.level() != Acts.level())) {
                    cancel();
                    return FAILED + who + " is gone; killed " + killed + " monsters";
                }
                BlockPos spot = friend != null ? friend.blockPosition() : fixed;
                if (fight != null) {
                    boolean far = !foe.blockPosition().closerThan(spot, Settings.now.guardRange + 8);
                    String r = far ? FAILED + "too far away" : fight.tick();
                    if (r == null) {
                        return null;
                    }
                    if (Job.ok(r)) {
                        killed++;
                    } else { // not again at once, or it would never get back to its post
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
                if (follow != null) {
                    follow.tick();
                } else if (walk != null) {
                    String r = walk.tick();
                    if (r != null) {
                        walk = null;
                        rest = Job.ok(r) ? 0 : 60;
                    }
                } else if (rest-- <= 0 && !here().closerThan(spot, 4)) {
                    walk = Acts.Walk.near(spot, 3, false);
                }
                return null;
            }

            private void rest() {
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
                return killed + " monsters killed";
            }
        };
    }

    static LivingEntity hostile(double radius) {
        return hostile(radius, e -> true);
    }

    private static LivingEntity hostile(double radius, Predicate<LivingEntity> which) {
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

    /** The place in the bag of the best food, or -1. */
    static int food() {
        int best = -1, most = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = Acts.me().getInventory().getItem(i);
            var f = s.get(DataComponents.FOOD);
            if (f != null
                    && f.nutrition() > most
                    && !Things.id(s)
                            .matches(
                                    "rotten_flesh|spider_eye|poisonous_potato|pufferfish|chicken|golden_apple|enchanted_golden_apple|chorus_fruit|suspicious_stew")) {
                most = f.nutrition();
                best = i;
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
