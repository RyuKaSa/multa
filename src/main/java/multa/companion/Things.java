package multa.companion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/** Short names for blocks, items and creatures, and the groups people talk about ("mob drops", "ores"). */
final class Things {
    /** Things of the game itself have a short name, those of a mod have the name of the mod in front: create:brass_ingot. */
    static String name(Identifier i) {
        return i.getNamespace().equals("minecraft") ? i.getPath() : i.toString();
    }

    /** The name without the mod in front, to see what kind of thing it is. */
    static String bare(String id) {
        return id.substring(id.indexOf(':') + 1);
    }

    /** Is this what somebody means by that name? Without a mod in front it may also be the thing of a mod. */
    static boolean means(String wish, String id) {
        return id.equals(wish) || wish.indexOf(':') < 0 && id.indexOf(':') >= 0 && bare(id).equals(wish);
    }

    private static final Map<String, String> FULL = new HashMap<>();

    /** The full name of an item: "brass_ingot" becomes "create:brass_ingot" if the game itself has none. Unknown names stay. */
    static String full(String name) {
        String n = clean(name);
        if (n.isEmpty() || n.indexOf(':') >= 0 || Recipes.exists(n)) {
            return n;
        }
        if (FULL.isEmpty()) {
            BuiltInRegistries.ITEM.keySet().stream()
                    .filter(i -> !i.getNamespace().equals("minecraft"))
                    .sorted()
                    .forEach(i -> FULL.putIfAbsent(i.getPath(), i.toString()));
            FULL.putIfAbsent("", "");
        }
        List<String> have = Acts.me() == null
                ? List.of()
                : count(Acts.me().getInventory().getNonEquipmentItems()).keySet().stream()
                        .filter(i -> bare(i).equals(n))
                        .toList();
        return !have.isEmpty() ? have.getFirst() : FULL.getOrDefault(n, n); // two mods may have the same; the one in the bag is meant
    }

    static String id(BlockState s) {
        return name(BuiltInRegistries.BLOCK.getKey(s.getBlock()));
    }

    static String id(Item i) {
        return name(BuiltInRegistries.ITEM.getKey(i));
    }

    static String id(ItemStack s) {
        return id(s.getItem());
    }

    static String id(Entity e) {
        return name(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()));
    }

    static String clean(String name) {
        return name.toLowerCase()
                .trim()
                .replace("minecraft:", "")
                .replace(' ', '_')
                .replace('-', '_');
    }

    private static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block>
            ORE = common("ores"), STONES = common("stones");

    /** The tags that all mods share, whatever the loader. */
    private static net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> common(String name) {
        return net.minecraft.tags.TagKey.create(
                net.minecraft.core.registries.Registries.BLOCK, Identifier.fromNamespaceAndPath("c", name));
    }

    static boolean ore(BlockState s) {
        return s.is(ORE) || NAMED.computeIfAbsent(s.getBlock(), b -> bare(id(s)).matches(".*_ore|.*_ore_(poor|dense)|ancient_debris"));
    }

    /** Which blocks are called an ore: looking at names is slow, and they never change. */
    private static final Map<net.minecraft.world.level.block.Block, Boolean> NAMED = new java.util.concurrent.ConcurrentHashMap<>();

    /** Rock of the ground, also of other mods. */
    static boolean rock(BlockState s) {
        return s.is(STONES);
    }

    static final List<String> GROUPS = List.of(
            "blocks",
            "wood",
            "mob_drops",
            "ores",
            "food",
            "farming",
            "plants",
            "tools",
            "armor",
            "redstone",
            "potions",
            "misc");

    private static final String MOBS =
            "rotten_flesh|bone|bone_meal|string|spider_eye|gunpowder|ender_pearl|slime_ball|leather|feather|ink_sac|glow_ink_sac"
                    + "|blaze_rod|blaze_powder|breeze_rod|wind_charge|ghast_tear|magma_cream|phantom_membrane|prismarine_.*|rabbit_hide|rabbit_foot|nautilus_shell|shulker_shell|.*_head|.*_skull|arrow|armadillo_scute|turtle_scute|egg|honeycomb|.*_wool|white_wool";
    private static final String ORES =
            "coal|charcoal|raw_.*|.*_ingot|.*_nugget|diamond|emerald|lapis_lazuli|quartz|amethyst_shard|netherite_scrap|ancient_debris|.*_ore|copper_block|iron_block|gold_block|diamond_block|emerald_block|lapis_block|coal_block|netherite_block|raw_.*_block";
    private static final String TOOLS =
            ".*_(pickaxe|axe|shovel|hoe|sword|spear)|bow|crossbow|trident|mace|shears|fishing_rod|flint_and_steel|shield|spyglass|compass|clock|recovery_compass|lead|name_tag|brush|bucket|.*_bucket|.*saddle|elytra|firework_rocket|totem_of_undying|.*_boat|.*_raft|.*_harness";
    private static final String STONEWARE =
            "redstone.*|repeater|comparator|.*piston|observer|hopper.*|dispenser|dropper|lever|.*_button|.*_pressure_plate|tripwire_hook|daylight_detector|target|.*rail|.*minecart|note_block|crafter|sculk_sensor|calibrated_sculk_sensor|lightning_rod";
    private static final String FARM =
            ".*_seeds|wheat|sugar_cane|bamboo|cactus|kelp|dried_kelp_block|cocoa_beans|nether_wart|hay_block|pumpkin|melon|beetroot|carrot|potato|sugar|torchflower|pitcher_plant|pitcher_pod|brown_mushroom|red_mushroom";

    /** Every item belongs to exactly one group; the first that fits. */
    static String group(ItemStack s) {
        String n = bare(id(s));
        if (n.matches(ORES)) {
            return "ores";
        }
        if (n.matches(MOBS)) {
            return "mob_drops";
        }
        if (n.matches(TOOLS)) {
            return "tools";
        }
        if (n.matches(".*_(helmet|chestplate|leggings|boots)|.*_horse_armor|wolf_armor")) {
            return "armor";
        }
        if (n.matches(
                ".*potion|glass_bottle|experience_bottle|enchanted_book|dragon_breath|brewing_stand|fermented_spider_eye|glistering_melon_slice")) {
            return "potions";
        }
        if (n.matches(STONEWARE)) {
            return "redstone";
        }
        if (n.matches(FARM)) {
            return "farming";
        }
        if (s.has(DataComponents.FOOD)) {
            return "food";
        }
        if (s.getItem() instanceof BlockItem b) {
            BlockState d = b.getBlock().defaultBlockState();
            if (d.is(BlockTags.LOGS)
                    || d.is(BlockTags.PLANKS)
                    || n.matches(
                                    "(stripped_)?(oak|spruce|birch|jungle|acacia|dark_oak|mangrove|cherry|pale_oak|poplar|crimson|warped|bamboo)_.*")
                            && !d.is(Guard.SAPLINGS)
                            && !d.is(BlockTags.LEAVES)) {
                return "wood";
            }
            if (d.is(Guard.SAPLINGS)
                    || d.is(BlockTags.LEAVES)
                    || d.is(BlockTags.FLOWERS)
                    || n.matches(
                                    ".*(grass|fern|vine|bush|moss|roots|lily_pad|azalea|coral|pickle|propagule|dripleaf|litter).*")
                            && !n.matches("grass_block|moss_block|pale_moss_block|coral_block")) {
                return "plants";
            }
            return "blocks";
        }
        return n.equals("stick") || n.equals("bowl") ? "wood" : "misc";
    }

    /** A name, a group, a pattern like *_log, or several of them with commas; "all" is everything. */
    static Predicate<ItemStack> items(String wish) {
        Predicate<ItemStack> out = s -> false;
        for (String part : wish.split("[,;]")) {
            String w = clean(part);
            if (w.isEmpty()) {
                continue;
            }
            String group = w.equals("mobs") || w.equals("mob_loot") || w.equals("mob_drop")
                    ? "mob_drops"
                    : w.equals("block") ? "blocks" : w.equals("minerals") || w.equals("ore") ? "ores" : w;
            if (w.equals("all") || w.equals("everything") || w.equals("*")) {
                return s -> !s.isEmpty();
            } else if (GROUPS.contains(group)) {
                out = out.or(s -> group(s).equals(group));
            } else if (w.contains("*")) {
                String pattern = w.replace("*", ".*");
                out = out.or(s -> id(s).matches(pattern) || w.indexOf(':') < 0 && bare(id(s)).matches(pattern));
            } else {
                out = out.or(s -> means(w, id(s)) || w.endsWith("s") && means(w.substring(0, w.length() - 1), id(s)));
            }
        }
        Predicate<ItemStack> all = out;
        return s -> !s.isEmpty() && all.test(s);
    }

    static String list(Map<String, Integer> counts) {
        if (counts.isEmpty()) {
            return "nothing";
        }
        List<String> out = new ArrayList<>();
        counts.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .forEach(e -> out.add(e.getValue() + " " + e.getKey()));
        return String.join(", ", out);
    }

    static Map<String, Integer> count(Iterable<ItemStack> stacks) {
        Map<String, Integer> out = new TreeMap<>();
        for (ItemStack s : stacks) {
            if (!s.isEmpty()) {
                out.merge(id(s), s.getCount(), Integer::sum);
            }
        }
        return out;
    }

    static String at(BlockPos p) {
        return p.getX() + " " + p.getY() + " " + p.getZ();
    }

    static BlockPos pos(String text) {
        String[] n = text.trim().split("[ ,]+");
        return new BlockPos(
                (int) Math.floor(Double.parseDouble(n[0])), (int) Math.floor(Double.parseDouble(n[1])), (int)
                        Math.floor(Double.parseDouble(n[2])));
    }
}
