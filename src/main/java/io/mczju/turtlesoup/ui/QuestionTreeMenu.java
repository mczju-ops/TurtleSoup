package io.mczju.turtlesoup.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.mczju.turtlesoup.game.TurtleSoupGame;
import io.mczju.turtlesoup.item.QuickItemService;
import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;
import io.mczju.turtlesoup.round.RoundSession;
import io.mczju.turtlesoup.round.Submission;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The approved 6x9 tree container. The outer ring is never an option; options use
 * 2x4 sparse slots for <=8 filtered entries and 4x7 dense slots for >=9 entries.
 */
public final class QuestionTreeMenu extends SoupMenu {
    public static final int ROWS = 6;
    public static final int SIZE = 54;
    private static final int[] SPARSE_SLOTS = {10, 12, 14, 16, 28, 30, 32, 34};
    private static final int[] DENSE_SLOTS = denseSlots();
    private static final Material FILLER = Material.GRAY_STAINED_GLASS_PANE;

    private final TurtleSoupUi ui;
    private final Draft draft;
    private final Map<Integer, JsonObject> clickable = new LinkedHashMap<>();
    private int pageCount = 1;
    private int totalOptions = 0;

    public QuestionTreeMenu(TurtleSoupUi ui, TurtleSoupGame game, Player player, Draft draft) {
        super(ui.plugin(), game, player.getUniqueId(), ROWS, Component.text("提问"));
        this.ui = ui;
        this.draft = draft;
        this.draft.roundId = roundId;
        refresh();
    }

    private static int[] denseSlots() {
        int[] out = new int[28];
        int i = 0;
        for (int row = 1; row <= 4; row++) {
            for (int col = 1; col <= 7; col++) out[i++] = row * 9 + col;
        }
        return out;
    }

    public static boolean sparseLayout(int totalOptions) {
        return totalOptions <= 8;
    }

    public static int[] optionSlots(int totalOptions) {
        return sparseLayout(totalOptions) ? SPARSE_SLOTS.clone() : DENSE_SLOTS.clone();
    }

    public static final class Draft {
        private long roundId = -1L;
        private String currentNodeId = "root";
        private final Deque<String> path = new ArrayDeque<>();
        private int page;
        private String filter;

        public long roundId() { return roundId; }
        public void roundId(long roundId) { this.roundId = roundId; }
        public String currentNodeId() { return currentNodeId; }
        public List<String> path() { return List.copyOf(path); }
        public int page() { return page; }
        public String filter() { return filter; }
    }

    public Draft draft() { return draft; }

    private KnowledgeSnapshot snapshot() {
        return game.snapshot();
    }

    @Override
    public void refresh() {
        if (!stillValid()) return;
        RoundSession round = game.round();
        if (round == null || round.roundId() != roundId) return;
        KnowledgeSnapshot snapshot = snapshot();
        JsonObject node = snapshot.node(draft.currentNodeId);
        if (node == null) {
            draft.currentNodeId = "root";
            draft.path.clear();
            node = snapshot.node("root");
        }
        List<JsonObject> allChildren = new ArrayList<>();
        for (JsonElement e : node.getAsJsonArray("children")) allChildren.add(e.getAsJsonObject());
        Pattern pattern = null;
        if (draft.filter != null && !draft.filter.isBlank()) {
            try {
                pattern = Pattern.compile(draft.filter, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            } catch (PatternSyntaxException ignored) {
                draft.filter = null;
            }
        }
        List<JsonObject> shown = new ArrayList<>();
        if (pattern == null) shown.addAll(allChildren);
        else {
            for (JsonObject child : allChildren) {
                if (pattern.matcher(optionSearchText(snapshot, child)).find()) shown.add(child);
            }
        }
        totalOptions = shown.size();
        boolean sparse = sparseLayout(totalOptions);
        int pageSize = sparse ? 8 : 28;
        pageCount = totalOptions == 0 ? 1 : (totalOptions + pageSize - 1) / pageSize;
        if (sparse) draft.page = 0;
        else draft.page = Math.max(0, Math.min(draft.page, pageCount - 1));

        MenuItems.fill(inventory, FILLER);
        clickable.clear();
        int[] slots = optionSlots(totalOptions);
        int start = sparse ? 0 : draft.page * pageSize;
        int end = Math.min(shown.size(), start + pageSize);
        int slotIndex = 0;
        for (int i = start; i < end; i++) {
            JsonObject child = shown.get(i);
            int slot = slots[slotIndex++];
            inventory.setItem(slot, optionItem(snapshot, child));
            clickable.put(slot, child);
        }

        // Top row: page arrows, path, layer search, clear filter.
        inventory.setItem(0, draft.page > 0 ? MenuItems.named(Material.ARROW, "上一页", List.of("当前第 " + (draft.page + 1) + " / " + pageCount + " 页")) : MenuItems.pane(FILLER));
        inventory.setItem(8, draft.page + 1 < pageCount ? MenuItems.named(Material.ARROW, "下一页", List.of("当前第 " + (draft.page + 1) + " / " + pageCount + " 页")) : MenuItems.pane(FILLER));
        inventory.setItem(4, MenuItems.named(Material.PAPER, pathText(snapshot), List.of("已选路径", "当前层：" + node.get("label").getAsString(), "共 " + totalOptions + " 个可见选项")));
        inventory.setItem(2, MenuItems.named(Material.SPYGLASS, "搜索本层选项", List.of("使用 Java 正则表达式筛选当前选项", "不提交问题、不计数")));
        inventory.setItem(6, draft.filter == null || draft.filter.isBlank()
                ? MenuItems.pane(FILLER)
                : MenuItems.named(Material.BARRIER, "清除搜索筛选", List.of("恢复本层全部合法选项")));

        // Bottom row: back, time/counters, clear.
        boolean atRoot = "root".equals(draft.currentNodeId);
        boolean canClear = !atRoot || (draft.filter != null && !draft.filter.isBlank());
        inventory.setItem(45, atRoot ? MenuItems.pane(FILLER) : MenuItems.named(Material.ARROW, "返回上一级", List.of("不提交、不计数")));
        inventory.setItem(53, canClear ? MenuItems.named(Material.LAVA_BUCKET, "清空已选项与搜索", List.of("回到题树根部")) : MenuItems.pane(FILLER));
        long remaining = Math.max(0, round.deadlineMillis() - System.currentTimeMillis());
        long seconds = (remaining + 999) / 1000;
        var seat = round.seat(playerId).orElse(null);
        int questions = seat == null ? 0 : seat.questions();
        int guesses = seat == null ? 0 : seat.guesses();
        String time = String.format("%02d:%02d", seconds / 60, seconds % 60);
        inventory.setItem(49, MenuItems.named(Material.CLOCK, "剩余 " + time,
                List.of("本局已提问 " + questions + " 次", "本局已猜测 " + guesses + " 次", "本局提问和猜测均无次数上限")));
    }

    private static String optionSearchText(KnowledgeSnapshot snapshot, JsonObject child) {
        StringBuilder sb = new StringBuilder();
        for (String key : List.of("id", "label", "leafId", "key", "question", "questionTemplate", "searchTerms", "tool", "value")) {
            JsonElement e = child.get(key);
            if (e == null || e.isJsonNull()) continue;
            if (e.isJsonArray()) {
                for (JsonElement element : e.getAsJsonArray()) if (element.isJsonPrimitive()) sb.append(element.getAsString()).append('\n');
            } else if (e.isJsonPrimitive()) sb.append(e.getAsString()).append('\n');
        }
        if (sb.length() == 0) sb.append(child.toString());
        return sb.toString();
    }

    private String pathText(KnowledgeSnapshot snapshot) {
        if (draft.path.isEmpty()) return "请选择问题";
        List<String> labels = new ArrayList<>();
        for (String id : draft.path) {
            JsonObject n = snapshot.node(id);
            labels.add(n == null ? id : n.get("label").getAsString());
        }
        return String.join(" › ", labels);
    }

    private ItemStack optionItem(KnowledgeSnapshot snapshot, JsonObject child) {
        String label = child.get("label").getAsString();
        boolean branch = child.has("children");
        List<String> lore = new ArrayList<>();
        if (branch) {
            lore.add("点击展开下一层选项。");
        } else if (child.has("question")) {
            lore.add(child.get("question").getAsString());
        } else if (child.has("questionTemplate")) {
            lore.add(child.get("questionTemplate").getAsString());
        }
        if (child.has("description")) lore.add(child.get("description").getAsString());
        String icon = child.has("icon") && child.get("icon").isJsonPrimitive()
                ? child.get("icon").getAsString() : "minecraft:compass";
        return ui.icons().render(icon, label, lore);
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        if (!stillValid()) return;
        if (event.getClickedInventory() != inventory) return;
        int slot = event.getRawSlot();
        JsonObject child = clickable.get(slot);
        if (child != null) {
            clickSound();
            clickOption(child);
            return;
        }
        switch (slot) {
            case 0 -> {
                if (draft.page > 0) {
                    clickSound();
                    draft.page--;
                    refresh();
                }
            }
            case 8 -> {
                if (draft.page + 1 < pageCount) {
                    clickSound();
                    draft.page++;
                    refresh();
                }
            }
            case 2 -> {
                clickSound();
                ui.openOptionSearchDialog(this);
            }
            case 6 -> {
                if (draft.filter != null && !draft.filter.isBlank()) {
                    clickSound();
                    draft.filter = null;
                    refresh();
                }
            }
            case 45 -> {
                if (!draft.path.isEmpty()) {
                    clickSound();
                    back();
                }
            }
            case 53 -> {
                if (!"root".equals(draft.currentNodeId)
                        || (draft.filter != null && !draft.filter.isBlank())) {
                    clickSound();
                    clear();
                }
            }
            default -> {
                // filler and status slots are inert
            }
        }
    }

    private void clickSound() {
        ui.playClick(onlinePlayer());
    }

    private void clickOption(JsonObject child) {
        if (child.has("children")) {
            draft.path.addLast(child.get("id").getAsString());
            draft.currentNodeId = child.get("id").getAsString();
            draft.page = 0;
            draft.filter = null;
            refresh();
            return;
        }
        String type = child.get("type").getAsString();
        Player player = onlinePlayer();
        if (player == null) return;
        if ("number".equals(type)) {
            ui.openNumberDialog(this, child);
            return;
        }
        if ("ingredient".equals(type)) {
            ui.openIngredientSearch(this, player, child.get("process").getAsString());
            return;
        }
        submitDecidedLeaf(child, null, null);
    }

    public void submitNumberLeaf(JsonObject leaf, int number) {
        submitDecidedLeaf(leaf, number, null);
    }

    public void submitIngredientLeaf(String process, String ingredientId) {
        JsonObject leaf = game.snapshot().leafCatalog("ingredient." + process);
        if (leaf == null) return;
        submitDecidedLeaf(leaf, null, ingredientId);
    }

    private void submitDecidedLeaf(JsonObject leaf, Integer number, String ingredientId) {
        Player player = onlinePlayer();
        if (player == null || !stillValid()) return;
        Submission submission = game.submitQuestion(player, leaf, number, ingredientId);
        if (submission.status() == Submission.Status.ACCEPTED) {
            resetDraft();
            if (player.isOnline()) player.closeInventory();
        } else if (!stillValid() || game.round() == null || !game.round().isRunning()) {
            player.closeInventory();
        }
    }

    public void applyLayerFilter(String raw) {
        draft.filter = raw;
        refresh();
    }

    public void resetDraft() {
        draft.currentNodeId = "root";
        draft.path.clear();
        draft.page = 0;
        draft.filter = null;
    }

    private void back() {
        if (draft.path.isEmpty()) return;
        draft.path.removeLast();
        draft.currentNodeId = draft.path.isEmpty() ? "root" : draft.path.peekLast();
        draft.page = 0;
        draft.filter = null;
        refresh();
    }

    private void clear() {
        resetDraft();
        refresh();
    }

    public int totalOptions() { return totalOptions; }
    public int pageCount() { return pageCount; }
}
