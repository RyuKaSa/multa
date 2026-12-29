package multa.companion;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** The rules that no model can talk its way around: what our player may break, hurt or set on fire. */
public final class Guard {
    /** By name, because not every version of the game has a constant for it. */
    static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> SAPLINGS = net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.BLOCK, net.minecraft.resources.Identifier.withDefaultNamespace("saplings"));

    private static final Map<String, LongOpenHashSet> PEOPLE = new HashMap<>(), OWN = new HashMap<>();
    private static boolean changed;
    /** True only during a right click on a ripe crop: a harvest mod then takes the fruit and leaves the plant. */
    static boolean harvesting;
    /** The one plant that is being harvested; it grows again, so it may be taken in protected places too. */
    private static BlockPos crop;

    static Job harvest(BlockPos plant, Job job) {
        return new Job() {
            @Override
            public String tick() {
                crop = plant;
                try {
                    return job.tick();
                } finally {
                    crop = null;
                }
            }

            @Override
            public void cancel() {
                job.cancel();
            }
        };
    }

    /** The blocks a player has just asked for; set only while such a job is being ticked. */
    private static Predicate<BlockPos> asked;

    /** Runs a job that may also break the given protected blocks, because a player asked for it. Whatever holds things still stays. */
    static Job asked(Predicate<BlockPos> which, Job job) {
        return new Job() {
            private <T> T with(Supplier<T> what) {
                asked = which;
                try {
                    return what.get();
                } finally {
                    asked = null;
                }
            }

            @Override
            public String tick() {
                return with(job::tick);
            }

            @Override
            public void cancel() {
                job.cancel();
            }

            @Override
            public String progress() {
                return job.progress();
            }
        };
    }

    static String dimension(Level level) {
        return level.dimension().identifier().toString();
    }

    public static void placed(ServerPlayer who, BlockPos pos) {
        String d = dimension(who.level());
        boolean ours = Body.ours(who);
        (ours ? OWN : PEOPLE).computeIfAbsent(d, k -> new LongOpenHashSet()).add(pos.asLong());
        LongOpenHashSet other = (ours ? PEOPLE : OWN).get(d);
        if (other != null) {
            other.remove(pos.asLong());
        }
        changed = true;
    }

    private static boolean in(Map<String, LongOpenHashSet> sets, Level level, BlockPos pos) {
        LongOpenHashSet set = sets.get(dimension(level));
        return set != null && set.contains(pos.asLong());
    }

    static boolean byPeople(Level level, BlockPos pos) {
        return in(PEOPLE, level, pos);
    }

    /** The name of the protected place around this position, or null. */
    static String place(Level level, BlockPos pos) {
        String d = dimension(level);
        for (Map.Entry<String, Settings.Place> e : Settings.world.places.entrySet()) {
            Settings.Place p = e.getValue();
            if (p.radius > 0
                    && p.dimension.equals(d)
                    && pos.distSqr(new BlockPos(p.x, p.y, p.z)) <= (double) p.radius * p.radius) {
                return e.getKey();
            }
        }
        return null;
    }

    /** Why this block must stay, or null if it may be broken. */
    static String refuses(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return null;
        }
        if (state.hasBlockEntity()) {
            return "it holds things or has something written in it";
        }
        if (pos.equals(crop)) {
            return null;
        }
        if (asked != null && Settings.now.asked && asked.test(pos)) {
            return null;
        }
        String place = place(level, pos);
        if (place != null) {
            return "it is in the protected area around " + place;
        }
        if (byPeople(level, pos)) {
            return "a player placed it";
        }
        if (in(OWN, level, pos)) {
            return null;
        }
        if (state.is(BlockTags.LOGS)) {
            return tree(level, pos) ? null : "this wood is not part of a living tree, so it could be a building";
        }
        return natural(state) ? null : "blocks like this do not grow in nature, so it could be a building";
    }

    private static final Set<String> WILD = Set.of(
            "gravel",
            "clay",
            "obsidian",
            "crying_obsidian",
            "mossy_cobblestone",
            "calcite",
            "tuff",
            "dripstone_block",
            "pointed_dripstone",
            "amethyst_block",
            "budding_amethyst",
            "amethyst_cluster",
            "snow",
            "snow_block",
            "powder_snow",
            "sandstone",
            "red_sandstone",
            "magma_block",
            "glowstone",
            "soul_sand",
            "soul_soil",
            "basalt",
            "blackstone",
            "gilded_blackstone",
            "ancient_debris",
            "nether_quartz_ore",
            "end_stone",
            "melon",
            "pumpkin",
            "sugar_cane",
            "bamboo",
            "cactus",
            "kelp",
            "kelp_plant",
            "seagrass",
            "tall_seagrass",
            "vine",
            "cobweb",
            "brown_mushroom",
            "red_mushroom",
            "brown_mushroom_block",
            "red_mushroom_block",
            "mushroom_stem",
            "lily_pad",
            "moss_carpet",
            "hanging_roots",
            "glow_lichen",
            "sweet_berry_bush",
            "cave_vines",
            "cave_vines_plant",
            "short_grass",
            "tall_grass",
            "fern",
            "large_fern",
            "dead_bush",
            "leaf_litter",
            "bush",
            "firefly_bush",
            "short_dry_grass",
            "tall_dry_grass",
            "cactus_flower",
            "sculk",
            "sculk_vein",
            "smooth_basalt",
            "cocoa",
            "nether_wart",
            "nether_sprouts",
            "crimson_roots",
            "warped_roots",
            "chorus_plant",
            "chorus_flower",
            "sea_pickle",
            "infested_stone",
            "infested_deepslate");

    private static boolean natural(BlockState s) {
        return s.is(BlockTags.BASE_STONE_OVERWORLD)
                || s.is(BlockTags.BASE_STONE_NETHER)
                || s.is(BlockTags.DIRT)
                || s.is(BlockTags.SAND)
                || s.is(BlockTags.GRASS_BLOCKS)
                || Things.id(s).matches(".*_ore|ancient_debris")
                || s.is(BlockTags.LEAVES) && !s.getValueOrElse(LeavesBlock.PERSISTENT, false)
                || s.is(BlockTags.FLOWERS)
                || s.is(BlockTags.SMALL_FLOWERS)
                || s.is(BlockTags.CROPS)
                || s.is(SAPLINGS)
                || s.is(BlockTags.ICE)
                || s.is(BlockTags.MUD)
                || s.is(BlockTags.MOSS_BLOCKS)
                || s.is(BlockTags.NYLIUM)
                || s.is(BlockTags.WART_BLOCKS)
                || s.is(BlockTags.BADLANDS_TERRACOTTA)
                || s.is(BlockTags.CORALS)
                || s.is(BlockTags.CORAL_BLOCKS)
                || s.is(Blocks.CRIMSON_NYLIUM)
                || WILD.contains(Things.id(s));
    }

    /** Wood counts as a tree if leaves that grew by themselves hang on it. */
    static boolean tree(Level level, BlockPos start) {
        ArrayDeque<BlockPos> open = new ArrayDeque<>(Set.of(start));
        Set<BlockPos> seen = new HashSet<>(open);
        while (!open.isEmpty() && seen.size() < 2500) {
            BlockPos at = open.poll();
            for (BlockPos p : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1))) {
                if (!level.isLoaded(p)) {
                    continue;
                }
                BlockState s = level.getBlockState(p);
                if (s.is(BlockTags.LEAVES) && !s.getValueOrElse(LeavesBlock.PERSISTENT, false)) {
                    return true;
                }
                if (s.is(BlockTags.LOGS) && seen.add(p.immutable())) {
                    open.add(p.immutable());
                }
            }
        }
        return false;
    }

    /** Why this creature must be left alone, or null. */
    static String spares(Entity e) {
        if (!(e instanceof LivingEntity) || e instanceof ArmorStand) {
            return "that is not something to fight";
        }
        if (e instanceof Enemy) {
            return e.hasCustomName() ? "it has a name, so it belongs to someone" : null;
        }
        if (e instanceof Player) {
            return "players are never attacked";
        }
        if (!(e instanceof Animal)
                && !Things.id(e).matches("squid|glow_squid|cod|salmon|tropical_fish|pufferfish|bat")) {
            return "villagers, golems and the like are never attacked";
        }
        if (e.hasCustomName()
                || e instanceof TamableAnimal t && t.isTame()
                || e instanceof AbstractHorse h && h.isTamed()) {
            return "it belongs to someone";
        }
        String place = place(e.level(), e.blockPosition());
        return place == null ? null : "it is one of the animals at " + place;
    }

    /** Why this item must not be used here, or null. Fire, lava and explosions reach further than the block they start on. */
    static String dangerous(Level level, BlockPos pos, String item) {
        if (!item.matches(
                "flint_and_steel|fire_charge|lava_bucket|tnt|tnt_minecart|end_crystal|respawn_anchor|wither_skeleton_skull")) {
            return null;
        }
        if (item.equals("flint_and_steel") && level.getBlockState(pos).is(Blocks.OBSIDIAN)) {
            return null;
        }
        String place = place(level, pos);
        if (place != null) {
            return item + " is not allowed around " + place;
        }
        int r = Settings.now.fire;
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-r, -r, -r), pos.offset(r, r, r))) {
            if (byPeople(level, p)) {
                return item + " is not allowed within " + r + " blocks of something a player built";
            }
        }
        return null;
    }

    static void load() {
        PEOPLE.clear();
        OWN.clear();
        if (!Files.exists(Settings.dir.resolve("placed.bin"))) {
            return;
        }
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(Files.newInputStream(Settings.dir.resolve("placed.bin"))))) {
            for (Map<String, LongOpenHashSet> sets : List.of(PEOPLE, OWN)) {
                for (int n = in.readInt(); n > 0; n--) {
                    LongOpenHashSet set = new LongOpenHashSet();
                    sets.put(in.readUTF(), set);
                    for (int k = in.readInt(); k > 0; k--) {
                        set.add(in.readLong());
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("multa/placed.bin is damaged; put back a copy before starting", e);
        }
    }

    static void save() {
        if (!changed) {
            return;
        }
        Path fresh = Settings.dir.resolve("placed.bin.new");
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(fresh)))) {
                for (Map<String, LongOpenHashSet> sets : List.of(PEOPLE, OWN)) {
                    out.writeInt(sets.size());
                    for (Map.Entry<String, LongOpenHashSet> e : sets.entrySet()) {
                        out.writeUTF(e.getKey());
                        out.writeInt(e.getValue().size());
                        for (long l : e.getValue()) {
                            out.writeLong(l);
                        }
                    }
                }
            }
            Files.move(
                    fresh,
                    Settings.dir.resolve("placed.bin"),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            changed = false;
        } catch (IOException e) {
            Companion.LOG.error("could not save who placed what", e);
        }
    }
}
