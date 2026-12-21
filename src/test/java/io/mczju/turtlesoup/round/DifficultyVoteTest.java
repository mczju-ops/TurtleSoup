package io.mczju.turtlesoup.round;

import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DifficultyVoteTest {
    @Test
    void votesAreNotDefaultedAndRemovingAVoterRecalculatesAllVoted() {
        DifficultyVote vote = new DifficultyVote();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        vote.vote(a, Difficulty.NORMAL);
        assertFalse(vote.allVoted(List.of(a, b)));
        vote.vote(b, Difficulty.EXPERT);
        assertTrue(vote.allVoted(List.of(a, b)));
        vote.vote(b, Difficulty.NORMAL);
        assertEquals(2, vote.count(Difficulty.NORMAL));
        assertEquals(0, vote.count(Difficulty.EXPERT));
        vote.remove(b);
        assertFalse(vote.allVoted(List.of(a, b)));
        assertEquals(1, vote.totalVotes());
        assertTrue(vote.tally().containsKey(Difficulty.EXPERT));
    }

    @Test
    void highestVoteWinsAndTieUsesInjectedRandomUniformly() {
        DifficultyVote vote = new DifficultyVote();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        vote.vote(a, Difficulty.NORMAL);
        vote.vote(b, Difficulty.HARD);
        vote.vote(c, Difficulty.HARD);
        assertEquals(Difficulty.HARD, vote.winner(bound -> 0));

        DifficultyVote tie = new DifficultyVote();
        tie.vote(a, Difficulty.NORMAL);
        tie.vote(b, Difficulty.EXPERT);
        assertEquals(Difficulty.NORMAL, tie.winner(bound -> 0));
        assertEquals(Difficulty.EXPERT, tie.winner(bound -> 1));
        assertThrows(IllegalStateException.class, () -> new DifficultyVote().winner(bound -> 0));
    }

    @Test
    void retainAllDropsDepartedVotersWithoutTouchingCurrentVotes() {
        DifficultyVote vote = new DifficultyVote();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        vote.vote(a, Difficulty.NORMAL);
        vote.vote(b, Difficulty.EXPERT);
        vote.retainAll(List.of(a));
        assertEquals(1, vote.totalVotes());
        assertTrue(vote.hasVoted(a));
        assertFalse(vote.hasVoted(b));
    }

    @Test
    void drawingIsUniformWithinOnlyTheWinningExplicitPool() {
        KnowledgeSnapshot snapshot = KnowledgeSnapshot.loadBundled();
        for (Difficulty d : Difficulty.values()) {
            List<String> pool = RoundDrawer.pool(snapshot, d);
            assertFalse(pool.isEmpty());
            for (String id : pool) assertEquals(d.name(), snapshot.difficulty(id));
            // index bounds: deterministic first/last picks are always members
            assertEquals(pool.get(0), RoundDrawer.draw(snapshot, d, bound -> 0));
            assertEquals(pool.get(pool.size() - 1), RoundDrawer.draw(snapshot, d, bound -> pool.size() - 1));
        }
    }
}
