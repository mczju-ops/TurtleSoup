package io.mczju.turtlesoup.round;

/** Outcome of requesting a voluntary leave (a loss applied immediately when accepted). */
public record LeaveResult(
        Status status,
        PlayerResult loss,
        RoundSettlement settlement,
        boolean endedEmpty
) {
    public enum Status { APPLIED, ROUND_OVER, NOT_SEATED, SETTLED_BY_TIMEOUT }
}
