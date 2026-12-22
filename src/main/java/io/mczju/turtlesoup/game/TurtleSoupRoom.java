package io.mczju.turtlesoup.game;

import com.github.mczjuops.mczjugamecore.MCZJUGameCore;
import com.github.mczjuops.mczjugamecore.game.room.FieldDescription;
import com.github.mczjuops.mczjugamecore.game.room.JsonGameRoom;
import io.mczju.turtlesoup.TurtleSoupPlugin;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.logging.Logger;

/**
 * MGC room settings. Only serializable, editable room configuration lives here.
 * Runtime round state is kept in the game's per-round session, never in this room.
 */
public class TurtleSoupRoom extends JsonGameRoom {
    @FieldDescription({"本局全局时限（整数分钟），默认 10，允许 5–20。"})
    public Integer timeLimitMinutes = 10;

    @FieldDescription({"等待大厅/房间出生点：/mgc join 成功后玩家传送到这里；未配置回退到 MGC 本游戏大厅→主大厅。"})
    public Location waitLocation;

    @FieldDescription({"结束/中止/离开后的返回点；未配置回退 waitLocation→玩家入局前位置→MGC 本游戏大厅→主大厅。"})
    public Location returnLocation;

    /** Required by MGC reflection. */
    public TurtleSoupRoom() {
    }

    public int validatedTimeLimitMinutes() {
        if (timeLimitMinutes == null) return 10;
        if (timeLimitMinutes < 5 || timeLimitMinutes > 20) return -1;
        return timeLimitMinutes;
    }

    /** 加入/重连时传送到等待大厅；房间出生点 → MGC 游戏大厅 → 主大厅。 */
    public static boolean teleportWait(TurtleSoupGame game, Player player) {
        return teleport(player, waitTarget(game), "等待大厅");
    }

    /** 结束、中止、主动退出时返回大厅；房间返回点 → 等待点 → 入局前位置 → MGC 大厅。 */
    public static boolean teleportReturn(TurtleSoupGame game, Player player, Location fallback) {
        TurtleSoupRoom room = game != null && game.getGameRoom() instanceof TurtleSoupRoom r ? r : null;
        Location target = null;
        if (room != null && usable(room.returnLocation)) target = room.returnLocation;
        else if (room != null && usable(room.waitLocation)) target = room.waitLocation;
        else if (usable(fallback)) target = fallback;
        else target = mgcLobby();
        return teleport(player, target, "返回大厅");
    }

    private static Location waitTarget(TurtleSoupGame game) {
        TurtleSoupRoom room = game != null && game.getGameRoom() instanceof TurtleSoupRoom r ? r : null;
        if (room != null && usable(room.waitLocation)) return room.waitLocation;
        return mgcLobby();
    }

    private static Location mgcLobby() {
        try {
            var lobbies = MCZJUGameCore.getLobbyManager();
            if (lobbies == null) return null;
            Location gameLobby = lobbies.getGameLobby(TurtleSoupGame.ID);
            if (usable(gameLobby)) return gameLobby;
            return lobbies.getMainLobby();
        } catch (RuntimeException ex) {
            log().warning("读取 MGC 大厅坐标失败: " + ex.getMessage());
            return null;
        }
    }

    private static boolean usable(Location location) {
        return location != null && location.getWorld() != null;
    }

    private static boolean teleport(Player player, Location target, String source) {
        if (player == null || !player.isOnline()) return false;
        if (!usable(target)) {
            log().warning("没有可用的" + source + "坐标，跳过传送: " + player.getName());
            return false;
        }
        if (!player.teleport(target)) {
            log().warning("传送到" + source + "失败: " + player.getName() + " → " + target);
            return false;
        }
        return true;
    }

    private static Logger log() {
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        return plugin != null ? plugin.getLogger() : Logger.getLogger("TurtleSoup");
    }
}
