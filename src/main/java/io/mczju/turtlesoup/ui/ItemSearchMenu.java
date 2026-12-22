package io.mczju.turtlesoup.ui;

import io.mczju.turtlesoup.game.TurtleSoupGame;
import io.mczju.turtlesoup.round.RoundSession;
import io.mczju.turtlesoup.search.ItemSearchService;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Paginated result UI for direct guesses or the X parameter of an ingredient question. */
public final class ItemSearchMenu extends SoupMenu {
    public enum Mode { GUESS, INGREDIENT }

    private static final int PAGE_SIZE = 28;
    private static final Material FILLER = Material.GRAY_STAINED_GLASS_PANE;
    private static final int[] DENSE_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };

    private final TurtleSoupUi ui;
    private final Mode mode;
    private final String process;
    private final QuestionTreeMenu treeOrigin;
    private final Map<Integer, String> clickResults = new LinkedHashMap<>();
    private String queryRaw = "";
    private long requestId;
    private boolean searching;
    private boolean searched;
    private List<String> results = List.of();
    private String message;
    private int page;
    private int pageCount = 1;

    public ItemSearchMenu(TurtleSoupUi ui, TurtleSoupGame game, Player player, Mode mode,
                          String process, QuestionTreeMenu treeOrigin) {
        super(ui.plugin(), game, player.getUniqueId(), 6, Component.text(mode == Mode.GUESS ? "海龟汤 · 搜索并猜测" : "海龟汤 · 选择原料"));
        this.ui = ui;
        this.mode = mode;
        this.process = process;
        this.treeOrigin = treeOrigin;
        refresh();
    }

    public Mode mode() { return mode; }
    public String process() { return process; }
    public QuestionTreeMenu treeOrigin() { return treeOrigin; }
    public String queryRaw() { return queryRaw; }

    public void beginSearch(String raw) {
        if (!stillValid()) return;
        requestId = ui.nextSearchRequest(playerId);
        queryRaw = raw == null ? "" : raw;
        searching = true;
        searched = false;
        results = List.of();
        message = "搜索中…";
        page = 0;
        refresh();
        final long thisRequest = requestId;
        ui.searchAsync(raw, outcome -> {
            if (thisRequest != requestId || !stillValid() || !isOpen()) return;
            searching = false;
            if (outcome.status() == ItemSearchService.Status.OK) {
                searched = true;
                results = outcome.itemIds();
                message = null;
                page = 0;
                refresh();
            } else {
                searched = true;
                results = List.of();
                message = outcome.message();
                refresh();
                Player player = onlinePlayer();
                if (player != null) {
                    player.sendMessage(Component.text(message));
                    ui.openItemSearchDialog(this);
                }
            }
        });
    }

    private boolean isOpen() {
        Player player = onlinePlayer();
        return player != null && player.isOnline()
                && player.getOpenInventory().getTopInventory().getHolder() == this;
    }

    @Override
    public void refresh() {
        if (!stillValid()) return;
        MenuItems.fill(inventory, FILLER);
        clickResults.clear();
        int size = results.size();
        pageCount = Math.max(1, (size + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(0, Math.min(page, pageCount - 1));
        inventory.setItem(4, MenuItems.named(Material.COMPASS,
                mode == Mode.GUESS ? "搜索并猜测" : "搜索原料",
                List.of("点击输入 Java 标准正则表达式（≤64 字符）", mode == Mode.GUESS
                        ? "只匹配生存可遇见池；搜索和翻页不计数" : "只匹配生存可遇见池；先选原料，确认后才提交问题")));
        inventory.setItem(0, page > 0 ? MenuItems.named(Material.ARROW, "上一页", List.of()) : MenuItems.pane(FILLER));
        inventory.setItem(8, page + 1 < pageCount ? MenuItems.named(Material.ARROW, "下一页", List.of()) : MenuItems.pane(FILLER));
        if (mode == Mode.INGREDIENT && treeOrigin != null) {
            inventory.setItem(45, MenuItems.named(Material.ARROW, "返回上一级",
                    List.of("回到刚才的提问层，不提交、不计数")));
        }
        inventory.setItem(49, MenuItems.named(Material.PAPER, "第 " + (page + 1) + " / " + pageCount + " 页",
                List.of(searched ? "共命中 " + size + " 个生存可遇见物品" : "尚未显示搜索结果")));
        if (results.isEmpty()) {
            if (searching) inventory.setItem(22, MenuItems.named(Material.CLOCK, "搜索中…", List.of("正则表达式在工作线程匹配")));
            else if (searched) inventory.setItem(22, MenuItems.named(Material.BARRIER, "没有结果", List.of(message == null ? "没有匹配的生存可遇见物品。" : message)));
            else inventory.setItem(22, MenuItems.named(Material.BOOK, "等待搜索", List.of("点击上方指南针输入搜索", "搜索不会公开、不会计数")));
            return;
        }
        int start = page * PAGE_SIZE;
        int end = Math.min(size, start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            String id = results.get(i);
            int slot = DENSE_SLOTS[i - start];
            List<String> lore = new ArrayList<>();
            lore.add("ID: " + id);
            lore.add("英文名: " + game.snapshot().enName(id));
            var aliases = ui.aliasesFor(id);
            if (!aliases.isEmpty()) lore.add("别名: " + String.join("、", aliases));
            lore.add(mode == Mode.GUESS ? "点击：先进入确认猜测界面" : "点击：先确认这个原料，再提交问题");
            inventory.setItem(slot, MenuItems.itemIcon(game.snapshot(), id, game.snapshot().zhName(id), lore));
            clickResults.put(slot, id);
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        if (!stillValid()) return;
        if (event.getClickedInventory() != inventory) return;
        int slot = event.getRawSlot();
        if (slot == 4) {
            ui.playClick(onlinePlayer());
            ui.openItemSearchDialog(this);
            return;
        }
        if (slot == 0) {
            if (page > 0) {
                ui.playClick(onlinePlayer());
                page--;
                refresh();
            }
            return;
        }
        if (slot == 8) {
            if (page + 1 < pageCount) {
                ui.playClick(onlinePlayer());
                page++;
                refresh();
            }
            return;
        }
        if (slot == 45 && mode == Mode.INGREDIENT && treeOrigin != null) {
            if (treeOrigin.stillValid()) {
                Player player = onlinePlayer();
                ui.playClick(player);
                if (player != null) player.openInventory(treeOrigin.getInventory());
            }
            return;
        }
        String id = clickResults.get(slot);
        if (id != null) {
            ui.playClick(onlinePlayer());
            if (mode == Mode.GUESS) ui.openGuessConfirm(this, id);
            else ui.openIngredientConfirm(this, id);
        }
    }

}
