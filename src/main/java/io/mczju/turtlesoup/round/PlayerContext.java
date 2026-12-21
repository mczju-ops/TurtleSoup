package io.mczju.turtlesoup.round;

/** Event-time seat context: online actors plus offline retained seats. */
public enum PlayerContext {
    SINGLE, MULTI;

    public static PlayerContext ofSeatCount(int seatCount) {
        if (seatCount < 1) throw new IllegalArgumentException("seatCount must be positive");
        return seatCount == 1 ? SINGLE : MULTI;
    }
}
