package io.mczju.turtlesoup.item;

import io.mczju.mczjuitemcreator.api.ItemCreatorApi;
import io.mczju.turtlesoup.ui.MenuItems;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Menu display items are generated through MCZJUItemCreator too: every option
 * uses a clock base whose {@code itemModel} points at the leaf/category icon.
 * Only the display name and lore are applied to the independent clone.
 */
public final class MenuIcons {
    private final ItemCreatorApi api;
    private final Logger logger;
    private final Map<String, ItemStack> templates = new ConcurrentHashMap<>();
    private final Map<String, Boolean> warned = new ConcurrentHashMap<>();

    public MenuIcons(ItemCreatorApi api, Logger logger) {
        this.api = api;
        this.logger = logger;
    }

    /** Render an ItemCreator clock with the given item texture, name and lore. */
    public ItemStack render(String iconItemId, String name, List<String> lore) {
        String icon = iconItemId == null || iconItemId.isBlank() ? "minecraft:compass" : iconItemId;
        ItemStack base = template(icon);
        if (base == null) {
            // This path only exists for unknown icon ids; the snapshot gate prevents them.
            base = new ItemStack(Material.CLOCK);
        }
        ItemStack stack = base.clone();
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(MenuItems.line(name));
            List<Component> lines = new ArrayList<>();
            for (String line : lore) lines.add(MenuItems.line(line));
            meta.lore(lines);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /** Pre-create every icon template referenced by the bundled snapshot in one YAML parse. */
    public int prewarm(Iterable<String> iconItemIds) {
        Set<Material> missing = new LinkedHashSet<>();
        for (String id : iconItemIds) {
            Material model = Material.matchMaterial(id == null ? "" : id);
            if (usable(model) && !templates.containsKey(model.name())) missing.add(model);
        }
        if (!missing.isEmpty()) {
            synchronized (templates) {
                YamlConfiguration yaml = new YamlConfiguration();
                for (Material model : missing) {
                    String id = iconId(model);
                    yaml.set(id + ".material", "CLOCK");
                    yaml.set(id + ".itemModel", model.name());
                }
                try {
                    Map<String, ItemStack> parsed = api.parseYamlToItems(yaml);
                    for (Material model : missing) {
                        accept(model, parsed == null ? null : parsed.get(iconId(model)));
                    }
                } catch (Throwable ex) {
                    for (Material model : missing) {
                        warnOnce(model.name(), "批量生成菜单图标失败: " + ex.getMessage());
                    }
                }
            }
        }
        int ok = 0;
        for (String id : iconItemIds) {
            Material model = Material.matchMaterial(id == null ? "" : id);
            if (usable(model) && templates.containsKey(model.name())) ok++;
        }
        return ok;
    }

    private ItemStack template(String iconItemId) {
        Material model = Material.matchMaterial(iconItemId);
        if (!usable(model)) return null;
        ItemStack cached = templates.get(model.name());
        if (cached != null) return cached;
        synchronized (templates) {
            cached = templates.get(model.name());
            if (cached != null) return cached;
            try {
                YamlConfiguration yaml = new YamlConfiguration();
                String id = iconId(model);
                yaml.set(id + ".material", "CLOCK");
                yaml.set(id + ".itemModel", model.name());
                Map<String, ItemStack> parsed = api.parseYamlToItems(yaml);
                accept(model, parsed == null ? null : parsed.get(id));
            } catch (Throwable ex) {
                warnOnce(model.name(), "生成菜单图标 " + model.name() + " 失败: " + ex.getMessage());
            }
            return templates.get(model.name());
        }
    }

    private static boolean usable(Material model) {
        return model != null && !model.isAir() && model != Material.CLOCK;
    }

    private static String iconId(Material model) {
        return "turtlesoup:menuicon_" + model.name().toLowerCase(Locale.ROOT);
    }

    private void accept(Material model, ItemStack generated) {
        if (generated == null || generated.getType() != Material.CLOCK
                || generated.getItemMeta() == null || !generated.getItemMeta().hasItemModel()) {
            warnOnce(model.name(), "ItemCreator 未能生成菜单图标 " + model.name() + "（钟基底 + itemModel）");
            return;
        }
        templates.put(model.name(), generated.clone());
    }

    private void warnOnce(String key, String message) {
        if (warned.putIfAbsent(key, Boolean.TRUE) == null) logger.warning(message);
    }
}
