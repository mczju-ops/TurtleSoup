package io.mczju.turtlesoup.command;

import com.github.mczjuops.mczjugamecore.MCZJUGameCore;
import com.github.mczjuops.mczjugamecore.game.AbstractGame;
import com.github.mczjuops.mczjugamecore.player.PlayerExt;
import io.mczju.turtlesoup.TurtleSoupPlugin;
import io.mczju.turtlesoup.data.AliasStore;
import io.mczju.turtlesoup.game.TurtleSoupGame;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;

import java.util.ArrayList;
import java.util.List;

/** `/turtlesoup vote` and `/turtlesoup admin ...`; no in-round terminal commands. */
public final class TurtleSoupCommand implements CommandExecutor, TabCompleter {
    private final TurtleSoupPlugin plugin;

    public TurtleSoupCommand(TurtleSoupPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(Component.text("用法：/turtlesoup difficulty 或 /turtlesoup admin <rule|alias|action-cooldown> ..."));
            return true;
        }
        if (args[0].equalsIgnoreCase("vote") || args[0].equalsIgnoreCase("difficulty")
                || args[0].equalsIgnoreCase("难度")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(Component.text("只有玩家可以打开难度选择。"));
                return true;
            }
            AbstractGame game = MCZJUGameCore.getPlayerManager().getPlayerGame(new PlayerExt(player));
            if (!(game instanceof TurtleSoupGame soup) || soup.getState() != com.github.mczjuops.mczjugamecore.game.GameState.WAITING) {
                player.sendMessage(Component.text("你当前不在等待中的 TurtleSoup 对局里。"));
                return true;
            }
            if (args.length >= 2) {
                io.mczju.turtlesoup.round.Difficulty difficulty = switch (args[1].toLowerCase()) {
                    case "normal", "普通", "easy" -> io.mczju.turtlesoup.round.Difficulty.NORMAL;
                    case "hard", "困难" -> io.mczju.turtlesoup.round.Difficulty.HARD;
                    case "expert", "专家" -> io.mczju.turtlesoup.round.Difficulty.EXPERT;
                    default -> null;
                };
                if (difficulty == null) {
                    player.sendMessage(Component.text("用法：/turtlesoup difficulty [普通|困难|专家]（省略难度则打开难度选择界面）"));
                    return true;
                }
                soup.castVote(player, difficulty);
                return true;
            }
            plugin.ui().openVote(soup, player);
            return true;
        }
        if (!args[0].equalsIgnoreCase("admin")) {
            sender.sendMessage(Component.text("未知子命令。用法：/turtlesoup difficulty 或 /turtlesoup admin ..."));
            return true;
        }
        if (!sender.hasPermission("turtlesoup.admin")) {
            sender.sendMessage(Component.text("你没有 turtlesoup.admin 权限。"));
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("用法：/turtlesoup admin <rule|alias|action-cooldown> ..."));
            return true;
        }
        if (args[1].equalsIgnoreCase("rule")) return adminRule(sender, args);
        if (args[1].equalsIgnoreCase("alias")) return adminAlias(sender, args);
        if (args[1].equalsIgnoreCase("doctor") || args[1].equalsIgnoreCase("diag")
                || args[1].equalsIgnoreCase("diagnose")) return adminDoctor(sender);
        if (args[1].equalsIgnoreCase("guess-assist") || args[1].equalsIgnoreCase("action-cooldown")
                || args[1].equalsIgnoreCase("cooldown")) return adminGuessAssist(sender, args);
        sender.sendMessage(Component.text("未知管理子命令。"));
        return true;
    }

    private boolean adminDoctor(CommandSender sender) {
        sender.sendMessage(Component.text("TurtleSoup 启动诊断（同内容见 startup-status.txt）："));
        String status = plugin.startupStatus();
        if (status == null || status.isBlank()) {
            sender.sendMessage(Component.text("没有启动状态记录：onEnable 可能尚未执行，"
                    + "或插件 jar 不是带诊断的新构建。"));
        } else {
            for (String line : status.split("\\R")) sender.sendMessage(Component.text(line));
        }
        var mgc = org.bukkit.Bukkit.getPluginManager().getPlugin("MCZJUGameCore");
        sender.sendMessage(Component.text("gameRegistered=" + plugin.isGameRegistered()
                + "，Minecraft=" + org.bukkit.Bukkit.getMinecraftVersion()
                + "，MCZJUGameCore=" + (mgc == null ? "缺失" : mgc.getPluginMeta().getVersion())));
        return true;
    }

    private boolean adminGuessAssist(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(Component.text("用法：/turtlesoup admin action-cooldown <on|off>"));
            return true;
        }
        boolean enabled;
        switch (args[2].toLowerCase(java.util.Locale.ROOT)) {
            case "on", "true", "enable", "开启" -> enabled = true;
            case "off", "false", "disable", "关闭" -> enabled = false;
            default -> {
                sender.sendMessage(Component.text("用法：/turtlesoup admin action-cooldown <on|off>"));
                return true;
            }
        }
        if (!plugin.gameSettings().setGuessAssistEnabled(enabled)) {
            sender.sendMessage(Component.text("提问/猜测冷却设置保存失败，保留原设置。"));
            return true;
        }
        if (!enabled) {
            for (AbstractGame game : MCZJUGameCore.getGameManager().getAllGames()) {
                if (game instanceof TurtleSoupGame soup) soup.clearActionCooldownOverlaysForMembers();
            }
        }
        if (enabled) {
            sender.sendMessage(Component.text("已开启提问/猜测冷却：每次提问或猜测后共享 5 秒冷却，提问与猜测道具显示冷却遮罩；冷却期间不能打开这两个道具。猜测仍会在聊天栏广播。"));
        } else {
            sender.sendMessage(Component.text("已关闭提问/猜测冷却：提问与猜测不再受限，并清除提问/猜测道具上的冷却遮罩。"));
        }
        return true;
    }

    private boolean adminRule(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(Component.text("用法：/turtlesoup admin rule <upload|status|clear>"));
            return true;
        }
        String action = args[2].toLowerCase();
        switch (action) {
            case "upload" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("规则书上传需要在主手拿着管理员成书执行。"));
                    return true;
                }
                ItemStack held = player.getInventory().getItemInMainHand();
                if (held == null || held.getType() != Material.WRITTEN_BOOK || !(held.getItemMeta() instanceof BookMeta meta)) {
                    player.sendMessage(Component.text("请把管理员上传用的成书拿在主手，再执行 rule upload。"));
                    return true;
                }
                if (!plugin.ruleBooks().upload(meta)) {
                    player.sendMessage(Component.text("规则书上传失败：需要非空标题、作者与页内容；内容无效时保留旧规则书。"));
                    return true;
                }
                var book = plugin.ruleBooks().current().orElseThrow();
                player.sendMessage(Component.text("规则书已上传并持久化（" + book.pages().size() + " 页）；新局生效，正在进行的对局不变。"));
                int waiting = 0;
                for (AbstractGame game : MCZJUGameCore.getGameManager().getAllGames()) {
                    if (game instanceof TurtleSoupGame soup) {
                        soup.refreshWaitingStatus();
                        waiting++;
                    }
                }
                player.sendMessage(Component.text("已刷新 " + waiting + " 个等待房间的规则门禁/等待状态。"));
            }
            case "status" -> {
                var current = plugin.ruleBooks().current();
                if (current.isEmpty()) sender.sendMessage(Component.text("规则书状态：未上传（无法开始新局）。"));
                else sender.sendMessage(Component.text("规则书状态：已上传「" + current.get().title() + "」，作者 "
                        + current.get().author() + "，" + current.get().pages().size() + " 页。"));
            }
            case "clear" -> {
                boolean ok = plugin.ruleBooks().clear();
                sender.sendMessage(Component.text(ok ? "规则书已清除；等待中的新局将不能开始，已开局内容不受影响。" :
                        "规则书清除失败，旧内容仍保留。"));
            }
            default -> sender.sendMessage(Component.text("用法：/turtlesoup admin rule <upload|status|clear>"));
        }
        return true;
    }

    private boolean adminAlias(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(Component.text("用法：/turtlesoup admin alias <add|remove|list> [物品ID] [别名]"));
            return true;
        }
        String action = args[2].toLowerCase();
        if (action.equals("list")) {
            String itemId = args.length >= 4 ? itemId(args[3]) : null;
            AliasStore.Result result = plugin.aliases().list(itemId);
            for (String line : result.message().split("\\n")) sender.sendMessage(Component.text(line));
            return true;
        }
        if (!action.equals("add") && !action.equals("remove")) {
            sender.sendMessage(Component.text("用法：/turtlesoup admin alias <add|remove|list> [物品ID] [别名]"));
            return true;
        }
        if (args.length < 5) {
            sender.sendMessage(Component.text("别名不能为空；用法：/turtlesoup admin alias " + action + " <物品ID> <别名>"));
            return true;
        }
        String itemId = itemId(args[3]);
        String alias = String.join(" ", java.util.Arrays.copyOfRange(args, 4, args.length));
        AliasStore.Result result = action.equals("add") ? plugin.aliases().add(itemId, alias)
                : plugin.aliases().remove(itemId, alias);
        sender.sendMessage(Component.text(result.message()));
        return true;
    }

    private static String itemId(String raw) {
        String value = raw.trim().toLowerCase(java.util.Locale.ROOT);
        return value.contains(":") ? value : "minecraft:" + value;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return filter(List.of("difficulty", "vote", "难度", "admin"), args[0]);
        if (args.length == 2 && (args[0].equalsIgnoreCase("vote") || args[0].equalsIgnoreCase("difficulty")
                || args[0].equalsIgnoreCase("难度"))) {
            return filter(List.of("普通", "困难", "专家"), args[1]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("admin") && sender.hasPermission("turtlesoup.admin")) {
            return filter(List.of("rule", "alias", "action-cooldown", "guess-assist", "doctor"), args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("admin") && sender.hasPermission("turtlesoup.admin")) {
            if (args[1].equalsIgnoreCase("rule")) return filter(List.of("upload", "status", "clear"), args[2]);
            if (args[1].equalsIgnoreCase("alias")) return filter(List.of("add", "remove", "list"), args[2]);
            if (args[1].equalsIgnoreCase("guess-assist") || args[1].equalsIgnoreCase("action-cooldown")
                    || args[1].equalsIgnoreCase("cooldown")) return filter(List.of("on", "off"), args[2]);
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("admin") && sender.hasPermission("turtlesoup.admin")
                && args[1].equalsIgnoreCase("alias")) {
            List<String> out = new ArrayList<>();
            String prefix = args[3].toLowerCase();
            for (String id : plugin.snapshot().itemIds()) {
                if (id.startsWith(prefix) || id.substring(10).startsWith(prefix)) out.add(id.substring(10));
                if (out.size() >= 80) break;
            }
            return out;
        }
        return List.of();
    }

    private static List<String> filter(List<String> values, String prefix) {
        String p = prefix.toLowerCase();
        List<String> out = new ArrayList<>();
        for (String value : values) if (value.toLowerCase().startsWith(p)) out.add(value);
        return out;
    }
}
