package io.mikaple.crythst.api.blueprint;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Maps legacy MCEdit/WorldEdit numeric block IDs to modern block states.
 *
 * <p>Minecraft no longer ships the pre-1.13 numeric ID table, so there is no
 * guaranteed way to interpret an arbitrary legacy {@code (id, data)} pair from
 * {@code net.minecraft.world.level.block.Block} alone. The default
 * {@link #classic()} mapper covers the classic IDs 0-255 for data value zero
 * (plus the common stone/dirt/sand/plank/log/leaf/wool variants). Any pair it
 * does not know is rejected by the legacy decoder with a clear
 * {@link BlueprintException} instead of being silently mapped to a wrong
 * block.</p>
 *
 * <p>Applications with a more complete table can pass their own mapper to
 * {@code BlueprintReader.read(..., LegacyBlockMapper)}. Returning {@code null}
 * means "unmapped"; the decoder then fails with the offending ID/data pair.</p>
 */
@FunctionalInterface
public interface LegacyBlockMapper {
    /**
     * @param blocks   registry lookup used to resolve modern states
     * @param legacyId legacy numeric block ID (0-4095)
     * @param data     legacy data/metadata nibble (0-15)
     * @return the modern state, or {@code null} when this pair is not mapped
     */
    @Nullable BlockState map(HolderLookup<Block> blocks, int legacyId, int data);

    /**
     * A mapper that cannot map any non-air legacy ID. Use this when a caller
     * wants to reject legacy schematics explicitly.
     */
    static LegacyBlockMapper unavailable() {
        return (blocks, legacyId, data) -> null;
    }

    /** A small, conservative classic-ID mapper. */
    static LegacyBlockMapper classic() {
        return Classic.INSTANCE;
    }

    /**
     * Builds a mapper from an explicit table keyed by {@code (id << 4) | data}.
     * This is useful for tests or for callers that ship their own legacy data.
     */
    static LegacyBlockMapper of(Map<Integer, BlockState> statesByLegacyKey) {
        final Map<Integer, BlockState> copy = Map.copyOf(statesByLegacyKey);
        return (blocks, legacyId, data) -> copy.get((legacyId << 4) | data);
    }

    final class Classic {
        private static final LegacyBlockMapper INSTANCE = new LegacyBlockMapper() {
            private final Map<Integer, BlockState> cache = new java.util.concurrent.ConcurrentHashMap<>();

            @Override
            public @Nullable BlockState map(HolderLookup<Block> blocks, int legacyId, int data) {
                if (legacyId < 0 || legacyId > 4095 || data < 0 || data > 15) {
                    return null;
                }
                final int key = (legacyId << 4) | data;
                final BlockState cached = cache.get(key);
                if (cached != null) {
                    return cached;
                }
                final String state = STATES.get(key);
                if (state == null) {
                    return null;
                }
                try {
                    final BlockState parsed = BlockStateParser.parseForBlock(blocks, state, false)
                            .blockState();
                    cache.put(key, parsed);
                    return parsed;
                } catch (Exception ignored) {
                    return null;
                }
            }
        };

        private static final Map<Integer, String> STATES = build();

        private static Map<Integer, String> build() {
            final Map<Integer, String> map = new HashMap<>(256);
            put(map, 0, 0, "minecraft:air");
            // Stone variants
            put(map, 1, 0, "minecraft:stone");
            put(map, 1, 1, "minecraft:granite");
            put(map, 1, 2, "minecraft:polished_granite");
            put(map, 1, 3, "minecraft:diorite");
            put(map, 1, 4, "minecraft:polished_diorite");
            put(map, 1, 5, "minecraft:andesite");
            put(map, 1, 6, "minecraft:polished_andesite");
            put(map, 2, 0, "minecraft:grass_block[snowy=false]");
            put(map, 3, 0, "minecraft:dirt");
            put(map, 3, 1, "minecraft:coarse_dirt");
            put(map, 3, 2, "minecraft:podzol[snowy=false]");
            put(map, 4, 0, "minecraft:cobblestone");
            // Planks
            put(map, 5, 0, "minecraft:oak_planks");
            put(map, 5, 1, "minecraft:spruce_planks");
            put(map, 5, 2, "minecraft:birch_planks");
            put(map, 5, 3, "minecraft:jungle_planks");
            put(map, 5, 4, "minecraft:acacia_planks");
            put(map, 5, 5, "minecraft:dark_oak_planks");
            put(map, 6, 0, "minecraft:oak_sapling");
            put(map, 6, 1, "minecraft:spruce_sapling");
            put(map, 6, 2, "minecraft:birch_sapling");
            put(map, 6, 3, "minecraft:jungle_sapling");
            put(map, 6, 4, "minecraft:acacia_sapling");
            put(map, 6, 5, "minecraft:dark_oak_sapling");
            put(map, 7, 0, "minecraft:bedrock");
            put(map, 8, 0, "minecraft:water[level=0]");
            put(map, 9, 0, "minecraft:water[level=0]");
            put(map, 10, 0, "minecraft:lava[level=0]");
            put(map, 11, 0, "minecraft:lava[level=0]");
            put(map, 12, 0, "minecraft:sand");
            put(map, 12, 1, "minecraft:red_sand");
            put(map, 13, 0, "minecraft:gravel");
            put(map, 14, 0, "minecraft:gold_ore");
            put(map, 15, 0, "minecraft:iron_ore");
            put(map, 16, 0, "minecraft:coal_ore");
            // Logs: axis Y default variants only.
            put(map, 17, 0, "minecraft:oak_log[axis=y]");
            put(map, 17, 1, "minecraft:spruce_log[axis=y]");
            put(map, 17, 2, "minecraft:birch_log[axis=y]");
            put(map, 17, 3, "minecraft:jungle_log[axis=y]");
            put(map, 18, 0, "minecraft:oak_leaves[persistent=true]");
            put(map, 18, 1, "minecraft:spruce_leaves[persistent=true]");
            put(map, 18, 2, "minecraft:birch_leaves[persistent=true]");
            put(map, 18, 3, "minecraft:jungle_leaves[persistent=true]");
            put(map, 19, 0, "minecraft:sponge");
            put(map, 19, 1, "minecraft:wet_sponge");
            put(map, 20, 0, "minecraft:glass");
            put(map, 21, 0, "minecraft:lapis_ore");
            put(map, 22, 0, "minecraft:lapis_block");
            put(map, 23, 0, "minecraft:dispenser[facing=north]");
            put(map, 24, 0, "minecraft:sandstone");
            put(map, 25, 0, "minecraft:note_block");
            put(map, 27, 0, "minecraft:powered_rail[powered=false]");
            put(map, 28, 0, "minecraft:detector_rail[powered=false]");
            put(map, 29, 0, "minecraft:sticky_piston[facing=north]");
            put(map, 30, 0, "minecraft:cobweb");
            put(map, 31, 0, "minecraft:short_grass");
            put(map, 32, 0, "minecraft:dead_bush");
            put(map, 33, 0, "minecraft:piston[facing=north]");
            put(map, 34, 0, "minecraft:piston_head[facing=north]");
            // Wool colours
            final String[] wool = {"white", "orange", "magenta", "light_blue", "yellow",
                    "lime", "pink", "gray", "light_gray", "cyan", "purple", "blue",
                    "brown", "green", "red", "black"};
            for (int i = 0; i < wool.length; i++) {
                put(map, 35, i, "minecraft:" + wool[i] + "_wool");
            }
            put(map, 37, 0, "minecraft:dandelion");
            put(map, 38, 0, "minecraft:poppy");
            put(map, 39, 0, "minecraft:brown_mushroom");
            put(map, 40, 0, "minecraft:red_mushroom");
            put(map, 41, 0, "minecraft:gold_block");
            put(map, 42, 0, "minecraft:iron_block");
            put(map, 43, 0, "minecraft:smooth_stone_slab[type=double]");
            put(map, 44, 0, "minecraft:smooth_stone_slab[type=bottom]");
            put(map, 45, 0, "minecraft:bricks");
            put(map, 46, 0, "minecraft:tnt");
            put(map, 47, 0, "minecraft:bookshelf");
            put(map, 48, 0, "minecraft:mossy_cobblestone");
            put(map, 49, 0, "minecraft:obsidian");
            put(map, 50, 0, "minecraft:torch");
            put(map, 51, 0, "minecraft:fire");
            put(map, 52, 0, "minecraft:spawner");
            put(map, 53, 0, "minecraft:oak_stairs[facing=east,half=bottom]");
            put(map, 54, 0, "minecraft:chest[facing=north]");
            put(map, 55, 0, "minecraft:redstone_wire");
            put(map, 56, 0, "minecraft:diamond_ore");
            put(map, 57, 0, "minecraft:diamond_block");
            put(map, 58, 0, "minecraft:crafting_table");
            put(map, 59, 0, "minecraft:wheat[age=0]");
            put(map, 60, 0, "minecraft:farmland[moisture=0]");
            put(map, 61, 0, "minecraft:furnace[facing=north]");
            put(map, 62, 0, "minecraft:furnace[facing=north,lit=true]");
            put(map, 63, 0, "minecraft:oak_sign[rotation=0]");
            put(map, 64, 0, "minecraft:oak_door[facing=east,half=lower]");
            put(map, 65, 0, "minecraft:ladder[facing=north]");
            put(map, 66, 0, "minecraft:rail[shape=north_south]");
            put(map, 67, 0, "minecraft:cobblestone_stairs[facing=east,half=bottom]");
            put(map, 68, 0, "minecraft:oak_wall_sign[facing=north]");
            put(map, 69, 0, "minecraft:lever[face=wall,facing=north]");
            put(map, 70, 0, "minecraft:stone_pressure_plate");
            put(map, 71, 0, "minecraft:iron_door[facing=east,half=lower]");
            put(map, 72, 0, "minecraft:oak_pressure_plate");
            put(map, 73, 0, "minecraft:redstone_ore");
            put(map, 74, 0, "minecraft:redstone_ore[lit=true]");
            put(map, 75, 0, "minecraft:redstone_torch[lit=true]");
            put(map, 76, 0, "minecraft:redstone_torch[lit=false]");
            put(map, 77, 0, "minecraft:stone_button[face=wall,facing=north]");
            put(map, 78, 0, "minecraft:snow[layers=1]");
            put(map, 79, 0, "minecraft:ice");
            put(map, 80, 0, "minecraft:snow_block");
            put(map, 81, 0, "minecraft:cactus[age=0]");
            put(map, 82, 0, "minecraft:clay");
            put(map, 83, 0, "minecraft:sugar_cane[age=0]");
            put(map, 84, 0, "minecraft:jukebox");
            put(map, 85, 0, "minecraft:oak_fence");
            put(map, 86, 0, "minecraft:carved_pumpkin[facing=south]");
            put(map, 87, 0, "minecraft:netherrack");
            put(map, 88, 0, "minecraft:soul_sand");
            put(map, 89, 0, "minecraft:glowstone");
            put(map, 90, 0, "minecraft:nether_portal[axis=x]");
            put(map, 91, 0, "minecraft:jack_o_lantern[facing=south]");
            put(map, 92, 0, "minecraft:cake[bites=0]");
            put(map, 93, 0, "minecraft:repeater[delay=1,facing=north]");
            put(map, 94, 0, "minecraft:repeater[delay=1,facing=north,powered=true]");
            // Stained glass colours
            for (int i = 0; i < wool.length; i++) {
                put(map, 95, i, "minecraft:" + wool[i] + "_stained_glass");
            }
            put(map, 96, 0, "minecraft:oak_trapdoor[facing=north,half=bottom]");
            put(map, 97, 0, "minecraft:infested_stone");
            put(map, 98, 0, "minecraft:stone_bricks");
            put(map, 99, 0, "minecraft:brown_mushroom_block");
            put(map, 100, 0, "minecraft:red_mushroom_block");
            put(map, 101, 0, "minecraft:iron_bars");
            put(map, 102, 0, "minecraft:glass_pane");
            put(map, 103, 0, "minecraft:melon");
            put(map, 104, 0, "minecraft:pumpkin_stem[age=0]");
            put(map, 105, 0, "minecraft:melon_stem[age=0]");
            put(map, 106, 0, "minecraft:vine");
            put(map, 107, 0, "minecraft:oak_fence_gate[facing=north]");
            put(map, 108, 0, "minecraft:brick_stairs[facing=east,half=bottom]");
            put(map, 109, 0, "minecraft:stone_brick_stairs[facing=east,half=bottom]");
            put(map, 110, 0, "minecraft:mycelium[snowy=false]");
            put(map, 111, 0, "minecraft:lily_pad");
            put(map, 112, 0, "minecraft:nether_bricks");
            put(map, 113, 0, "minecraft:nether_brick_fence");
            put(map, 114, 0, "minecraft:nether_brick_stairs[facing=east,half=bottom]");
            put(map, 115, 0, "minecraft:nether_wart[age=0]");
            put(map, 116, 0, "minecraft:enchanting_table");
            put(map, 117, 0, "minecraft:brewing_stand");
            put(map, 118, 0, "minecraft:cauldron");
            put(map, 119, 0, "minecraft:end_portal");
            put(map, 120, 0, "minecraft:end_portal_frame[eye=false,facing=north]");
            put(map, 121, 0, "minecraft:end_stone");
            put(map, 122, 0, "minecraft:dragon_egg");
            put(map, 123, 0, "minecraft:redstone_lamp[lit=false]");
            put(map, 124, 0, "minecraft:redstone_lamp[lit=true]");
            put(map, 125, 0, "minecraft:oak_slab[type=double]");
            put(map, 126, 0, "minecraft:oak_slab[type=bottom]");
            put(map, 127, 0, "minecraft:cocoa[age=0,facing=north]");
            put(map, 128, 0, "minecraft:sandstone_stairs[facing=east,half=bottom]");
            put(map, 129, 0, "minecraft:emerald_ore");
            put(map, 130, 0, "minecraft:ender_chest[facing=north]");
            put(map, 131, 0, "minecraft:tripwire_hook[facing=north]");
            put(map, 132, 0, "minecraft:tripwire");
            put(map, 133, 0, "minecraft:emerald_block");
            put(map, 134, 0, "minecraft:spruce_stairs[facing=east,half=bottom]");
            put(map, 135, 0, "minecraft:birch_stairs[facing=east,half=bottom]");
            put(map, 136, 0, "minecraft:jungle_stairs[facing=east,half=bottom]");
            put(map, 137, 0, "minecraft:command_block[facing=north]");
            put(map, 138, 0, "minecraft:beacon");
            put(map, 139, 0, "minecraft:cobblestone_wall");
            put(map, 140, 0, "minecraft:flower_pot");
            put(map, 141, 0, "minecraft:carrots[age=0]");
            put(map, 142, 0, "minecraft:potatoes[age=0]");
            put(map, 143, 0, "minecraft:oak_button[face=wall,facing=north]");
            put(map, 144, 0, "minecraft:skeleton_skull");
            put(map, 145, 0, "minecraft:anvil[facing=north]");
            put(map, 146, 0, "minecraft:trapped_chest[facing=north]");
            put(map, 147, 0, "minecraft:light_weighted_pressure_plate");
            put(map, 148, 0, "minecraft:heavy_weighted_pressure_plate");
            put(map, 149, 0, "minecraft:comparator[facing=north]");
            put(map, 150, 0, "minecraft:comparator[facing=north,powered=true]");
            put(map, 151, 0, "minecraft:daylight_detector");
            put(map, 152, 0, "minecraft:redstone_block");
            put(map, 153, 0, "minecraft:nether_quartz_ore");
            put(map, 154, 0, "minecraft:hopper[facing=down]");
            put(map, 155, 0, "minecraft:quartz_block");
            put(map, 156, 0, "minecraft:quartz_stairs[facing=east,half=bottom]");
            put(map, 157, 0, "minecraft:activator_rail[powered=false]");
            put(map, 158, 0, "minecraft:dropper[facing=north]");
            put(map, 159, 0, "minecraft:terracotta");
            put(map, 160, 0, "minecraft:white_stained_glass_pane");
            put(map, 161, 0, "minecraft:acacia_leaves[persistent=true]");
            put(map, 161, 1, "minecraft:dark_oak_leaves[persistent=true]");
            put(map, 162, 0, "minecraft:acacia_log[axis=y]");
            put(map, 162, 1, "minecraft:dark_oak_log[axis=y]");
            put(map, 163, 0, "minecraft:acacia_stairs[facing=east,half=bottom]");
            put(map, 164, 0, "minecraft:dark_oak_stairs[facing=east,half=bottom]");
            put(map, 165, 0, "minecraft:slime_block");
            put(map, 166, 0, "minecraft:barrier");
            put(map, 167, 0, "minecraft:iron_trapdoor[facing=north,half=bottom]");
            put(map, 168, 0, "minecraft:prismarine");
            put(map, 168, 1, "minecraft:prismarine_bricks");
            put(map, 168, 2, "minecraft:dark_prismarine");
            put(map, 169, 0, "minecraft:sea_lantern");
            put(map, 170, 0, "minecraft:hay_block[axis=y]");
            put(map, 171, 0, "minecraft:white_carpet");
            put(map, 172, 0, "minecraft:terracotta");
            put(map, 173, 0, "minecraft:coal_block");
            put(map, 174, 0, "minecraft:packed_ice");
            put(map, 175, 0, "minecraft:sunflower[half=lower]");
            put(map, 177, 0, "minecraft:white_wall_banner[facing=north]");
            put(map, 178, 0, "minecraft:daylight_detector[inverted=true]");
            put(map, 179, 0, "minecraft:red_sandstone");
            put(map, 180, 0, "minecraft:red_sandstone_stairs[facing=east,half=bottom]");
            put(map, 181, 0, "minecraft:red_sandstone_slab[type=double]");
            put(map, 182, 0, "minecraft:red_sandstone_slab[type=bottom]");
            put(map, 183, 0, "minecraft:spruce_fence_gate[facing=north]");
            put(map, 184, 0, "minecraft:birch_fence_gate[facing=north]");
            put(map, 185, 0, "minecraft:jungle_fence_gate[facing=north]");
            put(map, 186, 0, "minecraft:dark_oak_fence_gate[facing=north]");
            put(map, 187, 0, "minecraft:acacia_fence_gate[facing=north]");
            put(map, 188, 0, "minecraft:spruce_fence");
            put(map, 189, 0, "minecraft:birch_fence");
            put(map, 190, 0, "minecraft:jungle_fence");
            put(map, 191, 0, "minecraft:dark_oak_fence");
            put(map, 192, 0, "minecraft:acacia_fence");
            put(map, 193, 0, "minecraft:spruce_door[facing=east,half=lower]");
            put(map, 194, 0, "minecraft:birch_door[facing=east,half=lower]");
            put(map, 195, 0, "minecraft:jungle_door[facing=east,half=lower]");
            put(map, 196, 0, "minecraft:acacia_door[facing=east,half=lower]");
            put(map, 197, 0, "minecraft:dark_oak_door[facing=east,half=lower]");
            put(map, 198, 0, "minecraft:end_rod[facing=up]");
            put(map, 199, 0, "minecraft:chorus_plant");
            put(map, 200, 0, "minecraft:chorus_flower[age=0]");
            put(map, 201, 0, "minecraft:purpur_block");
            put(map, 202, 0, "minecraft:purpur_pillar[axis=y]");
            put(map, 203, 0, "minecraft:purpur_stairs[facing=east,half=bottom]");
            put(map, 204, 0, "minecraft:purpur_slab[type=double]");
            put(map, 205, 0, "minecraft:purpur_slab[type=bottom]");
            put(map, 206, 0, "minecraft:end_stone_bricks");
            put(map, 207, 0, "minecraft:beetroots[age=0]");
            put(map, 208, 0, "minecraft:dirt_path");
            put(map, 209, 0, "minecraft:end_gateway");
            put(map, 210, 0, "minecraft:repeating_command_block[facing=north]");
            put(map, 211, 0, "minecraft:chain_command_block[facing=north]");
            put(map, 212, 0, "minecraft:frosted_ice[age=0]");
            put(map, 213, 0, "minecraft:magma_block");
            put(map, 214, 0, "minecraft:nether_wart_block");
            put(map, 215, 0, "minecraft:red_nether_bricks");
            put(map, 216, 0, "minecraft:bone_block[axis=y]");
            put(map, 217, 0, "minecraft:structure_void");
            put(map, 218, 0, "minecraft:observer[facing=north]");
            // Shulker boxes 219-234
            final String[] colors = {"white", "orange", "magenta", "light_blue", "yellow",
                    "lime", "pink", "gray", "light_gray", "cyan", "purple", "blue",
                    "brown", "green", "red", "black"};
            for (int i = 0; i < colors.length; i++) {
                put(map, 219 + i, 0, "minecraft:" + colors[i] + "_shulker_box");
                put(map, 235 + i, 0, "minecraft:" + colors[i] + "_glazed_terracotta[facing=north]");
                // 1.12 concrete/concrete powder keep the colour in the data nibble.
                put(map, 251, i, "minecraft:" + colors[i] + "_concrete");
                put(map, 252, i, "minecraft:" + colors[i] + "_concrete_powder");
            }
            put(map, 255, 0, "minecraft:structure_block[mode=save]");
            return Map.copyOf(map);
        }

        private static void put(Map<Integer, String> map, int id, int data, String state) {
            map.put((id << 4) | data, state);
        }

        private Classic() {
        }
    }
}
