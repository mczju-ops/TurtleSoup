package io.mczju.turtlesoup.ui;

import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** Small Paper-meta helpers so every menu uses Adventure text consistently. */
public final class MenuItems {
    private MenuItems() {
    }

    public static Component line(String text) {
        return Component.text(text).decoration(TextDecoration.ITALIC, false);
    }

    public static ItemStack named(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(line(name));
            List<Component> lines = new ArrayList<>();
            for (String s : lore) lines.add(line(s));
            meta.lore(lines);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public static ItemStack pane(Material material) {
        return named(material, " ", List.of());
    }

    public static void fill(Inventory inventory, Material material) {
        ItemStack filler = pane(material);
        for (int i = 0; i < inventory.getSize(); i++) inventory.setItem(i, filler);
    }

    public static Material materialFor(KnowledgeSnapshot snapshot, String itemId) {
        if (itemId == null) return Material.PAPER;
        String icon = snapshot.icon(itemId);
        Material m = Material.matchMaterial("minecraft:" + icon);
        if (m == null || m.isAir()) m = Material.matchMaterial(itemId);
        return m == null || m.isAir() ? Material.PAPER : m;
    }

    public static ItemStack itemIcon(KnowledgeSnapshot snapshot, String itemId, String name, List<String> lore) {
        return named(materialFor(snapshot, itemId), name, lore);
    }
}
