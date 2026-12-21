package io.mczju.turtlesoup.search;

import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ItemSearchServiceTest {
    private static KnowledgeSnapshot snapshot;

    @BeforeAll
    static void load() {
        snapshot = KnowledgeSnapshot.loadBundled();
    }

    @Test
    void searchesChineseEnglishIdsAndAliasesCaseInsensitivelyWithoutTruncating() {
        var chinese = ItemSearchService.search(snapshot, Map.of(), "钻石");
        assertEquals(ItemSearchService.Status.OK, chinese.status());
        assertTrue(chinese.itemIds().contains("minecraft:diamond"));
        assertTrue(chinese.itemIds().contains("minecraft:diamond_block"));
        assertFalse(chinese.itemIds().contains("minecraft:command_block"));

        var english = ItemSearchService.search(snapshot, Map.of(), "(?i)DIAMOND_SWORD");
        assertTrue(english.itemIds().contains("minecraft:diamond_sword"));
        var bareId = ItemSearchService.search(snapshot, Map.of(), "^stone$");
        assertTrue(bareId.itemIds().contains("minecraft:stone"));
        assertFalse(bareId.itemIds().contains("minecraft:stone_slab"));
        var fullId = ItemSearchService.search(snapshot, Map.of(), "minecraft:stone$");
        assertTrue(fullId.itemIds().contains("minecraft:stone"));
        var alias = ItemSearchService.search(snapshot, Map.of("minecraft:diamond", Set.of("亮晶晶石头")), "亮晶晶");
        assertEquals(java.util.List.of("minecraft:diamond"), alias.itemIds());
    }

    @Test
    void matchAllIsCompleteSortedAndContainsOnlyPoolItems() {
        var all = ItemSearchService.search(snapshot, Map.of(), ".*");
        assertEquals(ItemSearchService.Status.OK, all.status());
        assertEquals(snapshot.itemCount(), all.itemIds().size());
        assertTrue(all.itemIds().contains("minecraft:bedrock"));
        assertFalse(all.itemIds().contains("minecraft:command_block"));
        var copy = new java.util.ArrayList<>(all.itemIds());
        copy.sort(java.util.Comparator.naturalOrder());
        assertEquals(copy, all.itemIds());
    }

    @Test
    void invalidEmptyAndOverlongQueriesAreRejectedCleanly() {
        assertEquals(ItemSearchService.Status.INVALID, ItemSearchService.search(snapshot, Map.of(), "(").status());
        assertEquals(ItemSearchService.Status.INVALID, ItemSearchService.search(snapshot, Map.of(), "   ").status());
        assertEquals(ItemSearchService.Status.INVALID,
                ItemSearchService.search(snapshot, Map.of(), "a".repeat(65)).status());
        assertEquals(ItemSearchService.Status.OK, ItemSearchService.search(snapshot, Map.of(), "a".repeat(64)).status());
        assertEquals(0, ItemSearchService.search(snapshot, Map.of(), "___no_such_item_likely___").itemIds().size());
    }
}
