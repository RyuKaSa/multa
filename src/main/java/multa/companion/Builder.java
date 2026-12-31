package multa.companion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Builds a design as a player would: gets the material, clears the ground, sets block after block from where it can reach and see,
 * puts up scaffolding of dirt where it is too high and takes it down again, and compares at the end.
 */
final class Builder extends Job.Script {
    /** What is being built right now: these blocks stay, and what is laid beside them is scaffolding. */
    static final class Site {
        final Map<BlockPos, BlockState> plan;
        final Set<BlockPos> laid = new LinkedHashSet<>();
        final Set<String> materials = new HashSet<>();
        boolean open;
        /** It is somewhere else to get material: then it digs and lays like always, only the building stays protected. */
        boolean away;
        /** Which building this is, for others who work at the same one; and the block it is at, since when. */
        String key = "", dimension = "";
        BlockPos target;
        int since;

        Site(Map<BlockPos, BlockState> plan) {
            this.plan = plan;
            plan.values().forEach(s -> materials.add(item(s)));
        }

        boolean keeps(BlockPos p) {
            BlockState s = plan.get(p);
            return !open && s != null && !s.isAir() && Design.same(s, Acts.level().getBlockState(p));
        }

        boolean near(BlockPos p) {
            return plan.keySet().stream().anyMatch(q -> q.closerThan(p, 16));
        }

        boolean planned(BlockPos p) {
            BlockState s = plan.get(p);
            return s != null && !s.isAir();
        }
    }

    /** Of the multa whose turn it is; null when it does not build. */
    static Site site() {
        return Multa.cur == null ? null : Multa.cur.site;
    }

    private final Design design;
    private final Map<BlockPos, BlockState> plan = new HashMap<>();
    private final Site site;
    private final Set<BlockPos> bad = new HashSet<>();
    /** Opened again to get at a hole behind it: comes after that one. */
    private final Map<BlockPos, BlockPos> waits = new HashMap<>();
    private final Map<BlockPos, Integer> tries = new HashMap<>();
    private final Map<String, Integer> asked = new HashMap<>();
    private final int low, high;
    private final BlockPos middle;
    private final boolean gathers, allowed;
    private BlockPos at, aim;
    private int meals, stage, set, all, rounds, dug, scaffolds, idle, fetched;
    private String why = "", doing = "";
    private boolean tooled, dirt;
    /** A massive body is filled layer by layer, or holes stay in the middle; a shell can grow where it is convenient. */
    private final boolean solid;

    Builder(Design design, Map<BlockPos, BlockState> plan, boolean gathers, boolean allowed) {
        this.design = design;
        this.plan.putAll(plan);
        this.gathers = gathers;
        this.allowed = allowed;
        site = new Site(this.plan);
        site.key = Village.key(design);
        site.dimension = Guard.dimension(Acts.level());
        low = plan.keySet().stream().mapToInt(BlockPos::getY).min().orElse(0);
        high = plan.keySet().stream().mapToInt(BlockPos::getY).max().orElse(0);
        long x = 0, z = 0;
        for (BlockPos p : plan.keySet()) {
            x += p.getX();
            z += p.getZ();
        }
        AABB box = plan.keySet().stream().map(AABB::new).reduce(AABB::minmax).orElse(new AABB(BlockPos.ZERO));
        solid = plan.size() > 0.3 * box.getXsize() * box.getYsize() * box.getZsize();
        middle = new BlockPos((int) (x / Math.max(1, plan.size())), low, (int) (z / Math.max(1, plan.size())));
    }

    // ---- what is needed

    static String item(BlockState s) {
        ItemStack i = new ItemStack(s.getBlock().asItem());
        return i.isEmpty() ? "" : Things.id(i);
    }

    private static int amount(BlockState s) {
        String t = Design.text(s);
        return t.contains("half=upper") && Things.id(s).endsWith("_door") || t.contains("part=head") ? 0 : t.contains("type=double") ? 2 : 1;
    }

    private static boolean right(BlockPos p, BlockState want) {
        return Design.same(want, Acts.level().getBlockState(p));
    }

    static Map<String, Integer> material(Map<BlockPos, BlockState> plan) {
        Map<String, Integer> out = new TreeMap<>();
        plan.forEach((p, s) -> {
            if (!s.isAir() && !right(p, s) && !item(s).isEmpty() && amount(s) > 0) {
                out.merge(item(s), amount(s), Integer::sum);
            }
        });
        return out;
    }

    private static boolean hasGround(BlockPos p) {
        for (Direction d : Direction.values()) {
            BlockState s = Acts.level().getBlockState(p.relative(d));
            if (!s.canBeReplaced() && !s.getShape(Acts.level(), p.relative(d)).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** What stands where something else belongs, and why it may not go. */
    static List<String> foreign(Map<BlockPos, BlockState> plan) {
        Map<String, Integer> out = new TreeMap<>();
        plan.forEach((p, s) -> {
            BlockState there = Acts.level().getBlockState(p);
            if (!there.canBeReplaced() && !Design.same(s, there)) {
                String no = Guard.refuses(Acts.level(), p);
                if (no != null) {
                    out.merge(Things.id(there) + " (" + no + ")", 1, Integer::sum);
                }
            }
        });
        return out.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).toList();
    }

    // ---- the work

    private boolean scaffold(ItemStack s) {
        return Acts.rubble(s) && !site.materials.contains(Things.id(s));
    }

    /** Those who build the same thing; what one of them is at is left to them. */
    private List<Multa> others() {
        return Village.builders(site);
    }

    private void aims(BlockPos p) {
        site.target = p;
        site.since = Acts.me().tickCount;
    }

    private List<BlockPos> todo() {
        List<BlockPos> out = new ArrayList<>();
        plan.forEach((p, s) -> {
            BlockPos first = waits.get(p);
            if (!s.isAir() && amount(s) > 0 && !bad.contains(p) && !right(p, s) && (first == null || bad.contains(first) || right(first, plan.get(first)))) {
                out.add(p);
            }
        });
        return out;
    }

    @Override
    Job next() {
        if (all == 0) {
            all = Math.max(1, (int) plan.values().stream().filter(s -> !s.isAir() && amount(s) > 0).count());
        }
        return switch (stage) {
            case 0 -> gather();
            case 1 -> clear();
            case 2 -> lay();
            case 3 -> strike();
            default -> finish();
        };
    }

    /** Everything that is missing and fits into the bag; the rest later. */
    private Job gather() {
        if (!asked.isEmpty() && !Job.ok(last)) {
            why = last.replace(FAILED, "");
        }
        if (gathers && meals < 6 && Acts.me().getFoodData().getFoodLevel() <= 12 && Works.food() < 0) { // hungry: something from the meadow first
            for (String animal : List.of("cow", "pig", "sheep", "chicken")) {
                if (Works.near(animal, 48).stream().anyMatch(e -> Guard.spares(e) == null)) {
                    meals++;
                    doing = "getting something to eat";
                    return Works.hunt(animal, 3);
                }
            }
        }
        Map<String, Integer> need = material(plan);
        int room = 24;
        for (var e : need.entrySet()) {
            int stack = Recipes.exists(e.getKey()) ? Recipes.stack(e.getKey()).getMaxStackSize() : 64;
            int share = (e.getValue() + others().size()) / (1 + others().size()); // each brings its part
            int want = Math.min(share, Math.max(1, room) * stack);
            room -= (want + stack - 1) / stack;
            int have = Acts.have(e.getKey());
            boolean some = have > 0 && fetched > 0 && have >= Math.min(want, 64);
            if (have >= want || some && set > 0 && idle == 0) {
                continue;
            }
            if (!gathers) {
                return pause("material is missing: " + (want - have) + " " + e.getKey());
            }
            int before = asked.getOrDefault(e.getKey(), -1);
            if (before == have) { // it has tried and got nothing more
                if (have > 0) {
                    continue;
                }
                return pause("I could not get " + (want - have) + " " + e.getKey() + (why.isEmpty() ? "" : " (" + why + ")"));
            }
            asked.put(e.getKey(), have);
            doing = "getting " + (want - have) + " " + e.getKey();
            fetched++;
            Multa.cur.site = site;
            site.away = true;
            return Mine.byDay(() -> new Works.Get(e.getKey(), want, Set.of()), null);
        }
        int rise = high - low;
        if (!dirt && rise > 2 && gathers && Acts.have(this::scaffold) < Math.min(48, 12 + rise * 2)) {
            dirt = true;
            doing = "getting dirt for scaffolding";
            Multa.cur.site = site;
            site.away = true;
            int dirts = Acts.have("dirt") + Math.min(48, 12 + rise * 2);
            return Mine.byDay(() -> new Works.Get("dirt", dirts, Set.of()), null);
        }
        asked.clear();
        idle = 0;
        stage = 1;
        doing = "";
        Multa.cur.site = site;
        site.away = false;
        BlockPos me = Works.here();
        return me.closerThan(middle, 24) ? Job.pause(1) : Mine.byDay(() -> Trail.travel(middle, 12, false), middle);
    }

    /** What is in the way, from the top; with the right tool, which it makes first when there is much to do. */
    private Job clear() {
        Multa.cur.site = site;
        if (at != null) {
            if (Job.ok(last)) {
                dug++;
            } else if (tries.merge(at, 1, Integer::sum) > 2) {
                bad.add(at);
                why = last.replace(FAILED, "");
            }
            at = null;
        }
        List<BlockPos> all = new ArrayList<>();
        plan.forEach((p, s) -> {
            BlockState there = Acts.level().getBlockState(p);
            if (!bad.contains(p) && !there.canBeReplaced() && !Design.same(s, there) && there.getDestroySpeed(Acts.level(), p) >= 0) {
                all.add(p);
            }
        });
        if (all.isEmpty()) {
            stage = 2;
            return Job.pause(1);
        }
        if (!tooled && all.size() >= 8) {
            tooled = true;
            Job tool = Works.quicker(Acts.level().getBlockState(all.getFirst()));
            if (tool != null) {
                doing = "making a tool for the ground";
                return tool;
            }
        }
        doing = "clearing the ground, " + all.size() + " left";
        BlockPos me = Works.here();
        List<Multa> with = others();
        List<BlockPos> way = all.stream().filter(p -> !Village.taken(with, p)).toList();
        if (way.isEmpty()) {
            return Job.pause(10);
        }
        at = way.stream().min(Comparator.comparingDouble(p -> -3 * p.getY() + Math.sqrt(p.distSqr(me)))).orElseThrow();
        BlockPos p = at;
        aims(p);
        Job dig = Tools.then(Acts.reach(p, true), () -> new Acts.Dig(p, true));
        return allowed ? Guard.asked(plan::containsKey, dig) : dig;
    }

    private static boolean reaches(BlockPos feet, BlockPos p) {
        return new AABB(p).distanceToSqr(Vec3.atBottomCenterOf(feet).add(0, 1.62, 0)) < 4.3 * 4.3;
    }

    /** From here this block can be set, without standing in it. */
    private boolean spot(BlockPos feet, BlockPos p) {
        BlockState want = plan.get(p);
        return !feet.equals(p) && !feet.above().equals(p) && reaches(feet, p) && Acts.placeable(p, feet, d -> want == null || against(want, d));
    }

    /** Which sides give it the right direction. */
    private static boolean against(BlockState want, Direction d) {
        String t = Design.text(want), id = Things.id(want);
        for (net.minecraft.world.level.block.state.properties.Property<?> p : want.getProperties()) {
            if (p.getName().equals("axis")) {
                return want.getValue(p).toString().equals(d.getAxis().getSerializedName());
            }
            if (p.getName().equals("facing") && id.matches(".*wall_.*|ladder|.*_wall_.*|tripwire_hook")) {
                return want.getValue(p).toString().equals(d.getOpposite().getSerializedName());
            }
        }
        if (id.matches(".*(_slab|_stairs)")) { // the other half would need the other side
            return !(d == Direction.DOWN && t.matches(".*(type|half)=top.*") || d == Direction.UP && !t.matches(".*(type|half)=(top|double).*"));
        }
        return true;
    }

    private int waited;

    /** "Build it here, where I stand": then the player is in the way. It asks once and waits half a minute, and nobody gets walled in. */
    private Job makeWay() {
        if (waited >= 600) {
            return null;
        }
        List<String> who = Acts.level().players().stream()
                .filter(p -> p != Acts.me() && !Body.ours(p) && !p.isSpectator() && p.getY() < high + 1 && p.getY() + 1.8 > low)
                .filter(p -> {
                    int x = p.blockPosition().getX(), z = p.blockPosition().getZ();
                    return plan.keySet().stream().anyMatch(q -> q.getX() == x && q.getZ() == z) || plan.keySet().stream().anyMatch(q -> new AABB(q).intersects(p.getBoundingBox()));
                })
                .map(p -> p.getGameProfile().name()).toList();
        if (who.isEmpty()) {
            return null;
        }
        if (waited == 0) {
            Talk.say(String.join(" and ", who) + ", you are standing where I want to build. Please step aside a little, I wait for you.");
        }
        waited += 10;
        doing = "waiting until " + String.join(" and ", who) + " steps aside";
        return Job.pause(10);
    }

    private boolean second;

    private Job lay() {
        Multa.cur.site = site;
        Job way = at == null && aim == null ? makeWay() : null;
        if (way != null) {
            return way;
        }
        if (at != null) {
            BlockPos p = at;
            at = null;
            if (Acts.me().getBoundingBox().intersects(new AABB(p))) {
                tries.merge(p, 1, Integer::sum);
                return aside(p);
            }
            if (put(p)) {
                return Job.pause(design.copied.isEmpty() ? 3 : 4);
            }
            if (tries.merge(p, 1, Integer::sum) > 6) {
                bad.add(p);
            }
        }
        if (aim != null) { // it has walked here for this one
            BlockPos p = aim;
            aim = null;
            if (Acts.me().onGround() && spot(Works.here(), p) && !right(p, plan.get(p)) && Acts.have(item(plan.get(p))) >= amount(plan.get(p))) {
                at = p;
                return Job.pause(1);
            }
        }
        List<BlockPos> todo = todo();
        if (todo.isEmpty() && !second && !bad.isEmpty()) { // what could not be reached then perhaps can be now
            second = true;
            bad.clear();
            tries.clear();
            return Job.pause(1);
        }
        if (todo.isEmpty()) {
            stage = 3;
            return Job.pause(1);
        }
        doing = "building, " + (all - todo.size()) + "/" + all;
        List<Multa> with = others();
        List<BlockPos> any = todo.stream().filter(p -> Acts.have(item(plan.get(p))) >= amount(plan.get(p))).toList();
        List<BlockPos> can = with.isEmpty() ? any : any.stream().filter(p -> !Village.taken(with, p)).toList();
        if (can.isEmpty() && !any.isEmpty()) { // the last ones are being set by the others
            site.target = null;
            return Job.pause(10);
        }
        if (can.isEmpty()) {
            idle++;
            stage = 0;
            return Job.pause(1);
        }
        BlockPos me = Works.here();
        Set<BlockPos> open = new HashSet<>(todo);
        List<BlockPos> early = can.stream().filter(p -> !late(plan.get(p))).toList(), now = early.isEmpty() ? can : early; // doors, torches and the like at the very end
        int least = now.stream().mapToInt(BlockPos::getY).min().orElse(0), over = solid ? 0 : 2;
        // never over a gap that still has to be filled, and layer after layer
        List<BlockPos> held = now.stream().filter(p -> hasGround(p) && (design.land || !open.contains(p.below()))).toList(); // never over a gap that is still to be filled; a bridge has nothing else below it
        List<BlockPos> layer = held.stream().filter(p -> p.getY() <= least + over || design.land).toList();
        double high = design.land ? 0.3 : 4;
        List<BlockPos> next = (layer.isEmpty() ? held : layer).stream()
                .sorted(Comparator.comparingDouble(p -> high * p.getY() - (upright(plan.get(p)) ? 3.5 : 0) + Math.sqrt(p.distSqr(me)) + 6 * tries.getOrDefault(p, 0)))
                .toList();
        if (Acts.me().onGround()) {
            for (BlockPos p : next) { // from here first
                if (tries.getOrDefault(p, 0) < 3 && (p.getY() <= next.getFirst().getY() + 1 || !solid || design.land) && spot(me, p)) {
                    at = p;
                    aims(p);
                    return Job.pause(1);
                }
            }
        }
        if (next.isEmpty()) {
            BlockPos hangs = now.stream().filter(p -> !hasGround(p)).min(Comparator.comparingDouble(p -> 4 * p.getY() + Math.sqrt(p.distSqr(me)))).orElse(null);
            if (hangs != null && tries.getOrDefault(hangs, 0) < 6) {
                return support(hangs);
            }
            next = can.stream().filter(Builder::hasGround).sorted(Comparator.comparingDouble(p -> 4 * p.getY() + Math.sqrt(p.distSqr(me)))).toList(); // then never mind the order
            if (next.isEmpty()) {
                bad.addAll(can);
                return Job.pause(1);
            }
        }
        BlockPos p = next.getFirst();
        int n = tries.merge(p, 1, Integer::sum);
        if (n > 5) {
            bad.add(p);
        }
        aim = p;
        aims(p);
        return to(p);
    }

    /** Posts come before the walls between them, as long as one can still get at the ground under them. */
    private static boolean upright(BlockState s) {
        return s.getProperties().stream().anyMatch(p -> p.getName().equals("axis"));
    }

    private static boolean late(BlockState s) {
        return Things.id(s).matches(".*(torch|_door|lantern|button|lever|ladder|vine|carpet|_sign|_bed|flower_pot|rail|candle|_banner)") || s.canBeReplaced();
    }

    /** To a place from where it goes: on foot, and if there is none with scaffolding. */
    private Job to(BlockPos p) {
        Set<BlockPos> from = spots(p);
        if (from.isEmpty()) { // nobody could set it now, wherever he stood
            if (Acts.TRACE) {
                Companion.log("no spot for " + Things.at(p) + " " + Design.text(plan.get(p)) + ", try " + tries.get(p));
            }
            aim = null;
            return Job.pause(1);
        }
        Acts.Walk foot = new Acts.Walk(from::contains, q -> Math.max(0, Acts.Walk.flat(q, p) - 3), false, "a spot for " + Things.at(p));
        foot.patience = 0;
        return Tools.then(foot, () -> Job.pause(1), r -> {
            scaffolds++;
            if (Acts.TRACE) {
                Companion.log("scaffolding from " + Things.at(Works.here()) + " to " + Things.at(p) + " " + Design.text(plan.getOrDefault(p, Acts.level().getBlockState(p))) + ", " + from.size() + " spots, laid " + site.laid.size());
            }
            Acts.Walk up = new Acts.Walk(from::contains, q -> Math.max(0, Acts.Walk.flat(q, p) - 3), false, "a spot for " + Things.at(p));
            return Tools.then(up.builds(), () -> Job.pause(1), no -> outs < 12 && shut() ? out() : Job.pause(1));
        });
    }

    /** From where this block could be set as things are now, whether one can get there or not. */
    private Set<BlockPos> spots(BlockPos p) {
        Set<BlockPos> from = new HashSet<>();
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-4, -6, -4), p.offset(4, 4, 4))) {
            if (Route.free(Acts.level(), q, true) && Route.free(Acts.level(), q.above(), false) && spot(q, p)) {
                from.add(q.immutable());
            }
        }
        return from;
    }

    private int outs;

    /** Stands in a corner it has closed itself: every way from here is a block of its own. */
    private boolean shut() {
        BlockPos me = Works.here();
        int walls = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            walls += Route.free(Acts.level(), me.relative(d), true) && Route.free(Acts.level(), me.relative(d).above(), false) ? 0 : 1;
        }
        return walls == 4 && (plan.containsKey(me) || plan.containsKey(me.above()) || Direction.Plane.HORIZONTAL.stream().anyMatch(d -> plan.containsKey(me.relative(d))));
    }

    /** Through its own wall; what it breaks for that is set again. */
    private Job out() {
        outs++;
        site.open = true;
        doing = "getting out of its own wall";
        Acts.Walk dig = new Acts.Walk(q -> !plan.containsKey(q) && !plan.containsKey(q.above()) && Direction.Plane.HORIZONTAL.stream().anyMatch(d -> Route.free(Acts.level(), q.relative(d), true) && Route.free(Acts.level(), q.relative(d).above(), false)), q -> 0, true, "out of its own wall");
        return Guard.asked(plan::containsKey, Tools.then(dig.anyhow(), () -> {
            site.open = false;
            return Job.pause(1);
        }));
    }

    private Job aside(BlockPos p) {
        return new Acts.Walk(q -> q.distSqr(p) >= 2 && !q.equals(p) && !q.above().equals(p) && spot(q, p), q -> 0, false, "a spot beside it").anyhow();
    }

    /** Nothing next to it yet: scaffolding from the ground up to it. */
    private Job support(BlockPos p) {
        List<BlockPos> chain = new ArrayList<>();
        BlockPos q = p.below();
        while (chain.size() < 40 && !hasGround(q)) {
            chain.add(q);
            q = q.below();
        }
        BlockPos foot = q;
        if (tries.merge(p, 1, Integer::sum) > 5 || site.planned(foot)) {
            bad.add(p);
            why = "nothing holds the block at " + Things.at(p);
            return Job.pause(1);
        }
        doing = "putting up a support";
        if (Acts.TRACE) {
            Companion.log("support for " + Things.at(p) + " " + Design.text(plan.get(p)));
        }
        return Tools.then(to(foot), () -> {
            String r = Acts.place(foot, this::scaffold);
            return Job.pause(Job.ok(r) ? 3 : 5);
        });
    }

    /** Sets the block so that it looks the right way: the side it is set against and the way one looks decide that. */
    private boolean put(BlockPos p) {
        BlockState want = plan.get(p);
        String item = item(want);
        if (!Acts.level().getBlockState(p).canBeReplaced() && !Things.id(Acts.level().getBlockState(p)).equals(Things.id(want)) || !Acts.hold(s -> Things.id(s).equals(item))) {
            return false;
        }
        var me = Acts.me();
        if (!(me.getMainHandItem().getItem() instanceof BlockItem block) || Guard.dangerous(Acts.level(), p, item) != null && !allowed) {
            why = "this may not be set here";
            return false;
        }
        boolean plain = want.getProperties().stream().noneMatch(x -> x.getName().matches("facing|half|axis|type|hinge|face|rotation"));
        float yaw = me.getYRot(), pitch = me.getXRot();
        BlockHitResult best = null;
        float bestYaw = 0, bestPitch = 0;
        for (Direction d : Direction.values()) {
            BlockPos on = p.relative(d);
            BlockState s = Acts.level().getBlockState(on);
            if (s.canBeReplaced() || s.getShape(Acts.level(), on).isEmpty() || !against(want, d)) {
                continue;
            }
            for (double up : new double[] {0, 0.3, -0.3}) {
                if (d.getAxis() == Direction.Axis.Y && up != 0) {
                    continue;
                }
                Vec3 touch = Vec3.atCenterOf(p).add(d.getStepX() * 0.5, d.getStepY() * 0.5 + up, d.getStepZ() * 0.5);
                Vec3 end = touch.add(touch.subtract(me.getEyePosition()).normalize().scale(0.05));
                BlockHitResult seen = Acts.level().clip(new ClipContext(me.getEyePosition(), end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, me));
                if (seen.getType() == HitResult.Type.BLOCK && !seen.getBlockPos().equals(on) && !seen.getBlockPos().equals(p)) {
                    continue;
                }
                BlockHitResult hit = new BlockHitResult(touch, d.getOpposite(), on, false);
                Acts.face(touch);
                float y = me.getYRot(), x = me.getXRot();
                if (plain) {
                    best = hit;
                    bestYaw = y;
                    bestPitch = x;
                    break;
                }
                for (float turn : new float[] {0, 90, -90, 180}) {
                    for (float tilt : new float[] {x, 0, 80, -80}) {
                        me.setYRot(y + turn);
                        me.setXRot(tilt);
                        BlockState would = block.getBlock().getStateForPlacement(new BlockPlaceContext(me, InteractionHand.MAIN_HAND, me.getMainHandItem(), hit));
                        if (would != null && Design.same(want, would)) {
                            best = hit;
                            bestYaw = y + turn;
                            bestPitch = tilt;
                            break;
                        }
                        if (best == null && would == null || best == null) { // better turned the wrong way than not at all
                            best = tries.getOrDefault(p, 0) > 2 ? hit : null;
                            bestYaw = y;
                            bestPitch = x;
                        }
                    }
                    if (best != null) {
                        break;
                    }
                }
                if (best != null) {
                    break;
                }
            }
            if (best != null) {
                break;
            }
        }
        if (best == null) {
            me.setYRot(yaw);
            me.setXRot(pitch);
            return false;
        }
        me.setYRot(bestYaw);
        me.setXRot(bestPitch);
        me.setYHeadRot(bestYaw);
        int times = amount(want);
        boolean done = false;
        for (int i = 0; i < times; i++) {
            BlockState against = Acts.level().getBlockState(best.getBlockPos()); // a door would only open and shut
            me.setShiftKeyDown(against.hasBlockEntity() || against.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN) || against.getMenuProvider(Acts.level(), best.getBlockPos()) != null);
            InteractionResult r = me.gameMode.useItemOn(me, Acts.level(), me.getMainHandItem(), InteractionHand.MAIN_HAND, best);
            me.setShiftKeyDown(false);
            done |= r.consumesAction();
            if (times > 1) {
                best = new BlockHitResult(Vec3.atCenterOf(p), Direction.UP, p, true);
            }
        }
        done &= Things.id(Acts.level().getBlockState(p)).equals(Things.id(want)); // a click alone is not a block
        if (done) {
            Acts.swing();
            set++;
            if (!right(p, want) && Things.id(Acts.level().getBlockState(p)).equals(Things.id(want)) && tries.getOrDefault(p, 0) > 2) {
                bad.add(p);
                why = "some blocks look another way than drawn";
            }
        }
        return done;
    }

    private int strikes, mended;
    private boolean broke;

    /** Takes the scaffolding down, from the top. */
    private Job strike() {
        Multa.cur.site = site;
        if (at != null) {
            if (!Job.ok(last)) {
                tries.merge(at, 1, Integer::sum);
                Companion.log("scaffolding at " + Things.at(at) + " stays for now: " + last);
            }
            at = null;
        }
        site.laid.removeIf(p -> !Acts.filler(Acts.level().getBlockState(p)) || site.planned(p) && right(p, plan.get(p)));
        BlockPos me = Works.here();
        BlockPos p = site.laid.stream()
                .filter(q -> tries.getOrDefault(q, 0) < 9)
                .max(Comparator.comparingDouble(q -> 2 * q.getY() - Math.sqrt(q.distSqr(me)) - 5 * tries.getOrDefault(q, 0)))
                .orElse(null);
        if (p == null || strikes++ > 400) {
            site.open = false;
            if (broke && mended++ < 2) {
                broke = false;
                rounds = 0;
            }
            stage = 4;
            return Job.pause(1);
        }
        doing = "taking down the scaffolding, " + site.laid.size() + " left";
        at = p;
        site.open = false;
        Acts.Dig dig = new Acts.Dig(p, true);
        dig.bare = tries.getOrDefault(p, 0) > 0;
        if (Acts.sight(p) != null) {
            return Guard.asked(site.laid::contains, dig);
        }
        java.util.function.Supplier<Acts.Walk> near = () -> new Acts.Walk(q -> reaches(q, p) && !q.equals(p), q -> Math.max(0, Acts.Walk.flat(q, p) - 3), false, "the scaffolding at " + Things.at(p));
        if (tries.getOrDefault(p, 0) > 1) { // shut in by what it has built: in through the wall, which is mended afterwards
            site.open = true;
            broke = true;
            return Guard.asked(q -> site.laid.contains(q) || plan.containsKey(q), Tools.then(near.get().builds(), () -> bore(p)));
        }
        Acts.Walk foot = near.get();
        foot.patience = 0;
        return Guard.asked(site.laid::contains, Tools.then(foot, () -> Tools.then(Acts.reach(p, false), () -> dig), r -> Tools.then(near.get().builds(), () -> dig)));
    }

    /** Digs what of its own wall stands in the line to p, then p. */
    private Job bore(BlockPos p) {
        return new Job.Script() {
            private int n;

            @Override
            Job next() {
                if (Acts.level().getBlockState(p).isAir()) {
                    return done("ok");
                }
                if (n++ > 5 || n > 1 && !Job.ok(last)) {
                    return fail(last);
                }
                if (Acts.sight(p) != null) {
                    return new Acts.Dig(p, true);
                }
                var hit = Acts.level().clip(new net.minecraft.world.level.ClipContext(Acts.me().getEyePosition(), Vec3.atCenterOf(p),
                        net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, Acts.me()));
                BlockPos q = hit.getBlockPos();
                return plan.containsKey(q) || site.laid.contains(q) ? new Acts.Dig(q, true) : fail(Job.FAILED + "something else is in front");
            }
        };
    }

    /** Holes shut in on all sides: one block beside each is taken out again. */
    private Job unlock(List<BlockPos> left) {
        for (BlockPos p : left) {
            if (plan.get(p).isAir() || java.util.Arrays.stream(Direction.values()).anyMatch(d -> Acts.level().getBlockState(p.relative(d)).canBeReplaced()) && (rounds < 2 || !spots(p).isEmpty())) {
                continue;
            }
            List<BlockPos> best = null;
            for (Direction d : new Direction[] {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.UP, Direction.DOWN}) {
                List<BlockPos> shaft = new ArrayList<>();
                BlockPos q = p.relative(d);
                while (shaft.size() < 6 && !Acts.level().getBlockState(q).canBeReplaced() && (plan.containsKey(q) || Guard.refuses(Acts.level(), q) == null)) {
                    shaft.add(q);
                    q = q.relative(d);
                }
                if (!shaft.isEmpty() && Acts.level().getBlockState(q).canBeReplaced() && (best == null || shaft.size() < best.size())) {
                    best = shaft;
                }
            }
            if (best == null) {
                continue;
            }
            for (int i = 0; i < best.size(); i++) {
                waits.put(best.get(i), i == 0 ? p : best.get(i - 1));
            }
            doing = "opening the way to a hole";
            List<BlockPos> digs = new ArrayList<>(best.reversed());
            if (!Acts.level().getBlockState(p).canBeReplaced()) { // no hole but something wrong, a tree trunk it has built around
                digs.add(p);
            }
            return Guard.asked(plan::containsKey, new Job.Script() {
                private int n;

                @Override
                Job next() {
                    if (n >= digs.size()) {
                        return done("ok");
                    }
                    BlockPos q = digs.get(n++);
                    return Tools.then(Acts.reach(q, false), () -> new Acts.Dig(q, true), r -> Tools.then(
                            new Acts.Walk(f -> reaches(f, q) && !f.equals(q), f -> Math.max(0, Acts.Walk.flat(f, q) - 3), false, "a hole at " + Things.at(p)).builds(),
                            () -> bore(q), no -> Job.pause(1)));
                }
            });
        }
        return Job.pause(1);
    }

    private String used() {
        Map<String, Integer> n = new java.util.TreeMap<>();
        plan.values().stream().filter(b -> !b.isAir()).forEach(b -> n.merge(Things.id(b), 1, Integer::sum));
        return Things.list(n);
    }

    private int missed = Integer.MAX_VALUE;

    private Job finish() {
        List<BlockPos> left = new ArrayList<>();
        plan.forEach((p, s) -> {
            if (!right(p, s) && (s.isAir() || amount(s) > 0)) {
                left.add(p);
            }
        });
        boolean better = left.size() < missed;
        missed = Math.min(missed, left.size());
        if (!left.isEmpty() && (rounds++ < 2 || better && rounds < 8)) { // once more round, now that everything else stands
            bad.clear();
            tries.clear();
            stage = 0;
            asked.clear();
            return unlock(left);
        }
        BlockPos me = Works.here();
        boolean outside = plan.keySet().stream().noneMatch(p -> p.closerThan(me, 2.5));
        if (!outside && stage == 4) { // not inside of what it has just closed
            stage = 5;
            Acts.Walk out = new Acts.Walk(q -> plan.keySet().stream().noneMatch(p -> p.closerThan(q, 3)), q -> 0, false, "outside");
            out.patience = 1;
            return Tools.then(out, () -> Job.pause(1), r -> {
                site.open = true; // through its own wall, and that is mended from outside
                Companion.log("has built itself in; goes out through its own wall");
                Acts.Walk dig = new Acts.Walk(q -> plan.keySet().stream().noneMatch(p -> p.closerThan(q, 3)), q -> 0, true, "outside");
                Job job = dig.anyhow();
                return Guard.asked(plan::containsKey, Tools.then(job, () -> {
                    site.open = false;
                    stage = 0;
                    rounds = 1;
                    return Job.pause(1);
                }));
            });
        }
        Multa.cur.site = null;
        String where = "Finished at " + Things.at(middle) + ": ";
        String wrong = left.isEmpty() ? "everything is as drawn (" + used() + ")" : left.size() + " of " + all + " blocks are not as drawn: " + differences(plan, 12) + (why.isEmpty() ? "" : " (" + why + ")");
        return left.size() > all / 2
                ? fail("only " + (all - left.size()) + " of " + all + " blocks stand; " + wrong)
                : done("ok: " + where + wrong + "; set " + set + " blocks" + (dug > 0 ? ", dug " + dug + " out of the way" : "")
                        + (scaffolds > 0 ? site.laid.isEmpty() ? ", scaffolding used and taken down again" : ", " + site.laid.size() + " blocks of scaffolding are still there" : "") + ".");
    }

    private Job pause(String reason) {
        Multa.cur.site = null;
        int stand = all - todo().size();
        return fail("paused at " + stand + " of " + all + " blocks, because " + reason + ". Solve that (chests, craft, get, or another block with design), then call build with the same plan again: it goes on where it stopped");
    }

    /** Only what is not as drawn, in the numbers of the world. */
    static String differences(Map<BlockPos, BlockState> plan, int most) {
        Map<String, List<BlockPos>> out = new TreeMap<>();
        plan.forEach((p, s) -> {
            BlockState there = Acts.level().getBlockState(p);
            if (!Design.same(s, there)) {
                String what = s.isAir() ? "not empty (" + Things.id(there) + ")"
                        : there.canBeReplaced() ? "missing " + Things.id(s)
                                : there.getBlock() == s.getBlock() ? Things.id(s) + " turned another way" : Things.id(there) + " instead of " + Things.id(s);
                out.computeIfAbsent(what, k -> new ArrayList<>()).add(p);
            }
        });
        List<String> lines = new ArrayList<>();
        out.forEach((k, v) -> lines.add(v.size() + " " + k + " at " + String.join(", ", v.stream().sorted().limit(Math.max(2, most / out.size())).map(Things::at).toList()) + (v.size() > Math.max(2, most / out.size()) ? ", ..." : "")));
        return lines.isEmpty() ? "none" : String.join("; ", lines);
    }

    @Override
    public void cancel() {
        super.cancel();
        Multa.cur.site = null;
    }

    @Override
    public String progress() {
        String now = super.progress();
        return "building " + design.name + ": " + (doing.isEmpty() ? now : doing + (now.isEmpty() ? "" : " > " + now));
    }

    // ---- where it goes

    private static Rotation rotation(String turn) {
        return switch (turn) {
            case "east" -> Rotation.CLOCKWISE_90;
            case "south" -> Rotation.CLOCKWISE_180;
            case "west" -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    /** The design in the world: at is the middle of its ground (or its lowest corner), turn is the way one looks at its front. */
    static Map<BlockPos, BlockState> place(Design.Cells cells, BlockPos at, String turn, boolean corner) {
        Design.Box b = Design.bounds(cells);
        Rotation r = rotation(turn);
        BlockPos pivot = new BlockPos(b.x() + b.w() / 2, b.y(), -(b.z() + b.d() / 2));
        Map<BlockPos, BlockState> out = new HashMap<>();
        cells.forEach((p, s) -> out.put(at.offset(p.subtract(pivot).rotate(r)), s.rotate(r)));
        if (!corner) {
            return out;
        }
        int x = out.keySet().stream().mapToInt(BlockPos::getX).min().orElse(0), z = out.keySet().stream().mapToInt(BlockPos::getZ).min().orElse(0);
        Map<BlockPos, BlockState> moved = new HashMap<>();
        out.forEach((p, s) -> moved.put(p.offset(at.getX() - x, 0, at.getZ() - z), s));
        return moved;
    }

    /** The middle of the ground of a design whose lowest corner is there. */
    static BlockPos middle(Design.Cells cells, BlockPos corner, String turn) {
        Set<BlockPos> there = place(cells, corner, turn, false).keySet();
        int x = there.stream().mapToInt(BlockPos::getX).min().orElse(corner.getX()), z = there.stream().mapToInt(BlockPos::getZ).min().orElse(corner.getZ());
        return corner.offset(corner.getX() - x, 0, corner.getZ() - z);
    }

    /** Reads a box of the world as a design, seen in the direction turn. */
    static Design.Cells read(BlockPos a, BlockPos b, String turn, java.util.function.Predicate<BlockPos> part) {
        Rotation back = switch (turn) {
            case "east" -> Rotation.COUNTERCLOCKWISE_90;
            case "south" -> Rotation.CLOCKWISE_180;
            case "west" -> Rotation.CLOCKWISE_90;
            default -> Rotation.NONE;
        };
        Design.Cells raw = new Design.Cells();
        for (BlockPos p : BlockPos.betweenClosed(a, b)) {
            BlockState s = Acts.level().getBlockState(p);
            if (!s.isAir() && s.getFluidState().isEmpty() && part.test(p)) {
                raw.put(p.immutable().subtract(a).rotate(back), s.rotate(back));
            }
        }
        Design.Box box = Design.bounds(raw);
        Design.Cells out = new Design.Cells();
        raw.forEach((p, s) -> out.put(p.offset(-box.x(), -box.y(), box.z()), s));
        return out;
    }

    /** All that hangs together with this block and is not just the ground. */
    static Set<BlockPos> whole(BlockPos start) {
        String first = Things.id(Acts.level().getBlockState(start));
        Set<BlockPos> seen = new HashSet<>(List.of(start));
        java.util.ArrayDeque<BlockPos> todo = new java.util.ArrayDeque<>(seen);
        while (!todo.isEmpty() && seen.size() < Design.MOST) {
            BlockPos p = todo.poll();
            for (BlockPos q : BlockPos.betweenClosed(p.offset(-1, -1, -1), p.offset(1, 1, 1))) {
                BlockState s = Acts.level().getBlockState(q);
                String id = Things.id(s);
                if (s.isAir() || !s.getFluidState().isEmpty() || s.canBeReplaced() || !q.closerThan(start, 48) || seen.contains(q)
                        || !id.equals(first) && !Guard.byPeople(Acts.level(), q)
                                && id.matches("grass_block|dirt|stone|deepslate|sand|gravel|coarse_dirt|podzol|andesite|diorite|granite|tuff|bedrock|snow_block|clay|netherrack|end_stone|.*_ore|.*_leaves")) {
                    continue;
                }
                BlockPos i = q.immutable();
                seen.add(i);
                todo.add(i);
            }
        }
        return seen;
    }

    /** Edges of light around the place, so that everybody sees where it will stand. */
    static void outline(Map<BlockPos, BlockState> plan) {
        if (plan.isEmpty()) {
            return;
        }
        int[] a = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, b = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (BlockPos p : plan.keySet()) {
            int[] v = {p.getX(), p.getY(), p.getZ()};
            for (int i = 0; i < 3; i++) {
                a[i] = Math.min(a[i], v[i]);
                b[i] = Math.max(b[i], v[i] + 1);
            }
        }
        for (int i = 0; i < 3; i++) {
            int j = (i + 1) % 3, k = (i + 2) % 3;
            for (int s = 0; s < 4; s++) {
                for (int v = a[i]; v <= b[i]; v++) {
                    double[] q = new double[3];
                    q[i] = v;
                    q[j] = (s & 1) == 0 ? a[j] : b[j];
                    q[k] = (s & 2) == 0 ? a[k] : b[k];
                    Acts.level().sendParticles(ParticleTypes.END_ROD, q[0], q[1], q[2], 1, 0, 0, 0, 0);
                }
            }
        }
    }
}
