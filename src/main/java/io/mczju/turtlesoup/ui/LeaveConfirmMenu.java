package io.mczju.turtlesoup.ui;

import com.github.mczjuops.mczjugamecore.player.PlayerExt;
import com.github.mczjuops.mczjugamecore.player.strategy.PlayerQuitReason;
import io.mczju.turtlesoup.game.TurtleSoupGame;
import io.mczju.turtlesoup.round.RoundSession;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

import java.util.List;

/** Two-step voluntary leave confirmation; confirming reuses MGC's normal leave flow. */
public final class LeaveConfirmMenu extends SoupMenu {
    public LeaveConfirmMenu(TurtleSoupUi ui, TurtleSoupGame game, Player player) {
        super(ui.plugin(), game, player.getUniqueId(), 3, Component.text("确认离开本局？"));
        refresh();
    }

    @Override
    public void refresh() {
        if (!stillValid()) return;
        MenuItems.fill(inventory, Material.GRAY_STAINED_GLASS_PANE);
        inventory.setItem(11, MenuItems.named(Material.LIME_STAINED_GLASS_PANE, "取消",
                List.of("回到对局；席位、计数与截止时间不变。")));
        inventory.setItem(15, MenuItems.named(Material.RED_STAINED_GLASS_PANE, "确认离开（认输）",
                List.of("立即记一负并永久移除本局席位。", "本局不能再加入；已有公开记录保留。")));
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        if (event.getClickedInventory() != inventory) return;
        Player player = onlinePlayer();
        if (player == null) return;
        int slot = event.getRawSlot();
        if (slot == 11) {
            player.closeInventory();
            return;
        }
        if (slot != 15) return;
        if (!stillValid() || !game.isCurrentRegisteredInstance()) {
            player.closeInventory();
            return;
        }
        RoundSession round = game.round();
        var seat = round == null ? null : round.seat(playerId).orElse(null);
        if (round == null || !round.isRunning() || seat == null || !seat.online()) {
            player.closeInventory();
            return;
        }
        player.closeInventory();
        // Same manager flow as /mgc leave; quit strategy records the voluntary loss.
        new PlayerExt(player).quitGame(PlayerQuitReason.COMMAND_QUIT);
    }
}
