package io.mczju.turtlesoup.round;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Waiting-room difficulty ballot. Votes are never padded or defaulted. */
public final class DifficultyVote {
    private final Map<UUID, Difficulty> votes = new LinkedHashMap<>();

    public void vote(UUID playerId, Difficulty difficulty) {
        if (playerId == null || difficulty == null) throw new IllegalArgumentException("vote and voter required");
        votes.put(playerId, difficulty);
    }

    public void remove(UUID playerId) {
        votes.remove(playerId);
    }

    public void clear() {
        votes.clear();
    }

    public void retainAll(Collection<UUID> playerIds) {
        votes.keySet().removeIf(id -> !playerIds.contains(id));
    }

    public boolean hasVoted(UUID playerId) {
        return votes.containsKey(playerId);
    }

    public Difficulty voteOf(UUID playerId) {
        return votes.get(playerId);
    }

    public int totalVotes() {
        return votes.size();
    }

    public int count(Difficulty difficulty) {
        int n = 0;
        for (Difficulty vote : votes.values()) if (vote == difficulty) n++;
        return n;
    }

    public boolean allVoted(Collection<UUID> currentParticipants) {
        if (currentParticipants.isEmpty()) return false;
        return currentParticipants.stream().allMatch(votes::containsKey);
    }

    public Map<Difficulty, Integer> tally() {
        Map<Difficulty, Integer> result = new EnumMap<>(Difficulty.class);
        for (Difficulty difficulty : Difficulty.values()) result.put(difficulty, count(difficulty));
        return result;
    }

    /** Highest count wins; an exact tie is resolved uniformly with the supplied server random source. */
    public Difficulty winner(RandomSource random) {
        int highest = 0;
        for (Difficulty difficulty : Difficulty.values()) highest = Math.max(highest, count(difficulty));
        if (highest == 0) throw new IllegalStateException("尚未有任何有效票");
        List<Difficulty> tied = new ArrayList<>();
        for (Difficulty difficulty : Difficulty.values()) if (count(difficulty) == highest) tied.add(difficulty);
        if (tied.size() == 1) return tied.get(0);
        return tied.get(random.nextInt(tied.size()));
    }

    public interface RandomSource {
        int nextInt(int bound);
    }
}
