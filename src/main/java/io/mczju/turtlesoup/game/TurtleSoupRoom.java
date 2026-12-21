package io.mczju.turtlesoup.game;

import com.github.mczjuops.mczjugamecore.game.room.FieldDescription;
import com.github.mczjuops.mczjugamecore.game.room.JsonGameRoom;

/**
 * MGC room settings. Only serializable, editable room configuration lives here.
 * Runtime round state is kept in the game's per-round session, never in this room.
 */
public class TurtleSoupRoom extends JsonGameRoom {
    @FieldDescription({"本局全局时限（整数分钟），默认 10，允许 5–20。"})
    public Integer timeLimitMinutes = 10;

    /** Required by MGC reflection. */
    public TurtleSoupRoom() {
    }

    public int validatedTimeLimitMinutes() {
        if (timeLimitMinutes == null) return 10;
        if (timeLimitMinutes < 5 || timeLimitMinutes > 20) return -1;
        return timeLimitMinutes;
    }
}
