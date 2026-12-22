package io.mczju.turtlesoup.game;

import com.github.mczjuops.mczjugamecore.player.PlayerExt;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Locale;

/**
 * MGC's {@code /mgc start} calls {@code GameWaitStrategy.tryStart()} without passing the
 * sender. Remember who typed it so TurtleSoup can restrict opening the difficulty phase to
 * that room's party leader (or earliest joined player). tryStart() still fails open if this
 * event is not observed, so a Paper command-dispatch change cannot deadlock game start.
 */
public final class TurtleSoupStartCommandListener implements Listener {
    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String raw = event.getMessage() == null ? "" : event.getMessage().trim();
        String[] parts = raw.split("\\s+");
        if (parts.length < 2) return;
        String root = parts[0].toLowerCase(Locale.ROOT);
        if (!root.equals("/mgc") && !root.equals("/mgc:mgc")) return;
        if (!parts[1].equalsIgnoreCase("start")) return;
        Player player = event.getPlayer();
        PlayerExt ext = new PlayerExt(player);
        if (ext.getGame() instanceof TurtleSoupGame game) {
            game.recordStartRequester(player.getUniqueId());
        }
    }
}
