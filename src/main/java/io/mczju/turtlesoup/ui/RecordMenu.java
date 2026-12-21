package io.mczju.turtlesoup.ui;

import io.mczju.turtlesoup.game.TurtleSoupGame;
import io.mczju.turtlesoup.round.ActionEntry;
import io.mczju.turtlesoup.round.PlayerContext;
import io.mczju.turtlesoup.round.RoundSession;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

import java.util.List;

/** Complete public action history, read only from round-owned name snapshots. */
public final class RecordMenu extends SoupMenu {
    private static final int PAGE_SIZE = 28;
    private static final Material FILLER = Material.GRAY_STAINED_GLASS_PANE;
    private static final int[] SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };
    private int page;
    private int pageCount = 1;

    public RecordMenu(TurtleSoupUi ui, TurtleSoupGame game, Player player, int initialPage) {
        super(ui.plugin(), game, player.getUniqueId(), 6, Component.text("海龟汤 · 公开问答记录"));
        this.page = Math.max(0, initialPage);
        refresh();
    }

    @Override
    public void refresh() {
        if (!stillValid()) return;
        RoundSession round = game.round();
        if (round == null || round.roundId() != roundId) return;
        List<ActionEntry> history = round.history();
        pageCount = Math.max(1, (history.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(0, Math.min(page, pageCount - 1));
        MenuItems.fill(inventory, FILLER);
        inventory.setItem(0, page > 0 ? MenuItems.named(Material.ARROW, "上一页", List.of()) : MenuItems.pane(FILLER));
        inventory.setItem(8, page + 1 < pageCount ? MenuItems.named(Material.ARROW, "下一页", List.of()) : MenuItems.pane(FILLER));
        inventory.setItem(49, MenuItems.named(Material.BOOK, "第 " + (page + 1) + " / " + pageCount + " 页",
                List.of("完整记录 " + history.size() + " 条", "按行动序号排序；不依在线状态删改历史")));
        if (history.isEmpty()) {
            inventory.setItem(22, MenuItems.named(Material.BOOK, "暂无公开记录", List.of("本局还没有被服务端受理的问题或猜测。")));
            return;
        }
        int start = page * PAGE_SIZE;
        int end = Math.min(history.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            ActionEntry entry = history.get(i);
            Material icon = entry.kind() == ActionEntry.ActionKind.QUESTION ? Material.PAPER : Material.NAME_TAG;
            String answer = entry.answer().chinese();
            String context = entry.context() == PlayerContext.MULTI ? "多人" : "单人";
            String status = round.statusLabel(entry.playerId());
            inventory.setItem(SLOTS[i - start], MenuItems.named(icon,
                    "#" + entry.sequence() + " " + entry.playerName(),
                    List.of("内容：" + entry.content(),
                            "回答：" + answer,
                            "提交时语境：" + context,
                            "提交时名字快照：" + entry.playerName(),
                            "当前状态：" + status)));
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        if (!stillValid() || event.getClickedInventory() != inventory) return;
        int slot = event.getRawSlot();
        if (slot == 0 && page > 0) {
            page--;
            refresh();
        } else if (slot == 8 && page + 1 < pageCount) {
            page++;
            refresh();
        }
    }
}
