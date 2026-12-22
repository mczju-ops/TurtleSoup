package io.mczju.turtlesoup.item;

import com.github.mczjuops.mczjugamecore.player.PlayerExt;
import io.mczju.mczjuitemcreator.api.ItemCreatorApi;
import io.mczju.turtlesoup.data.RuleBookStore;
import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.UseCooldown;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * ItemCreator-owned quick-item templates. The plugin never substitutes a raw
 * Material for a failed template; startup registration is gated on all seven
 * templates parsing and carrying their expected identity.
 */
public final class QuickItemService {
    public static final String ACTION_COOLDOWN_GROUP = "turtlesoup:action";
    public static final float ACTION_COOLDOWN_SECONDS = 5.0F;
    public static final String QUESTION = "question";
    public static final String GUESS = "guess";
    public static final String RECORD = "record";
    public static final String RULE = "rule";
    public static final String REFILL = "refill";
    public static final String MILK = "milk";
    public static final String LEAVE = "leave";
    private static final List<String> KINDS = List.of(QUESTION, GUESS, RECORD, RULE, REFILL, MILK, LEAVE);

    private final Plugin plugin;
    private final KnowledgeSnapshot snapshot;
    private final ItemCreatorApi api;
    private final Map<String, ItemStack> templates;
    private final NamespacedKey pdcKey;
    private final String failure;
    private final boolean ready;

    private QuickItemService(Plugin plugin, KnowledgeSnapshot snapshot, ItemCreatorApi api,
                             Map<String, ItemStack> templates, NamespacedKey pdcKey, String failure) {
        this.plugin = plugin;
        this.snapshot = snapshot;
        this.api = api;
        this.templates = templates;
        this.pdcKey = pdcKey;
        this.failure = failure;
        this.ready = failure == null;
    }

    public static QuickItemService load(Plugin plugin, KnowledgeSnapshot snapshot) {
        NamespacedKey key = new NamespacedKey(plugin, "kind");
        try {
            if (!Bukkit.getPluginManager().isPluginEnabled("MCZJUItemCreator")) {
                return failed(plugin, snapshot, key, "MCZJUItemCreator 未启用；不使用自拼物品兜底。");
            }
            ItemCreatorApi api = Bukkit.getServicesManager().load(ItemCreatorApi.class);
            if (api == null) {
                return failed(plugin, snapshot, key, "未发现 ItemCreatorApi 服务；不使用自拼物品兜底。");
            }
            YamlConfiguration yaml = new YamlConfiguration();
            try (var in = QuickItemService.class.getResourceAsStream("/items/turtlesoup.yml")) {
                if (in == null) return failed(plugin, snapshot, key, "缺少 items/turtlesoup.yml");
                yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
            Map<String, ItemStack> parsed = api.parseYamlToItems(yaml);
            Map<String, ItemStack> templates = new LinkedHashMap<>();
            for (String kind : KINDS) {
                String id = "turtlesoup:" + kind;
                ItemStack stack = parsed.get(id);
                if (stack == null) {
                    return failed(plugin, snapshot, key, "ItemCreator 没有返回模板 " + id);
                }
                templates.put(kind, stack.clone());
            }
            // Some deployed ItemCreator 1.1.0 builds parse the item but do not apply
            // the YAML useCooldown section. Keep using its template; only fill in the
            // missing vanilla data component on the two action items.
            boolean filledMissingCooldown = false;
            NamespacedKey cooldownKey = NamespacedKey.fromString(ACTION_COOLDOWN_GROUP);
            for (String kind : List.of(QUESTION, GUESS)) {
                ItemStack stack = templates.get(kind);
                ItemMeta meta = stack == null ? null : stack.getItemMeta();
                if (meta == null || meta.hasUseCooldown()) continue;
                if (cooldownKey == null) return failed(plugin, snapshot, key, "无效的冷却组 " + ACTION_COOLDOWN_GROUP);
                stack.setData(DataComponentTypes.USE_COOLDOWN,
                        UseCooldown.useCooldown(ACTION_COOLDOWN_SECONDS)
                                .cooldownGroup(cooldownKey).build());
                filledMissingCooldown = true;
            }
            if (filledMissingCooldown) {
                plugin.getLogger().warning("当前 ItemCreator 没有为模板应用 useCooldown；"
                        + "TurtleSoup 已用 Paper DataComponent 补上等价的共享 5 秒冷却（"
                        + ACTION_COOLDOWN_GROUP + "）。");
            }
            // Likewise keep the intended clock/barrier icon if an older parser ignores
            // the itemModel field. This is only the display component on its template.
            ItemStack leaveStack = templates.get(LEAVE);
            ItemMeta leaveMeta = leaveStack == null ? null : leaveStack.getItemMeta();
            if (leaveStack != null && leaveMeta != null && !leaveMeta.hasItemModel()) {
                NamespacedKey barrier = NamespacedKey.fromString("barrier");
                if (barrier != null) {
                    leaveMeta.setItemModel(barrier);
                    leaveStack.setItemMeta(leaveMeta);
                    plugin.getLogger().warning("当前 ItemCreator 没有为 leave 模板应用 itemModel；"
                            + "TurtleSoup 已补上 barrier 图标组件。");
                }
            }
            String problem = validateTemplates(templates, key);
            if (problem != null) return failed(plugin, snapshot, key, problem);
            return new QuickItemService(plugin, snapshot, api, Map.copyOf(templates), key, null);
        } catch (Throwable ex) {
            return failed(plugin, snapshot, key, "ItemCreator 模板解析失败: " + ex.getMessage());
        }
    }

    private static QuickItemService failed(Plugin plugin, KnowledgeSnapshot snapshot, NamespacedKey key, String reason) {
        return new QuickItemService(plugin, snapshot, null, Map.of(), key, reason);
    }

    private static String validateTemplates(Map<String, ItemStack> templates, NamespacedKey key) {
        Map<String, Material> expected = Map.of(
                QUESTION, Material.GREEN_DYE, GUESS, Material.COMPASS, RECORD, Material.BOOK,
                RULE, Material.WRITTEN_BOOK, REFILL, Material.GLASS_BOTTLE,
                MILK, Material.MILK_BUCKET, LEAVE, Material.CLOCK);
        for (String kind : KINDS) {
            ItemStack stack = templates.get(kind);
            if (stack == null || stack.getType() != expected.get(kind)) {
                return "模板 " + kind + " 的 Material 不符合预期";
            }
            if (stack.getAmount() != 1) return "模板 " + kind + " 的数量不是 1";
            ItemMeta meta = stack.getItemMeta();
            if (kind.equals(MILK)) {
                if (!stack.isSimilar(new ItemStack(Material.MILK_BUCKET))) {
                    return "5 号牛奶模板必须是未改写的原版牛奶桶（无名称、Lore、PDC、附魔或特殊模型）";
                }
                continue;
            }
            if (meta == null) return "模板 " + kind + " 缺少 ItemMeta";
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            if (!kind.equals(pdc.get(key, PersistentDataType.STRING))) {
                return "模板 " + kind + " 缺少预期 PDC 身份（" + key + "）";
            }
            if (kind.equals(RULE)) {
                if (!(meta instanceof BookMeta)) return "规则书模板不是 WRITTEN_BOOK 的 BookMeta";
                if (meta.hasEnchants() || meta.hasItemModel()) return "规则书模板含非预期展示组件";
            }
            if (kind.equals(LEAVE)) {
                if (!meta.hasItemModel() || meta.getItemModel() == null
                        || !meta.getItemModel().getKey().equals("barrier")) {
                    return "8 号时钟模板必须使用屏障 itemModel";
                }
            }
            if (kind.equals(QUESTION) || kind.equals(GUESS)) {
                if (!meta.hasUseCooldown()) {
                    return kind + " 模板缺少 ItemCreator 的 useCooldown 冷却组件";
                }
                var cooldown = meta.getUseCooldown();
                if (cooldown.getCooldownSeconds() != ACTION_COOLDOWN_SECONDS
                        || cooldown.getCooldownGroup() == null
                        || !cooldown.getCooldownGroup().equals(NamespacedKey.fromString(ACTION_COOLDOWN_GROUP))) {
                    return kind + " 模板的 useCooldown 必须是共享的 turtlesoup:action / 5 秒";
                }
            }
        }
        return null;
    }

    public boolean isReady() { return ready; }
    public String failure() { return failure; }

    /** Each call returns a fresh clone; templates are never handed out directly. */
    public ItemStack copy(String kind) {
        ItemStack template = templates.get(kind);
        return template == null ? null : template.clone();
    }

    public String kindOf(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) return null;
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return null;
        return meta.getPersistentDataContainer().get(pdcKey, PersistentDataType.STRING);
    }

    /**
     * Called only on the server thread after MGC has applied the member's game
     * profile and the caller rechecked the exact game/seat/phase.
     */
    public boolean giveLoadout(PlayerExt player, RuleBookStore.RuleBook ruleBook) {
        if (!ready || player == null || player.player() == null || !player.player().isOnline()) return false;
        if (ruleBook == null || ruleBook.pages().isEmpty()) return false;
        ItemStack question = copy(QUESTION);
        ItemStack guess = copy(GUESS);
        ItemStack record = copy(RECORD);
        ItemStack rule = copy(RULE);
        ItemStack refill = copy(REFILL);
        ItemStack leave = copy(LEAVE);
        if (question == null || guess == null || record == null || rule == null || refill == null || leave == null) return false;
        if (!fillRuleBook(rule, ruleBook)) return false;
        PlayerInventory inventory = player.player().getInventory();
        // This is the game profile loaded by MGC; clear its old round loadout, never the lobby profile.
        inventory.clear();
        inventory.setItem(0, question);
        inventory.setItem(1, guess);
        inventory.setItem(2, record);
        inventory.setItem(3, rule);
        inventory.setItem(4, refill);
        inventory.setItem(5, null);
        inventory.setItem(6, null);
        inventory.setItem(7, null);
        inventory.setItem(8, leave);
        player.player().updateInventory();
        return validProtectedLoadout(inventory);
    }

    private static boolean fillRuleBook(ItemStack stack, RuleBookStore.RuleBook book) {
        ItemMeta raw = stack.getItemMeta();
        if (!(raw instanceof BookMeta meta)) return false;
        meta.title(Component.text(book.title()));
        meta.author(Component.text(book.author()));
        List<Component> pages = book.pages().stream().map(s -> (Component) Component.text(s)).toList();
        meta.pages(pages);
        stack.setItemMeta(meta);
        return true;
    }

    private boolean validProtectedLoadout(PlayerInventory inventory) {
        int[] slots = {0, 1, 2, 3, 4, 8};
        String[] kinds = {QUESTION, GUESS, RECORD, RULE, REFILL, LEAVE};
        for (int i = 0; i < slots.length; i++) {
            if (!kinds[i].equals(kindOf(inventory.getItem(slots[i])))) return false;
        }
        return inventory.getItem(5) == null || inventory.getItem(5).getType().isAir();
    }

    /** Refilling slot 5 only touches the caller's protected slot; it never consumes slot 4. */
    public boolean replaceMilk(PlayerExt player) {
        if (!ready || player == null || !player.player().isOnline()) return false;
        ItemStack milk = copy(MILK);
        if (milk == null) return false;
        PlayerInventory inventory = player.player().getInventory();
        if (!REFILL.equals(kindOf(inventory.getItem(4)))) return false;
        inventory.setItem(5, milk);
        player.player().updateInventory();
        return inventory.getItem(5) != null && inventory.getItem(5).getType() == Material.MILK_BUCKET
                && kindOf(inventory.getItem(5)) == null
                && inventory.getItem(5).isSimilar(new ItemStack(Material.MILK_BUCKET));
    }

    public Optional<ItemStack> milkTemplateCopy() {
        return Optional.ofNullable(copy(MILK));
    }

    public ItemCreatorApi api() { return api; }
    public KnowledgeSnapshot snapshot() { return snapshot; }
}
