package io.mczju.turtlesoup.game;

import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;

/** Plugin-owned immutable runtime services shared by game instances. */
public final class TurtleSoupRuntime {
    private static volatile KnowledgeSnapshot snapshot;

    private TurtleSoupRuntime() {
    }

    public static void install(KnowledgeSnapshot value) {
        snapshot = value;
    }

    public static KnowledgeSnapshot snapshot() {
        return snapshot;
    }

    public static void clear() {
        snapshot = null;
    }
}
