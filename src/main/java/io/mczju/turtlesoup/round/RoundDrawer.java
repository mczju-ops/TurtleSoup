package io.mczju.turtlesoup.round;

import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Uniform, reproducible-test-friendly drawing of the secret from one explicit difficulty pool. */
public final class RoundDrawer {
    private RoundDrawer() {
    }

    public static List<String> pool(KnowledgeSnapshot snapshot, Difficulty difficulty) {
        List<String> out = new ArrayList<>();
        for (String id : snapshot.itemIds()) {
            if (snapshot.difficulty(id).equals(difficulty.name())) out.add(id);
        }
        Collections.sort(out);
        if (out.isEmpty()) throw new IllegalStateException("difficulty pool is empty: " + difficulty);
        return List.copyOf(out);
    }

    public static String draw(KnowledgeSnapshot snapshot, Difficulty difficulty, DifficultyVote.RandomSource random) {
        List<String> pool = pool(snapshot, difficulty);
        return pool.get(random.nextInt(pool.size()));
    }

    public static long newRoundId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }
}
