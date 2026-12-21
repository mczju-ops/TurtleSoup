package io.mczju.turtlesoup.data;

import com.github.mczjuops.mczjugamecore.MCZJUGameCore;
import io.mczju.turtlesoup.game.TurtleSoupGame;
import io.mczju.turtlesoup.round.PlayerContext;

import java.util.UUID;

/** Server-thread access to TurtleSoup's MGC JsonPlayerData counters. */
public final class TurtleSoupDataService {
    public static final String DATA_ID = TurtleSoupGame.ID;

    private TurtleSoupDataService() {
    }

    public static void register() {
        MCZJUGameCore.getPlayerDataManager().registerPlayerData(DATA_ID, TurtleSoupPlayerData.class);
    }

    public static TurtleSoupPlayerData data(UUID playerId) {
        return MCZJUGameCore.getPlayerDataManager().getPlayerData(playerId.toString(), TurtleSoupPlayerData.class);
    }

    public static void recordQuestion(UUID playerId, PlayerContext context) {
        data(playerId).recordQuestion(context);
    }

    public static void recordGuess(UUID playerId, PlayerContext context) {
        data(playerId).recordGuess(context);
    }
}
