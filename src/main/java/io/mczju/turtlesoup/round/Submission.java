package io.mczju.turtlesoup.round;

/** Result of accepting or rejecting one public submission. */
public record Submission(
        Status status,
        ActionEntry action,
        RoundSettlement settlement,
        PlayerContext context
) {
    public enum Status {
        ACCEPTED, TIMED_OUT, ROUND_OVER, NOT_SEATED, OFFLINE, INVALID_ITEM, INVALID_QUESTION,
        COOLDOWN, ALREADY_ASKED
    }
}
