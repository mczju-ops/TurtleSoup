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
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:end_portal_frame", "feature.renewable"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:cobblestone", "feature.renewable"));
        // Complete per-item audit in tools/knowledge/renewable-audit.json.
        int renewableTrue = 0;
        for (String id : snapshot.itemIds()) {
            if (Boolean.TRUE.equals(snapshot.booleanFact(id, "feature.renewable"))) renewableTrue++;
        }
        assertEquals(1250, renewableTrue);
        assertEquals(184, snapshot.itemCount() - renewableTrue);
        for (String id : List.of("minecraft:diamond", "minecraft:netherrack", "minecraft:gilded_blackstone",
                "minecraft:heart_of_the_sea", "minecraft:conduit", "minecraft:dragon_head",
                "minecraft:enchanted_golden_apple", "minecraft:spawner", "minecraft:trial_spawner",
                "minecraft:vault", "minecraft:calcite", "minecraft:tuff", "minecraft:raw_iron",
                "minecraft:coal_ore", "minecraft:player_head", "minecraft:wet_sponge")) {
            assertEquals(Boolean.FALSE, snapshot.booleanFact(id, "feature.renewable"), id);
        }
        for (String id : List.of("minecraft:bedrock", "minecraft:nether_star", "minecraft:sniffer_egg",
                "minecraft:gravel", "minecraft:cobweb", "minecraft:lodestone", "minecraft:sand")) {
            assertEquals(Boolean.TRUE, snapshot.booleanFact(id, "feature.renewable"), id);
        }
        for (String id : snapshot.itemIds()) {
            if (id.endsWith("_smithing_template")) {
                assertEquals(Boolean.FALSE, snapshot.booleanFact(id, "feature.renewable"), id);
            }
            if (id.contains("_pottery_sherd")) {
                assertEquals(Boolean.FALSE, snapshot.booleanFact(id, "feature.renewable"), id);
            }
        }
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
        // End city templates contain dragon_wall_head (and magenta_wall_banner), whose
        // drops are dragon_head (and magenta_banner). Those block variants must be
        // mapped before propagating contents to structure -> biome -> dimension.
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:dragon_head", "location.structure.end_city"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:dragon_head", "location.biome.end_highlands"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:dragon_head", "location.biome.end_midlands"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:dragon_head", "location.dimension.the_end"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:dragon_head", "location.dimension.overworld"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:dragon_head", "location.dimension.the_nether"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:magenta_banner", "location.structure.end_city"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:white_banner", "location.structure.pillager_outpost"));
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
        JsonObject speed = harvest.getAsJsonObject("speed");
        JsonObject drop = harvest.getAsJsonObject("drop");
        Set<String> speedPickaxe = stringSet(speed.getAsJsonArray("pickaxe"));
        Set<String> dropPickaxe = stringSet(drop.getAsJsonArray("pickaxe"));
        Set<String> dropSilk = stringSet(drop.getAsJsonArray("silk_touch"));
        Set<String> speedHoe = stringSet(speed.getAsJsonArray("hoe"));
        Set<String> dropHoe = stringSet(drop.getAsJsonArray("hoe"));
        Set<String> dropShears = stringSet(drop.getAsJsonArray("shears"));
        Set<String> dropHand = stringSet(drop.getAsJsonArray("hand"));
        assertTrue(speedPickaxe.contains("minecraft:stone"));
        // Pickaxe speeds stone up, but only Silk Touch drops the stone block itself.
        assertFalse(dropPickaxe.contains("minecraft:stone"));
        assertTrue(dropSilk.contains("minecraft:stone"));
        assertFalse(dropHand.contains("minecraft:stone"));
        assertFalse(speedPickaxe.contains("minecraft:dirt"));
        assertTrue(speedHoe.contains("minecraft:oak_leaves"));
        assertFalse(dropHoe.contains("minecraft:oak_leaves"));
        assertTrue(dropShears.contains("minecraft:oak_leaves"));
        assertTrue(dropSilk.contains("minecraft:oak_leaves"));
        assertTrue(dropHand.contains("minecraft:dirt"));
        assertTrue(dropHand.contains("minecraft:decorated_pot"));
        // 26.2 gravel: Silk Touch always yields gravel; otherwise 10% flint and
        // 90% gravel. Positive-chance branches must fall through to that fallback.
        for (String toolClass : drop.keySet()) {
            assertTrue(stringSet(drop.getAsJsonArray(toolClass)).contains("minecraft:gravel"),
                    "gravel should be obtainable with " + toolClass);
        }
        assertTrue(dropPickaxe.contains("minecraft:gilded_blackstone"));
        assertEquals(Set.of("sword", "pickaxe", "shovel", "axe", "hoe", "shears"), speed.keySet());
        assertEquals(Set.of("sword", "pickaxe", "shovel", "axe", "hoe", "shears", "silk_touch", "hand"), drop.keySet());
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
        // Update 1.21 features were present only behind the experimental data pack
        // in 1.20.3/1.20.5; first normal release family is 1.21.
        for (String id : List.of("minecraft:mace", "minecraft:heavy_core", "minecraft:breeze_rod",
                "minecraft:crafter", "minecraft:trial_spawner", "minecraft:vault", "minecraft:wind_charge",
                "minecraft:copper_bulb", "minecraft:tuff_bricks",
                "minecraft:bolt_armor_trim_smithing_template")) {
            assertEquals("1.21", snapshot.firstVersion(id), id);
        }
        for (String id : List.of("minecraft:armadillo_scute", "minecraft:sniffer_egg",
                "minecraft:wolf_armor", "minecraft:host_armor_trim_smithing_template",
                "minecraft:calibrated_sculk_sensor", "minecraft:music_disc_relic")) {
            assertEquals("1.20", snapshot.firstVersion(id), id);
        }
        int first120 = 0;
        int first121 = 0;
        for (String id : snapshot.itemIds()) {
            if ("1.20".equals(snapshot.firstVersion(id))) first120++;
            if ("1.21".equals(snapshot.firstVersion(id))) first121++;
        }
        assertEquals(29, first120);
        assertEquals(237, first121);
    }

    @Test
    void versionQuestionsSupportBeforeEqualAndAfterComparisons() {
        JsonObject before = snapshot.leafCatalog("version.before.1.20");
        JsonObject equal = snapshot.leafCatalog("version.equal.1.20");
        JsonObject after = snapshot.leafCatalog("version.after.1.20");
        assertNotNull(before);
        assertNotNull(equal);
        assertNotNull(after);
        assertEquals(AnswerEvaluator.Answer.YES,
                AnswerEvaluator.evaluate(snapshot, "minecraft:bamboo", before, null, null));
        assertEquals(AnswerEvaluator.Answer.NO,
                AnswerEvaluator.evaluate(snapshot, "minecraft:bamboo", equal, null, null));
        assertEquals(AnswerEvaluator.Answer.NO,
                AnswerEvaluator.evaluate(snapshot, "minecraft:bamboo", after, null, null));
        assertEquals(AnswerEvaluator.Answer.YES,
                AnswerEvaluator.evaluate(snapshot, "minecraft:sulfur", after, null, null));
        assertEquals("先于 1.20 被加入", before.get("label").getAsString());
        assertTrue(AnswerEvaluator.compareVersions("1.9", "1.10") < 0);
        assertTrue(AnswerEvaluator.compareVersions("26.1", "26.2") < 0);
        assertTrue(AnswerEvaluator.compareVersions("1.20", "1.20") == 0);
    }

    @Test
    void everyOptionAndLeafCarriesAResolvableIcon() {
        Set<String> icons = new HashSet<>();
        java.util.ArrayDeque<JsonObject> queue = new java.util.ArrayDeque<>();
        queue.add(snapshot.treeRoot());
        while (!queue.isEmpty()) {
            JsonObject node = queue.removeFirst();
            assertTrue(node.has("icon"), "missing icon: " + node.get("id"));
            String icon = node.get("icon").getAsString();
            assertTrue(icon.matches("minecraft:[a-z0-9_]+"), icon);
            if (!Set.of("minecraft:zombie_spawn_egg", "minecraft:barrier").contains(icon)) {
                assertTrue(snapshot.hasItem(icon), icon);
            }
            icons.add(icon);
            for (JsonElement child : node.has("children") ? node.getAsJsonArray("children") : new JsonArray()) {
                queue.addLast(child.getAsJsonObject());
            }
        }
        for (JsonElement leaf : snapshot.leafCatalogValues()) {
            String icon = leaf.getAsJsonObject().get("icon").getAsString();
            assertTrue(icon.matches("minecraft:[a-z0-9_]+"), icon);
            if (!Set.of("minecraft:zombie_spawn_egg", "minecraft:barrier").contains(icon)) {
                assertTrue(snapshot.hasItem(icon), icon);
            }
            icons.add(icon);
        }
        assertTrue(icons.size() > 200, "icons should vary instead of reusing chest/paper");
        assertEquals("minecraft:gold_ore", snapshot.node("categories:subject.ore").get("icon").getAsString());
        assertEquals("minecraft:sulfur", snapshot.node("versions:26.2").get("icon").getAsString());
        assertEquals("minecraft:golden_dandelion", snapshot.node("versions:26.1").get("icon").getAsString());
        assertEquals("minecraft:barrier", snapshot.leafCatalog("harvest.drop.hand").get("icon").getAsString());
        assertEquals("空手", snapshot.leafCatalog("harvest.drop.hand").get("label").getAsString());
        assertFalse(snapshot.leafCatalog("harvest.drop.hand").toString().contains("陶罐"));
        assertEquals("常用类别", snapshot.node("categories:subject").get("label").getAsString());
        assertEquals(224, snapshot.node("categories:tag").getAsJsonArray("children").size());
        assertNotNull(snapshot.node("categories:tag.enchantable/weapon"));
        assertEquals(Boolean.TRUE,
                snapshot.booleanFact("minecraft:diamond_sword", "category.tag.enchantable/weapon"));
        // The version-comparison and split tool families are present in the compiled tree.
        assertNotNull(snapshot.node("features:mine_speed"));
        assertNotNull(snapshot.node("features:mine_drop"));
        assertEquals(6, snapshot.node("features:mine_speed").getAsJsonArray("children").size());
        assertEquals(8, snapshot.node("features:mine_drop").getAsJsonArray("children").size());
        assertEquals(24, snapshot.node("root:versions").getAsJsonArray("children").size());
        JsonObject firstVersion = snapshot.node("root:versions").getAsJsonArray("children").get(0).getAsJsonObject();
        assertEquals(3, firstVersion.getAsJsonArray("children").size());
    }

    @Test
    void harvestLeafIdsAnswerFromTheNewQuestionFamilies() {
        assertEquals(AnswerEvaluator.Answer.YES, AnswerEvaluator.evaluate(snapshot, "minecraft:stone",
                snapshot.leafCatalog("harvest.speed.pickaxe"), null, null));
        assertEquals(AnswerEvaluator.Answer.NO, AnswerEvaluator.evaluate(snapshot, "minecraft:stone",
                snapshot.leafCatalog("harvest.drop.pickaxe"), null, null));
        assertEquals(AnswerEvaluator.Answer.YES, AnswerEvaluator.evaluate(snapshot, "minecraft:stone",
                snapshot.leafCatalog("harvest.drop.silk_touch"), null, null));
        assertEquals(AnswerEvaluator.Answer.UNAVAILABLE, AnswerEvaluator.evaluate(snapshot, "minecraft:diamond",
                snapshot.leafCatalog("harvest.speed.pickaxe"), null, null));
        assertEquals(AnswerEvaluator.Answer.YES, AnswerEvaluator.evaluate(snapshot, "minecraft:decorated_pot",
                snapshot.leafCatalog("harvest.drop.hand"), null, null));
    }

    @Test
    void useMeansHeldUseNotPlacementOnly() {
        // Probe bug regression: every Item inherits Item.use/useOn; walking past the
        // base class made all 1434 items answer "can be used". Waxed copper grate is
        // a plain BlockItem (placement only), so it must be false.
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:waxed_copper_grate", "action.use"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:dirt", "action.use"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:oak_planks", "action.use"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:lily_pad", "action.use"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:frogspawn", "action.use"));
        assertEquals(Boolean.FALSE, snapshot.booleanFact("minecraft:oak_sign", "action.use"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:apple", "action.use"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:snowball", "action.use"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:diamond_chestplate", "action.use"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:spyglass", "action.use"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:iron_axe", "action.use"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:oak_boat", "action.use"));
        assertEquals(Boolean.TRUE, snapshot.booleanFact("minecraft:compass", "action.use"));
    }

    @Test
    void genericVanillaNamesAreDisambiguatedForTemplatesPatternsAndDiscs() {
        // 26.2's zh_cn/en_us give each family one generic item name. The snapshot
        // keeps the family word searchable and adds the variant from .new/.desc.
        Set<String> zh = new HashSet<>();
        Set<String> en = new HashSet<>();
        for (String id : snapshot.itemIds()) {
            assertTrue(zh.add(snapshot.zhName(id)), "duplicate zhName: " + id + " / " + snapshot.zhName(id));
            assertTrue(en.add(snapshot.enName(id)), "duplicate enName: " + id + " / " + snapshot.enName(id));
        }
        Set<String> templates = members(snapshot.category("subject.smithing_template"));
        assertEquals(19, templates.size());
        for (String id : templates) {
            assertTrue(snapshot.zhName(id).endsWith("锻造模板"), id);
            assertTrue(snapshot.zhName(id).length() > "锻造模板".length(), id);
            assertTrue(snapshot.zhName(id).contains("盔甲纹饰") || snapshot.zhName(id).contains("下界合金升级"), id);
        }
        assertEquals("镶铆盔甲纹饰锻造模板", snapshot.zhName("minecraft:bolt_armor_trim_smithing_template"));
        assertEquals("Bolt Armor Trim Smithing Template", snapshot.enName("minecraft:bolt_armor_trim_smithing_template"));
        assertEquals("下界合金升级锻造模板", snapshot.zhName("minecraft:netherite_upgrade_smithing_template"));
        assertEquals("苦力怕盾徽旗帜图案", snapshot.zhName("minecraft:creeper_banner_pattern"));
        assertEquals("音乐唱片（fingerspit - Bounce）", snapshot.zhName("minecraft:music_disc_bounce"));
        assertEquals("Music Disc (C418 - 13)", snapshot.enName("minecraft:music_disc_13"));
        // Searching with the generic vanilla word still hits every variant.
        for (String id : templates) assertTrue(snapshot.zhName(id).contains("锻造模板"), id);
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
