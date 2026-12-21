package io.mczju.turtlesoup.ui;

import io.mczju.turtlesoup.TurtleSoupPlugin;
import io.mczju.turtlesoup.game.TurtleSoupGame;
import io.mczju.turtlesoup.round.RoundSession;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

/** Base for all plugin-owned chest menus; all clicks are cancelled by the menu listener. */
public abstract class SoupMenu implements InventoryHolder {
    protected final TurtleSoupPlugin plugin;
    protected final TurtleSoupGame game;
    protected final UUID playerId;
    protected final long roundId;
    protected final Inventory inventory;

    protected SoupMenu(TurtleSoupPlugin plugin, TurtleSoupGame game, UUID playerId, int rows, Component title) {
        this.plugin = plugin;
        this.game = game;
        this.playerId = playerId;
        RoundSession round = game.round();
        this.roundId = round == null ? -1L : round.roundId();
        this.inventory = Bukkit.createInventory(this, rows * 9, title);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public UUID playerId() { return playerId; }
    public TurtleSoupGame game() { return game; }
    public long roundId() { return roundId; }

    protected Player onlinePlayer() {
        return Bukkit.getPlayer(playerId);
    }

    public boolean stillValid() {
        if (!plugin.isEnabled()) return false;
        if (!game.isCurrentRegisteredInstance()) return false;
        RoundSession round = game.round();
        if (round == null || round.roundId() != roundId || !round.isRunning()) return false;
        var seat = round.seat(playerId).orElse(null);
        return seat != null && seat.online();
    }

    public abstract void refresh();

    public abstract void handleClick(InventoryClickEvent event);

    public void handleClose() {
    }
}
