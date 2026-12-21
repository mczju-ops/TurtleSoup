package io.mczju.turtlesoup.data;

import com.github.mczjuops.mczjugamecore.player.data.JsonPlayerData;
import io.mczju.turtlesoup.round.PlayerContext;

/**
 * MGC-persisted child data: lifetime question/guess totals, each split by the
 * event-time single/multi seat context. Every mutation marks the record modified.
 */
public final class TurtleSoupPlayerData extends JsonPlayerData {
    public long totalQuestions;
    public long totalGuesses;
    public long singleQuestions;
    public long multiQuestions;
    public long singleGuesses;
    public long multiGuesses;

    public TurtleSoupPlayerData() {
    }

    public void recordQuestion(PlayerContext context) {
        totalQuestions++;
        if (context == PlayerContext.MULTI) multiQuestions++;
        else singleQuestions++;
        setModified(true);
    }

    public void recordGuess(PlayerContext context) {
        totalGuesses++;
        if (context == PlayerContext.MULTI) multiGuesses++;
        else singleGuesses++;
        setModified(true);
    }
}
