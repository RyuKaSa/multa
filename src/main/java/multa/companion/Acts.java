package multa.companion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The small things a body does: turn, walk, dig, place, open, hit. Everything else is made of these. */
final class Acts {
    static Body me() {
        return Multa.cur.body;
    }

    static ServerLevel level() {
        return me().level();
    }

    static void face(Vec3 at) {
        Vec3 d = at.subtract(me().getEyePosition());
        turn((float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG) - 90, (float)
                -(Mth.atan2(d.y, d.horizontalDistance()) * Mth.RAD_TO_DEG));
    }

    static void turn(float yaw, float pitch) {
        me().setYRot(Mth.wrapDegrees(yaw));
        me().setXRot(Math.clamp(pitch, -90F, 90F));
        me().setYHeadRot(me().getYRot());
    }

    static void swing() {
        Game.swing(me());
    }

    static void still() {
        me().zza = 0;
        me().xxa = 0;
        me().setJumping(false);
        me().setSprinting(false);
        me().setShiftKeyDown(false);
    }

    static BlockHitResult ray(Vec3 to) {
        return level().clip(new ClipContext(
                me().getEyePosition(), to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, me()));
    }

    /** A point of this block that can really be seen and reached, or null. */
    static BlockHitResult sight(BlockPos p) {
        return me().isWithinBlockInteractionRange(p, 0) ? sight(p, me().getEyePosition()) : null;
    }

    /** Is any side of this block in view, however far away? */
    static boolean seen(BlockPos p) {
        return sight(p, me().getEyePosition()) != null;
    }

    /** Would it be seen and reached by somebody standing there? */
    private static boolean visible(BlockPos p, BlockPos feet) {
        Vec3 eye = Vec3.atBottomCenterOf(feet).add(0, 1.62, 0);
        return new AABB(p).distanceToSqr(eye) < 4.2 * 4.2 && sight(p, eye) != null;
    }

    private static BlockHitResult sight(BlockPos p, Vec3 eye) {
        Vec3 middle = Vec3.atCenterOf(p);
        List<Vec3> points = new ArrayList<>(List.of(middle));
        for (Direction d : Direction.values()) {
            points.add(middle.add(d.getStepX() * 0.45, d.getStepY() * 0.45, d.getStepZ() * 0.45));
        }
        var shape = level().getBlockState(p).getShape(level(), p);
        if (!shape.isEmpty()) {
            points.add(shape.bounds().getCenter().add(p.getX(), p.getY(), p.getZ()));
        }
        Direction part = Net.side(p); // on a cable only the terminal itself opens
        if (part != null) {
            points = List.of(middle.add(part.getStepX() * 0.45, part.getStepY() * 0.45, part.getStepZ() * 0.45));
        }
        for (Vec3 v : points) {
            BlockHitResult hit = level().clip(new ClipContext(
                    eye,
                    eye.add(v.subtract(eye).scale(1.02)),
                    ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE,
                    me()));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(p) && (part == null || hit.getLocation().distanceTo(v) < 0.2)) {
                return hit;
            }
        }
        return null;
    }

    static int have(Predicate<ItemStack> what) {
        int n = 0;
        for (int i = 0; i < 41; i++) {
            ItemStack s = me().getInventory().getItem(i);
            n += what.test(s) ? s.getCount() : 0;
        }
        return n;
    }

    static int have(String item) {
        return have(s -> !s.isEmpty() && Things.id(s).equals(item));
    }

    static int slot(Predicate<ItemStack> what) {
        for (int i = 0; i < 36; i++) {
            ItemStack s = me().getInventory().getItem(i);
            if (!s.isEmpty() && what.test(s)) {
                return i;
            }
        }
        return -1;
    }

    /** Takes the stack from this slot into the hand; from the bag it changes places with something on the hotbar. */
    static void hold(int slot) {
        var inv = me().getInventory();
        if (slot >= 9) {
            int hot = inv.getSuitableHotbarSlot();
            ItemStack a = inv.getItem(hot), b = inv.getItem(slot);
            inv.setItem(hot, b);
            inv.setItem(slot, a);
            slot = hot;
        }
        if (inv.getSelectedSlot() != slot) {
            inv.setSelectedSlot(slot);
        }
    }

    static boolean hold(Predicate<ItemStack> what) {
        if (!me().getMainHandItem().isEmpty() && what.test(me().getMainHandItem())) {
            return true;
        }
        int s = slot(what);
        if (s >= 0) {
            hold(s);
        }
        return s >= 0;
    }

    static int freeSlots() {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            n += me().getInventory().getItem(i).isEmpty() ? 1 : 0;
        }
        return n;
    }

    /** The quickest tool that also gets the drops; or an empty hand rather than wearing out a sword. */
    static void bestTool(BlockState s) {
        int best = -1;
        float speed = 1;
        for (int i = 0; i < 36; i++) {
            ItemStack t = me().getInventory().getItem(i);
            if (t.isEmpty() || t.isDamageableItem() && t.getMaxDamage() - t.getDamageValue() < 3) {
                continue;
            }
            float v = t.getDestroySpeed(s) + (s.requiresCorrectToolForDrops() && t.isCorrectToolForDrops(s) ? 100 : 0);
            if (v > speed) {
                speed = v;
                best = i;
            }
        }
        if (Multa.cur.thrift && best >= 0 && me().getInventory().getItem(best).isDamageableItem()) {
            int uses = me().getInventory().getItem(best).getMaxDamage();
            for (int i = 0; i < 36; i++) { // plain rock goes with the simplest pickaxe that is still quick enough
                ItemStack t = me().getInventory().getItem(i);
                if (t.isDamageableItem()
                        && t.getMaxDamage() < uses
                        && t.getMaxDamage() - t.getDamageValue() >= 3
                        && t.getDestroySpeed(s) >= 4
                        && (!s.requiresCorrectToolForDrops() || t.isCorrectToolForDrops(s))) {
                    uses = t.getMaxDamage();
                    best = i;
                }
            }
        }
        if (best >= 0) {
            hold(best);
        } else if (me().getMainHandItem().isDamageableItem()) {
            int other = slot(t -> !t.isDamageableItem());
            if (other >= 0) {
                hold(other);
            }
        }
    }

    static boolean canHarvest(BlockState s) {
        return !s.requiresCorrectToolForDrops()
                || slot(t -> t.isCorrectToolForDrops(s)
                                && (!t.isDamageableItem() || t.getMaxDamage() - t.getDamageValue() >= 3))
                        >= 0;
    }

    private static final List<String> TOOLS = List.of(
            "wooden_pickaxe",
            "stone_pickaxe",
            "iron_pickaxe",
            "diamond_pickaxe",
            "wooden_shovel",
            "wooden_axe",
            "wooden_hoe",
            "wooden_sword",
            "shears");

    /** The simplest tool with which this block drops something, or an empty text if none is known. */
    static String toolFor(BlockState s) {
        return TOOLS.stream()
                .filter(t -> Recipes.stack(t).isCorrectToolForDrops(s))
                .findFirst()
                .orElse("");
    }

    /** Why this block cannot be dug usefully right now. */
    static String lacks(BlockState s) {
        String tool = toolFor(s);
        int old = slot(t -> t.isCorrectToolForDrops(s));
        return Things.id(s) + " drops nothing without " + (tool.isEmpty() ? "a special tool" : "a " + tool)
                + (tool.matches("(wooden|stone|iron)_.*") ? " or better" : "")
                + (old < 0
                        ? ", and there is none in your bag"
                        : "; your " + Things.id(me().getInventory().getItem(old))
                                + " is nearly broken, so I keep it (the tool repair mends it at an anvil)")
                + ". Get or craft a new one first";
    }

    /** What it builds steps and bridges from. */
    private static final java.util.regex.Pattern RUBBLE = java.util.regex.Pattern.compile(
            "dirt|coarse_dirt|cobblestone|cobbled_deepslate|stone|deepslate|andesite|diorite|granite|tuff|netherrack|blackstone|basalt|end_stone|sulfur|cinnabar");

    static boolean rubble(ItemStack s) {
        Builder.Site site = Builder.site();
        return !s.isEmpty() && RUBBLE.matcher(Things.id(s)).matches() && (site == null || site.away
                || !site.materials.contains(Things.id(s)) && canHarvest(net.minecraft.world.level.block.Block.byItem(s.getItem()).defaultBlockState())); // scaffolding has to come down again
    }

    /** One of the blocks it uses for that, whatever it can do with it now. */
    static boolean filler(BlockState s) {
        return RUBBLE.matcher(Things.id(s)).matches();
    }

    // ---- walking

    /** Walks until the goal holds. With digs it also makes its way through ground that the rules allow. */
    /** For tests: every plan of a walk and every block goes into the log. */
    static final boolean TRACE = Boolean.getBoolean("multa.trace");

    static final class Walk implements Job {
        private final Predicate<BlockPos> goal;
        private final ToDoubleFunction<BlockPos> left;
        private final boolean digs;
        private final String to;
        private Route route;
        private List<BlockPos> path;
        private int at, still, plans, fruitless;
        private BlockPos stuck;
        private boolean hardly;
        /** For how long it has been trying the same step; jumping on the spot is no progress either. */
        private int same, step = -1;

        private final java.util.Set<Long> avoid = new java.util.HashSet<>();
        private double before = Double.MAX_VALUE;
        /** After how many plans without getting closer it gives up. */
        int patience = 4;

        private Job dig;
        /** No way on foot: for this plan it may dig stairs, with bare hands if need be, and set blocks under itself. */
        private boolean escaping;
        /** Plans made the hard way so far, and those on foot that led nowhere. */
        private int hard, lost;
        /** May it change the land when there is no other way? Not where a closed door means that nobody shall come in. */
        boolean adapts;
        private Vec3 last = Vec3.ZERO;

        Walk(Predicate<BlockPos> goal, ToDoubleFunction<BlockPos> left, boolean digs, String to) {
            this.goal = goal;
            this.left = left;
            this.digs = digs;
            this.to = to;
            adapts = digs;
        }

        /** If need be with stairs, steps and bridges of its own. */
        Walk anyhow() {
            adapts = true;
            return this;
        }

        static Walk near(BlockPos target, double distance, boolean digs) {
            double d = distance * distance;
            Walk w = new Walk(p -> p.distSqr(target) <= d, p -> flat(p, target) * (digs ? 3 : 1), digs, Things.at(target));
            w.aimed = target.immutable();
            return w;
        }

        /** To a creature: near it and with nothing in between, so not to the other side of its wall. */
        static Walk to(Entity e) {
            BlockPos target = e.blockPosition();
            Vec3 eye = e.getEyePosition();
            return new Walk(
                    p -> p.distSqr(target) <= 5
                            && level().clip(new ClipContext(
                                                    Vec3.atBottomCenterOf(p).add(0, 1.62, 0),
                                                    eye,
                                                    ClipContext.Block.COLLIDER,
                                                    ClipContext.Fluid.NONE,
                                                    me()))
                                            .getType()
                                    == HitResult.Type.MISS,
                    p -> flat(p, target),
                    false,
                    Things.at(target));
        }

        static double flat(BlockPos p, BlockPos q) {
            double x = Math.abs(p.getX() - q.getX()), z = Math.abs(p.getZ() - q.getZ());
            return Math.max(x, z) + 0.42 * Math.min(x, z) + 0.6 * Math.abs(p.getY() - q.getY());
        }

        /** With scaffolding from the start: it is known already that there is no way on foot. */
        private boolean builds;

        /** Over a wall with steps it takes away again; it digs nothing for that. */
        private boolean steps;
        private boolean over;

        Walk steps() {
            steps = true;
            return this;
        }

        Walk builds() {
            builds = adapts = true;
            return this;
        }

        /** In the middle of digging or building its way; then a new plan for every step of the player would never get anywhere. */
        boolean busy() {
            return escaping && path != null;
        }

        /** The place itself, if it is one. */
        private BlockPos aimed;
        /** Where it goes first to get around something, and how often it has tried that. */
        private BlockPos side;
        private int sides;

        private void detour(BlockPos here) {
            double a = Math.atan2(aimed.getZ() - here.getZ(), aimed.getX() - here.getX()) + new double[] {1.6, -1.6, 0.8, -0.8, 0, 3.1, 2.3, -2.3}[sides % 8];
            int far = 14 + 7 * (sides / 2);
            side = here.offset((int) Math.round(Math.cos(a) * far), 0, (int) Math.round(Math.sin(a) * far));
            sides++;
            fruitless = 0;
            before = Double.MAX_VALUE;
            if (TRACE) {
                Companion.log("goes around by " + Things.at(side));
            }
        }

        /** Through rock every block up costs as much as a stair to dig; a guess that ignores this looks everywhere but upwards. */
        private double through(BlockPos p) {
            double x = Math.abs(p.getX() - aimed.getX()), z = Math.abs(p.getZ() - aimed.getZ());
            return (aimed.getY() > p.getY() + 5 ? 1.5 : 7) * (Math.max(x, z) + 0.42 * Math.min(x, z)) + 20 * Math.max(0, aimed.getY() - p.getY()) + 5 * Math.max(0, p.getY() - aimed.getY());
        }

        private Route plan(BlockPos here) {
            // digging costs far more than walking: only a bold guess of what is left gets through many blocks of ground
            if (side != null) { // around what blocks the straight way, a lake overhead for example
                BlockPos s = side;
                Route r = new Route(level(), here, p -> Math.hypot(p.getX() - s.getX(), p.getZ() - s.getZ()) <= 3, p -> 7 * Math.hypot(p.getX() - s.getX(), p.getZ() - s.getZ()) + 4 * Math.abs(p.getY() - s.getY()), true, true);
                r.blocks = have(Acts::rubble);
                r.leap = 3;
                r.avoid = avoid;
                flooded = r.flooded = me().isInWater();
                return r;
            }
            Route r = new Route(level(), here, goal, escaping && aimed != null && aimed.getY() > here.getY() + 5 ? this::through : escaping && !digs ? p -> left.applyAsDouble(p) * 6 : left, digs || escaping, escaping);
            r.tidies = over;
            r.blocks = escaping ? have(Acts::rubble) : over ? Math.min(5, have(Acts::rubble)) : -1;
            r.leap = escaping ? Math.max(3, Math.min(12, 3 + (int) me().getHealth() - 12)) : 3; // each block more costs half a heart; six hearts stay
            r.avoid = avoid;
            r.wary = Multa.cur.thrift && digs;
            flooded = r.flooded = isAir || escaping && me().isInWater();
            return r;
        }

        /** Jumps and sets a block under itself. */
        private static String rise(BlockPos from, Predicate<ItemStack> what) {
            Vec3 me = me().position();
            double x = from.getX() + 0.5 - me.x, z = from.getZ() + 0.5 - me.z;
            if (Math.hypot(x, z) > 0.2) {
                turn((float) (Mth.atan2(z, x) * Mth.RAD_TO_DEG) - 90, 30);
                me().zza = 0.4F;
                me().setJumping(false);
                return null;
            }
            me().zza = 0;
            me().setSprinting(false);
            me().setJumping(me().onGround());
            String r = me.y >= from.getY() + 1.0 ? place(from, what) : null;
            if (r != null && Job.ok(r)) {
                Multa.cur.litter.laid(from, true);
            }
            return r;
        }

        private String end(String text) {
            still();
            return text;
        }

        /** A way that does not lead to the end: no bridge over an abyss for it, at whose tip it would stand without blocks. */
        private List<BlockPos> ashore(List<BlockPos> way) {
            for (int i = 1; i < way.size(); i++) {
                BlockPos p = way.get(i);
                boolean deep = !level().getBlockState(p).is(net.minecraft.tags.BlockTags.CLIMBABLE);
                for (int d = 0; d <= 5 && deep; d++) {
                    var s = Route.state(level(), p.below(d));
                    deep = s.getFluidState().isEmpty() && s.getCollisionShape(level(), p.below(d)).isEmpty();
                }
                if (deep) {
                    return new ArrayList<>(way.subList(0, i));
                }
            }
            return way;
        }

        private int waited;

        private boolean surrounded(BlockPos p) {
            for (int i = 0; i < 9; i++) {
                if (level().getChunkSource().getChunkNow((p.getX() >> 4) + i % 3 - 1, (p.getZ() >> 4) + i / 3 - 1) == null) {
                    return false;
                }
            }
            return true;
        }

        private BlockPos feet() {
            BlockPos p = me().blockPosition();
            p = me().onGround() && me().getY() - p.getY() > 0.52 ? p.above() : p; // on a bed for example
            if (me().onGround() && !me().isInWater() && level().getBlockState(p.below()).getCollisionShape(level(), p.below()).isEmpty() && level().getBlockState(p).getCollisionShape(level(), p).isEmpty()) {
                BlockPos holds = null; // over the edge of a drop only the block beside it carries it: that is where it stands
                for (int x = -1; x <= 1; x++) {
                    for (int z = -1; z <= 1; z++) {
                        BlockPos q = p.offset(x, 0, z);
                        double dx = Math.abs(q.getX() + 0.5 - me().getX()), dz = Math.abs(q.getZ() + 0.5 - me().getZ());
                        if (dx < 0.82 && dz < 0.82 && Route.stands(level(), q) && Route.free(level(), q, true) && Route.free(level(), q.above(), false)
                                && (holds == null || q.distToCenterSqr(me().position()) < holds.distToCenterSqr(me().position()))) {
                            holds = q;
                        }
                    }
                }
                return holds == null ? p : holds;
            }
            return p;
        }

        private static boolean digsUp(BlockPos p) {
            return level().dimensionType().hasSkyLight() && p.getY() < level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ()) - 4;
        }

        /** Only for the way to the next breath: water may stand beside what it digs. */
        private boolean isAir, flooded;

        private static Walk breath(Predicate<BlockPos> goal, boolean digs) {
            Walk w = new Walk(goal, p -> 0, digs, "air");
            w.isAir = true;
            w.adapts = false;
            w.patience = digs ? 2 : 0;
            return w;
        }

        @Override
        public String tick() {
            if (dig != null) {
                String r = dig.tick();
                if (r == null) {
                    return null;
                }
                dig = null;
                if (!Job.ok(r)) {
                    path = drop(1);
                }
            }
            BlockPos here = feet();
            if (path == null) {
                if (!me().onGround() && !me().isInWater() && !me().onClimbable() && still++ < 40) {
                    still();
                    return null;
                }
                if (route == null) {
                    if (goal.test(here)) {
                        return end("ok: at " + to);
                    }
                    if (!surrounded(here) && waited < 200) { // land that is not there yet looks like a wall
                        if (waited++ == 40) {
                            Companion.log("waits at " + Things.at(here) + ": the land around it is not loaded yet");
                        }
                        still();
                        return null;
                    }
                    waited = 0;
                    double now = left.applyAsDouble(here);
                    fruitless = now < before - 1.5 ? 0 : fruitless + 1;
                    before = Math.min(before, now);
                    if (fruitless > 1 && escaping && side == null && aimed != null && sides < 8 && patience >= 4 && aimed.getY() > here.getY() + 3) {
                        detour(here);
                    }
                    if (fruitless > patience && steps && !over && !escaping && have(Acts::rubble) > 0) { // a pen without a gate: a step in front of its wall
                        over = true;
                        fruitless = plans = 0;
                        stuck = null;
                        avoid.clear();
                    }
                    if (fruitless > patience || plans++ > 60 + 6 * sides) {
                        if (TRACE) {
                            StringBuilder b = new StringBuilder("gives up; around " + Things.at(here) + " at y " + me().getY() + ":");
                            for (int i = 0; i < 9; i++) {
                                for (int y = -1; y < 3; y++) {
                                    b.append(y < 0 ? " | " : " ").append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level().getBlockState(here.offset(i % 3 - 1, y, i / 3 - 1)).getBlock()).getPath());
                                }
                            }
                            Companion.log(b + "; avoids " + avoid.size());
                        }
                        return end(FAILED + "no way to " + to + (adapts ? ", not even by digging or with blocks from the bag" : " on foot") + "; stopped at "
                                + Things.at(here));
                    }
                    still();
                    if (fruitless == 0) {
                        lost = 0;
                    }
                    escaping = builds || adapts && patience >= 4 && (lost >= 2 || hard >= 4);
                    route = plan(here);
                    route.most = patience < 4 ? 2500 : Route.MOST;
                }
                if (!route.step()) {
                    return null;
                }
                if (!route.complete && !escaping && adapts && patience >= 4) {
                    lost++;
                    BlockPos last = route.path.isEmpty() ? here : route.path.getLast();
                    boolean deeper = aimed != null && digsUp(here) && aimed.getY() > here.getY() + 3 && last.getY() < here.getY() + 3 && digsUp(last); // a cave that leads on, but not up
                    if (route.enclosed || deeper) { // shut in, for example in a pit it dug itself
                        escaping = true;
                        over |= route.enclosed && have(Acts::rubble) > 0; // blocks of its own as steps, where else none may be set; they are taken away again
                        route = plan(here);
                        return null;
                    }
                }
                hard += escaping ? 1 : 0;
                path = route.complete ? route.path : ashore(route.path);
                boolean complete = route.complete;
                if (side != null) { // once there, or as near as it gets, it looks up again
                    side = null;
                    before = Double.MAX_VALUE;
                    complete = false;
                    if (path.size() < 2) {
                        path = drop(2);
                        route = null;
                        return null;
                    }
                }
                if (TRACE) {
                    Companion.log("plan to " + to + " " + (escaping ? "hard" : "on foot") + (complete ? "" : ", not to the end") + (route.enclosed ? ", shut in" : "") + ", looked at " + route.looked + ": " + Tools.cut(String.join(" > ", path.stream().map(Things::at).toList()), 900) + " | fruitless " + fruitless + " lost " + lost + " hard " + hard);
                }
                route = null;
                at = 1;
                still = 0;
                if (path.size() < 2) {
                    path = drop(3);
                    if (!complete && !goal.test(here)) { // the same search from the same place would find the same nothing
                        if (!escaping && adapts && patience >= 4) {
                            lost = Math.max(lost, 2); // not on foot, then: by digging
                        } else if (here.equals(stuck) && hardly == escaping) {
                            fruitless = Math.max(fruitless, patience);
                        }
                        stuck = here;
                        hardly = escaping;
                    }
                    return goal.test(here) || complete ? end("ok: at " + to) : null;
                }
                BlockPos over = me().blockPosition();
                if (me().onGround() && over.getY() == here.getY() && !over.equals(here)) { // from the edge back onto the block first
                    path = new java.util.ArrayList<>(path);
                    path.addFirst(over);
                }
                if (!complete && path.size() > 40) { // the rest is planned again from closer
                    path = path.subList(0, path.size() - 8);
                }
            }
            if (at >= path.size()) {
                path = drop(4);
                still = 0;
                return null;
            }
            if (!path.get(at - 1).closerThan(here, 4) && !path.get(at).closerThan(here, 4)) { // something else has moved it meanwhile
                path = drop(5);
                return null;
            }
            BlockPos next = path.get(at);
            same = at == step ? same + 1 : 0;
            step = at;
            turned = same == 0 ? 0 : turned;
            if (same > 100) {
                Companion.log("a step does not work: from " + Things.at(path.get(at - 1)) + " to " + Things.at(next) + ", standing at "
                        + String.format(java.util.Locale.ROOT, "%.2f %.2f %.2f", me().getX(), me().getY(), me().getZ()) + "; there: "
                        + Things.id(level().getBlockState(next.below())) + ", " + Things.id(level().getBlockState(next)) + ", " + Things.id(level().getBlockState(next.above()))
                        + "; here: " + Things.id(level().getBlockState(me().blockPosition())) + ", " + Things.id(level().getBlockState(me().blockPosition().above())) + "; above me: " + Things.id(level().getBlockState(here.above(2))) + (me().isInWater() ? "; in water" : "") + (me().onGround() ? "; on ground" : ""));
                avoid.add(next.asLong());
                path = drop(6);
                same = 0;
                still();
                return null;
            }
            if (me().isInWater() && !escaping && me().getFoodData().getFoodLevel() > 6 && lane() >= (swims ? 3 : 7)) {
                swim();
                return null;
            }
            swims = false;
            Vec3 aim = Vec3.atBottomCenterOf(next), me = me().position();
            double flat = Math.hypot(aim.x - me.x, aim.z - me.z), up = next.getY() - me.y;
            BlockPos from = path.get(at - 1);
            if (!me().onClimbable() && !escaping && (me().isInWater() ? up > 2.2 : me().onGround() && up > 1.3)) { // slipped back down
                path = drop(7);
                return null;
            }
            boolean pillar = (escaping || over) && next.equals(from.above()) && !Route.stands(level(), next);
            if (!pillar && flat < 0.35 && up < (me().onGround() || me().onClimbable() ? 0.6 : 0.05) && up > -0.9 || flat < 0.35 && me().isInWater() && Math.abs(up) < 0.8) {
                at++;
                still = 0;
                return null;
            }
            Multa.cur.doors.passes(from, next, at + 1 < path.size() ? path.get(at + 1) : next);
            for (BlockPos p : next.getY() > from.getY()
                    ? List.of(from.above(2), next.above(), next)
                    : List.of(next.above(Math.max(1, from.getY() - next.getY() + 1)), next.above(), next)) {
                boolean feet = p.equals(next);
                if (!Route.free(level(), p, feet)) {
                    if (!digs && !escaping || !Route.mayDig(level(), p, flooded)) {
                        path = drop(8);
                        return null;
                    }
                    still();
                    Dig d = new Dig(p, true);
                    d.bare = escaping;
                    dig = d;
                    Multa.cur.litter.digs(p);
                    return null;
                }
                openDoor(p);
            }
            openDoor(from);
            List<BlockPos> turn = turned >= 6 ? List.of() : Route.bumps(level(), from, next, false);
            if (turn != null) {
                for (BlockPos t : turn) { // a trapdoor in the way, open or shut
                    turned++;
                    Multa.cur.doors.turn(t);
                }
            }
            boolean bridge = (escaping || over) && next.getY() == from.getY() && !Route.stands(level(), next);
            still = me.distanceToSqr(last) < 0.0009 ? still + 1 : Math.max(0, still - 1);
            last = me;
            if (still > 25) {
                if (next.equals(against)) { // twice in vain: a current it cannot swim against, or something nobody can stand on
                    avoid.add(next.asLong());
                }
                against = next;
                path = drop(9);
                still = 0;
                return null;
            }
            if (pillar) {
                String r = rise(from, Acts::rubble);
                path = r == null || Job.ok(r) ? path : null;
                return null;
            }
            if (bridge) { // sneaks to the edge and sets the block against the side of the one it stands on
                me().setSprinting(false);
                me().setJumping(false);
                me().setShiftKeyDown(true);
                turn((float) (Mth.atan2(aim.z - me.z, aim.x - me.x) * Mth.RAD_TO_DEG) - 90, 60);
                me().zza = 0.3F;
                if (me().onGround() && Math.hypot(me.x - from.getX() - 0.5, me.z - from.getZ() - 0.5) > 0.55) {
                    if (Job.ok(place(next.below(), Acts::rubble))) {
                        Multa.cur.litter.laid(next.below(), false);
                    }
                }
                return null;
            }
            // with rock over the next step the head would hit it: down first, and pushing against it would only throw it up again
            boolean roof = !me().onGround() && !Route.free(level(), next.above(2), false), under = roof && up < (me().isInWater() ? -0.205 : -0.15); // in water it floats against the ceiling, and just fits through
            boolean dives = me().isInWater() && (up < -0.5 || under);
            // beside a deep hole a player crouches: then the game itself does not let one walk over the edge
            boolean edge = me().onGround() && !me().isInWater() && (cliff(here) || cliff(next)), down = next.getY() < Math.floor(me.y + 0.1);
            me().setShiftKeyDown(dives || edge && !down); // diving is the same key
            if (dives) {
                me().setDeltaMovement(me().getDeltaMovement().add(0, -0.04, 0)); // the game does this on the computer of the player
            }
            turn((float) (Mth.atan2(aim.z - me.z, aim.x - me.x) * Mth.RAD_TO_DEG) - 90, up > 0.5 ? -15 : 5);
            me().zza = flat < 0.15 || under ? 0 : edge && down ? 0.4F : 1;
            boolean straight = at + 2 < path.size()
                    && path.get(at + 2).getY() == next.getY()
                    && path.get(at + 1).getY() == next.getY();
            me().setSprinting(straight && !edge && me().getFoodData().getFoodLevel() > 6 && !me().isInWater());
            double rise = Route.height(level(), next) - me.y;
            me().setJumping(
                            me().isInWater()
                                    ? up > (roof ? 0.05 : -0.3)
                                    : rise > 0.6 && flat < 1.3 || me().onClimbable() && up > 0.1);
            return null;
        }

        private boolean swims;
        private int turned;
        private BlockPos against;

        /** So many steps ahead are open water of one height, deep enough to swim like a fish. */
        private int lane() {
            int n = 0;
            for (int i = at; i < path.size() && n < 12; i++, n++) {
                BlockPos p = path.get(i);
                if (p.getY() != path.get(at).getY() || !Route.wet(level(), p) || !Route.wet(level(), p.below()) || !Route.free(level(), p.above(), false)) {
                    break;
                }
            }
            return n;
        }

        /** As players do on a long way: under for a moment, then flat along the surface, three times as fast and with the head in the air. */
        private void swim() {
            Vec3 me = me().position();
            while (at < path.size() - 1 && Math.hypot(path.get(at).getX() + 0.5 - me.x, path.get(at).getZ() + 0.5 - me.z) < 1.5 && lane() > 1) {
                at++;
                still = same = 0;
            }
            BlockPos to = path.get(Math.min(at + Math.min(2, lane() - 1), path.size() - 1));
            still = me.distanceToSqr(last) < 0.0009 ? still + 1 : 0;
            last = me;
            if (still > 25) {
                path = drop(10);
                still = 0;
                swims = false;
                return;
            }
            boolean in = me().isSwimming();
            swims = true;
            double high = me.y - (to.getY() + 0.42); // where the eyes are just out of the water
            me().setShiftKeyDown(false);
            me().setSprinting(true);
            me().setJumping(false);
            if (!in) { // it begins only with the head under water
                me().setDeltaMovement(me().getDeltaMovement().add(0, -0.04, 0));
            }
            turn((float) (Mth.atan2(to.getZ() + 0.5 - me.z, to.getX() + 0.5 - me.x) * Mth.RAD_TO_DEG) - 90, in ? (float) Math.clamp(high * 60, -40, 25) : 30);
            me().zza = 1;
        }

        /** The path is over; the number says where in tick(), for the trace. */
        private List<BlockPos> drop(int why) {
            if (TRACE && path != null && at < path.size()) {
                Companion.log("drops its path (" + why + ") at " + Things.at(me().blockPosition()) + " before " + Things.at(path.get(Math.min(at, path.size() - 1))) + (me().isInWater() ? " in water" : "") + (me().onGround() ? " on ground" : ""));
            }
            return null;
        }

        /** Is there a fall of more than four blocks right beside this place? */
        private static boolean cliff(BlockPos p) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    boolean ground = false;
                    for (int y = 0; y >= -5 && !ground; y--) {
                        BlockPos q = p.offset(x, y, z);
                        BlockState s = level().getBlockState(q);
                        ground = !s.getCollisionShape(level(), q).isEmpty() || !s.getFluidState().isEmpty();
                    }
                    if (!ground) {
                        return true;
                    }
                }
            }
            return false;
        }

        private void openDoor(BlockPos p) {
            BlockState s = level().getBlockState(p);
            if ((s.getBlock() instanceof DoorBlock || s.getBlock() instanceof FenceGateBlock) && !s.getValue(BlockStateProperties.OPEN)) {
                Multa.cur.doors.open(p);
            }
        }

        @Override
        public void cancel() {
            if (dig != null) {
                dig.cancel();
            }
            still();
        }

        @Override
        public String progress() {
            return "walking to " + to;
        }
    }

    /** Takes back what was left lying in the small crafting grid of the bag. */
    static void emptyGrid() {
        for (var s : me().inventoryMenu.slots) {
            if (s.container instanceof net.minecraft.world.inventory.CraftingContainer && s.hasItem()) {
                ItemStack i = s.remove(64);
                Game.giveBack(me(), i);
            }
        }
    }

    /** Jumps and sets this block under itself. */
    static Job up(BlockPos feet, Predicate<ItemStack> what) {
        BlockPos from = feet.immutable();
        return new Job() {
            private int time;

            @Override
            public String tick() {
                if (!Route.free(level(), from.above(2), false)) {
                    return FAILED + "no room above your head; first dig " + Things.at(from.above(2));
                }
                if (slot(what) < 0) {
                    return FAILED + "no such block in the bag";
                }
                String r = time++ > 80 ? FAILED + "could not get up" : Walk.rise(from, what);
                if (r != null) {
                    still();
                }
                return Job.ok(r) ? "ok: you stand one higher now" : r;
            }

            @Override
            public void cancel() {
                still();
            }
        };
    }

    /** To a place from where the block can be seen and touched. */
    static Job reach(BlockPos target, boolean digs) {
        boolean was = !level().getBlockState(target).isAir();
        return new Job.Script() {
            private int tries;

            /** Somebody else was quicker: then no place shows it any more, and there is nothing to look for. */
            private boolean gone() {
                return was && level().hasChunkAt(target) && level().getBlockState(target).isAir();
            }

            @Override
            Job next() {
                if (gone()) {
                    still();
                    return done("ok");
                }
                if (sight(target) != null
                        || level().getBlockState(target).isAir() && me().isWithinBlockInteractionRange(target, 0)) {
                    still();
                    return done("ok");
                }
                if (tries == 2 && !Job.ok(last)) { // not even within two blocks: closer it will not get either
                    tries++;
                }
                return switch (tries++) {
                    case 0 -> new Walk(p -> gone() || visible(target, p), p -> Walk.flat(p, target), digs, Things.at(target));
                    case 1 -> Walk.near(target, 2.3, digs);
                    case 2 -> Walk.near(target, 1.5, digs);
                    default ->
                        fail(
                                Job.ok(last)
                                        ? "cannot see the block at " + Things.at(target) + " from anywhere close"
                                        : last);
                };
            }
        };
    }

    // ---- blocks

    /** Breaks one block that is within reach, at the speed of a player with that tool. */
    /** One step out of the lava, straight to the nearest place without it; there is no time for a plan. False if there is none. */
    static boolean fromLava() {
        BlockPos at = me().blockPosition(), best = null;
        double least = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(at.offset(-6, -2, -6), at.offset(6, 2, 6))) {
            double d = me().position().distanceToSqr(Vec3.atBottomCenterOf(p)) + (p.getY() > at.getY() + 1 ? 30 : 0);
            if (d < least + 12 && Route.free(level(), p, true) && Route.free(level(), p.above(), false) && Route.stands(level(), p)) {
                d += Route.lava(level(), p) ? 12 : 0; // the next one is better if it is not much farther
                if (d < least) {
                    least = d;
                    best = p.immutable();
                }
            }
        }
        if (best == null) {
            return false;
        }
        Vec3 to = Vec3.atBottomCenterOf(best), me = me().position();
        double flat = Math.hypot(to.x - me.x, to.z - me.z);
        me().setShiftKeyDown(false);
        turn((float) (Mth.atan2(to.z - me.z, to.x - me.x) * Mth.RAD_TO_DEG) - 90, 180);
        me().zza = flat < 0.15 ? 0 : 1;
        me().setSprinting(!me().isInLava());
        me().setJumping(me().isInLava() || me().onGround() && to.y - me.y > 0.55 && flat < 1.4);
        return true;
    }

    /** Under water: to air nearby; if there is none, it opens the ceiling, because water does not rise into the hole. */
    static final class Breathe implements Job {
        private Walk way = Walk.breath(p -> open(p.above()), false);
        private Dig dig;
        private BlockPos hole;
        private int up;

        private static boolean open(BlockPos p) {
            return Route.free(level(), p, false) && !Route.wet(level(), p);
        }

        /** Rock over water that would become a pocket of air. */
        private static boolean pocket(BlockPos p) {
            if (Route.free(level(), p, false) || !Route.mayDig(level(), p, true) || !Route.wet(level(), p.below())) {
                return false;
            }
            for (Direction d : Direction.values()) {
                if (d != Direction.DOWN && !level().getFluidState(p.relative(d)).isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        private static BlockPos ceiling(BlockPos p) {
            for (int i = 1; i <= 4; i++) {
                BlockPos q = p.above(i);
                if (pocket(q)) {
                    return q;
                }
                if (!Route.wet(level(), q)) {
                    return null;
                }
            }
            return null;
        }

        @Override
        public String tick() {
            if (dig != null) { // it sinks meanwhile: with the feet on the ground digging is five times as fast
                me().setJumping(false);
                me().zza = 0;
                if (!me().onGround()) {
                    me().setDeltaMovement(me().getDeltaMovement().add(0, -0.04, 0));
                }
                String r = dig.tick();
                if (r == null) {
                    return null;
                }
                dig = null;
                if (!Job.ok(r)) {
                    return r;
                }
            }
            if (hole == null && dig == null) { // straight up, if there is nothing but water over it
                BlockPos p = me().blockPosition().above();
                int n = 0;
                while (n < 40 && Route.wet(level(), p) && Route.free(level(), p, false)) {
                    p = p.above();
                    n++;
                }
                if (n > 1 && open(p)) {
                    Vec3 mid = Vec3.atBottomCenterOf(p), me = me().position();
                    double flat = Math.hypot(mid.x - me.x, mid.z - me.z);
                    turn((float) (Mth.atan2(mid.z - me.z, mid.x - me.x) * Mth.RAD_TO_DEG) - 90, -60);
                    me().zza = flat < 0.2 ? 0 : 0.3F;
                    me().setShiftKeyDown(false);
                    me().setJumping(true);
                    return null;
                }
            }
            if (hole != null) {
                Vec3 to = Vec3.atBottomCenterOf(hole), me = me().position();
                double flat = Math.hypot(to.x - me.x, to.z - me.z);
                turn((float) (Mth.atan2(to.z - me.z, to.x - me.x) * Mth.RAD_TO_DEG) - 90, -30);
                me().zza = flat < 0.15 ? 0 : flat < 0.6 ? 0.4F : 1;
                me().setJumping(true);
                return !me().isUnderWater() ? "ok" : up++ > 100 ? FAILED + "did not get up" : null;
            }
            String r = way.tick();
            if (r == null) {
                return null;
            }
            if (Job.ok(r) && way.digs) {
                hole = ceiling(me().blockPosition());
                if (hole == null) {
                    return FAILED + "no ceiling to open";
                }
                still();
                dig = new Dig(hole, true);
                dig.bare = true;
                return null;
            }
            if (!Job.ok(r) && !way.digs) {
                way = Walk.breath(p -> open(p.above()) || ceiling(p) != null, true);
                return null;
            }
            return r;
        }

        @Override
        public void cancel() {
            if (dig != null) {
                dig.cancel();
            }
            way.cancel();
        }

        @Override
        public String progress() {
            return "getting air";
        }
    }

    /** Would one fall far, or into lava, if this block were gone? */
    static boolean abyss(BlockPos p) {
        for (int y = 1; y <= 4; y++) {
            BlockState s = level().getBlockState(p.below(y));
            if (!s.getFluidState().isEmpty()) {
                return s.getFluidState().is(net.minecraft.tags.FluidTags.LAVA);
            }
            if (!s.getCollisionShape(level(), p.below(y)).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    static final class Dig implements Job {
        private final BlockPos pos;
        private final boolean through;
        private BlockState state;
        private float done;
        /** Also when nothing will drop, because the right tool is missing. */
        boolean bare;

        /** through: also when something thin is in front, as on the way through the ground. */
        Dig(BlockPos pos, boolean through) {
            this.pos = pos.immutable();
            this.through = through;
        }

        @Override
        public String tick() {
            BlockState now = level().getBlockState(pos);
            if (now.isAir()) {
                clean();
                return "ok";
            }
            if (state == null || now.getBlock() != state.getBlock()) {
                if (Route.hush() && !bare && !Multa.cur.thrift) {
                    return FAILED + "this is the deep dark: a warden hears digging and building, so I leave everything here alone";
                }
                String no = Guard.refuses(level(), pos);
                if (no != null) {
                    return FAILED + "the " + Things.id(now) + " at " + Things.at(pos) + " must stay: " + no;
                }
                if (pos.equals(Works.here().below()) && me().onGround() && abyss(pos)) {
                    return FAILED + "I stand on this block and there is a deep drop or lava under it";
                }
                if (now.getDestroySpeed(level(), pos) < 0) {
                    return FAILED + "this block cannot be broken";
                }
                if (!bare && !canHarvest(now)) {
                    return FAILED + lacks(now);
                }
                state = now;
                done = 0;
                bestTool(now);
            }
            if (!me().isWithinBlockInteractionRange(pos, 0) || !through && sight(pos) == null) {
                clean();
                return FAILED + "the block is out of reach";
            }
            face(Vec3.atCenterOf(pos));
            if (me().isInWater() && !me().onGround() && pos.getY() < me().getBlockY() && me().getDeltaMovement().y > -0.2) { // floating, it takes five times as long: down to the bottom first, as with the sneak key
                me().setDeltaMovement(me().getDeltaMovement().add(0, -0.04, 0));
            }
            long time = level().getGameTime();
            if (time < Multa.cur.armFree && Multa.cur.armFree - time < 20) {
                return null;
            }
            if (me().tickCount % 5 == 0) {
                swing();
            }
            boolean atOnce = done == 0;
            done += now.getDestroyProgress(me(), level(), pos);
            if (done < 1) {
                level().destroyBlockProgress(me().getId(), pos, (int) (done * 10));
                return null;
            }
            clean();
            // the game makes a player wait five ticks after a block and start anew; soft things go one per tick
            Multa.cur.armFree = time + (atOnce ? 1 : 7);
            me().gameMode.destroyBlock(pos);
            if (level().getBlockState(pos) == now) {
                return FAILED + "the block did not break";
            }
            Multa.cur.dug++;
            if (TRACE) {
                Companion.log("dug " + Things.id(state) + " at " + Things.at(pos) + " with " + Things.id(me().getMainHandItem()) + ", tick " + time);
            }
            return "ok";
        }

        private void clean() {
            level().destroyBlockProgress(me().getId(), pos, -1);
        }

        @Override
        public void cancel() {
            clean();
        }
    }

    /** Puts one block from the bag at this position; something solid has to be next to it. */
    static String place(BlockPos pos, Predicate<ItemStack> what) {
        if (Route.hush() && Multa.cur.brain.accompanies()) {
            return Job.FAILED + "this is the deep dark: a warden hears digging and building, so I leave everything here alone";
        }
        if (!level().getBlockState(pos).canBeReplaced()) {
            return Job.FAILED + "there is already " + Things.id(level().getBlockState(pos)) + " at " + Things.at(pos);
        }
        if (!hold(s -> s.getItem() instanceof BlockItem && what.test(s)
                || what.test(s)
                        && Things.id(s)
                                .matches(".*_(seeds|bucket)|carrot|potato|cocoa_beans|nether_wart|.*_berries"))) {
            return Job.FAILED + "no such block in the bag";
        }
        String no = Guard.dangerous(level(), pos, Things.id(me().getMainHandItem()));
        if (no != null) {
            return Job.FAILED + no;
        }
        if (!me().isWithinBlockInteractionRange(pos, 0)) {
            return Job.FAILED + "too far away to place something there";
        }
        boolean hidden = false;
        if (me().getMainHandItem().getItem() instanceof BlockItem b
                && !b.getBlock().defaultBlockState().canSurvive(level(), pos)
                && level().getBlockState(pos.below()).isSolidRender()) {
            String what_ = Things.id(me().getMainHandItem());
            return Job.FAILED + what_ + " cannot live at " + Things.at(pos)
                    + (what_.equals("sugar_cane")
                            ? "; it needs grass, dirt or sand with water directly beside that block"
                            : "; it needs other ground") + ". The tool plant finds good places by itself";
        }
        for (Direction d : List.of(
                Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.UP)) {
            BlockPos on = pos.relative(d);
            BlockState s = level().getBlockState(on);
            if (s.canBeReplaced() || s.getShape(level(), on).isEmpty()) {
                continue;
            }
            Vec3 touch = Vec3.atCenterOf(pos).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            BlockHitResult seen = ray(touch.add(touch.subtract(me().getEyePosition()).normalize().scale(0.05)));
            if (seen.getType() == HitResult.Type.BLOCK && !seen.getBlockPos().equals(on) && !seen.getBlockPos().equals(pos)) {
                hidden = true;
                continue;
            }
            face(touch);
            boolean sneak = s.hasBlockEntity()
                    || s.getMenuProvider(level(), on) != null
                    || s.hasProperty(BlockStateProperties.OPEN);
            me().setShiftKeyDown(sneak);
            InteractionResult r = me().gameMode
                    .useItemOn(
                            me(),
                            level(),
                            me().getMainHandItem(),
                            InteractionHand.MAIN_HAND,
                            new BlockHitResult(touch, d.getOpposite(), on, false));
            me().setShiftKeyDown(false);
            if (r.consumesAction()) {
                swing();
                Builder.Site site = Builder.site();
                if (site != null && !site.away && !site.planned(pos)) {
                    if (site.near(pos)) { // what it set far away on an errand is no scaffolding
                        site.laid.add(pos.immutable());
                    }
                }
                return "ok";
            }
        }
        return Job.FAILED + "it cannot be placed at " + Things.at(pos)
                + (hidden
                        ? "; from here something is in the way"
                        : "; it needs something solid next to it and free space");
    }

    /** Could somebody standing there set a block at this position? */
    static boolean placeable(BlockPos pos, BlockPos feet) {
        return placeable(pos, feet, d -> true);
    }

    /** Only against certain sides: an upright log needs the block below it, a wall torch the wall behind it. */
    static boolean placeable(BlockPos pos, BlockPos feet, Predicate<Direction> sides) {
        Vec3 eye = Vec3.atBottomCenterOf(feet).add(0, 1.62, 0);
        for (Direction d : Direction.values()) {
            if (!sides.test(d)) {
                continue;
            }
            BlockPos on = pos.relative(d);
            BlockState s = level().getBlockState(on);
            if (s.canBeReplaced() || s.getShape(level(), on).isEmpty()) {
                continue;
            }
            Vec3 touch = Vec3.atCenterOf(pos).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            Vec3 end = touch.add(touch.subtract(eye).normalize().scale(0.05));
            BlockHitResult hit = level()
                    .clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, me()));
            if (hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(on) || hit.getBlockPos().equals(pos)) {
                return true;
            }
        }
        return false;
    }

    /** Right-clicks a block with what is in the hand. */
    static String use(BlockPos pos) {
        return use(pos, sight(pos));
    }

    /** From above, as when one lights a fire on it. */
    static String useTop(BlockPos pos) {
        Vec3 top = Vec3.atCenterOf(pos).add(0, 0.5, 0), eye = me().getEyePosition();
        BlockHitResult hit = level().clip(new ClipContext(eye, eye.add(top.subtract(eye).scale(1.02)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, me()));
        return use(pos, me().isWithinBlockInteractionRange(pos, 0) && hit.getBlockPos().equals(pos) && hit.getDirection() == Direction.UP ? hit : null);
    }

    private static String use(BlockPos pos, BlockHitResult hit) {
        if (hit == null) {
            return Job.FAILED + "the block cannot be seen or reached from here";
        }
        String no = Guard.dangerous(level(), pos, Things.id(me().getMainHandItem()));
        if (no != null) {
            return Job.FAILED + no;
        }
        face(hit.getLocation());
        InteractionResult r =
                me().gameMode.useItemOn(me(), level(), me().getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        if (!r.consumesAction() && !me().getMainHandItem().isEmpty()) {
            r = me().gameMode.useItem(me(), level(), me().getMainHandItem(), InteractionHand.MAIN_HAND);
        }
        swing();
        return r.consumesAction() ? "ok" : Job.FAILED + "nothing happened";
    }

    // ---- creatures

    static boolean touches(Entity e) {
        return e.isAlive() && me().isWithinEntityInteractionRange(e, 0) && sees(e);
    }

    static boolean sees(Entity e) {
        return me().hasLineOfSight(e);
    }

    /** Follows and hits one creature until it is gone. */
    static final class Fight implements Job {
        final LivingEntity target;
        /** There is no way out, so it goes on however badly it is hurt. */
        boolean desperate;
        /** In its own mine it does not run after anybody: it hits what comes close and shuts the hole. */
        boolean holds;

        private int waits;

        private Walk walk;
        private BlockPos aimed;
        private int time, planned;
        private boolean around;

        /** How long it still backs off from a creeper. */
        private int back;

        Fight(LivingEntity target) {
            this.target = target;
        }

        /** Fighting a creeper needs a real weapon and enough health to survive a mistake. */
        static boolean dares() {
            return me().getHealth() >= 14
                    && me().getInventory().getNonEquipmentItems().stream()
                            .anyMatch(s -> Things.id(s).matches(".*_(sword|axe)"));
        }

        /**
         * One blow, then away. A creeper lights up when somebody is within 3 blocks and needs one and a half seconds; it goes out again beyond 7.
         * True while it is busy backing off.
         */
        private boolean backs(Creeper c) {
            double far = c.distanceTo(me());
            boolean lit = c.getSwellDir() > 0;
            if (back == 0
                    && lit
                    && !(me().isWithinEntityInteractionRange(c, 0)
                            && me().getAttackStrengthScale(0.5F) >= 0.95F
                            && c.getSwelling(1) < 0.3F)) {
                back = 60;
            }
            if (back == 0) {
                return false;
            }
            back--;
            if (far > 7.5 && !lit || !Multa.cur.runs(c)) {
                back = 0;
                still();
            }
            return back > 0;
        }

        static void weapon() {
            int best = -1;
            double most = 0;
            for (int i = 0; i < 36; i++) {
                String n = Things.id(me().getInventory().getItem(i));
                double v = (n.endsWith("_sword") ? 3 : n.endsWith("_axe") ? 2.5 : 0)
                        * (n.startsWith("netherite")
                                ? 3
                                : n.startsWith("diamond")
                                        ? 2.6
                                        : n.startsWith("iron")
                                                ? 2
                                                : n.startsWith("stone") || n.startsWith("copper") ? 1.6 : 1);
                if (v > most) {
                    most = v;
                    best = i;
                }
            }
            if (best >= 0) {
                hold(best);
            }
        }

        /** What a blow from here in this direction would meet first: the target, another creature, or null for a block. */
        private static Entity first(Entity target, Vec3 eye, Vec3 aim) {
            Vec3 end = eye.add(aim.subtract(eye).scale(1.05));
            BlockHitResult block = level().clip(
                    new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, me()));
            double far = block.getType() == HitResult.Type.MISS
                    ? Double.MAX_VALUE
                    : block.getLocation().distanceToSqr(eye);
            Entity out = null;
            for (Entity e : level().getEntities(me(), new AABB(eye, end).inflate(1), x -> x.isPickable() && !x.isSpectator())) {
                AABB box = e.getBoundingBox().inflate(e.getPickRadius());
                double d = box.contains(eye)
                        ? 0
                        : box.clip(eye, end).map(p -> p.distanceToSqr(eye)).orElse(Double.MAX_VALUE);
                if (d < far) {
                    far = d;
                    out = e;
                }
            }
            return out;
        }

        /** Where to aim so that the blow meets this one and nothing in front of it, neither a player nor a plant; or null. */
        static Vec3 aim(Entity target, Vec3 eye) {
            AABB b = target.getBoundingBox();
            Vec3 c = b.getCenter();
            double w = b.getXsize() * 0.4, h = b.getYsize();
            for (Vec3 p : List.of(
                    c,
                    c.add(0, h * 0.4, 0),
                    c.add(0, -h * 0.4, 0),
                    c.add(w, 0, 0),
                    c.add(-w, 0, 0),
                    c.add(0, 0, w),
                    c.add(0, 0, -w))) {
                if (first(target, eye, p) == target) {
                    return p;
                }
            }
            return null;
        }

        static boolean clear(Entity target) {
            return me().isWithinEntityInteractionRange(target, 0) && aim(target, me().getEyePosition()) != null;
        }

        /** Something else is in the way: to a spot beside the target from where it can be hit. */
        static Walk beside(Entity target) {
            BlockPos at = target.blockPosition();
            return new Walk(
                    p -> p.distSqr(at) <= 6 && aim(target, Vec3.atBottomCenterOf(p).add(0, 1.62, 0)) != null,
                    p -> Walk.flat(p, at),
                    false,
                    Things.at(at));
        }

        private static boolean melee(Entity e) {
            return !Things.id(e).matches("creeper|skeleton|stray|bogged|parched|witch|pillager|blaze|ghast|breeze|shulker|guardian|elder_guardian|slime|magma_cube|phantom|vex");
        }

        /** Whoever can be hit first, when others stand before the one it is after: the nearest that the arm reaches. */
        private LivingEntity foremost() {
            if (Settings.now.level > 2 || clear(target) && gap(target) < 1.5) {
                return target;
            }
            LivingEntity near = Works.hostile(4, e -> melee(e) && clear(e));
            return near == null || clear(target) && gap(target) <= gap(near) + 0.3 ? target : near;
        }

        /** From body to body, seen from above. */
        private static double gap(Entity e) {
            return Math.max(0, Math.hypot(e.getX() - me().getX(), e.getZ() - me().getZ()) - e.getBbWidth() / 2);
        }

        /** Its arm is longer than theirs: a blow out of a run throws them back, and until the arm is ready it steps away from all of them. */
        private void fence(LivingEntity foe) {
            still();
            face(aim(foe, me().getEyePosition()) instanceof Vec3 v ? v : foe.getEyePosition());
            if (clear(foe)) {
                if (me().getAttackStrengthScale(0.5F) >= 0.95F) {
                    hit(foe);
                } else {
                    weapon();
                }
            }
            Vec3 away = Vec3.ZERO;
            double nearest = 9;
            for (LivingEntity e : level().getEntitiesOfClass(LivingEntity.class, me().getBoundingBox().inflate(5, 2, 5), x -> x instanceof net.minecraft.world.entity.monster.Enemy && x.isAlive())) {
                double g = gap(e);
                nearest = Math.min(nearest, g);
                Vec3 d = me().position().subtract(e.position()).multiply(1, 0, 1);
                away = away.add(d.normalize().scale(1 / (0.3 + g)));
            }
            if (nearest > 2.1 || away.lengthSqr() < 1.0E-4) {
                return;
            }
            for (float turn : new float[] {0, 0.6F, -0.6F, 1.2F, -1.2F, 1.7F, -1.7F}) {
                Vec3 to = away.normalize().yRot(turn);
                if (Multa.cur.safe(to) && level().noCollision(me(), me().getBoundingBox().move(to.scale(0.6)))) {
                    float yaw = me().getYRot() * Mth.DEG_TO_RAD;
                    Vec3 ahead = new Vec3(-Mth.sin(yaw), 0, Mth.cos(yaw)), left = new Vec3(ahead.z, 0, -ahead.x);
                    me().zza = (float) to.dot(ahead);
                    me().xxa = (float) to.dot(left);
                    return;
                }
            }
        }

        /** One blow, as soon as the arm is ready again; none if it would meet something else. */
        static void hit(Entity target) {
            Vec3 aim = aim(target, me().getEyePosition());
            if (aim == null) {
                return;
            }
            face(aim);
            ItemStack before = me().getMainHandItem();
            weapon();
            if (me().getMainHandItem() != before) { // a new weapon has to be raised first
                me().resetAttackStrengthTicker();
                return;
            }
            if (me().getAttackStrengthScale(0.5F) >= 0.95F) {
                boolean near = level()
                        .getEntities(me(), target.getBoundingBox().inflate(1, 0.25, 1), e -> e != target && e instanceof LivingEntity)
                        .stream()
                        .anyMatch(e -> Guard.spares(e) != null);
                if (near || Settings.now.level < 3 && melee(target)) { // a sword sweeps around the target, but not out of a run: so nobody beside it is hurt
                    me().setSprinting(true);
                }
                me().attack(target);
                me().setSprinting(false);
                swing();
                me().resetAttackStrengthTicker();
            }
        }

        @Override
        public String tick() {
            if (!target.isAlive() || target.level() != level()) {
                if (target.level() == level()) {
                    Multa.cur.loot.watch(target.getBoundingBox().inflate(1.5));
                }
                still();
                return "ok";
            }
            Multa.cur.fights = me().tickCount;
            if (me().getHealth() <= Settings.now.weak && !desperate) {
                still();
                return FAILED + "badly hurt (health " + Math.round(me().getHealth())
                        + " of 20), so I stopped fighting; eat and rest first";
            }
            if (time++ > 1200) {
                still();
                return FAILED + "could not catch the " + Things.id(target);
            }
            String no = Guard.spares(target);
            if (no != null) {
                still();
                return FAILED + no;
            }
            if (target instanceof Creeper c && Settings.now.level < 3) {
                Multa.cur.duel(c);
                if (back == 0 && !dares()) {
                    still();
                    return FAILED + "a creeper is too dangerous with this health or without a sword or an axe";
                }
                if (backs(c)) {
                    if (walk != null) {
                        walk.cancel();
                        walk = null;
                        Multa.cur.runs(c);
                    }
                    return null;
                }
                if (me().getAttackStrengthScale(0.5F) < 0.95F
                        && c.distanceTo(me()) < 7) { // the arm is not ready yet: no closer
                    still();
                    face(c.getEyePosition());
                    return null;
                }
            }
            LivingEntity first = foremost();
            if (Settings.now.level < 3 && melee(first) && gap(first) < 2.9 && sees(first)
                    && (clear(first) || !me().isWithinEntityInteractionRange(first, 0))) { // with somebody or a plant in between it goes round instead
                if (walk != null) {
                    walk.cancel();
                    walk = null;
                }
                fence(first);
                return null;
            }
            if (clear(target)) {
                if (walk != null) {
                    walk.cancel();
                    walk = null;
                }
                still();
                hit(target);
                back = target instanceof Creeper && Settings.now.level < 3 ? 60 : 0;
                return null;
            }
            if (holds) {
                still();
                return ++waits > 30 ? FAILED + "it does not come closer" : null;
            }
            if (me().isWithinEntityInteractionRange(target, 0) && sees(target) && (walk == null || !around)) {
                around = true; // near enough, but somebody or something is in between
                aimed = target.blockPosition();
                walk = beside(target);
                planned = time;
            } else if (walk == null || aimed.distSqr(target.blockPosition()) > 6 && time - planned >= 10) {
                around = false;
                aimed = target.blockPosition();
                walk = Walk.near(aimed, 1.6, false);
                planned = time;
            }
            String r = walk.tick();
            if (r != null) {
                walk = null;
                return Job.ok(r) ? null : r;
            }
            return null;
        }

        @Override
        public void cancel() {
            still();
        }

        @Override
        public String progress() {
            return "fighting a " + Things.id(target);
        }
    }

    /** Collects what lies around. */
    static Job gather(double radius) {
        return gather(radius, i -> true);
    }

    static Job gather(double radius, Predicate<ItemStack> which) {
        return gather(radius, 6, which);
    }

    static Job gather(double radius, double height, Predicate<ItemStack> which) {
        return collect(radius, height, e -> which.test(e.getItem()));
    }

    static Job collect(double radius, double height, Predicate<ItemEntity> which) {
        return new Job.Script() {
            private int tries;
            private final Map<Integer, Integer> tried = new HashMap<>();

            @Override
            Job next() {
                ItemEntity item = level()
                        .getEntitiesOfClass(
                                ItemEntity.class,
                                me().getBoundingBox().inflate(radius, height, radius),
                                e -> e.isAlive()
                                        && tried.getOrDefault(e.getId(), 0) < 2
                                        && room(e.getItem())
                                        && which.test(e))
                        .stream()
                        .min(Comparator.comparingDouble(
                                e -> e.distanceToSqr(me()) + 100 * tried.getOrDefault(e.getId(), 0)))
                        .orElse(null);
                if (item == null || tries++ > 60) {
                    tried.forEach((id, n) -> { // out of reach: not again and again
                        if (n >= 2 && level().getEntity(id) instanceof ItemEntity e && e.isAlive()) {
                            Multa.cur.loot.leave(e);
                        }
                    });
                    return done("ok");
                }
                if (me().getBoundingBox()
                        .inflate(1, 0.5, 1)
                        .intersects(item.getBoundingBox())) { // close enough, it only has to be ripe for picking up
                    if (item.tickCount > 60) {
                        tried.merge(item.getId(), 1, Integer::sum);
                    }
                    return Job.pause(5);
                }
                if (!item.onGround()
                        && !item.isInWater()
                        && item.tickCount < 40) { // still falling, so it is not clear yet where to go
                    return Job.pause(3);
                }
                int n = tried.merge(item.getId(), 1, Integer::sum);
                Walk w = Walk.near(item.blockPosition(), n == 1 ? 1 : 0.5, n == 2);
                w.patience = 1; // one thing is not worth a long search
                return w;
            }
        };
    }

    static boolean room(ItemStack s) {
        return freeSlots() > 0 || me().getInventory().getSlotWithRemainingSpace(s) >= 0;
    }

    // ---- containers

    /** Goes to a container and opens it. */
    static Job open(BlockPos pos) {
        return new Job.Script() {
            private int step;

            @Override
            Job next() {
                if (step++ == 0) {
                    if (Life.foreign(pos) && Chests.isChest(pos)) {
                        return fail("the chest at " + Things.at(pos) + " is not mine; in my own life I leave it alone");
                    }
                    Multa.cur.glow.aim(pos, () -> step < 3);
                    return reach(pos, false);
                }
                if (!Job.ok(last)) {
                    return fail(last);
                }
                if (step == 2) {
                    me().setShiftKeyDown(false);
                    BlockHitResult hit = sight(pos);
                    if (hit == null) {
                        return fail("cannot reach the container at " + Things.at(pos));
                    }
                    face(hit.getLocation());
                    me().gameMode.useItemOn(me(), level(), ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
                    return Job.pause(6);
                }
                if (me().containerMenu == me().inventoryMenu) {
                    return fail("the container at " + Things.at(pos) + " did not open; something may be on top of it");
                }
                Used.touch(pos);
                return done("ok");
            }
        };
    }

    static boolean mine(Slot s) {
        return s.container == me().getInventory();
    }

    /** Clicks in windows since the last time somebody asked. */
    private static int clicks;

    /** How long a hand would have needed for what was just moved. */
    static int handTime() {
        int t = Math.min(100, clicks * 3);
        clicks = 0;
        return t;
    }

    /** Counts as a click, for how long it takes. */
    static void hand() {
        clicks++;
    }

    static void click(int slot, int button, ContainerInput how) {
        clicks++;
        me().containerMenu.clicked(slot, button, how, me());
        me().containerMenu.broadcastChanges();
    }

    /**
     * Moves up to n matching items between the bag and the open container, whole stacks where possible.
     * Returns how many really moved.
     */
    static int shift(Predicate<ItemStack> what, int n, boolean toBag) {
        AbstractContainerMenu menu = me().containerMenu;
        if (Net.open() instanceof Net net) {
            return toBag ? net.take(what, n) : net.put(what, n);
        }
        int moved = 0;
        for (Slot s : List.copyOf(menu.slots)) {
            if (moved >= n) {
                break;
            }
            if (mine(s) == toBag
                    || mine(s) && s.getContainerSlot() >= 36
                    || !s.hasItem()
                    || !what.test(s.getItem())
                    || !s.mayPickup(me())) {
                continue;
            }
            int had = s.getItem().getCount(), want = Math.min(had, n - moved);
            ItemStack kind = s.getItem().copy();
            if (want == had) {
                click(s.index, 0, ContainerInput.QUICK_MOVE);
                moved += had
                        - (s.hasItem() && ItemStack.isSameItemSameComponents(kind, s.getItem())
                                ? s.getItem().getCount()
                                : 0);
                continue;
            }
            click(
                    s.index,
                    0,
                    ContainerInput.PICKUP); // part of a stack: take it, lay down one by one, put the rest back
            int rest = want;
            for (boolean empty : new boolean[] {false, true}) {
                for (Slot t : menu.slots) {
                    if (rest == 0
                            || mine(t) != toBag
                            || mine(t) && t.getContainerSlot() >= 36
                            || t.hasItem() == empty
                            || !t.mayPlace(kind)
                            || !empty && !ItemStack.isSameItemSameComponents(t.getItem(), kind)) {
                        continue;
                    }
                    int saved = clicks; // laying down one by one is a single drag of the mouse
                    for (; rest > 0 && (t.hasItem() ? t.getItem().getCount() : 0) < t.getMaxStackSize(kind); rest--) {
                        click(t.index, 1, ContainerInput.PICKUP);
                    }
                    clicks = saved + 1;
                }
            }
            click(s.index, 0, ContainerInput.PICKUP);
            moved += want - rest;
        }
        return moved;
    }
}
