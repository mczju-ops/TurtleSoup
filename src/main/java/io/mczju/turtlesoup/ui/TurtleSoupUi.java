package io.mczju.turtlesoup.ui;

import com.github.mczjuops.mczjugamecore.player.PlayerExt;
import com.google.gson.JsonObject;
import io.mczju.turtlesoup.TurtleSoupPlugin;
import io.mczju.turtlesoup.data.AliasStore;
import io.mczju.turtlesoup.game.TurtleSoupGame;
import io.mczju.turtlesoup.item.MenuIcons;
import io.mczju.turtlesoup.round.Difficulty;
import io.mczju.turtlesoup.round.RoundSession;
import io.mczju.turtlesoup.search.ItemSearchService;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.plugin.IllegalPluginAccessException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Server-thread UI coordinator: Paper Dialogs, plugin-owned chest menus, the
 * async regex search boundary, and the one-second menu/timer refresh loop.
 */
public final class TurtleSoupUi {
    private final TurtleSoupPlugin plugin;
    private final AliasStore aliases;
    private final MenuIcons icons;
    private final ExecutorService searchExecutor;
    private final Map<UUID, QuestionTreeMenu.Draft> treeDrafts = new HashMap<>();
    private final Map<UUID, Long> searchRequests = new ConcurrentHashMap<>();
    private final BukkitTask refreshTask;

    public TurtleSoupUi(TurtleSoupPlugin plugin, AliasStore aliases) {
        this.plugin = plugin;
        this.aliases = aliases;
        this.icons = new MenuIcons(plugin.quickItems().api(), plugin.getLogger());
        prewarmIcons();
        this.searchExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "TurtleSoup-RegexSearch");
            t.setDaemon(true);
            return t;
        });
        this.refreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshOpenMenus, 20L, 20L);
    }

    public TurtleSoupPlugin plugin() { return plugin; }
    public AliasStore aliases() { return aliases; }
    public MenuIcons icons() { return icons; }
    public Set<String> aliasesFor(String itemId) { return aliases.aliasesFor(itemId); }

    /** The shared vanilla button click for opening/search menus and dialog buttons. */
    public void playClick(Player player) {
        if (player == null || !player.isOnline()) return;
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0F, 1.0F);
    }

    private void prewarmIcons() {
        io.mczju.turtlesoup.knowledge.KnowledgeSnapshot snapshot = TurtleSoupPlugin.requireSnapshot();
        java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        for (com.google.gson.JsonElement e : snapshot.leafCatalogValues()) {
            com.google.gson.JsonObject leaf = e.getAsJsonObject();
            if (leaf.has("icon")) ids.add(leaf.get("icon").getAsString());
        }
        collectNodeIcons(snapshot.treeRoot(), ids);
        int ok = icons.prewarm(ids);
        plugin.getLogger().info("已生成 " + ok + "/" + ids.size() + " 个 ItemCreator 菜单图标模板（钟基底）。");
    }

    private static void collectNodeIcons(com.google.gson.JsonObject node, Set<String> ids) {
        if (node.has("icon")) ids.add(node.get("icon").getAsString());
        if (node.has("children")) {
            for (com.google.gson.JsonElement child : node.getAsJsonArray("children")) {
                collectNodeIcons(child.getAsJsonObject(), ids);
            }
        }
    }

    public void shutdown() {
        refreshTask.cancel();
        searchExecutor.shutdownNow();
        treeDrafts.clear();
    }

    // ---- live round menus -------------------------------------------------

    public void openQuestionTree(TurtleSoupGame game, Player player) {
        if (player == null || game == null || !player.isOnline()) return;
        RoundSession round = game.round();
        if (game.getState() != com.github.mczjuops.mczjugamecore.game.GameState.RUNNING
                || round == null || !round.isRunning() || !round.seat(player.getUniqueId()).map(s -> s.online()).orElse(false)) return;
        if (blockedByCooldown(game, player)) return;
        playClick(player);
        QuestionTreeMenu.Draft draft = treeDrafts.get(player.getUniqueId());
        if (draft == null || draft.roundId() != round.roundId()) {
            draft = new QuestionTreeMenu.Draft();
            draft.roundId(round.roundId());
            treeDrafts.put(player.getUniqueId(), draft);
        }
        QuestionTreeMenu menu = new QuestionTreeMenu(this, game, player, draft);
        player.openInventory(menu.getInventory());
    }

    public void openGuess(TurtleSoupGame game, Player player) {
        if (player == null || game == null || !player.isOnline() || game.round() == null || !game.round().isRunning()) return;
        if (blockedByCooldown(game, player)) return;
        playClick(player);
        ItemSearchMenu menu = new ItemSearchMenu(this, game, player, ItemSearchMenu.Mode.GUESS, null, null);
        player.openInventory(menu.getInventory());
    }

    /** Both question and guess shortcuts are locked while the shared cooldown is active. */
    private boolean blockedByCooldown(TurtleSoupGame game, Player player) {
        long remaining = game.actionCooldownRemaining(player, System.currentTimeMillis());
        if (remaining > 0) {
            game.showActionBar(player, String.format("冷却中，还需 %.1f 秒", remaining / 1000.0), 1_500L);
            return true;
        }
        if (!game.guessAssistEnabled()) game.clearActionItemCooldown(player);
        return false;
    }

    public void openRecord(TurtleSoupGame game, Player player, int page) {
        if (player == null || game == null || !player.isOnline() || game.round() == null || !game.round().isRunning()) return;
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_WORK_LIBRARIAN, 1.0F, 1.0F);
        RecordMenu menu = new RecordMenu(this, game, player, page);
        player.openInventory(menu.getInventory());
    }

    public void openLeaveConfirm(TurtleSoupGame game, Player player) {
        if (player == null || game == null || !player.isOnline() || game.round() == null || !game.round().isRunning()) return;
        LeaveConfirmMenu menu = new LeaveConfirmMenu(this, game, player);
        player.openInventory(menu.getInventory());
    }

    public void openIngredientSearch(QuestionTreeMenu origin, Player player, String process) {
        if (origin == null || player == null || !origin.stillValid()) return;
        ItemSearchMenu menu = new ItemSearchMenu(this, origin.game(), player, ItemSearchMenu.Mode.INGREDIENT, process, origin);
        player.openInventory(menu.getInventory());
    }

    public void onRoundStarted(TurtleSoupGame game) {
        RoundSession round = game.round();
        if (round == null) return;
        for (PlayerExt member : game.getPlayers()) {
            if (member.getGame() != game) continue;
            member.player().showTitle(Title.title(Component.text("海龟汤"),
                    Component.text("难度：" + round.difficulty().label() + " · 时限 "
                            + round.durationMinutes() + " 分钟")));
        }
    }

    public void onJoinedRound(TurtleSoupGame game, PlayerExt member) {
        if (member == null) return;
        Player player = member.player();
        UUID playerId = player.getUniqueId();
        // Defer one tick; the callback itself rechecks the exact game/round/seat.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!plugin.isEnabled() || !player.isOnline() || !game.isCurrentRegisteredInstance()) return;
            RoundSession round = game.round();
            if (round == null || !round.isRunning() || !game.isCurrentRegisteredInstance()) return;
            if (round.seat(playerId).map(s -> !s.online()).orElse(true)) return;
            if (round.history().isEmpty()) {
                player.sendMessage(Component.text("本局暂无公开记录；右键 2 号书可随时查看。"));
                return;
            }
            openRecord(game, player, 0);
        });
    }

    public void onRoundEnded(TurtleSoupGame game) {
        RoundSession round = game.round();
        long rid = round == null ? -1L : round.roundId();
        closeMenusOf(game);
        treeDrafts.entrySet().removeIf(e -> e.getValue().roundId() == rid);
    }

    public void cleanup(TurtleSoupGame game) {
        onRoundEnded(game);
    }

    public void onDisconnected(TurtleSoupGame game, UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            InventoryView view = player.getOpenInventory();
            if (view.getTopInventory().getHolder() instanceof SoupMenu menu && menu.game() == game) {
                player.closeInventory();
            }
        }
    }

    public void onLeft(TurtleSoupGame game, UUID playerId) {
        treeDrafts.remove(playerId);
        onDisconnected(game, playerId);
    }

    private void closeMenusOf(TurtleSoupGame game) {
        for (Player online : Bukkit.getOnlinePlayers()) {
            InventoryView view = online.getOpenInventory();
            if (view.getTopInventory().getHolder() instanceof SoupMenu menu && menu.game() == game) {
                online.closeInventory();
            }
        }
    }

    private void refreshOpenMenus() {
        if (!plugin.isEnabled()) return;
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                Inventory top = player.getOpenInventory().getTopInventory();
                if (top.getHolder() instanceof SoupMenu menu) {
                    if (!menu.stillValid()) player.closeInventory();
                    else menu.refresh();
                }
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("刷新 TurtleSoup 菜单失败: " + ex.getMessage());
            }
        }
    }

    // ---- dialogs ----------------------------------------------------------

    public void openVote(TurtleSoupGame game, Player player) {
        if (player == null || !player.isOnline() || game == null) return;
        if (game.getState() != com.github.mczjuops.mczjugamecore.game.GameState.WAITING) return;
        List<DialogBody> body = List.of(DialogBody.plainMessage(Component.text(
                "请选择本局难度（当前选择：普通 " + game.vote().count(Difficulty.NORMAL)
                        + " / 困难 " + game.vote().count(Difficulty.HARD)
                        + " / 专家 " + game.vote().count(Difficulty.EXPERT)
                        + "）。可以更改选择；全员选择后倒计时 5 秒自动开局。")));
        List<ActionButton> buttons = new ArrayList<>();
        for (Difficulty difficulty : Difficulty.values()) {
            buttons.add(ActionButton.create(Component.text(difficulty.label() + " · " + game.vote().count(difficulty) + " 人选择"),
                    Component.text("选择本局难度：" + difficulty.label()), 120,
                    action((response, voter) -> {
                        if (game.getState() != com.github.mczjuops.mczjugamecore.game.GameState.WAITING
                                || !game.isCurrentRegisteredInstance()
                                || new PlayerExt(voter).getGame() != game) return;
                        game.castVote(voter, difficulty);
                    })));
        }
        ActionButton close = ActionButton.create(Component.text("关闭"), Component.text("随时用 /turtlesoup difficulty 重开"), 80, noopAction());
        showDialog(player, "海龟汤 · 难度选择", body, List.of(), DialogType.multiAction(buttons, close, 3));
    }

    public void openOptionSearchDialog(QuestionTreeMenu menu) {
        Player player = menu.onlinePlayer();
        if (player == null || !menu.stillValid()) return;
        String initial = menu.draft().filter() == null ? "" : menu.draft().filter();
        String key = "query";
        List<DialogInput> inputs = List.of(DialogInput.text(key, Component.text("搜索本层选项（正则表达式，≤64 字符）"))
                .maxLength(64).initial(initial).build());
        ActionButton yes = ActionButton.create(Component.text("筛选"), Component.text("仅筛选当前层候选，不提交问题"), 120,
                textAction(key, (voter, text) -> {
                    if (!menu.stillValid()) return;
                    String problem = validateRegexText(text);
                    if (problem != null) {
                        voter.sendMessage(Component.text(problem));
                        if (menu.stillValid()) openOptionSearchDialog(menu);
                        return;
                    }
                    menu.applyLayerFilter(text);
                }));
        ActionButton no = ActionButton.create(Component.text("取消"), Component.text("保持当前筛选与路径"), 80, noopAction());
        showDialog(player, "搜索本层选项", List.of(DialogBody.plainMessage(Component.text("只筛选当前层，不自动作答、不计数。"))),
                inputs, DialogType.confirmation(yes, no));
    }

    public void openNumberDialog(QuestionTreeMenu menu, JsonObject leaf) {
        Player player = menu.onlinePlayer();
        if (player == null || !menu.stillValid()) return;
        String template = leaf.has("questionTemplate") ? leaf.get("questionTemplate").getAsString() : "请输入整数";
        String key = "number";
        List<DialogInput> inputs = List.of(DialogInput.text(key, Component.text("整数（32 位有符号十进制）"))
                .maxLength(11).build());
        ActionButton yes = ActionButton.create(Component.text("确认"), Component.text("提交这个数值问题"), 120,
                textAction(key, (voter, text) -> {
                    if (!menu.stillValid()) return;
                    Integer value;
                    try {
                        value = Integer.parseInt(text.trim());
                    } catch (NumberFormatException ex) {
                        voter.sendMessage(Component.text("请输入 32 位有符号十进制整数，格式错误不提交。"));
                        if (menu.stillValid()) openNumberDialog(menu, leaf);
                        return;
                    }
                    menu.submitNumberLeaf(leaf, value);
                }));
        ActionButton no = ActionButton.create(Component.text("取消"), Component.text("不提交、不计数"), 80, noopAction());
        showDialog(player, "数值题输入", List.of(DialogBody.plainMessage(Component.text(template))), inputs,
                DialogType.confirmation(yes, no));
    }

    public void openItemSearchDialog(ItemSearchMenu menu) {
        Player player = menu.onlinePlayer();
        if (player == null || !menu.stillValid()) return;
        String key = "query";
        List<DialogInput> inputs = List.of(DialogInput.text(key, Component.text("正则表达式（≤64 字符，默认不区分大小写）"))
                .maxLength(64).initial(menu.queryRaw()).build());
        ActionButton yes = ActionButton.create(Component.text("搜索"), Component.text("只搜索生存可遇见池，不计数"), 120,
                textAction(key, (voter, text) -> {
                    if (menu.stillValid()) menu.beginSearch(text);
                }));
        ActionButton no = ActionButton.create(Component.text("取消"), Component.text("返回原菜单"), 80, noopAction());
        showDialog(player,
                menu.mode() == ItemSearchMenu.Mode.GUESS ? "搜索并猜测" : "搜索原料",
                List.of(DialogBody.plainMessage(Component.text("匹配官方中英文名、完整/不带命名空间的物品 ID 与管理员别名；搜索不计次、不公开。"))),
                inputs, DialogType.confirmation(yes, no));
    }

    public void openGuessConfirm(ItemSearchMenu menu, String itemId) {
        Player player = menu.onlinePlayer();
        if (player == null || !menu.stillValid() || !menu.game().snapshot().hasItem(itemId)) return;
        String name = menu.game().snapshot().zhName(itemId);
        ActionButton yes = ActionButton.create(Component.text("确认猜这个物品"), Component.text("提交并公开到本局记录，计一次猜测"), 160,
                action((response, voter) -> {
                    if (!menu.stillValid() || menu.game().round() == null
                            || menu.game().round().roundId() != menu.roundId()) return;
                    if (menu.game().guessAssistEnabled()) {
                        long remaining = menu.game().actionCooldownRemaining(voter, System.currentTimeMillis());
                        if (remaining > 0) {
                            menu.game().showActionBar(voter, String.format("冷却中，还需 %.1f 秒",
                                    remaining / 1000.0), 1_500L);
                            return;
                        }
                    }
                    voter.closeInventory();
                    menu.game().submitGuess(voter, itemId);
                }));
        ActionButton no = ActionButton.create(Component.text("返回"), Component.text("返回搜索结果，不计数"), 100, noopAction());
        showDialog(player, "确认猜测",
                List.of(DialogBody.plainMessage(Component.text("确认猜这个物品？\n" + name + "（" + itemId + "）\n确认后才算一次猜测并公开。"))),
                List.of(), DialogType.confirmation(yes, no));
    }

    public void openIngredientConfirm(ItemSearchMenu menu, String ingredientId) {
        Player player = menu.onlinePlayer();
        QuestionTreeMenu origin = menu.treeOrigin();
        if (player == null || !menu.stillValid() || origin == null || !origin.stillValid()
                || !menu.game().snapshot().hasItem(ingredientId)) return;
        String name = menu.game().snapshot().zhName(ingredientId);
        ActionButton yes = ActionButton.create(Component.text("确认原料并提交问题"), Component.text("问题才会公开并计数"), 180,
                action((response, voter) -> {
                    if (!origin.stillValid() || origin.game() != menu.game() || origin.roundId() != menu.roundId()) return;
                    voter.closeInventory();
                    origin.submitIngredientLeaf(menu.process(), ingredientId);
                }));
        ActionButton no = ActionButton.create(Component.text("返回搜索"), Component.text("不提交、不计数"), 100, noopAction());
        showDialog(player, "确认原料",
                List.of(DialogBody.plainMessage(Component.text("把「" + name + "」作为原料 X，通过「"
                        + processLabel(menu.process()) + "」提问吗？\n确认后才公开并计数。"))),
                List.of(), DialogType.confirmation(yes, no));
    }

    private static String processLabel(String process) {
        return switch (process) {
            case "crafting" -> "合成";
            case "furnace" -> "熔炉熔炼";
            case "blasting" -> "高炉";
            case "smoking" -> "烟熏炉";
            case "campfire" -> "营火烹饪";
            case "stonecutting" -> "切石";
            case "smithing" -> "锻造";
            case "brewing" -> "酿造";
            default -> process;
        };
    }

    private static String validateRegexText(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "搜索内容不能为空。";
        if (raw.codePointCount(0, raw.length()) > ItemSearchService.MAX_QUERY_LENGTH) return "表达式不能超过 64 个字符。";
        try {
            Pattern.compile(raw, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            return null;
        } catch (PatternSyntaxException ex) {
            return "正则表达式无效：" + ex.getDescription();
        }
    }

    private void showDialog(Player player, String title, List<DialogBody> body, List<DialogInput> inputs,
                            io.papermc.paper.registry.data.dialog.type.DialogType type) {
        DialogBase base = DialogBase.builder(Component.text(title))
                .canCloseWithEscape(true)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.CLOSE)
                .body(body)
                .inputs(inputs)
                .build();
        Dialog dialog = Dialog.create(builder -> builder.empty().base(base).type(type));
        player.showDialog(dialog);
    }

    private DialogAction noopAction() {
        return action((response, player) -> { });
    }

    private DialogAction action(ActionCallback callback) {
        return DialogAction.customClick((response, audience) -> {
            if (!(audience instanceof Player player)) return;
            if (!plugin.isEnabled()) return;
            Runnable task = () -> {
                if (!player.isOnline() || !plugin.isEnabled()) return;
                playClick(player);
                callback.accept(response, player);
            };
            if (Bukkit.isPrimaryThread()) task.run();
            else Bukkit.getScheduler().runTask(plugin, task);
        }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(10)).build());
    }

    private DialogAction textAction(String key, BiConsumer<Player, String> callback) {
        return DialogAction.customClick((response, audience) -> {
            if (!(audience instanceof Player player)) return;
            String text = response.getText(key);
            if (text == null) text = "";
            final String captured = text;
            if (!plugin.isEnabled()) return;
            Runnable task = () -> {
                if (player.isOnline() && plugin.isEnabled()) {
                    playClick(player);
                    callback.accept(player, captured);
                }
            };
            if (Bukkit.isPrimaryThread()) task.run();
            else Bukkit.getScheduler().runTask(plugin, task);
        }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(10)).build());
    }

    private interface ActionCallback {
        void accept(DialogResponseView response, Player player);
    }

    // ---- async regex search boundary --------------------------------------

    public long nextSearchRequest(UUID playerId) {
        return searchRequests.merge(playerId, 1L, Long::sum);
    }

    public void searchAsync(String rawQuery, Consumer<ItemSearchService.Outcome> callback) {
        KnowledgeSnapshotHolder holder = new KnowledgeSnapshotHolder();
        CompletableFuture.supplyAsync(() -> ItemSearchService.search(holder.snapshot, holder.aliases, rawQuery), searchExecutor)
                .orTimeout(500, TimeUnit.MILLISECONDS)
                .whenComplete((outcome, error) -> {
                    ItemSearchService.Outcome finalOutcome;
                    if (error != null) {
                        if (isTimeout(error)) finalOutcome = new ItemSearchService.Outcome(
                                ItemSearchService.Status.TIMEOUT, List.of(), "表达式过于复杂，搜索超时。");
                        else finalOutcome = new ItemSearchService.Outcome(
                                ItemSearchService.Status.ERROR, List.of(), "搜索执行失败，请重试。");
                    } else finalOutcome = outcome;
                    try {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (plugin.isEnabled()) callback.accept(finalOutcome);
                        });
                    } catch (IllegalPluginAccessException ignored) {
                        // Plugin is disabling: silently drop the obsolete callback.
                    }
                });
    }

    private static boolean isTimeout(Throwable error) {
        Throwable t = error;
        while (t != null) {
            if (t instanceof TimeoutException) return true;
            if (t instanceof CompletionException && t.getCause() != null) t = t.getCause();
            else t = t.getCause();
        }
        return false;
    }

    private final class KnowledgeSnapshotHolder {
        final io.mczju.turtlesoup.knowledge.KnowledgeSnapshot snapshot = TurtleSoupPlugin.requireSnapshot();
        final Map<String, Set<String>> aliases;

        KnowledgeSnapshotHolder() {
            Map<String, Set<String>> copy = new LinkedHashMap<>();
            for (String id : snapshot.itemIds()) {
                Set<String> a = TurtleSoupUi.this.aliases.aliasesFor(id);
                if (!a.isEmpty()) copy.put(id, Set.copyOf(a));
            }
            this.aliases = copy;
        }
    }
}
