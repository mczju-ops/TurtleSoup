package io.mczju.turtlesoup.item;

import io.mczju.turtlesoup.TurtleSoupPlugin;
import io.mczju.turtlesoup.game.TurtleSoupGame;
import io.mczju.turtlesoup.round.RoundSession;
import io.mczju.turtlesoup.ui.SoupMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Guards only quick items in a confirmed live TurtleSoup seat and all plugin
 * menu clicks. It never clears whole inventories and never touches other games.
 */
public final class QuickItemProtectionListener implements Listener {
    private static final int[] PROTECTED_HOTBAR_SLOTS = {0, 1, 2, 3, 4, 5, 8};
    private final TurtleSoupPlugin plugin;
    private final Map<UUID, Integer> lastActionTick = new HashMap<>();

    public QuickItemProtectionListener(TurtleSoupPlugin plugin) {
        this.plugin = plugin;
    }

    private TurtleSoupGame activeGame(Player player) {
        if (player == null || !player.isOnline() || !plugin.isEnabled()) return null;
        if (!(new com.github.mczjuops.mczjugamecore.player.PlayerExt(player).getGame() instanceof TurtleSoupGame game)) return null;
        if (game.getState() != com.github.mczjuops.mczjugamecore.game.GameState.RUNNING
                || !game.isCurrentRegisteredInstance()) return null;
        RoundSession round = game.round();
        if (round == null || !round.isRunning()) return null;
        var seat = round.seat(player.getUniqueId()).orElse(null);
        return seat != null && seat.online() ? game : null;
    }

    private boolean protectedSlot(int slot) {
        return slot == 0 || slot == 1 || slot == 2 || slot == 3 || slot == 4 || slot == 5 || slot == 8;
    }

    private boolean protectedItem(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return false;
        String kind = plugin.quickItems().kindOf(stack);
        return kind != null || stack.getType() == Material.MILK_BUCKET || stack.getType() == Material.BUCKET;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player player = event.getPlayer();
        TurtleSoupGame game = activeGame(player);
        if (game == null) return;
        int slot = player.getInventory().getHeldItemSlot();
        ItemStack item = event.getItem();
        if (!protectedSlot(slot)) return;
        if (slot == 5) {
            if (item != null && item.getType() == Material.MILK_BUCKET) return; // vanilla drinking is allowed
            event.setCancelled(true);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            return;
        }
        if (slot == 3) {
            if (event.getAction() == Action.RIGHT_CLICK_AIR) return; // let the native written-book reader open
            event.setCancelled(true);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            openRuleBookNextTick(player, game);
            return;
        }
        event.setCancelled(true);
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        trigger(player, game, slot, item);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        TurtleSoupGame game = activeGame(player);
        if (game == null) return;
        int slot = player.getInventory().getHeldItemSlot();
        if (!protectedSlot(slot)) return;
        event.setCancelled(true);
        if (slot == 5) return; // no milking/filling through entities
        if (slot == 3) {
            openRuleBookNextTick(player, game);
            return;
        }
        trigger(player, game, slot, player.getInventory().getItem(slot));
    }

    private void trigger(Player player, TurtleSoupGame game, int slot, ItemStack item) {
        if (item == null) return;
        int tick = Bukkit.getCurrentTick();
        Integer previous = lastActionTick.put(player.getUniqueId(), tick);
        if (previous != null && previous == tick) return;
        if (slot == 0) plugin.ui().openQuestionTree(game, player);
        else if (slot == 1) plugin.ui().openGuess(game, player);
        else if (slot == 2) plugin.ui().openRecord(game, player, 0);
        else if (slot == 4) {
            if (plugin.quickItems().replaceMilk(new com.github.mczjuops.mczjugamecore.player.PlayerExt(player))) {
                player.playSound(player.getLocation(), Sound.ENTITY_COW_MILK, 1.0F, 1.0F);
            }
        }
        else if (slot == 8) plugin.ui().openLeaveConfirm(game, player);
    }

    private void openRuleBookNextTick(Player player, TurtleSoupGame game) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || activeGame(player) != game) return;
            if (player.getInventory().getHeldItemSlot() != 3) return;
            ItemStack held = player.getInventory().getItem(3);
            if (!QuickItemService.RULE.equals(plugin.quickItems().kindOf(held))) return;
            player.openBook(held);
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        TurtleSoupGame game = activeGame(player);
        if (game == null) return;
        int held = player.getInventory().getHeldItemSlot();
        if (protectedSlot(held) || protectedItem(event.getItemDrop().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (activeGame(player) == null) return;
        int held = player.getInventory().getHeldItemSlot();
        if (protectedSlot(held) || protectedItem(event.getMainHandItem()) || protectedItem(event.getOffHandItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        if (activeGame(player) == null) return;
        int slot = player.getInventory().getHeldItemSlot();
        if (slot == 5 && event.getItem() != null && event.getItem().getType() == Material.MILK_BUCKET) return;
        if (protectedSlot(slot) || protectedItem(event.getItem())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onBucketFill(PlayerBucketFillEvent event) {
        Player player = event.getPlayer();
        if (activeGame(player) == null) return;
        if (player.getInventory().getHeldItemSlot() == 5) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        Player player = event.getPlayer();
        if (activeGame(player) == null) return;
        if (player.getInventory().getHeldItemSlot() == 5) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getInventory().getHolder() instanceof SoupMenu menu) {
            event.setCancelled(true);
            menu.handleClick(event);
            return;
        }
        TurtleSoupGame game = activeGame(player);
        if (game == null) return;
        boolean protectedClick = false;
        if (event.getClickedInventory() == player.getInventory() && event.getSlot() >= 0) {
            protectedClick = protectedSlot(event.getSlot());
        }
        if (protectedClick || protectedItem(event.getCurrentItem()) || protectedItem(event.getCursor())) {
            event.setCancelled(true);
            return;
        }
        InventoryAction action = event.getAction();
        if (action == InventoryAction.MOVE_TO_OTHER_INVENTORY || action == InventoryAction.HOTBAR_SWAP
                || action == InventoryAction.HOTBAR_MOVE_AND_READD
                || action == InventoryAction.COLLECT_TO_CURSOR || action == InventoryAction.CLONE_STACK) {
            event.setCancelled(true);
            return;
        }
        if (event.getClick() == ClickType.NUMBER_KEY && event.getHotbarButton() >= 0
                && protectedSlot(event.getHotbarButton())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof SoupMenu) {
            event.setCancelled(true);
            return;
        }
        if (event.getWhoClicked() instanceof Player player && activeGame(player) != null) {
            event.setCancelled(true); // dragging could otherwise move a protected stack into a container/offhand
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof SoupMenu menu) menu.handleClose();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player) || activeGame(player) == null) return;
        for (ItemStack item : event.getInventory().getContents()) {
            if (protectedItem(item)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || activeGame(player) == null) return;
        for (ItemStack item : event.getInventory().getContents()) {
            if (protectedItem(item)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onAnvil(PrepareAnvilEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player) || activeGame(player) == null) return;
        for (ItemStack item : event.getInventory().getContents()) {
            if (protectedItem(item)) {
                event.setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onInventoryMove(InventoryMoveItemEvent event) {
        if (protectedItem(event.getItem())) event.setCancelled(true);
    }
}
