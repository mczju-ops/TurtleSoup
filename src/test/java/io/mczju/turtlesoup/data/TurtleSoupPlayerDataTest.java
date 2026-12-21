package io.mczju.turtlesoup.data;

import io.mczju.turtlesoup.round.PlayerContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TurtleSoupPlayerDataTest {
    @Test
    void totalsAndContextBucketsMoveSeparatelyAndMarkModified() {
        TurtleSoupPlayerData data = new TurtleSoupPlayerData();
        assertFalse(data.isModified());
        data.recordQuestion(PlayerContext.SINGLE);
        assertTrue(data.isModified());
        assertEquals(1, data.totalQuestions);
        assertEquals(1, data.singleQuestions);
        assertEquals(0, data.multiQuestions);
        data.recordQuestion(PlayerContext.MULTI);
        data.recordGuess(PlayerContext.MULTI);
        data.recordGuess(PlayerContext.MULTI);
        assertEquals(2, data.totalQuestions);
        assertEquals(1, data.singleQuestions);
        assertEquals(1, data.multiQuestions);
        assertEquals(2, data.totalGuesses);
        assertEquals(2, data.multiGuesses);
        assertEquals(0, data.singleGuesses);
        assertNotEquals(0L, data.singleQuestions);
    }
}
