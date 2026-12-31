package multa.companion;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Future;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The windows of storage networks: terminals of Applied Energistics 2 and grids of Refined Storage. What lies in the network has no slots,
 * so it is asked for with what the mods themselves offer; without these mods nothing here is ever called.
 * Everything goes through the open window, as for a player: with their energy, their rights and their reach.
 */
abstract class Net {
    private static final String RS = "com.refinedmods.refinedstorage.";

    abstract Map<Item, Long> all() throws Exception;

    /** Takes at most that many of one item into the bag. */
    abstract void pull(Item item, int n) throws Exception;

    abstract Set<Item> patterns() throws Exception;

    /** Asks for something to be made; null while it is still being worked out. */
    abstract String order(Item item, int n) throws Exception;

    abstract void result(Slot out) throws Exception;

    // ---- which block, which side

    private static final java.util.regex.Pattern GRID = java.util.regex.Pattern.compile("refinedstorage:(.*_)?grid");

    static boolean terminal(BlockPos p) {
        return terminal(p, Route.state(Acts.level(), p));
    }

    private static boolean terminal(BlockPos p, BlockState s) {
        if (!s.hasBlockEntity()) {
            return false;
        }
        String id = Things.id(s);
        return GRID.matcher(id).matches() || id.equals("ae2:cable_bus") && side(p) != null;
    }

    static boolean crafts(BlockPos p) {
        String id = Things.id(Route.state(Acts.level(), p));
        if (id.startsWith("refinedstorage:")) {
            return id.endsWith("crafting_grid");
        }
        Direction d = id.equals("ae2:cable_bus") ? side(p) : null;
        try {
            return d != null && part(p, d).getClass().getSimpleName().startsWith("Crafting");
        } catch (Exception e) {
            return false;
        }
    }

    private static Object part(BlockPos p, Direction d) throws Exception {
        return call(Acts.level().getBlockEntity(p), "getPart", d);
    }

    /** A cable can carry a terminal on each side; the crafting one is the most useful. */
    static Direction side(BlockPos p) {
        if (!Things.id(Route.state(Acts.level(), p)).equals("ae2:cable_bus") || Acts.level().getBlockEntity(p) == null) {
            return null;
        }
        Direction found = null;
        try {
            for (Direction d : Direction.values()) {
                Object part = part(p, d);
                String n = part == null ? "" : part.getClass().getSimpleName();
                if (n.equals("CraftingTerminalPart")) {
                    return d;
                }
                found = n.matches("TerminalPart|.*EncodingTerminalPart") ? d : found;
            }
        } catch (Exception e) {
            Companion.LOG.warn("cannot read the cable at {}", p, e);
        }
        return found;
    }

    // ---- the open window

    /** The network behind the open window, or null. */
    static Net open() {
        AbstractContainerMenu m = Acts.me().containerMenu;
        if (extended(m.getClass(), "appeng.menu.me.common.MEStorageMenu")) {
            return new Energistics(m);
        }
        return extended(m.getClass(), RS + "common.grid.AbstractGridContainerMenu") ? new Refined(m) : null;
    }

    private static boolean extended(Class<?> c, String name) {
        for (; c != null; c = c.getSuperclass()) {
            if (c.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    Map<String, Integer> contents() {
        Map<String, Integer> out = new TreeMap<>();
        try {
            all().forEach((i, n) -> {
                if (n > 0) {
                    out.merge(Things.id(new ItemStack(i)), (int) Math.min(1_000_000_000, n), Integer::sum);
                }
            });
        } catch (Exception e) {
            Companion.LOG.warn("cannot read the storage network", e);
        }
        return out;
    }

    List<String> makes() {
        try {
            Set<String> out = new TreeSet<>();
            patterns().forEach(i -> out.add(Things.id(new ItemStack(i))));
            return new ArrayList<>(out);
        } catch (Exception e) {
            return List.of();
        }
    }

    int take(Predicate<ItemStack> what, int count) {
        int got = 0;
        try {
            for (var e : all().entrySet()) {
                ItemStack one = new ItemStack(e.getKey());
                if (e.getValue() <= 0 || !what.test(one)) {
                    continue;
                }
                String id = Things.id(one);
                for (long left = Math.min(count - got, e.getValue()); left > 0;) {
                    ItemStack many = one.copyWithCount((int) Math.min(left, one.getMaxStackSize()));
                    if (!Acts.room(many)) {
                        return got;
                    }
                    int before = Acts.have(id);
                    pull(e.getKey(), many.getCount());
                    Acts.hand();
                    int n = Acts.have(id) - before;
                    if (n <= 0) {
                        break;
                    }
                    got += n;
                    left -= n;
                }
            }
        } catch (Exception e) {
            Companion.LOG.warn("cannot take from the storage network", e);
        }
        return got;
    }

    /** Shift-click puts whole stacks in; for a part of one it is divided in the bag first. */
    int put(Predicate<ItemStack> what, int count) {
        AbstractContainerMenu menu = Acts.me().containerMenu;
        int moved = 0;
        for (Slot s : List.copyOf(menu.slots)) {
            if (!Acts.mine(s) || s.getContainerSlot() >= 36 || !s.hasItem() || !what.test(s.getItem()) || moved >= count) {
                continue;
            }
            int had = s.getItem().getCount(), want = Math.min(had, count - moved);
            Slot from = s;
            if (want < had) {
                from = menu.slots.stream().filter(t -> Acts.mine(t) && t.getContainerSlot() < 36 && !t.hasItem()).findFirst().orElse(null);
                if (from == null) {
                    break;
                }
                Acts.click(s.index, 0, ContainerInput.PICKUP);
                for (int i = 0; i < want; i++) {
                    Acts.click(from.index, 1, ContainerInput.PICKUP);
                }
                Acts.click(s.index, 0, ContainerInput.PICKUP);
            }
            Acts.click(from.index, 0, ContainerInput.QUICK_MOVE);
            moved += want - (from.hasItem() ? from.getItem().getCount() : 0);
        }
        return moved;
    }

    // ---- crafting in its grid

    /** The nine places of a crafting grid: three rows of three with equal distances, none of them in the bag. */
    static List<Slot> grid(AbstractContainerMenu m) {
        List<Slot> free = m.slots.stream().filter(s -> !Acts.mine(s) && s.isActive()).toList();
        for (Slot a : free) {
            List<Slot> nine = new ArrayList<>();
            for (int i = 0; i < 9; i++) {
                int x = a.x + i % 3 * 18, y = a.y + i / 3 * 18;
                free.stream().filter(s -> s.x == x && s.y == y && s.container.getClass() == a.container.getClass()).findFirst().ifPresent(nine::add);
            }
            if (nine.size() == 9) {
                return nine;
            }
        }
        return List.of();
    }

    /** One time this recipe, with the material from the bag; how many came out, or 0. */
    int craft(Recipes.Way way) {
        AbstractContainerMenu m = Acts.me().containerMenu;
        List<Slot> nine = grid(m);
        Slot out = m.slots.stream().filter(s -> s.getClass().getSimpleName().matches("CraftingTermSlot|CraftingGridResultSlot")).findFirst().orElse(null);
        if (nine.isEmpty() || out == null || !(way.recipe().value() instanceof CraftingRecipe r)) {
            return 0;
        }
        empty(nine);
        int width = r instanceof ShapedRecipe s ? s.getWidth() : 3, at = 0;
        List<List<String>> parts = new ArrayList<>(way.parts());
        for (int i : r.placementInfo().slotsToIngredientIndex()) {
            int place = at / width * 3 + at++ % width;
            if (i < 0) {
                continue;
            }
            List<String> options = parts.removeFirst();
            String use = Recipes.choose(options, Works.bag());
            Slot from = m.slots.stream().filter(s -> Acts.mine(s) && s.getContainerSlot() < 36 && s.hasItem() && Things.id(s.getItem()).equals(use)).findFirst().orElse(null);
            if (from == null || place > 8) {
                empty(nine);
                return 0;
            }
            Acts.click(from.index, 0, ContainerInput.PICKUP);
            Acts.click(nine.get(place).index, 1, ContainerInput.PICKUP);
            Acts.click(from.index, 0, ContainerInput.PICKUP);
        }
        m.slotsChanged(nine.getFirst().container);
        int n = Things.id(out.getItem()).equals(way.result()) ? out.getItem().getCount() : 0;
        if (n > 0) {
            try {
                result(out);
                n = Things.id(m.getCarried()).equals(way.result()) ? m.getCarried().getCount() : 0;
                drop(m);
            } catch (Exception e) {
                Companion.LOG.warn("cannot craft in the terminal", e);
                n = 0;
            }
        }
        empty(nine);
        return n;
    }

    private static void drop(AbstractContainerMenu m) {
        ItemStack got = m.getCarried();
        m.setCarried(ItemStack.EMPTY);
        if (!got.isEmpty()) {
            Game.giveBack(Acts.me(), got);
        }
    }

    /** What lies in the grid goes into the bag: what the terminal has refilled from the network goes back there with the next put. */
    private static void empty(List<Slot> nine) {
        for (Slot s : nine) {
            if (s.hasItem()) {
                Acts.click(s.index, 0, ContainerInput.PICKUP);
                drop(Acts.me().containerMenu);
            }
        }
    }

    // ---- reflection

    static Object call(Object on, String name, Object... args) throws Exception {
        return invoke(on.getClass(), on, name, args);
    }

    private static Object invoke(Class<?> start, Object on, String name, Object... args) throws Exception {
        List<Class<?>> todo = new ArrayList<>(List.of(start));
        for (int k = 0; k < todo.size(); k++) {
            Class<?> c = todo.get(k);
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && fits(m.getParameterTypes(), args)) {
                    m.setAccessible(true);
                    return m.invoke(on, args);
                }
            }
            if (c.getSuperclass() != null) {
                todo.add(c.getSuperclass());
            }
            todo.addAll(List.of(c.getInterfaces()));
        }
        throw new NoSuchMethodException(start.getName() + "." + name);
    }

    private static boolean fits(Class<?>[] types, Object[] args) {
        if (types.length != args.length) {
            return false;
        }
        for (int i = 0; i < types.length; i++) {
            Class<?> t = types[i];
            Object a = args[i];
            if (a == null ? t.isPrimitive() : t == long.class ? !(a instanceof Long) : t == int.class ? !(a instanceof Integer) : t == boolean.class ? !(a instanceof Boolean) : !t.isInstance(a)) {
                return false;
            }
        }
        return true;
    }

    private static Object field(Object on, String name) throws Exception {
        for (Class<?> c = on.getClass(); c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getName().equals(name)) {
                    f.setAccessible(true);
                    return f.get(on);
                }
            }
        }
        throw new NoSuchFieldException(name);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object constant(Object near, String type, String name) throws Exception {
        return Enum.valueOf((Class) Class.forName(type, true, near.getClass().getClassLoader()), name);
    }

    // ---- Applied Energistics 2

    private static final class Energistics extends Net {
        private final AbstractContainerMenu menu;

        Energistics(AbstractContainerMenu menu) {
            this.menu = menu;
        }

        private Class<?> type(String name) throws Exception {
            return Class.forName("appeng.api." + name, true, menu.getClass().getClassLoader());
        }

        private Object key(Item i) throws Exception {
            return invoke(type("stacks.AEItemKey"), null, "of", new ItemStack(i));
        }

        private Object stock() throws Exception {
            return call(field(menu, "storage"), "getAvailableStacks");
        }

        private static Item item(Object key) throws Exception {
            return key.getClass().getSimpleName().equals("AEItemKey") ? (Item) call(key, "getItem") : null;
        }

        @Override
        Map<Item, Long> all() throws Exception {
            Map<Item, Long> out = new HashMap<>();
            for (Object e : (Iterable<?>) stock()) {
                var m = (Map.Entry<?, ?>) e;
                Item i = item(m.getKey());
                if (i != null) {
                    out.merge(i, ((Number) m.getValue()).longValue(), Long::sum);
                }
            }
            return out;
        }

        /** Any variant of the item, for example a worn pickaxe. */
        @Override
        void pull(Item item, int n) throws Exception {
            for (Object e : (Iterable<?>) stock()) {
                Object key = ((Map.Entry<?, ?>) e).getKey();
                if (item(key) == item) {
                    long got = (Long) invoke(type("storage.StorageHelper"), null, "poweredExtraction",
                            field(menu, "energySource"), field(menu, "storage"), key, (long) n, call(menu, "getActionSource"));
                    if (got > 0) {
                        Game.giveBack(Acts.me(), (ItemStack) call(key, "toStack", (int) got));
                        return;
                    }
                }
            }
        }

        private Object crafting() throws Exception {
            Object grid = call(call(menu, "getGridNode"), "getGrid");
            return call(grid, "getCraftingService");
        }

        @Override
        Set<Item> patterns() throws Exception {
            Set<Item> out = new java.util.HashSet<>();
            Class<?> filter = type("storage.AEKeyFilter");
            Object any = Proxy.newProxyInstance(filter.getClassLoader(), new Class<?>[] {filter}, (p, m, a) -> true);
            for (Object k : (Iterable<?>) call(crafting(), "getCraftables", any)) {
                if (item(k) != null) {
                    out.add(item(k));
                }
            }
            return out;
        }

        private static Future<?> plan;

        @Override
        String order(Item item, int n) throws Exception {
            Object src = call(menu, "getActionSource");
            if (plan == null) {
                Class<?> asks = type("networking.crafting.ICraftingSimulationRequester");
                Object node = call(menu, "getGridNode");
                InvocationHandler h = (p, m, a) -> m.getName().equals("getActionSource") ? src : m.getName().equals("getGridNode") ? node : null;
                plan = (Future<?>) call(crafting(), "beginCraftingCalculation", Acts.level(),
                        Proxy.newProxyInstance(asks.getClassLoader(), new Class<?>[] {asks}, h), key(item), (long) n,
                        constant(menu, "appeng.api.networking.crafting.CalculationStrategy", "REPORT_MISSING_ITEMS"));
            }
            if (!plan.isDone()) {
                return null;
            }
            Object p = plan.get();
            plan = null;
            if ((Boolean) call(p, "simulation")) {
                List<String> missing = new ArrayList<>();
                for (Object e : (Iterable<?>) call(p, "missingItems")) {
                    var m = (Map.Entry<?, ?>) e;
                    Item i = item(m.getKey());
                    missing.add(m.getValue() + " " + (i == null ? m.getKey() : Things.id(new ItemStack(i))));
                }
                return Job.FAILED + "the network lacks " + String.join(", ", missing);
            }
            Object r = call(crafting(), "submitJob", p, null, null, true, src);
            return (Boolean) call(r, "successful") ? "ok" : Job.FAILED + "the network did not start it: " + call(r, "errorCode");
        }

        @Override
        void result(Slot out) throws Exception {
            call(menu, "doAction", Acts.me(), constant(menu, "appeng.helpers.InventoryAction", "CRAFT_ITEM"), out.index, 0L);
        }
    }

    // ---- Refined Storage

    private static final class Refined extends Net {
        private final AbstractContainerMenu menu;

        Refined(AbstractContainerMenu menu) {
            this.menu = menu;
        }

        private static Item item(Object key) throws Exception {
            return key.getClass().getSimpleName().equals("ItemResource") ? (Item) call(key, "item") : null;
        }

        private Iterable<?> stock() throws Exception {
            return new ArrayList<>((java.util.Collection<?>) call(call(field(menu, "grid"), "getItemStorage"), "getAll"));
        }

        @Override
        Map<Item, Long> all() throws Exception {
            Map<Item, Long> out = new HashMap<>();
            if (!(Boolean) call(field(menu, "grid"), "isGridActive")) {
                return out;
            }
            for (Object a : stock()) {
                Item i = item(call(a, "resource"));
                if (i != null) {
                    out.merge(i, (Long) call(a, "amount"), Long::sum);
                }
            }
            return out;
        }

        @Override
        void pull(Item item, int n) throws Exception {
            for (Object a : stock()) {
                Object key = call(a, "resource");
                if (item(key) != item) {
                    continue;
                }
                boolean whole = n >= new ItemStack(item).getMaxStackSize();
                Object mode = constant(menu, RS + "api.network.node.grid.GridExtractMode", whole ? "ENTIRE_RESOURCE" : "SINGLE_RESOURCE");
                for (int i = 0; i < (whole ? 1 : n); i++) {
                    call(menu, "onExtract", key, mode, false);
                }
                return;
            }
        }

        @Override
        Set<Item> patterns() throws Exception {
            Set<Item> out = new java.util.HashSet<>();
            for (Object k : (Iterable<?>) call(field(menu, "grid"), "getAutocraftableResources")) {
                if (item(k) != null) {
                    out.add(item(k));
                }
            }
            return out;
        }

        private static Future<?> plan;

        @Override
        String order(Item item, int n) throws Exception {
            Object grid = field(menu, "grid");
            for (Object k : (Iterable<?>) call(grid, "getAutocraftableResources")) {
                if (item(k) != item) {
                    continue;
                }
                Object none = Class.forName(RS + "api.autocrafting.calculation.CancellationToken", true, menu.getClass().getClassLoader()).getField("NONE").get(null);
                if (plan == null) {
                    plan = (Future<?>) call(menu, "getPreview", k, (long) n, none);
                }
                if (!plan.isDone()) {
                    return null;
                }
                Object p = ((java.util.Optional<?>) plan.get()).orElse(null);
                plan = null;
                String type = p == null ? "NOT_AVAILABLE" : call(p, "type").toString();
                if (!type.equals("SUCCESS")) {
                    List<String> missing = new ArrayList<>();
                    for (Object i : p == null ? List.of() : (List<?>) call(p, "items")) {
                        long lacks = (Long) call(i, "missing");
                        if (lacks > 0) {
                            missing.add(lacks + " " + Things.id(new ItemStack(item(call(i, "resource")))));
                        }
                    }
                    return Job.FAILED + (missing.isEmpty() ? "the network cannot make it now: " + type.toLowerCase() : "the network lacks " + String.join(", ", missing));
                }
                Object actor = Class.forName(RS + "common.api.storage.PlayerActor", true, menu.getClass().getClassLoader()).getConstructor(String.class).newInstance(Acts.me().getScoreboardName());
                return ((java.util.Optional<?>) call(menu, "startTask", k, (long) n, actor, false, none)).isPresent() ? "ok" : Job.FAILED + "the network did not start it";
            }
            return Job.FAILED + "the network has no pattern for it";
        }

        @Override
        void result(Slot out) {
            Acts.click(out.index, 0, ContainerInput.PICKUP);
        }
    }

    /** Orders something from the nearest network that has a pattern for it, waits until it is there and takes it. */
    static Job request(String item, int count) {
        List<BlockPos> all = Chests.around(Works.here(), 32).stream().filter(Net::terminal).toList();
        return new Job.Script() {
            private int at = -1, waited;
            private boolean ordered;
            private String why = "there is no terminal of a storage network within 32 blocks";

            @Override
            Job next() {
                Net net = at >= 0 && at < all.size() ? open() : null;
                if (net == null) {
                    if (ordered) {
                        return done("ok: ordered " + count + " " + item + "; the network is still making it");
                    }
                    if (++at >= all.size()) {
                        return fail(why);
                    }
                    return Acts.open(all.get(at));
                }
                try {
                    Item i = Recipes.stack(item).getItem();
                    if (!ordered) {
                        if (waited++ == 0 && !net.makes().contains(item)) {
                            why = "the network has no pattern for " + item + (net.makes().isEmpty() ? "" : "; it can make " + Tools.cut(String.join(", ", net.makes()), 300));
                            waited = 0;
                            Acts.me().closeContainer();
                            return Job.pause(2);
                        }
                        String r = net.order(i, count);
                        if (r == null && waited < 200) {
                            return Job.pause(5);
                        }
                        if (r == null || !Job.ok(r)) {
                            Acts.me().closeContainer();
                            return fail(r == null ? "the network is still counting" : r);
                        }
                        ordered = true;
                        waited = 0;
                    }
                    int there = net.contents().getOrDefault(item, 0);
                    if (there < count && waited++ < 60) {
                        return Job.pause(20);
                    }
                    int n = net.take(s -> Things.id(s).equals(item), Math.min(there, count));
                    Chests.note(all.get(at));
                    Acts.me().closeContainer();
                    return done("ok: the network made it; took " + n + " " + item + (n < count ? ", the rest is still being made" : ""));
                } catch (Exception e) {
                    Companion.LOG.warn("cannot order from the storage network", e);
                    Acts.me().closeContainer();
                    return fail("this network cannot be asked by me");
                }
            }

            @Override
            public String progress() {
                return ordered ? "waiting for the network to make " + item : "ordering " + item + " from the network";
            }

            @Override
            public void cancel() {
                super.cancel();
                Acts.me().closeContainer();
            }
        };
    }
}
