package multa.companion;

import com.google.gson.reflect.TypeToken;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;

/** The containers it has looked into, what was inside, and sorting them. */
final class Chests {
    static final class Seen {
        Map<String, Integer> items = new TreeMap<>();
        int free;
        long time;
        /** What a plain count does not tell: enchantments, wear, own names. */
        List<String> special = new ArrayList<>();
    }

    /** Every multa knows only what it has seen itself. */
    private static Map<String, Seen> known() {
        return Multa.cur.chests;
    }

    static Map<String, Seen> load(String file) {
        Map<String, Seen> m = Settings.read(file, new TypeToken<HashMap<String, Seen>>() {}.getType());
        return m == null ? new HashMap<>() : m;
    }

    static void save() {
        Settings.write(Settings.dir.resolve(Multa.cur.chestFile()), Settings.GSON.toJson(known()));
    }

    private static String key(BlockPos p) {
        return Guard.dimension(Acts.level()) + " " + Things.at(p);
    }

    /** Also the terminal of a storage network: for everybody who uses it, it is a very big chest. */
    static boolean isChest(BlockPos p) {
        return isChest(Route.state(Acts.level(), p)) || Net.terminal(p);
    }

    static boolean isChest(BlockState s) {
        return s.getBlock() instanceof ChestBlock
                || s.getBlock() instanceof BarrelBlock
                || s.getBlock() instanceof ShulkerBoxBlock
                || s.hasBlockEntity() && MODDED.matcher(Things.id(s)).matches();
    }

    /** Storage of other mods, by its name; everything else that opens can still be used by its position. */
    private static final java.util.regex.Pattern MODDED = java.util.regex.Pattern.compile(
            "[a-z0-9_.-]+:(?!.*(me_chest|ender_|terminal|controller|cable|pipe|bus|interface|charger|assembler|workbench|upgrade))(.*[_/])?(chest|barrel|crate|drawers?|shulker_box|strongbox|safe|storage_box)([_/].*)?");

    /** Anything with a window and room for things in it: also machines, when a position is given. */
    static boolean holds(BlockState s) {
        return isChest(s) || s.hasBlockEntity();
    }

    /** Both halves of a big chest have one name: the smaller position. */
    static BlockPos one(BlockPos p) {
        BlockState s = Route.state(Acts.level(), p);
        if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = ChestBlock.getConnectedBlockPos(p, s);
            return other.compareTo(p) < 0 ? other : p;
        }
        return p;
    }

    /** All containers around a position, nearest first. */
    static List<BlockPos> around(BlockPos middle, int radius) {
        List<BlockPos> out = every(middle, radius);
        out.removeIf(Life::foreign);
        return out;
    }

    private static List<BlockPos> every(BlockPos middle, int radius) {
        List<BlockPos> out = new ArrayList<>();
        for (int x = middle.getX() - radius >> 4; x <= middle.getX() + radius >> 4; x++) {
            for (int z = middle.getZ() - radius >> 4; z <= middle.getZ() + radius >> 4; z++) {
                LevelChunk c = Acts.level().getChunkSource().getChunkNow(x, z);
                if (c == null) {
                    continue;
                }
                for (BlockEntity e : c.getBlockEntities().values()) {
                    if ((isChest(e.getBlockState()) || Net.terminal(e.getBlockPos())) && e.getBlockPos().closerThan(middle, radius)) {
                        BlockPos p = one(e.getBlockPos());
                        if (!out.contains(p)) {
                            out.add(p);
                        }
                    }
                }
            }
        }
        out.sort(Comparator.comparingDouble(p -> p.distSqr(middle)));
        return out;
    }

    /** The text of a sign on or next to the container. */
    static String label(BlockPos chest) {
        List<BlockPos> parts = new ArrayList<>(List.of(chest));
        BlockState s = Acts.level().getBlockState(chest);
        if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            parts.add(ChestBlock.getConnectedBlockPos(chest, s));
        }
        for (BlockPos p : parts) {
            for (Direction d : Direction.values()) {
                if (Acts.level().getBlockEntity(p.relative(d)) instanceof SignBlockEntity sign) {
                    StringBuilder text = new StringBuilder();
                    for (var line : Game.front(sign).getMessages(false)) {
                        text.append(line.getString()).append(' ');
                    }
                    if (!text.toString().isBlank()) {
                        return text.toString().trim().replaceAll("\\s+", " ");
                    }
                }
            }
        }
        return "";
    }

    /** Writes down what is in the open container. */
    static Seen note(BlockPos p) {
        Seen seen = new Seen();
        for (Slot s : Acts.me().containerMenu.slots) {
            if (Acts.mine(s)) {
                continue;
            }
            if (s.hasItem()) {
                seen.items.merge(Things.id(s.getItem()), s.getItem().getCount(), Integer::sum);
                if (seen.special.size() < 12
                        && (s.getItem().isEnchanted()
                                || s.getItem().isDamaged()
                                || s.getItem().has(DataComponents.CUSTOM_NAME)
                                || s.getItem().has(DataComponents.STORED_ENCHANTMENTS))) {
                    seen.special.add(Tools.describe(s.getItem()));
                }
            } else {
                seen.free++;
            }
        }
        if (Net.open() instanceof Net net) {
            seen.items = net.contents();
            seen.free = 999;
            seen.special.clear();
            List<String> makes = net.makes();
            if (!makes.isEmpty()) {
                seen.special.add("with the tool request it makes " + Tools.cut(String.join(", ", makes), 400));
            }
        }
        seen.time = Acts.level().getGameTime();
        if (isChest(p)) { // what lies in a machine is work, not stock
            known().put(key(p), seen);
            Village.saw(p, key(p), seen);
        }
        return seen;
    }

    static Seen seen(BlockPos p) {
        return known().get(key(p));
    }

    /** Those it has opened in this dimension, with their contents cut to so many letters. */
    static List<String> known(Predicate<BlockPos> where, int letters) {
        String d = Guard.dimension(Acts.level()) + " ";
        List<String> out = new ArrayList<>();
        known().forEach((k, v) -> {
            if (k.startsWith(d) && where.test(Things.pos(k.substring(d.length())))) {
                out.add(k.substring(d.length()) + (letters == 0 ? "" : ": " + Tools.cut(Things.list(v.items), letters) + ago(v)));
            }
        });
        return out;
    }

    /** What was taken down since is forgotten. */
    static void tidy() {
        String d = Guard.dimension(Acts.level()) + " ";
        known().keySet().removeIf(k -> {
            BlockPos p = k.startsWith(d) ? Things.pos(k.substring(d.length())) : null;
            return p != null && Acts.level().isLoaded(p) && Acts.level().getBlockState(p).isAir();
        });
    }

    static void forget(BlockPos p) {
        known().remove(key(p));
    }

    /** Known containers of this dimension that held something like this, nearest first. */
    static List<Map.Entry<BlockPos, Integer>> with(Predicate<String> item) {
        String d = Guard.dimension(Acts.level()) + " ";
        List<Map.Entry<BlockPos, Integer>> out = new ArrayList<>();
        tidy();
        known().forEach((k, v) -> {
            int n = v.items.entrySet().stream()
                    .filter(e -> item.test(e.getKey()))
                    .mapToInt(Map.Entry::getValue)
                    .sum();
            if (n > 0 && k.startsWith(d) && !Life.foreign(Things.pos(k.substring(d.length())))) {
                out.add(Map.entry(Things.pos(k.substring(d.length())), n));
            }
        });
        out.sort(Comparator.comparingDouble(e -> e.getKey().distSqr(Acts.me().blockPosition())));
        return out;
    }

    static String describe(BlockPos p) {
        Seen s = seen(p);
        String label = label(p);
        return (Net.terminal(p) ? "storage network" + (Net.crafts(p) ? " with a crafting grid" : "") : Things.id(Acts.level().getBlockState(p))) + " at " + Things.at(p)
                + (label.isEmpty() ? "" : " with the sign \"" + label + "\"") + ": "
                + (s == null ? "not opened yet" : Things.list(s.items) + " (" + s.free + " free slots"
                        + (s.special == null || s.special.isEmpty() ? "" : "; among them " + String.join("; ", s.special))
                        + ago(s) + ")");
    }

    /** Somebody may have taken things out since then, so it says how old that is. */
    static String ago(Seen s) {
        long minutes = (Acts.level().getGameTime() - s.time) / 1200;
        return minutes < 5 ? "" : "; seen " + (minutes < 120 ? minutes + " minutes" : minutes / 60 + " hours") + " ago";
    }

    /** Opens every container around once and writes down the contents. */
    static Job look(BlockPos middle, int radius) {
        return look(middle, radius, false);
    }

    /** For an answer that says "none": where it has not looked yet. */
    static String unopened() {
        List<String> out = around(Acts.me().blockPosition(), 48).stream().filter(p -> seen(p) == null).map(Things::at).toList();
        return out.isEmpty() ? "" : ". But " + out.size() + " around here you have never opened (" + String.join("; ", out.subList(0, Math.min(4, out.size()))) + "): inventories with refresh=true looks into them";
    }

    /** Is there any around that it has never looked into? */
    static boolean unknown(BlockPos middle, int radius) {
        return around(middle, radius).stream().anyMatch(p -> seen(p) == null);
    }

    static Job look(BlockPos middle, int radius, boolean fresh) {
        return new Job.Script() {
            private List<BlockPos> todo;
            private BlockPos open;
            private int seen;
            private final List<String> problems = new ArrayList<>();

            @Override
            Job next() {
                if (todo == null) {
                    todo = around(middle, radius);
                    todo.removeIf(p -> fresh && seen(p) != null);
                }
                if (open != null) {
                    if (Job.ok(last)) {
                        note(open);
                        seen++;
                        Acts.me().closeContainer();
                    } else {
                        problems.add(last.replace(FAILED, ""));
                    }
                    open = null;
                }
                if (todo.isEmpty()) {
                    save();
                    Used.save();
                    return done("ok: looked into " + seen + " containers"
                            + (problems.isEmpty() ? "" : "; " + String.join("; ", problems)));
                }
                open = todo.removeFirst();
                return Acts.open(open);
            }

            @Override
            public String progress() {
                return "looking into chests, " + todo.size() + " left";
            }
        };
    }

    record Rule(String items, BlockPos chest) {}

    /**
     * Puts everything where it belongs. Without rules it decides itself: signs first, then the chest that already
     * holds most of a group. Nothing is ever thrown away, and what does not fit stays where it is.
     */
    static final class Sort extends Job.Script {
        private final BlockPos middle;
        private final int radius;
        private final List<Rule> rules;
        private List<BlockPos> chests;
        private final Map<BlockPos, Predicate<ItemStack>> homes = new LinkedHashMap<>();
        private final Map<BlockPos, String> names = new LinkedHashMap<>();
        /** What is being carried for the sorting, apart from the own things. */
        private final Map<String, Integer> own = new HashMap<>();

        private final Set<BlockPos> full = new HashSet<>();
        private BlockPos open;
        private int stage, moved, trips;
        private int back;
        private boolean returning;

        Sort(BlockPos middle, int radius, List<Rule> rules) {
            this.middle = middle;
            this.radius = radius;
            this.rules = rules;
        }

        private BlockPos home(ItemStack s) {
            for (var h : homes.entrySet()) {
                if (!full.contains(h.getKey()) && h.getValue().test(s)) {
                    return h.getKey();
                }
            }
            return null;
        }

        /** Whether it already lies in some chest meant for it; also a full one. */
        private boolean fits(BlockPos chest, ItemStack s) {
            Predicate<ItemStack> p = homes.get(chest);
            for (var h : homes.entrySet()) {
                if (h.getValue().test(s)) {
                    return p != null && p.test(s);
                }
            }
            return true;
        }

        private int carried(String item) {
            return Acts.have(item) - own.getOrDefault(item, 0);
        }

        private BlockPos delivery() {
            for (int i = 0; i < 36; i++) {
                ItemStack s = Acts.me().getInventory().getItem(i);
                if (!s.isEmpty() && carried(Things.id(s)) > 0) {
                    BlockPos h = home(s);
                    if (h != null) {
                        return h;
                    }
                }
            }
            return null;
        }

        private void decide() {
            for (Rule r : rules) {
                add(r.chest, r.items);
            }
            if (!rules.isEmpty()) {
                return;
            }
            shares();
        }

        /** What a place in its memory says about a chest, for example "chest for ores". */
        private static String told(BlockPos c) {
            return Things.clean(label(c) + " " + Spots.about(c)).replaceAll("[^a-z_]", "");
        }

        private int size(BlockPos c) {
            Seen s = seen(c);
            return s == null ? 0 : s.free + stacks(s.items.entrySet());
        }

        private static int stacks(java.util.Collection<Map.Entry<String, Integer>> items) {
            return items.stream().mapToInt(e -> (e.getValue() + Recipes.stack(e.getKey()).getMaxStackSize() - 1) / Recipes.stack(e.getKey()).getMaxStackSize()).sum();
        }

        /**
         * Each group its own chest: the one with its sign, else the one that holds most of it already, else an empty one that is big enough.
         * A group too big for one chest gets a second one; only with fewer chests than groups the small ones share.
         */
        private void shares() {
            Map<String, Map<BlockPos, Integer>> held = new HashMap<>();
            Map<String, Integer> need = new HashMap<>(), room = new HashMap<>();
            Map<BlockPos, Integer> spare = new LinkedHashMap<>();
            List<BlockPos> free = new ArrayList<>();
            for (BlockPos c : chests) {
                Seen s = seen(c);
                if (s == null || size(c) == 0) {
                    continue;
                }
                spare.put(c, size(c));
                free.add(c);
                for (var e : s.items.entrySet()) {
                    String g = Things.group(Recipes.stack(e.getKey()));
                    int n = stacks(List.of(e));
                    need.merge(g, n, Integer::sum);
                    held.computeIfAbsent(g, k -> new HashMap<>()).merge(c, n, Integer::sum);
                }
            }
            for (BlockPos c : List.copyOf(free)) { // what is written there comes first
                String sign = told(c);
                for (String g : Things.GROUPS) {
                    if (sign.contains(g) || g.equals("mob_drops") && sign.contains("mob") || g.equals("ores") && sign.contains("ore") && !sign.contains("store")) {
                        gives(g, c, spare, need, room);
                        free.remove(c);
                    }
                }
            }
            record Pair(String group, BlockPos chest, int n) {}
            List<Pair> pairs = new ArrayList<>();
            held.forEach((g, m) -> m.forEach((c, n) -> pairs.add(new Pair(g, c, n))));
            pairs.sort(Comparator.comparingInt((Pair p) -> -p.n).thenComparing(Pair::group));
            for (Pair p : pairs) {
                if (!room.containsKey(p.group) && free.remove(p.chest)) {
                    gives(p.group, p.chest, spare, need, room);
                }
            }
            List<String> order = new ArrayList<>(need.keySet());
            order.sort(Comparator.comparingInt((String g) -> -need.get(g)).thenComparing(g -> g));
            for (String g : order) {
                for (int i = 0; i < 6 && room.getOrDefault(g, 0) < need.get(g); i++) {
                    int miss = need.get(g) - room.getOrDefault(g, 0);
                    BlockPos stays = free.isEmpty() && !room.containsKey(g) ? held.get(g).entrySet().stream().filter(e -> spare.get(e.getKey()) >= miss).max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null) : null;
                    BlockPos to = stays != null ? stays : free.stream().filter(c -> spare.get(c) >= miss).min(Comparator.comparingInt(spare::get))
                            .or(() -> free.stream().max(Comparator.comparingInt(spare::get)))
                            .or(() -> spare.keySet().stream().filter(c -> spare.get(c) > 0 && !names.getOrDefault(c, "").contains(g)).max(Comparator.comparingInt(spare::get)))
                            .orElse(null);
                    if (to == null) {
                        break;
                    }
                    free.remove(to);
                    gives(g, to, spare, need, room);
                }
            }
        }

        private void gives(String g, BlockPos c, Map<BlockPos, Integer> spare, Map<String, Integer> need, Map<String, Integer> room) {
            int n = Math.min(spare.get(c), Math.max(0, need.getOrDefault(g, 0) - room.getOrDefault(g, 0)));
            room.merge(g, n, Integer::sum);
            spare.merge(c, -n, Integer::sum);
            add(c, g);
        }

        /** Whether the chest this belongs to still has room, counting what is already on the way there. */
        private boolean roomFor(ItemStack s) {
            BlockPos to = home(s);
            if (to == null || seen(to) == null) {
                return false;
            }
            int coming = 0;
            for (int i = 0; i < 36; i++) {
                ItemStack b = Acts.me().getInventory().getItem(i);
                coming += !b.isEmpty() && carried(Things.id(b)) > 0 && to.equals(home(b)) ? 1 : 0;
            }
            return seen(to).free > coming
                    || seen(to).items.keySet().stream().anyMatch(i -> misplaced(to, Recipes.stack(i)));
        }

        private boolean misplaced(BlockPos chest, ItemStack s) {
            return !fits(chest, s) && home(s) != null && !chest.equals(home(s));
        }

        private void add(BlockPos chest, String items) {
            homes.merge(chest, Things.items(items), Predicate::or);
            names.merge(chest, items.trim(), (a, b) -> a + "," + b);
        }

        private String plan() {
            List<String> out = new ArrayList<>();
            names.forEach((c, g) -> out.add(g + " -> " + Things.at(c)));
            return String.join("; ", out);
        }

        @Override
        Job next() {
            if (stage == 0) {
                stage = 1;
                Things.count(Acts.me().getInventory().getNonEquipmentItems()).forEach(own::put);
                own.merge(
                        Things.id(Acts.me().getOffhandItem()),
                        Acts.me().getOffhandItem().getCount(),
                        Integer::sum);
                return look(middle, radius);
            }
            if (stage == 1) {
                stage = 2;
                chests = around(middle, radius);
                if (chests.isEmpty()) {
                    return fail("there are no chests within " + radius + " blocks of " + Things.at(middle));
                }
                decide();
                homes.keySet().stream().limit(8).forEach(c -> Multa.cur.glow.box(c, c, 30));
                for (BlockPos c : homes.keySet()) {
                    if (!isChest(Acts.level().getBlockState(c))) {
                        return fail("there is no chest at " + Things.at(c));
                    }
                }
                if (homes.isEmpty()) {
                    return done("ok: nothing to sort");
                }
            }
            if (open != null) {
                BlockPos at = open;
                open = null;
                Acts.handTime();
                if (!Job.ok(last)) {
                    full.add(at);
                    chests.remove(at);
                    return Job.pause(1);
                }
                for (String item :
                        List.copyOf(Things.count(Acts.me().getInventory().getNonEquipmentItems())
                                .keySet())) { // lay down
                    int n = carried(item);
                    ItemStack kind = Recipes.stack(item);
                    if (n > 0 && (returning || at.equals(home(kind)))) {
                        int m = Acts.shift(s -> Things.id(s).equals(item), n, false);
                        moved += m;
                        if (m < n && !returning) {
                            full.add(at);
                        }
                    }
                }
                for (Slot s : List.copyOf(Acts.me().containerMenu.slots)) { // take what belongs elsewhere
                    if (!returning
                            && !Acts.mine(s)
                            && s.hasItem()
                            && misplaced(at, s.getItem())
                            && Acts.freeSlots() > 1
                            && roomFor(s.getItem())) {
                        Acts.click(s.index, 0, ContainerInput.QUICK_MOVE);
                    }
                }
                note(at);
                Acts.me().closeContainer();
                return Job.pause(4 + Acts.handTime());
            }
            if (trips++ > 400) {
                return fail("this takes too long; moved " + moved + " items so far, nothing is lost");
            }
            BlockPos to = delivery();
            boolean more = Acts.freeSlots() > 3;
            BlockPos from = null;
            for (BlockPos c : chests) {
                Seen s = seen(c);
                if (s != null
                        && !returning
                        && s.items.keySet().stream()
                                .anyMatch(i -> misplaced(c, Recipes.stack(i)) && roomFor(Recipes.stack(i)))) {
                    from = c;
                    break;
                }
            }
            if (from != null && (more || to == null && Acts.freeSlots() > 1)) {
                open = from;
                return Acts.open(from);
            }
            if (to != null) {
                open = to;
                return Acts.open(to);
            }
            for (int i = 0;
                    i < 36;
                    i++) { // no room where it belongs: it goes back into any chest, and nothing more is taken out
                ItemStack s = Acts.me().getInventory().getItem(i);
                if (!s.isEmpty() && carried(Things.id(s)) > 0) {
                    BlockPos any = around(middle, radius).stream()
                            .filter(c -> seen(c) != null && seen(c).free > 0)
                            .findFirst()
                            .orElse(null);
                    if (any == null || back++ > 10) {
                        return fail("the chests are full; still carrying " + carried(Things.id(s)) + " " + Things.id(s)
                                + ". Sorted so far: " + plan());
                    }
                    returning = true;
                    open = any;
                    return Acts.open(any);
                }
            }
            save();
            Map<String, Integer> stayed = new TreeMap<>();
            for (BlockPos c : chests) {
                if (seen(c) != null) {
                    seen(c).items.forEach((i, n) -> {
                        for (var h : homes.entrySet()) {
                            if (h.getValue().test(Recipes.stack(i))) {
                                if (homes.keySet().stream()
                                        .noneMatch(
                                                k -> k.equals(c) && homes.get(k).test(Recipes.stack(i)))) {
                                    stayed.merge(i, n, Integer::sum);
                                }
                                break;
                            }
                        }
                    });
                }
            }
            if (moved == 0 && !stayed.isEmpty() && Acts.freeSlots() <= 1) {
                return fail("my bag is full, so I cannot carry anything from chest to chest; put something away first");
            }
            if (!rules.isEmpty()) { // next time it knows without being told
                names.forEach(Spots::chest);
            }
            return done("ok: moved " + moved + " items. " + plan()
                    + (stayed.isEmpty()
                            ? ""
                            : ". There was no room for " + Things.list(stayed) + ", which stayed where it was")
                    + (full.isEmpty()
                            ? ""
                            : ". No room left in: "
                                    + String.join(
                                            ", ", full.stream().map(Things::at).toList())));
        }

        @Override
        public void cancel() {
            super.cancel();
            Acts.me().closeContainer();
        }

        @Override
        public String progress() {
            return "sorting chests, " + moved + " items moved";
        }
    }
}
