package io.mczju.turtlesoup.round;

import io.mczju.turtlesoup.knowledge.AnswerEvaluator;

import java.util.UUID;

/** One accepted public action, complete with the submit-time name snapshot. */
public record ActionEntry(
        long sequence,
        UUID playerId,
        String playerName,
        long happenedAtMillis,
        ActionKind kind,
        String content,
        AnswerEvaluator.Answer answer,
        boolean correct,
        PlayerContext context,
        String iconItemId
) {
    public enum ActionKind { QUESTION, GUESS }
}
