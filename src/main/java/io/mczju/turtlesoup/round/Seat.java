package io.mczju.turtlesoup.round;

import java.util.UUID;

/** Authoritative in-round seat state. Offline seats remain here until leave/settlement. */
public final class Seat {
    private final UUID playerId;
    private String name;
    private boolean online;
    private int questions;
    private int guesses;

    Seat(UUID playerId, String name, boolean online) {
        this.playerId = playerId;
        this.name = sanitizeName(name);
        this.online = online;
    }

    public UUID playerId() { return playerId; }
    public String name() { return name; }
    public boolean online() { return online; }
    public int questions() { return questions; }
    public int guesses() { return guesses; }

    void rename(String newName) { this.name = sanitizeName(newName); }
    void setOnline(boolean online) { this.online = online; }
    void incrementQuestions() { this.questions++; }
    void incrementGuesses() { this.guesses++; }

    public SeatView view() {
        return new SeatView(playerId, name, online, questions, guesses);
    }

    private static String sanitizeName(String value) {
        return value == null || value.isBlank() ? "未知玩家" : value;
    }

    public record SeatView(UUID playerId, String name, boolean online, int questions, int guesses) {
    }
}
