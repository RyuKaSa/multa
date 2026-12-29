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
import net.minecraft.world.item.component.SwingAnimation;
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
        me().setXRot(Mth.clamp(pitch, -90, 90));
        me().setYHeadRot(me().getYRot());
    }

    static void swing() {
        me().swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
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
        for (Vec3 v : points) {
            BlockHitResult hit = level().clip(new ClipContext(
                    eye,
                    eye.add(v.subtract(eye).scale(1.02)),
                    ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE,
                    me()));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(p)) {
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
            "dirt|coarse_dirt|cobblestone|cobbled_deepslate|stone|deepslate|andesite|diorite|granite|tuff|netherrack|blackstone|basalt|end_stone");

    static boolean rubble(ItemStack s) {
        return !s.isEmpty() && RUBBLE.matcher(Things.id(s)).matches();
    }

    // ---- walking

    /** Walks until the goal holds. With digs it also makes its way through ground that the rules allow. */
    static final class Walk implements Job {
        private final Predicate<BlockPos> goal;
        private final ToDoubleFunction<BlockPos> left;
        private final boolean digs;
        private final String to;
        private Route route;
        private List<BlockPos> path;
        private int at, still, plans, fruitless;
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
        private BlockPos door;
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
            return new Walk(p -> p.distSqr(target) <= d, p -> flat(p, target), digs, Things.at(target));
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

        /** In the middle of digging or building its way; then a new plan for every step of the player would never get anywhere. */
        boolean busy() {
            return escaping && path != null;
        }

        private Route plan(BlockPos here) {
            Route r = new Route(level(), here, goal, left, digs || escaping, escaping);
            r.blocks = escaping ? have(Acts::rubble) : 0;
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
            return me.y >= from.getY() + 1.0 ? place(from, what) : null;
        }

        private String end(String text) {
            still();
            return text;
        }

        private BlockPos feet() {
            BlockPos p = me().blockPosition();
            return me().onGround() && me().getY() - p.getY() > 0.6 ? p.above() : p;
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
                    path = null;
                }
            }
            closeDoor(false);
            BlockPos here = feet();
            if (path == null) {
                if (!me().onGround() && !me().isInWater() && !me().onClimbable() && still++ < 40) {
                    still();
                    return null;
                }
                if (route == null) {
                    if (goal.test(here)) {
                        closeDoor(true);
                        return end("ok: at " + to);
                    }
                    double now = left.applyAsDouble(here);
                    fruitless = now < before - 1.5 ? 0 : fruitless + 1;
                    before = Math.min(before, now);
                    if (fruitless > patience || plans++ > 60) {
                        return end(FAILED + "no way to " + to + (adapts ? ", not even by digging or with blocks from the bag" : " on foot") + "; stopped at "
                                + Things.at(here));
                    }
                    still();
                    if (fruitless == 0) {
                        lost = 0;
                    }
                    escaping = adapts && patience >= 4 && (lost >= 2 || hard >= 4);
                    route = plan(here);
                    route.most = patience < 4 ? 2500 : Route.MOST;
                }
                if (!route.step()) {
                    return null;
                }
                if (!route.complete && !escaping && adapts && patience >= 4) {
                    lost++;
                    if (route.enclosed) { // shut in, for example in a pit it dug itself
                        escaping = true;
                        route = plan(here);
                        return null;
                    }
                }
                hard += escaping ? 1 : 0;
                path = route.path;
                boolean complete = route.complete;
                route = null;
                at = 1;
                still = 0;
                if (path.size() < 2) {
                    path = null;
                    return goal.test(here) || complete ? end("ok: at " + to) : null;
                }
                if (!complete && path.size() > 40) { // the rest is planned again from closer
                    path = path.subList(0, path.size() - 8);
                }
            }
            if (at >= path.size()) {
                path = null;
                still = 0;
                return null;
            }
            BlockPos next = path.get(at);
            Vec3 aim = Vec3.atBottomCenterOf(next), me = me().position();
            double flat = Math.hypot(aim.x - me.x, aim.z - me.z), up = next.getY() - me.y;
            BlockPos from = path.get(at - 1);
            boolean pillar = escaping && next.equals(from.above()) && !Route.stands(level(), next);
            if (!pillar && flat < 0.35 && up < 0.6 && up > -0.9 || flat < 0.35 && me().isInWater() && Math.abs(up) < 0.8) {
                at++;
                still = 0;
                return null;
            }
            for (BlockPos p : next.getY() > from.getY()
                    ? List.of(from.above(2), next.above(), next)
                    : List.of(next.above(Math.max(1, from.getY() - next.getY() + 1)), next.above(), next)) {
                boolean feet = p.equals(next);
                if (!Route.free(level(), p, feet)) {
                    if (!digs && !escaping || !Route.mayDig(level(), p)) {
                        path = null;
                        return null;
                    }
                    still();
                    Dig d = new Dig(p, true);
                    d.bare = escaping;
                    dig = d;
                    return null;
                }
                openDoor(p, feet);
            }
            openDoor(from, true);
            boolean bridge = escaping && next.getY() == from.getY() && !Route.stands(level(), next);
            still = me.distanceToSqr(last) < 0.0009 ? still + 1 : Math.max(0, still - 1);
            last = me;
            if (still > 25) {
                path = null;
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
                    place(next.below(), Acts::rubble);
                }
                return null;
            }
            me().setShiftKeyDown(false);
            turn((float) (Mth.atan2(aim.z - me.z, aim.x - me.x) * Mth.RAD_TO_DEG) - 90, up > 0.5 ? -15 : 5);
            me().zza = flat < 0.15 ? 0 : 1;
            boolean straight = at + 2 < path.size()
                    && path.get(at + 2).getY() == next.getY()
                    && path.get(at + 1).getY() == next.getY();
            me().setSprinting(straight && me().getFoodData().getFoodLevel() > 6 && !me().isInWater());
            boolean low =
                    level().getBlockState(next).getCollisionShape(level(), next).isEmpty();
            me().setJumping(
                            me().isInWater()
                                    ? up > -0.3
                                    : up > 0.55 && flat < 1.3 && (low || up > 1) || me().onClimbable() && up > 0.1);
            return null;
        }

        private void openDoor(BlockPos p, boolean feet) {
            BlockState s = level().getBlockState(p);
            if (Route.flap(s, feet)
                    || (s.getBlock() instanceof DoorBlock || s.getBlock() instanceof FenceGateBlock)
                            && !s.getValue(BlockStateProperties.OPEN)) {
                closeDoor(true);
                use(p);
                door = p.immutable();
            }
        }

        private void closeDoor(boolean now) {
            if (door != null && (now || me().position().distanceToSqr(Vec3.atCenterOf(door)) > 3)) {
                BlockState s = level().getBlockState(door);
                if (s.hasProperty(BlockStateProperties.OPEN)
                        && s.getValue(BlockStateProperties.OPEN)
                        && me().isWithinBlockInteractionRange(door, 1)
                        && level().getEntities(null, new AABB(door)).isEmpty()) {
                    use(door);
                }
                door = null;
            }
        }

        private static void use(BlockPos p) {
            me().gameMode
                    .useItemOn(
                            me(),
                            level(),
                            ItemStack.EMPTY,
                            InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atCenterOf(p), Direction.UP, p, false));
        }

        @Override
        public void cancel() {
            if (dig != null) {
                dig.cancel();
            }
            closeDoor(true);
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
                me().getInventory().placeItemBackInInventory(i, net.minecraft.util.Prediction.PREDICTED);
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
        return new Job.Script() {
            private int tries;

            @Override
            Job next() {
                if (sight(target) != null
                        || level().getBlockState(target).isAir() && me().isWithinBlockInteractionRange(target, 0)) {
                    still();
                    return done("ok");
                }
                return switch (tries++) {
                    case 0 -> new Walk(p -> visible(target, p), p -> Walk.flat(p, target), digs, Things.at(target));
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
                String no = Guard.refuses(level(), pos);
                if (no != null) {
                    return FAILED + "the " + Things.id(now) + " at " + Things.at(pos) + " must stay: " + no;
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
            return level().getBlockState(pos) == now ? FAILED + "the block did not break" : "ok";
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
        Vec3 eye = Vec3.atBottomCenterOf(feet).add(0, 1.62, 0);
        for (Direction d : Direction.values()) {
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
        BlockHitResult hit = sight(pos);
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
        private final LivingEntity target;
        private Walk walk;
        private BlockPos aimed;
        private int time;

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

        /** One blow, as soon as the arm is ready again. */
        static void hit(Entity target) {
            face(target.getBoundingBox().getCenter());
            ItemStack before = me().getMainHandItem();
            weapon();
            if (me().getMainHandItem() != before) { // a new weapon has to be raised first
                me().resetAttackStrengthTicker();
                return;
            }
            if (me().getAttackStrengthScale(0.5F) >= 0.95F) {
                me().attack(target);
                swing();
                me().resetAttackStrengthTicker();
            }
        }

        @Override
        public String tick() {
            if (!target.isAlive() || target.level() != level()) {
                still();
                return "ok";
            }
            if (me().getHealth() <= Settings.now.weak) {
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
            if (me().isWithinEntityInteractionRange(target, 0) && sees(target)) {
                if (walk != null) {
                    walk.cancel();
                    walk = null;
                }
                still();
                hit(target);
                back = target instanceof Creeper && Settings.now.level < 3 ? 60 : 0;
                return null;
            }
            if (walk == null || aimed.distSqr(target.blockPosition()) > 6) {
                aimed = target.blockPosition();
                walk = Walk.near(aimed, 1.6, false);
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
        return new Job.Script() {
            private int tries;
            private final Map<Integer, Integer> tried = new HashMap<>();

            @Override
            Job next() {
                ItemEntity item = level()
                        .getEntitiesOfClass(
                                ItemEntity.class,
                                me().getBoundingBox().inflate(radius, 6, radius),
                                e -> e.isAlive()
                                        && tried.getOrDefault(e.getId(), 0) < 2
                                        && room(e.getItem())
                                        && which.test(e.getItem()))
                        .stream()
                        .min(Comparator.comparingDouble(
                                e -> e.distanceToSqr(me()) + 100 * tried.getOrDefault(e.getId(), 0)))
                        .orElse(null);
                if (item == null || tries++ > 60) {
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
                return me().containerMenu == me().inventoryMenu
                        ? fail("the container at " + Things.at(pos) + " did not open; something may be on top of it")
                        : done("ok");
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
