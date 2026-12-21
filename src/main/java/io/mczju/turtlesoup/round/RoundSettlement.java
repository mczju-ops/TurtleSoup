package io.mczju.turtlesoup.round;

import java.util.List;
import java.util.UUID;

/** Result of a correct-guess win or a deadline timeout. Never emitted for abort/cancel. */
public record RoundSettlement(
        long roundId,
        Reason reason,
        UUID winnerId,
        String secretItemId,
        long settledAtMillis,
        int seatCount,
        PlayerContext context,
        List<PlayerResult> results
) {
    public enum Reason { CORRECT_GUESS, TIMEOUT }

    public RoundSettlement {
        results = List.copyOf(results);
    }
}
