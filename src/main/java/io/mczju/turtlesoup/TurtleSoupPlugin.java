package io.mczju.turtlesoup;

import com.github.mczjuops.mczjugamecore.MCZJUGameCore;
import com.github.mczjuops.mczjugamecore.game.AbstractGame;
import com.github.mczjuops.mczjugamecore.game.GameState;
import io.mczju.turtlesoup.command.TurtleSoupCommand;
import io.mczju.turtlesoup.data.AliasStore;
import io.mczju.turtlesoup.data.GameSettingsStore;
import io.mczju.turtlesoup.data.RuleBookStore;
import io.mczju.turtlesoup.data.TurtleSoupDataService;
import io.mczju.turtlesoup.game.TurtleSoupGame;
import io.mczju.turtlesoup.game.TurtleSoupRoom;
import io.mczju.turtlesoup.game.TurtleSoupRuntime;
import io.mczju.turtlesoup.game.TurtleSoupStartCommandListener;
import io.mczju.turtlesoup.item.QuickItemProtectionListener;
import io.mczju.turtlesoup.item.QuickItemService;
import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;
import io.mczju.turtlesoup.ui.TurtleSoupUi;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.logging.Level;

/**
 * TurtleSoup Paper plugin entrypoint and hard startup gate.
 */
public final class TurtleSoupPlugin extends JavaPlugin {
    private static TurtleSoupPlugin instance;
    private KnowledgeSnapshot snapshot;
    private RuleBookStore ruleBooks;
    private AliasStore aliases;
    private GameSettingsStore gameSettings;
    private QuickItemService quickItems;
    private TurtleSoupUi ui;
    private boolean gameRegistered;
    /** Last onEnable checkpoint, also persisted so a panel-only admin can diagnose without logs. */
    private volatile String lastStartupStatus = "";

    @Override
    public void onEnable() {
        instance = this;
        try {
            enablePlugin();
        } catch (Throwable ex) {
            writeStartupStatus("FAILED: onEnable 未捕获错误 " + ex + "\n" + stackTrace(ex));
            getLogger().log(Level.SEVERE, "TurtleSoup 启用时抛出未捕获错误；详见 "
                    + startupStatusFile() + " 或执行 /turtlesoup admin doctor", ex);
        }
    }

    private void enablePlugin() {
        String mgcVersion = pluginVersion("MCZJUGameCore");
        String itemCreatorVersion = pluginVersion("MCZJUItemCreator");
        String environment = "启动环境检查：Minecraft=" + Bukkit.getMinecraftVersion()
                + "，Paper=" + Bukkit.getVersion()
                + "，MCZJUGameCore=" + mgcVersion
                + "，MCZJUItemCreator=" + itemCreatorVersion
                + "，TurtleSoup=" + getPluginMeta().getVersion();
        getLogger().info(environment);
        writeStartupStatus("STARTED " + environment);
        if (mgcVersion != null && !"1.7.0".equals(mgcVersion)) {
            getLogger().warning("TurtleSoup 1.0 针对 MCZJUGameCore 1.7.0 编译与验证；当前为 "
                    + mgcVersion + "，若随后注册游戏失败请先更新 MGC。");
        }
        if (itemCreatorVersion != null && !"1.1.0".equals(itemCreatorVersion)) {
            getLogger().warning("TurtleSoup 1.0 针对 MCZJUItemCreator 1.1.0 编译与验证；当前为 "
                    + itemCreatorVersion + "。");
        }
        try {
            // Paper does not create a plugin's data folder automatically. Create it at
            // the very start of onEnable so its presence is also a clear enabled marker.
            if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
                getLogger().warning("无法创建插件数据目录: " + getDataFolder());
            }
        } catch (SecurityException ex) {
            getLogger().warning("无法创建插件数据目录: " + getDataFolder() + " (" + ex.getMessage() + ")");
        }
        writeStartupStatusCheckpoint("DATA_FOLDER_READY");
        if (!"26.2".equals(Bukkit.getMinecraftVersion())) {
            String reason = "Minecraft 版本不是 26.2，当前为 " + Bukkit.getMinecraftVersion();
            getLogger().severe("TurtleSoup 需要 Java 版 Minecraft 26.2；当前为 "
                    + Bukkit.getMinecraftVersion() + "，已禁用依赖知识库的游戏注册。");
            writeStartupStatus("FAILED: " + reason);
            return;
        }
        if (MCZJUGameCore.getInstance() == null) {
            getLogger().severe("MCZJUGameCore 1.7.0 不可用；已禁用 TurtleSoup 游戏注册。");
            writeStartupStatus("FAILED: MCZJUGameCore.getInstance() == null");
            return;
        }
        try {
            snapshot = KnowledgeSnapshot.loadBundled();
            TurtleSoupRuntime.install(snapshot);
            getLogger().info("已载入 26.2 知识快照 " + snapshot.snapshotVersion()
                    + "（" + snapshot.itemCount() + " 个入池物品，sha256=" + snapshot.rawSha256() + "）");
            writeStartupStatusCheckpoint("SNAPSHOT_OK " + snapshot.snapshotVersion());
        } catch (RuntimeException ex) {
            getLogger().severe("知识快照门禁失败，未注册游戏: " + ex.getMessage());
            writeStartupStatus("FAILED: 知识快照门禁失败 " + ex + "\n" + stackTrace(ex));
            return;
        }
        ruleBooks = new RuleBookStore(this);
        aliases = new AliasStore(this, snapshot);
        gameSettings = new GameSettingsStore(this);
        quickItems = QuickItemService.load(this, snapshot);
        if (!quickItems.isReady()) {
            getLogger().severe("快捷物品门禁失败，未注册游戏: " + quickItems.failure());
            writeStartupStatus("FAILED: 快捷物品门禁失败 " + quickItems.failure());
            return;
        }
        writeStartupStatusCheckpoint("QUICK_ITEMS_OK");
        ui = new TurtleSoupUi(this, aliases);
        try {
            TurtleSoupDataService.register();
        } catch (RuntimeException ex) {
            getLogger().severe("MGC 玩家数据注册失败，未注册游戏: " + ex.getMessage());
            writeStartupStatus("FAILED: MGC 玩家数据注册失败 " + ex + "\n" + stackTrace(ex));
            ui.shutdown();
            ui = null;
            return;
        }
        writeStartupStatusCheckpoint("PLAYER_DATA_OK");
        Bukkit.getPluginManager().registerEvents(new QuickItemProtectionListener(this), this);
        Bukkit.getPluginManager().registerEvents(new TurtleSoupStartCommandListener(), this);
        PluginCommand command = getCommand("turtlesoup");
        if (command != null) {
            TurtleSoupCommand executor = new TurtleSoupCommand(this);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
            writeStartupStatusCheckpoint("COMMANDS_READY");
        } else {
            getLogger().severe("plugin.yml 缺少 turtlesoup 命令；管理命令不可用。");
            writeStartupStatusCheckpoint("COMMAND_MISSING");
        }
        getLogger().info("前置门禁已通过，准备向 MCZJUGameCore 注册游戏类型 " + TurtleSoupGame.ID + "。");
        writeStartupStatusCheckpoint("REGISTERING");
        try {
            MCZJUGameCore.getGameManager().registerGame(TurtleSoupGame.class, TurtleSoupRoom.class);
            boolean listed = MCZJUGameCore.getGameManager().getRegisteredGameIds().contains(TurtleSoupGame.ID);
            gameRegistered = listed;
            getLogger().info("已向 MCZJUGameCore 注册单一游戏类型 " + TurtleSoupGame.ID
                    + "；注册表校验=" + listed
                    + "；房间配置：timeLimitMinutes（默认 10，允许 5–20）、waitLocation、returnLocation。");
            if (!listed) {
                getLogger().severe("MGC 注册调用已返回，但 turtlesoup_game 不在已注册游戏列表中；"
                        + "常见原因是同 ID 游戏已存在（重复插件 jar）或 MGC 版本不兼容。");
                writeStartupStatus("FAILED: registerGame 已返回但注册表校验=false"
                        + "（可能已有同 ID 的插件/游戏，或 MGC 版本不兼容）");
            } else {
                writeStartupStatus("SUCCESS: gameRegistered=true; registryCheck=true");
            }
        } catch (Throwable ex) {
            gameRegistered = false;
            getLogger().log(Level.SEVERE, "MGC 游戏注册失败（MGC=" + mgcVersion
                    + "，MCZJUItemCreator=" + itemCreatorVersion + "）: " + ex, ex);
            writeStartupStatus("FAILED: MGC 游戏注册失败 " + ex + "\n" + stackTrace(ex));
        }
    }

    @Override
    public void onDisable() {
        if (ui != null) {
            // Dispose live owned rounds first (no fabricated results); this also closes plugin menus.
            try {
                List<AbstractGame> games = List.copyOf(MCZJUGameCore.getGameManager().getAllGames());
                for (AbstractGame game : games) {
                    if (game instanceof TurtleSoupGame && game.getState() != GameState.END) {
                        try {
                            MCZJUGameCore.getGameManager().forceAbortGame(game);
                        } catch (RuntimeException ex) {
                            getLogger().warning("停用时中止 TurtleSoup 对局失败: " + ex.getMessage());
                        }
                    }
                }
            } catch (RuntimeException ex) {
                getLogger().warning("停用时列举 TurtleSoup 对局失败: " + ex.getMessage());
            }
            try {
                ui.shutdown();
            } catch (RuntimeException ex) {
                getLogger().warning("停止 TurtleSoup 界面任务失败: " + ex.getMessage());
            }
        }
        TurtleSoupRuntime.clear();
        ui = null;
        quickItems = null;
        aliases = null;
        gameSettings = null;
        ruleBooks = null;
        snapshot = null;
        gameRegistered = false;
        instance = null;
    }

    public static TurtleSoupPlugin getInstance() {
        return instance;
    }

    public static KnowledgeSnapshot requireSnapshot() {
        TurtleSoupPlugin p = instance;
        if (p == null || p.snapshot == null) throw new IllegalStateException("TurtleSoup snapshot unavailable");
        return p.snapshot;
    }

    public KnowledgeSnapshot snapshot() { return snapshot; }
    public TurtleSoupUi ui() { return ui; }
    public QuickItemService quickItems() { return quickItems; }
    public RuleBookStore ruleBooks() { return ruleBooks; }
    public AliasStore aliases() { return aliases; }
    public GameSettingsStore gameSettings() { return gameSettings; }
    public boolean isGameRegistered() { return gameRegistered; }
    public String startupStatus() { return lastStartupStatus; }
    public Path startupStatusFile() { return getDataFolder().toPath().resolve("startup-status.txt"); }

    private void writeStartupStatusCheckpoint(String checkpoint) {
        writeStartupStatus(checkpoint);
    }

    private void writeStartupStatus(String message) {
        String content = "time=" + OffsetDateTime.now() + "\n" + message + "\n";
        lastStartupStatus = content;
        try {
            Path folder = getDataFolder().toPath();
            Files.createDirectories(folder);
            Files.writeString(folder.resolve("startup-status.txt"), content, StandardCharsets.UTF_8);
        } catch (Throwable ex) {
            getLogger().warning("无法写入 startup-status.txt: " + ex.getMessage());
        }
    }

    private static String stackTrace(Throwable error) {
        StringWriter out = new StringWriter();
        error.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    private String pluginVersion(String pluginName) {
        var plugin = Bukkit.getPluginManager().getPlugin(pluginName);
        return plugin == null ? "缺失" : plugin.getPluginMeta().getVersion();
    }
}
