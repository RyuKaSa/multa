package multa.companion;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/** Short names for blocks, items and creatures, and the groups people talk about ("mob drops", "ores"). */
final class Things {
    static String id(BlockState s) {
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
    }

    static String id(Item i) {
        return BuiltInRegistries.ITEM.getKey(i).getPath();
    }

    static String id(ItemStack s) {
        return id(s.getItem());
    }

    static String id(Entity e) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
    }

    static String clean(String name) {
        return name.toLowerCase()
                .trim()
                .replace("minecraft:", "")
                .replace(' ', '_')
                .replace('-', '_');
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
        String n = id(s);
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
                            && !d.is(BlockTags.SAPLINGS)
                            && !d.is(BlockTags.LEAVES)) {
                return "wood";
            }
            if (d.is(BlockTags.SAPLINGS)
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
                out = out.or(s -> id(s).matches(pattern));
            } else {
                out = out.or(s -> id(s).equals(w) || w.endsWith("s") && id(s).equals(w.substring(0, w.length() - 1)));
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
