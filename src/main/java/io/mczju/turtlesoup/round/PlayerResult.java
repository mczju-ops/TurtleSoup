package io.mczju.turtlesoup.round;

import java.util.UUID;

/** One player's final result for a settlement or a voluntary-leave loss. */
public record PlayerResult(UUID playerId, String nameSnapshot, Outcome outcome, PlayerContext context) {
    public enum Outcome { WIN, LOSS }
}
