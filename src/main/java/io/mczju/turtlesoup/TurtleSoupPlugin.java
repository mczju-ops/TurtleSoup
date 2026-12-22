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

import java.util.List;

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

    @Override
    public void onEnable() {
        instance = this;
        if (!"26.2".equals(Bukkit.getMinecraftVersion())) {
            getLogger().severe("TurtleSoup 需要 Java 版 Minecraft 26.2；当前为 "
                    + Bukkit.getMinecraftVersion() + "，已禁用依赖知识库的游戏注册。");
            return;
        }
        if (MCZJUGameCore.getInstance() == null) {
            getLogger().severe("MCZJUGameCore 1.7.0 不可用；已禁用 TurtleSoup 游戏注册。");
            return;
        }
        try {
            snapshot = KnowledgeSnapshot.loadBundled();
            TurtleSoupRuntime.install(snapshot);
            getLogger().info("已载入 26.2 知识快照 " + snapshot.snapshotVersion()
                    + "（" + snapshot.itemCount() + " 个入池物品，sha256=" + snapshot.rawSha256() + "）");
        } catch (RuntimeException ex) {
            getLogger().severe("知识快照门禁失败，未注册游戏: " + ex.getMessage());
            return;
        }
        ruleBooks = new RuleBookStore(this);
        aliases = new AliasStore(this, snapshot);
        gameSettings = new GameSettingsStore(this);
        quickItems = QuickItemService.load(this, snapshot);
        if (!quickItems.isReady()) {
            getLogger().severe("快捷物品门禁失败，未注册游戏: " + quickItems.failure());
            return;
        }
        ui = new TurtleSoupUi(this, aliases);
        try {
            TurtleSoupDataService.register();
        } catch (RuntimeException ex) {
            getLogger().severe("MGC 玩家数据注册失败，未注册游戏: " + ex.getMessage());
            ui.shutdown();
            ui = null;
            return;
        }
        Bukkit.getPluginManager().registerEvents(new QuickItemProtectionListener(this), this);
        Bukkit.getPluginManager().registerEvents(new TurtleSoupStartCommandListener(), this);
        PluginCommand command = getCommand("turtlesoup");
        if (command != null) {
            TurtleSoupCommand executor = new TurtleSoupCommand(this);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        } else {
            getLogger().severe("plugin.yml 缺少 turtlesoup 命令；管理命令不可用。");
        }
        try {
            MCZJUGameCore.getGameManager().registerGame(TurtleSoupGame.class, TurtleSoupRoom.class);
            gameRegistered = true;
            getLogger().info("已向 MCZJUGameCore 注册单一游戏类型 " + TurtleSoupGame.ID
                    + "；房间配置：timeLimitMinutes（默认 10，允许 5–20）、waitLocation、returnLocation。");
        } catch (RuntimeException ex) {
            getLogger().severe("MGC 游戏注册失败: " + ex.getMessage());
            gameRegistered = false;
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
}
