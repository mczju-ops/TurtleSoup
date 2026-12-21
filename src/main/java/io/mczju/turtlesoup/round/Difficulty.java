package io.mczju.turtlesoup.round;

/** Explicit difficulty metadata stored per item in the snapshot. */
public enum Difficulty {
    NORMAL("普通"), HARD("困难"), EXPERT("专家");

    private final String label;

    Difficulty(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
