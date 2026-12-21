package io.mczju.turtlesoup.knowledge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeSnapshotTest {
    private static KnowledgeSnapshot snapshot;

    @BeforeAll
    static void loadSnapshot() {
        snapshot = KnowledgeSnapshot.loadBundled();
    }

    @Test
    void bundledSnapshotPassesVersionAndCoverageGate() {
        assertEquals("26.2", snapshot.minecraftVersion());
        assertEquals("minecraft-26.2-v1", snapshot.snapshotVersion());
        assertTrue(snapshot.itemCount() > 1_000);
        assertTrue(snapshot.rawSha256().matches("[0-9a-f]{64}"));
        assertEquals(1, snapshot.raw().get("formatVersion").getAsInt());
        assertEquals(0, snapshot.raw().getAsJsonObject("coverage").get("unresolved").getAsInt());

        KnowledgeSnapshot.SnapshotException ex = assertThrows(KnowledgeSnapshot.SnapshotException.class,
                () -> KnowledgeSnapshot.fromBytes("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8), "0".repeat(64)));
        assertTrue(ex.getMessage().contains("哈希"));
    }

    @Test
    void survivalPoolContainsVisibleBlocksAndExcludesOperatorUtilities() {
        for (String id : List.of("minecraft:bedrock", "minecraft:budding_amethyst", "minecraft:honeycomb",
                "minecraft:trial_spawner", "minecraft:vault", "minecraft:reinforced_deepslate",
                "minecraft:heavy_core", "minecraft:elytra", "minecraft:resin_clump")) {
            assertTrue(snapshot.hasItem(id), id + " should be in the survival-visible pool");
        }
        for (String id : List.of("minecraft:debug_stick", "minecraft:command_block", "minecraft:barrier",
                "minecraft:jigsaw", "minecraft:structure_block", "minecraft:structure_void",
                "minecraft:light", "minecraft:petrified_oak_slab", "minecraft:zombie_spawn_egg",
                "minecraft:air", "minecraft:cave_air")) {
            assertFalse(snapshot.hasItem(id), id + " must not be in the pool");
        }
        assertFalse(snapshot.itemIds().stream().anyMatch(id -> id.endsWith("_spawn_egg")));
    }

    @Test
    void difficultyMetadataIsTotalAndThreePoolsAreNonEmpty() {
        Set<String> difficulties = new HashSet<>();
        for (String id : snapshot.itemIds()) {
            String d = snapshot.difficulty(id);
            assertTrue(List.of("NORMAL", "HARD", "EXPERT").contains(d), id);
            difficulties.add(d);
        }
        assertEquals(Set.of("NORMAL", "HARD", "EXPERT"), difficulties);
        assertEquals("EXPERT", snapshot.difficulty("minecraft:dragon_egg"));
        assertEquals("EXPERT", snapshot.difficulty("minecraft:echo_shard"));
        assertEquals("EXPERT", snapshot.difficulty("minecraft:heavy_core"));
        assertEquals("NORMAL", snapshot.difficulty("minecraft:dirt"));
    }

    @Test
    void featureFactsHaveTheRequiredPartialSemantics() {
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:stone", "feature.ignitable"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:oak_planks", "feature.fuel"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:deepslate", "feature.renewable"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:resin_clump", "feature.renewable"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:ancient_debris", "feature.renewable"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:glass", "feature.transparent"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:redstone_lamp", "feature.powerable"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:sand", "feature.gravity"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:oak_planks", "feature.stackable"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:diamond_pickaxe", "feature.stackable"));
        assertNull(snapshot.booleanFact("minecraft:diamond", "feature.ignitable"));
        assertNull(snapshot.booleanFact("minecraft:stone", "feature.oxidizable"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:copper_block", "feature.oxidizable"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:oxidized_copper", "feature.oxidizable"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:waxed_copper_block", "feature.oxidizable"));
    }

    @Test
    void containerAndFuelEntriesShareOneDefinition() {
        for (String id : List.of("minecraft:decorated_pot", "minecraft:dispenser", "minecraft:brewing_stand",
                "minecraft:lectern", "minecraft:copper_chest")) {
            assertEquals(Boolean.TRUE, snapshot.booleanFact(id, "feature.container"), id);
        }
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:cauldron", "feature.container"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:composter", "feature.container"));
        assertNull(snapshot.booleanFact("minecraft:diamond", "feature.container"));

        Set<String> fuelCategory = members(snapshot.category("subject.fuel"));
        for (String id : snapshot.itemIds()) {
            assertEquals(fuelCategory.contains(id), snapshot.booleanFact(id, "feature.fuel"), id);
        }
    }

    @Test
    void plantBoundaryIsAnExplicitReviewedList() {
        Set<String> plants = members(snapshot.category("subject.plant"));
        for (String id : List.of("minecraft:oak_sapling", "minecraft:dandelion", "minecraft:pale_hanging_moss",
                "minecraft:big_dripleaf", "minecraft:small_dripleaf", "minecraft:vine",
                "minecraft:glow_lichen", "minecraft:lily_pad", "minecraft:firefly_bush",
                "minecraft:dead_bush", "minecraft:weeping_vines", "minecraft:twisting_vines",
                "minecraft:nether_sprouts", "minecraft:large_fern")) {
            assertTrue(plants.contains(id), id);
        }
        for (String id : List.of("minecraft:crimson_fungus", "minecraft:warped_fungus", "minecraft:brown_mushroom",
                "minecraft:red_mushroom", "minecraft:oak_leaves", "minecraft:leaf_litter",
                "minecraft:oak_planks", "minecraft:oak_log")) {
            assertFalse(plants.contains(id), id);
        }
    }

    @Test
    void colorsAreCompleteAndSeparateNearbyGlassTypes() {
        assertEquals("blue", snapshot.attributeFact("minecraft:blue_stained_glass", "color"));
        assertEquals("cyan", snapshot.attributeFact("minecraft:cyan_stained_glass", "color"));
        Set<Object> colors = new HashSet<>();
        for (String id : snapshot.itemIds()) {
            Object c = snapshot.attributeFact(id, "color");
            if (c != null) colors.add(c);
        }
        assertEquals(Set.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
                "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"), colors);
        assertEquals(Boolean.TRUE, snapshot.attributeFact("minecraft:waxed_copper_block", "waxed"));
        assertEquals(Boolean.FALSE, snapshot.attributeFact("minecraft:copper_block", "waxed"));
        assertEquals(Boolean.TRUE, snapshot.attributeFact("minecraft:stripped_oak_log", "stripped"));
        assertEquals(Boolean.FALSE, snapshot.attributeFact("minecraft:oak_log", "stripped"));
        assertEquals("iron", snapshot.attributeFact("minecraft:iron_pickaxe", "material"));
        assertNull(snapshot.attributeFact("minecraft:diamond", "material"));
    }

    @Test
    void locationsAreDerivedFromWorldgenAndDirectRewards() {
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:honeycomb", "location.structure.trial_chambers"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:elytra", "location.structure.end_city"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:reinforced_deepslate", "location.structure.ancient_city"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:bedrock", "location.dimension.overworld"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:bedrock", "location.dimension.the_nether"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:bedrock", "location.dimension.the_end"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:budding_amethyst", "location.dimension.overworld"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:budding_amethyst", "location.dimension.the_nether"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:chorus_plant", "location.biome.end_highlands"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:chorus_plant", "location.dimension.overworld"));
        JsonArray trialLoot = snapshot.locations().getAsJsonObject("structure")
                .getAsJsonObject("minecraft:trial_chambers").getAsJsonArray("lootItems");
        assertTrue(trialLoot.toString().contains("minecraft:honeycomb"));
    }

    @Test
    void reverseRecipeIndexSupportsTagsAndDirectRecipesWithoutTransitiveClosure() {
        assertTrue(snapshot.reverseRecipeContains("crafting", "minecraft:oak_log", "minecraft:oak_planks"));
        assertFalse(snapshot.reverseRecipeContains("crafting", "minecraft:stick", "minecraft:oak_planks"));
        assertTrue(snapshot.reverseRecipeContains("crafting", "minecraft:iron_ingot", "minecraft:iron_sword"));
        assertFalse(snapshot.reverseRecipeContains("crafting", "minecraft:oak_planks", "minecraft:iron_sword"));
        // Iron ingot -> iron sword is direct; oak log -> stick -> oak planks is not transitive.
        assertFalse(snapshot.reverseRecipeContains("crafting", "minecraft:oak_log", "minecraft:stick"));
        // Stonecutter and furnace indexes are separate processes.
        assertTrue(snapshot.reverseRecipeContains("stonecutting", "minecraft:stone", "minecraft:stone_slab")
                || snapshot.reverseRecipeContains("stonecutting", "minecraft:stone", "minecraft:stone_stairs"));
        assertTrue(snapshot.reverseRecipeContains("furnace", "minecraft:raw_iron", "minecraft:iron_ingot"));
    }

    @Test
    void harvestFactsAreToolAndBlockSpecific() {
        JsonObject harvest = snapshot.harvest();
        Set<String> faster = stringSet(harvest.getAsJsonObject("faster").getAsJsonArray("minecraft:iron_pickaxe"));
        Set<String> required = stringSet(harvest.getAsJsonObject("required").getAsJsonArray("minecraft:iron_pickaxe"));
        assertTrue(faster.contains("minecraft:stone"));
        assertTrue(required.contains("minecraft:stone"));
        assertFalse(faster.contains("minecraft:dirt"));
        assertFalse(required.contains("minecraft:dirt"));
        assertFalse(faster.contains("minecraft:diamond"));
        assertTrue(snapshot.booleanFact("minecraft:stone", "feature.stackable"));
        assertTrue(snapshot.numberFact("minecraft:stone", "max_stack") == 64);
        assertEquals(Integer.valueOf(250), snapshot.numberFact("minecraft:iron_sword", "durability"));
        assertNull(snapshot.numberFact("minecraft:stone", "durability"));
        assertEquals(Integer.valueOf(6), snapshot.numberFact("minecraft:iron_sword", "attack_damage"));
    }

    @Test
    void firstVersionFamiliesDoNotLeakFutureReleases() {
        List<String> versions = new java.util.ArrayList<>();
        snapshot.raw().getAsJsonArray("versionFamilies").forEach(e -> versions.add(e.getAsString()));
        assertTrue(versions.contains("1.0"));
        assertTrue(versions.contains("26.2"));
        assertFalse(versions.contains("26.3"));
        assertFalse(versions.contains("26.4"));
        assertEquals("1.0", snapshot.firstVersion("minecraft:oak_planks"));
        assertEquals("1.0", snapshot.firstVersion("minecraft:stone"));
        assertEquals("1.14", snapshot.firstVersion("minecraft:bamboo"));
    }

    private static Set<String> members(JsonObject category) {
        assertNotNull(category);
        return stringSet(category.getAsJsonArray("members"));
    }

    private static Set<String> stringSet(JsonArray array) {
        Set<String> out = new HashSet<>();
        for (JsonElement e : array) out.add(e.getAsString());
        return out;
    }
}
