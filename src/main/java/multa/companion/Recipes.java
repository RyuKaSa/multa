package multa.companion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

/** What can be made from what, and which way of getting an item is the least work. */
final class Recipes {
    record Way(
            RecipeHolder<?> recipe,
            String result,
            int makes,
            List<List<String>> parts,
            boolean table,
            boolean furnace) {}

    private static final Map<String, List<Way>> WAYS = new HashMap<>();
    private static final Map<String, Double> COST = new HashMap<>();

    /** Items that are found by digging: the block or blocks, and roughly how hard they are to get. */
    static final Map<String, List<String>> DIGS = new HashMap<>();
    /** Items that creatures drop. */
    static final Map<String, List<String>> DROPS = new HashMap<>();

    private static void digs(String item, double cost, String... blocks) {
        DIGS.put(item, List.of(blocks));
        COST.put(item, cost);
    }

    private static void drops(double cost, String mob, String... items) {
        for (String i : items) {
            DROPS.computeIfAbsent(i, k -> new ArrayList<>()).add(mob);
            COST.merge(i, cost, Math::min);
        }
    }

    static ItemStack stack(String item) {
        return new ItemStack(item(item));
    }

    static Item item(String name) {
        Identifier i = Identifier.tryParse(name);
        return i == null ? net.minecraft.world.item.Items.AIR : BuiltInRegistries.ITEM.getValue(i);
    }

    static boolean exists(String name) {
        Identifier i = name.isEmpty() ? null : Identifier.tryParse(name);
        return i != null && !name.equals("air") && BuiltInRegistries.ITEM.containsKey(i);
    }

    static void load() {
        WAYS.clear();
        COST.clear();
        DIGS.clear();
        DROPS.clear();
        for (String wood : List.of(
                "oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak", "poplar")) {
            if (exists(wood + "_log")) {
                digs(wood + "_log", 2, wood + "_log");
            }
        }
        digs("cobblestone", 1.5, "stone", "cobblestone");
        digs("cobbled_deepslate", 4, "deepslate");
        for (String s : List.of(
                "dirt:grass_block,dirt,podzol:1",
                "sand:sand:1.5",
                "red_sand:red_sand:4",
                "gravel:gravel:2",
                "flint:gravel:12",
                "clay_ball:clay:4",
                "andesite:andesite:3",
                "diorite:diorite:3",
                "granite:granite:3",
                "tuff:tuff:4",
                "calcite:calcite:8",
                "coal:coal_ore,deepslate_coal_ore:4",
                "raw_copper:copper_ore,deepslate_copper_ore:4",
                "raw_iron:iron_ore,deepslate_iron_ore:6",
                "raw_gold:gold_ore,deepslate_gold_ore:20",
                "redstone:redstone_ore,deepslate_redstone_ore:15",
                "lapis_lazuli:lapis_ore,deepslate_lapis_ore:20",
                "diamond:diamond_ore,deepslate_diamond_ore:60",
                "emerald:emerald_ore,deepslate_emerald_ore:90",
                "obsidian:obsidian:50",
                "wheat_seeds:short_grass,tall_grass:3",
                "wheat:wheat:8",
                "carrot:carrots:8",
                "potato:potatoes:8",
                "beetroot:beetroots:8",
                "sugar_cane:sugar_cane:4",
                "cactus:cactus:5",
                "bamboo:bamboo:5",
                "pumpkin:pumpkin:8",
                "melon_slice:melon:8",
                "kelp:kelp,kelp_plant:4",
                "brown_mushroom:brown_mushroom:6",
                "red_mushroom:red_mushroom:6",
                "sweet_berries:sweet_berry_bush:6",
                "dandelion:dandelion:3",
                "poppy:poppy:3",
                "cornflower:cornflower:4",
                "azure_bluet:azure_bluet:4",
                "oxeye_daisy:oxeye_daisy:4",
                "snowball:snow,snow_block:4",
                "ice:ice:9",
                "netherrack:netherrack:20",
                "quartz:nether_quartz_ore:25",
                "glowstone_dust:glowstone:28",
                "soul_sand:soul_sand:25",
                "nether_wart:nether_wart:35",
                "ancient_debris:ancient_debris:200",
                "end_stone:end_stone:200")) {
            String[] p = s.split(":");
            digs(p[0], Double.parseDouble(p[2]), p[1].split(","));
        }
        BuiltInRegistries.BLOCK.stream() // ores of mods: raw_tin comes from tin_ore, others drop what they are called
                .filter(b -> Things.ore(b.defaultBlockState()) && Things.id(b.defaultBlockState()).indexOf(':') > 0)
                .map(b -> Things.id(b.defaultBlockState()))
                .sorted()
                .forEach(id -> {
                    String mod = id.substring(0, id.indexOf(':') + 1),
                            kind = Things.bare(id).replaceFirst("_ore.*$", "").replaceFirst("^(deepslate|nether|end|endstone|stone)_", "");
                    for (String item : List.of(mod + "raw_" + kind, mod + kind, mod + kind + "_raw", mod + kind + "_gem")) {
                        if (exists(item)) {
                            List<String> blocks = new ArrayList<>(DIGS.getOrDefault(item, List.of()));
                            blocks.add(id);
                            digs(item, 15, blocks.toArray(String[]::new));
                            break;
                        }
                    }
                });
        drops(5, "cow", "beef", "leather");
        drops(5, "pig", "porkchop");
        drops(5, "sheep", "mutton", "white_wool");
        drops(5, "chicken", "chicken", "feather");
        drops(6, "rabbit", "rabbit", "rabbit_hide");
        drops(8, "zombie", "rotten_flesh");
        drops(8, "skeleton", "bone", "arrow");
        drops(8, "spider", "string", "spider_eye");
        drops(12, "creeper", "gunpowder");
        drops(40, "enderman", "ender_pearl");
        drops(12, "squid", "ink_sac");
        drops(15, "slime", "slime_ball");
        drops(60, "blaze", "blaze_rod");

        ContextMap context = SlotDisplayContext.fromLevel(Companion.server.overworld());
        for (RecipeHolder<?> h : Companion.server.getRecipeManager().getRecipes()) {
            if (h.id().identifier().getNamespace().equals("multa")) { // the bell is not what its item seems to be
                continue;
            }
            boolean furnace = h.value() instanceof SmeltingRecipe;
            if (!furnace && !(h.value() instanceof CraftingRecipe)
                    || h.value().isSpecial()
                    || h.value().display().isEmpty()) {
                continue;
            }
            ItemStack result = h.value().display().getFirst().result().resolveForFirstStack(context);
            List<List<String>> parts = new ArrayList<>();
            if (furnace) {
                parts.add(names(((SmeltingRecipe) h.value()).input()));
            } else {
                var info = h.value().placementInfo();
                for (int i : info.slotsToIngredientIndex()) {
                    if (i >= 0) {
                        parts.add(names(info.ingredients().get(i)));
                    }
                }
            }
            if (result.isEmpty() || parts.isEmpty() || parts.stream().anyMatch(List::isEmpty)) {
                continue;
            }
            boolean table = !furnace
                    && (h.value() instanceof ShapedRecipe s ? s.getWidth() > 2 || s.getHeight() > 2 : parts.size() > 4);
            WAYS.computeIfAbsent(Things.id(result), k -> new ArrayList<>())
                    .add(new Way(h, Things.id(result), result.getCount(), parts, table, furnace));
        }
        for (boolean better = true; better; ) { // prices settle after a few rounds
            better = false;
            for (List<Way> ways : WAYS.values()) {
                for (Way w : ways) {
                    double c = price(w, Map.of());
                    if (c < COST.getOrDefault(w.result, Double.MAX_VALUE) - 1e-6) {
                        COST.put(w.result, c);
                        better = true;
                    }
                }
            }
        }
        Companion.LOG.info("{} things can be made", WAYS.size());
    }

    private static List<String> names(Ingredient i) {
        return i.items().map(h -> Things.id(h.value())).toList();
    }

    static double cost(String item) {
        return COST.getOrDefault(item, 1e9);
    }

    /** The work of one item made this way, with what is in the bag counted as almost free. */
    static double price(Way w, Map<String, Integer> have) {
        Map<String, Integer> left = new HashMap<>(have);
        double sum = w.furnace ? 1 : 0.3;
        for (List<String> options : w.parts) {
            String o = choose(options, left);
            if (left.getOrDefault(o, 0) > 0) {
                left.merge(o, -1, Integer::sum);
                sum += 0.01;
            } else {
                sum += cost(o);
            }
        }
        return sum / w.makes;
    }

    /** Can be made at once from what is there: planks of the wood in the bag, not of the wood that is common elsewhere. */
    private static int at(String item, Map<String, Integer> have) {
        int most = 0;
        for (Way w : ways(item)) {
            if (!w.furnace) {
                int n = Integer.MAX_VALUE;
                for (List<String> p : w.parts) {
                    n = Math.min(n, p.stream().mapToInt(o -> have.getOrDefault(o, 0)).max().orElse(0));
                }
                most = Math.max(most, w.parts.isEmpty() ? 0 : n);
            }
        }
        return most;
    }

    /** Something of which there is some, else what can be made from it, else what is easiest to get. */
    /** The wood that grows where it is; empty if there are no trees. */
    static String wood = "";

    static String choose(List<String> options, Map<String, Integer> have) {
        String best = null;
        double least = Double.MAX_VALUE;
        for (String o : options) {
            int made = have.isEmpty() || have.getOrDefault(o, 0) > 0 || options.size() == 1 ? 0 : at(o, have);
            double c = have.getOrDefault(o, 0) > 0 ? -1000 - have.get(o) : made > 0 ? -Math.min(900, made) : cost(o) * (!wood.isEmpty() && o.replaceFirst("^stripped_", "").startsWith(wood + "_") ? 0.9 : 1);
            if (c < least) {
                least = c;
                best = o;
            }
        }
        return best;
    }

    /** What can be put into a furnace, and what comes out. */
    static Map<String, String> smelts() {
        Map<String, String> out = new HashMap<>();
        WAYS.values().forEach(l -> l.stream()
                .filter(Way::furnace)
                .forEach(w -> w.parts().getFirst().forEach(i -> out.putIfAbsent(i, w.result()))));
        return out;
    }

    static List<Way> ways(String item) {
        return WAYS.getOrDefault(item, List.of());
    }

    static Way best(String item, boolean furnace, Map<String, Integer> have) {
        return ways(item).stream()
                .filter(w -> w.furnace == furnace)
                .filter(w -> !item.equals("white_wool") || w.parts.stream().noneMatch(o -> o.stream().allMatch(i -> i.endsWith("_dye") && !have.containsKey(i)))) // a sheep is easier to find than bones for the dye
                .min(Comparator.comparingDouble(w -> price(w, have)))
                .orElse(null);
    }

    /** What is needed for so many, one line for each kind. */
    static Map<String, Integer> needs(Way w, int count, Map<String, Integer> have) {
        Map<String, Integer> left = new HashMap<>(have), out = new LinkedHashMap<>();
        int times = (count + w.makes - 1) / w.makes;
        for (int t = 0; t < times; t++) {
            for (List<String> options : w.parts) {
                String o = choose(options, left);
                left.merge(o, -1, (a, b) -> Math.max(0, a + b));
                out.merge(o, 1, Integer::sum);
            }
        }
        return out;
    }

    /** Would wood of another tree do as well for this recipe? */
    static boolean anyWood(Way w, String item) {
        if (!item.matches(WOOD)) {
            return false;
        }
        for (List<String> options : w.parts) {
            if (options.contains(item) && options.stream().filter(o -> o.matches(WOOD)).map(o -> o.replaceFirst("^stripped_", "").replaceFirst("_(log|wood|planks)$", "")).distinct().count() > 3) {
                return true;
            }
        }
        return false;
    }

    static final String WOOD = "(?!.*(crimson|warped|bamboo)).*_(log|planks)";

    static String describe(String item) {
        if (ways(item).isEmpty()) {
            return Job.FAILED + "there is no recipe for " + item;
        }
        List<String> out = new ArrayList<>();
        for (Way w : ways(item)) {
            if (out.size() < 4) {
                out.add((w.furnace ? "furnace: " : w.table ? "crafting table: " : "by hand: ")
                        + Things.list(needs(w, 1, Map.of())) + " -> " + w.makes + " " + w.result);
            }
        }
        return "ok: " + String.join(" | ", out);
    }
}
