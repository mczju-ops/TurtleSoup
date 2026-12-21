package io.mczju.turtlesoup.ui;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Pure layout contract, no server required. */
class QuestionTreeLayoutTest {
    @Test
    void exactlyEightUsesSparseTwoByFourWithHoles() {
        assertTrue(QuestionTreeMenu.sparseLayout(1));
        assertTrue(QuestionTreeMenu.sparseLayout(8));
        assertFalse(QuestionTreeMenu.sparseLayout(9));
        int[] slots = QuestionTreeMenu.optionSlots(8);
        assertEquals(8, slots.length);
        assertEquals(Set.of(10, 12, 14, 16, 28, 30, 32, 34),
                new HashSet<>(Arrays.stream(slots).boxed().toList()));
        for (int slot : slots) {
            int row = slot / 9, col = slot % 9;
            assertTrue(row >= 1 && row <= 4 && col >= 1 && col <= 7, "border forbidden");
        }
    }

    @Test
    void denseLayoutFitsFourBySevenPagesOfTwentyEightAndNeverUsesBorder() {
        int[] slots = QuestionTreeMenu.optionSlots(9);
        assertEquals(28, slots.length);
        Set<Integer> unique = new HashSet<>();
        for (int slot : slots) {
            assertTrue(unique.add(slot));
            int row = slot / 9, col = slot % 9;
            assertTrue(row >= 1 && row <= 4 && col >= 1 && col <= 7, "border forbidden");
        }
        assertEquals(Set.of(10, 16, 37, 43), Set.of(slots[0], slots[6], slots[21], slots[27]));
    }
}
