package io.mczju.turtlesoup.game;

import com.github.mczjuops.mczjugamecore.MCZJUGameCore;
import com.github.mczjuops.mczjugamecore.event.GameResultEvent;
import com.github.mczjuops.mczjugamecore.game.AbstractGame;
import com.github.mczjuops.mczjugamecore.game.AutoReconnect;
import com.github.mczjuops.mczjugamecore.game.GameMeta;
import com.github.mczjuops.mczjugamecore.game.GameState;
import com.github.mczjuops.mczjugamecore.game.MidGameJoinable;
import com.github.mczjuops.mczjugamecore.game.strategy.wait.GameWaitStrategy;
import com.github.mczjuops.mczjugamecore.player.PlayerExt;
import com.github.mczjuops.mczjugamecore.player.strategy.AbstractPlayerQuitStrategy;
import com.github.mczjuops.mczjugamecore.player.strategy.PlayerQuitReason;
import io.mczju.turtlesoup.TurtleSoupPlugin;
import io.mczju.turtlesoup.data.RuleBookStore;
import io.mczju.turtlesoup.data.TurtleSoupDataService;
import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;
import io.mczju.turtlesoup.round.Difficulty;
import io.mczju.turtlesoup.round.DifficultyVote;
import io.mczju.turtlesoup.round.LeaveResult;
import io.mczju.turtlesoup.round.PlayerResult;
import io.mczju.turtlesoup.round.RoundDrawer;
import io.mczju.turtlesoup.round.RoundSession;
import io.mczju.turtlesoup.round.RoundSettlement;
import io.mczju.turtlesoup.round.Submission;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Single registered TurtleSoup game type. Lifecycle transitions are requested
 * only through MGC managers; this class owns the child-plugin round state.
 */
public class TurtleSoupGame extends AbstractGame implements AutoReconnect, MidGameJoinable {
    public static final String ID = "turtlesoup_game";
    public static final int MAX_SEATS = 20;
    public static final long VOTE_COUNTDOWN_TICKS = 100L;

    private final TurtleSoupWaitStrategy waitStrategy = new TurtleSoupWaitStrategy(this);
    private final DifficultyVote vote = new DifficultyVote();
    private KnowledgeSnapshot snapshot;
    private boolean initialised;
    private BukkitTask countdownTask;
    private BukkitTask countdownBarTask;
    private long countdownEndsAtMillis;
    private int countdownGeneration;
    private Difficulty lockedDifficulty;
    private String preselectedSecret;
    private RoundSession round;
    private BukkitTask deadlineTask;
    private BukkitTask actionBarTask;
    private boolean lastMinuteAnnounced;
    private boolean settlementHandled;
    private RuleBookStore.RuleBook activeRuleBook;

    /** Required by MGC reflection. */
    public TurtleSoupGame() {
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public GameMeta getGameMeta() {
        return GameMeta.builder()
                .displayName("<gold>海龟汤</gold>")
                .icon(Material.CAULDRON)
                .author("<gray>MCZJU</gray>")
                .description(List.of("<gray>1–20 人自由抢答，用问题找出谜底物品。", "<gray>全局限时，最先猜中者获胜。"))
                .build();
    }

    @Override
    public GameWaitStrategy getGameWaitStrategy() {
        return waitStrategy;
    }

    @Override
    public AbstractPlayerQuitStrategy getPlayerQuitStrategy() {
        return new TurtleSoupQuitStrategy(this);
    }

    @Override
    protected boolean onGameInit() {
        if (!(getGameRoom() instanceof TurtleSoupRoom room)) return false;
        if (room.validatedTimeLimitMinutes() < 0) return false;
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null || !plugin.isEnabled() || !plugin.quickItems().isReady()) return false;
        snapshot = TurtleSoupRuntime.snapshot();
        if (snapshot == null) return false;
        vote.clear();
        cancelCountdown();
        cancelRoundTasks();
        round = null;
        lockedDifficulty = null;
        preselectedSecret = null;
        settlementHandled = false;
        initialised = true;
        // Init only validates/prepares; no player inventory or profile changes here.
        return true;
    }

    @Override
    protected void onGameStart() {
        if (!initialised || snapshot == null) return;
        TurtleSoupRoom room = (TurtleSoupRoom) getGameRoom();
        int minutes = room.validatedTimeLimitMinutes();
        if (minutes < 0) {
            abortFromStart("房间时限配置无效");
            return;
        }
        if (lockedDifficulty == null || preselectedSecret == null) {
            List<UUID> ids = participantIds();
            if (ids.isEmpty() || !vote.allVoted(ids)) {
                abortFromStart("尚无有效难度票或谜底，未开始对局");
                return;
            }
            DifficultyVote.RandomSource rng = bound -> ThreadLocalRandom.current().nextInt(bound);
            lockedDifficulty = vote.winner(rng);
            preselectedSecret = RoundDrawer.draw(snapshot, lockedDifficulty, rng);
        }
        TurtleSoupPlugin startPlugin = TurtleSoupPlugin.getInstance();
        if (startPlugin == null || startPlugin.ruleBooks().current().isEmpty()) {
            abortFromStart("管理员尚未上传规则书，无法开局。");
            return;
        }
        activeRuleBook = startPlugin.ruleBooks().current().get();
        long startedAt = System.currentTimeMillis();
        round = new RoundSession(RoundDrawer.newRoundId(), snapshot, lockedDifficulty, preselectedSecret, startedAt, minutes);
        for (PlayerExt member : getPlayers()) {
            if (member.getGame() != this) continue;
            round.joinOrReconnect(member.getUniqueId(), member.getName());
        }
        cancelCountdown();
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null) return;
        boolean loadoutOk = true;
        for (PlayerExt member : getPlayers()) {
            if (member.getGame() != this) continue;
            if (!plugin.quickItems().giveLoadout(member, activeRuleBook)) {
                loadoutOk = false;
                plugin.getLogger().severe("发放快捷物品失败: " + member.getName());
            }
        }
        if (!loadoutOk) {
            sender.error("快捷物品门禁失败，本局中止。");
            RoundSession current = round;
            current.abort();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (round == current && getState() == GameState.RUNNING) {
                    MCZJUGameCore.getGameManager().abortGame(this);
                }
            });
            return;
        }
        lastMinuteAnnounced = false;
        scheduleDeadline(round);
        scheduleActionBar(round);
        plugin.ui().onRoundStarted(this);
        sender.success("游戏开始！难度：<yellow>" + lockedDifficulty.label()
                + "</yellow>，时限 <yellow>" + minutes + "</yellow> 分钟。谜底已锁定，不会随中途加入而重抽。");
    }

    private void abortFromStart(String reason) {
        sender.error(reason);
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin != null) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (getState() == GameState.RUNNING || getState() == GameState.STATING) {
                    MCZJUGameCore.getGameManager().abortGame(this);
                }
            });
        }
    }

    @Override
    protected void onGameCancel() {
        cleanup();
    }

    @Override
    protected void onGameAbort() {
        cleanup();
    }

    @Override
    protected void onGameEnd() {
        cleanup();
    }

    private void cleanup() {
        cancelCountdown();
        cancelRoundTasks();
        if (round != null && round.isRunning()) {
            round.abort();
        }
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin != null) plugin.ui().cleanup(this);
        round = null;
        lockedDifficulty = null;
        preselectedSecret = null;
        activeRuleBook = null;
        vote.clear();
        initialised = false;
        settlementHandled = false;
    }

    @Override
    public boolean onPlayerMidJoin(PlayerExt player) {
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null || !plugin.isEnabled() || !plugin.quickItems().isReady()) return false;
        if (getState() != GameState.RUNNING || round == null || !round.isRunning()) return false;
        if (player == null || player.getGame() != this) return false;
        if (!isCurrentRegisteredInstance()) return false;
        RoundSession.JoinStatus status = round.joinOrReconnect(player.getUniqueId(), player.getName());
        if (status == RoundSession.JoinStatus.REJECTED) return false;
        RuleBookStore.RuleBook frozenRuleBook = activeRuleBook;
        if (frozenRuleBook == null || !plugin.quickItems().giveLoadout(player, frozenRuleBook)) {
            round.rollbackAdmission(player.getUniqueId(), status);
            player.sender().error("快捷物品不可用，无法加入本局。");
            return false;
        }
        if (status == RoundSession.JoinStatus.NEW) {
            player.sender().success("已在剩余容量内中途加入。你的本局计数从零开始，难度和倒计时不会重抽/重置。");
        } else {
            player.sender().success("已重连回原席位，计数与截止时间保持不变。");
        }
        plugin.ui().onJoinedRound(this, player);
        return true;
    }

    /** Waiting-room side of MGC's onPlayerJoin (the member is already in getPlayers()). */
    void onWaitingJoin(PlayerExt player) {
        if (getState() != GameState.WAITING || player == null || player.getGame() != this) return;
        cancelCountdown();
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin != null) plugin.ui().openVote(this, player.player());
        onWaitingChanged();
    }

    void onWaitingParty(List<PlayerExt> newPlayers) {
        if (getState() != GameState.WAITING) return;
        cancelCountdown();
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin != null) {
            for (PlayerExt player : newPlayers) {
                if (player.getGame() == this) plugin.ui().openVote(this, player.player());
            }
        }
        onWaitingChanged();
    }

    void onWaitingLeave(PlayerExt player) {
        if (player == null) return;
        vote.remove(player.getUniqueId());
        cancelCountdown();
        if (getState() == GameState.WAITING) onWaitingChanged();
    }

    void onWaitingChanged() {
        if (getState() != GameState.WAITING || !initialised) return;
        List<UUID> ids = participantIds();
        vote.retainAll(ids);
        cancelCountdown();
        if (ids.isEmpty()) return;
        int voted = (int) ids.stream().filter(vote::hasVoted).count();
        if (vote.allVoted(ids)) {
            TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
            if (plugin == null || plugin.ruleBooks().current().isEmpty()) {
                broadcastVoteStatus("已投票 " + voted + "/" + ids.size()
                        + "，但管理员尚未上传规则书，暂时不会开始。上传后将自动继续倒计时。");
                return;
            }
            scheduleCountdown();
            broadcastVoteStatus("已投票 " + voted + "/" + ids.size() + "，"
                    + (VOTE_COUNTDOWN_TICKS / 20) + " 秒后开始。");
        } else {
            broadcastVoteStatus("已投票 " + voted + "/" + ids.size() + "（普通 "
                    + vote.count(Difficulty.NORMAL) + " / 困难 " + vote.count(Difficulty.HARD)
                    + " / 专家 " + vote.count(Difficulty.EXPERT) + "）。");
        }
    }

    boolean castVote(PlayerExt player, Difficulty difficulty) {
        if (getState() != GameState.WAITING || !initialised || player == null
                || player.getGame() != this || difficulty == null) return false;
        if (!participantIds().contains(player.getUniqueId())) return false;
        vote.vote(player.getUniqueId(), difficulty);
        player.sender().success("已投票给难度：" + difficulty.label() + "。全员已投后进入 5 秒倒计时。");
        onWaitingChanged();
        return true;
    }

    public boolean castVote(Player player, Difficulty difficulty) {
        if (player == null) return false;
        return castVote(new PlayerExt(player), difficulty);
    }

    public DifficultyVote vote() {
        return vote;
    }

    private void scheduleCountdown() {
        cancelCountdown();
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null) return;
        final int generation = ++countdownGeneration;
        countdownEndsAtMillis = System.currentTimeMillis() + VOTE_COUNTDOWN_TICKS * 50L;
        countdownTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (generation != countdownGeneration || getState() != GameState.WAITING || !initialised) return;
            List<UUID> ids = participantIds();
            if (ids.isEmpty() || !vote.allVoted(ids) || !isCurrentRegisteredInstance()) return;
            if (plugin.ruleBooks().current().isEmpty()) return;
            DifficultyVote.RandomSource rng = bound -> ThreadLocalRandom.current().nextInt(bound);
            lockedDifficulty = vote.winner(rng);
            preselectedSecret = RoundDrawer.draw(snapshot, lockedDifficulty, rng);
            MCZJUGameCore.getGameManager().startGame(this);
        }, VOTE_COUNTDOWN_TICKS);
        countdownBarTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (generation != countdownGeneration || getState() != GameState.WAITING) return;
            long remaining = Math.max(0, countdownEndsAtMillis - System.currentTimeMillis());
            long seconds = (remaining + 999) / 1000;
            for (PlayerExt member : getPlayers()) {
                if (member.getGame() == this) {
                    member.player().sendActionBar(net.kyori.adventure.text.Component.text(
                            "全员已投票，倒计时 " + seconds + " 秒"));
                }
            }
        }, 1L, 20L);
    }

    private void cancelCountdown() {
        countdownGeneration++;
        if (countdownTask != null) {
            countdownTask.cancel();
            countdownTask = null;
        }
        if (countdownBarTask != null) {
            countdownBarTask.cancel();
            countdownBarTask = null;
        }
        countdownEndsAtMillis = 0;
    }

    private void broadcastVoteStatus(String text) {
        if (getState() == GameState.WAITING) sender.info(text);
    }

    /** Admin rule-book upload can unblock waiting rooms without changing any locked round. */
    public void refreshWaitingCountdown() {
        if (getState() == GameState.WAITING && initialised) onWaitingChanged();
    }

    public boolean isCurrentRegisteredInstance() {
        if (getGameRoom() == null || getGameRoom().getRoomName() == null) return false;
        return MCZJUGameCore.getGameManager().getGame(ID, getGameRoom().getRoomName()) == this;
    }

    public List<UUID> participantIds() {
        List<UUID> out = new ArrayList<>();
        for (PlayerExt member : getPlayers()) {
            if (member.getGame() == this) out.add(member.getUniqueId());
        }
        return out;
    }

    public RoundSession round() { return round; }
    public KnowledgeSnapshot snapshot() { return snapshot; }
    public Difficulty lockedDifficulty() { return lockedDifficulty; }
    public long countdownEndsAtMillis() { return countdownEndsAtMillis; }
    public RuleBookStore.RuleBook activeRuleBook() { return activeRuleBook; }

    /** Submission entry point used by server-thread menu/dialog callbacks. */
    public Submission submitQuestion(Player player, com.google.gson.JsonObject leaf, Integer number,
                                     String ingredientId) {
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null || !plugin.isEnabled() || player == null || getState() != GameState.RUNNING
                || round == null || !round.isRunning()
                || new PlayerExt(player).getGame() != this) {
            return new Submission(Submission.Status.ROUND_OVER, null, null, null);
        }
        Submission submission = round.submitQuestion(player.getUniqueId(), player.getName(), leaf, number,
                ingredientId, System.currentTimeMillis());
        handleSubmission(player, submission);
        return submission;
    }

    public Submission submitGuess(Player player, String guessedItemId) {
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null || !plugin.isEnabled() || player == null || getState() != GameState.RUNNING
                || round == null || !round.isRunning()
                || new PlayerExt(player).getGame() != this) {
            return new Submission(Submission.Status.ROUND_OVER, null, null, null);
        }
        Submission submission = round.submitGuess(player.getUniqueId(), player.getName(), guessedItemId,
                System.currentTimeMillis());
        handleSubmission(player, submission);
        return submission;
    }

    private void handleSubmission(Player player, Submission submission) {
        if (submission == null) return;
        if (submission.status() == Submission.Status.TIMED_OUT) {
            handleSettlement(submission.settlement());
            return;
        }
        if (submission.status() != Submission.Status.ACCEPTED) {
            switch (submission.status()) {
                case OFFLINE -> player.sendMessage(net.kyori.adventure.text.Component.text("你不在本局的在线席位中。"));
                case NOT_SEATED -> player.sendMessage(net.kyori.adventure.text.Component.text("你不在本局席位中。"));
                case INVALID_ITEM -> player.sendMessage(net.kyori.adventure.text.Component.text("只能猜测生存可遇见池中的物品。"));
                case INVALID_QUESTION -> player.sendMessage(net.kyori.adventure.text.Component.text("问题格式或输入有误，未提交。"));
                case ROUND_OVER -> player.sendMessage(net.kyori.adventure.text.Component.text("本局已经结束。"));
                default -> { }
            }
            return;
        }
        var action = submission.action();
        if (action.kind() == io.mczju.turtlesoup.round.ActionEntry.ActionKind.QUESTION) {
            TurtleSoupDataService.recordQuestion(action.playerId(), action.context());
        } else {
            TurtleSoupDataService.recordGuess(action.playerId(), action.context());
        }
        String answer = action.answer().chinese();
        sender.info("<white>#" + action.sequence() + " " + action.playerName() + "："
                + action.content() + " <gray>→</gray> <yellow>" + answer + "</yellow>");
        if (submission.settlement() != null) {
            handleSettlement(submission.settlement());
        }
    }

    private void scheduleDeadline(RoundSession expected) {
        cancelDeadlineTask();
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null) return;
        long remaining = expected.deadlineMillis() - System.currentTimeMillis();
        long ticks = Math.max(1L, (remaining + 49L) / 50L);
        deadlineTask = Bukkit.getScheduler().runTaskLater(plugin, () -> checkDeadline(expected), ticks);
    }

    private void checkDeadline(RoundSession expected) {
        if (expected == null || round != expected || getState() != GameState.RUNNING) return;
        long now = System.currentTimeMillis();
        Optional<RoundSettlement> timeout = expected.expireIfDue(now);
        if (timeout.isPresent()) {
            handleSettlement(timeout.get());
            return;
        }
        if (expected.isRunning()) {
            long remaining = expected.deadlineMillis() - now;
            if (remaining > 0) {
                TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
                if (plugin != null) {
                    deadlineTask = Bukkit.getScheduler().runTaskLater(plugin, () -> checkDeadline(expected),
                            Math.max(1L, (remaining + 49L) / 50L));
                }
            }
        }
    }

    private void scheduleActionBar(RoundSession expected) {
        cancelActionBarTask();
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null) return;
        actionBarTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (round != expected || getState() != GameState.RUNNING) return;
            long now = System.currentTimeMillis();
            if (now >= expected.deadlineMillis()) {
                checkDeadline(expected);
                return;
            }
            long remaining = expected.deadlineMillis() - now;
            long seconds = (remaining + 999) / 1000;
            String time = String.format("%02d:%02d", seconds / 60, seconds % 60);
            if (!lastMinuteAnnounced && remaining <= 60_000L) {
                lastMinuteAnnounced = true;
                sender.warn("最后 60 秒！截止后所有仍持有席位的玩家都会判负。");
            }
            for (PlayerExt member : getPlayers()) {
                if (member.getGame() != this) continue;
                var seat = expected.seat(member.getUniqueId()).orElse(null);
                if (seat == null || !seat.online()) continue;
                member.player().sendActionBar(net.kyori.adventure.text.Component.text(
                        "剩余 " + time + " ｜ 已提问 " + seat.questions() + " ｜ 已猜测 " + seat.guesses()));
            }
        }, 1L, 20L);
    }

    private void cancelDeadlineTask() {
        if (deadlineTask != null) {
            deadlineTask.cancel();
            deadlineTask = null;
        }
    }

    private void cancelActionBarTask() {
        if (actionBarTask != null) {
            actionBarTask.cancel();
            actionBarTask = null;
        }
    }

    private void cancelRoundTasks() {
        cancelDeadlineTask();
        cancelActionBarTask();
    }

    private void handleSettlement(RoundSettlement settlement) {
        if (settlement == null || settlementHandled || round == null || getState() != GameState.RUNNING) return;
        if (settlement.roundId() != round.roundId() || !isCurrentRegisteredInstance()) return;
        settlementHandled = true;
        cancelRoundTasks();
        String secret = snapshot.zhName(settlement.secretItemId()) + "（" + settlement.secretItemId() + "）";
        if (settlement.reason() == RoundSettlement.Reason.CORRECT_GUESS) {
            sender.success("猜中了！答案就是 <gold>" + secret + "</gold>。");
        } else {
            sender.warn("时间到！谜底是 <gold>" + secret + "</gold>。没有胜者，所有仍持有席位的玩家判负。");
        }
        for (PlayerResult result : settlement.results()) {
            reportResult(result);
        }
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin != null) plugin.ui().onRoundEnded(this);
        MCZJUGameCore.getGameManager().endGame(this);
    }

    private void reportResult(PlayerResult result) {
        GameResultEvent.Outcome outcome = result.outcome() == PlayerResult.Outcome.WIN
                ? GameResultEvent.Outcome.WIN : GameResultEvent.Outcome.LOSS;
        Bukkit.getPluginManager().callEvent(new GameResultEvent(this, result.playerId(), outcome));
    }

    void handleQuit(PlayerExt player, PlayerQuitReason reason) {
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null || !plugin.isEnabled() || !initialised) return;
        if (player == null || reason == null || reason == PlayerQuitReason.JOIN_FAIL) return;
        RoundSession current = round;
        if (current == null || getState() != GameState.RUNNING) return;
        UUID playerId = player.getUniqueId();
        if (reason == PlayerQuitReason.DISCONNECT) {
            if (current.isRunning() && current.disconnect(playerId)) {
                sender.info("<yellow>" + player.getName() + "</yellow> 断线：保留席位、计数与截止时间，不记负。");
                plugin.ui().onDisconnected(this, playerId);
            }
            return;
        }
        if (reason == PlayerQuitReason.COMMAND_QUIT) {
            LeaveResult result = current.voluntaryLeave(playerId, System.currentTimeMillis());
            switch (result.status()) {
                case APPLIED -> {
                    reportResult(result.loss());
                    plugin.ui().onLeft(this, playerId);
                    if (result.endedEmpty()) {
                        sender.warn("所有席位已主动离开，对局中止；此前认输者已各自记负。");
                        MCZJUGameCore.getGameManager().abortGame(this);
                    } else {
                        sender.warn("<yellow>" + player.getName() + "</yellow> 主动离开并认输，剩余 "
                                + current.seatCount() + " 个席位。");
                    }
                }
                case SETTLED_BY_TIMEOUT -> handleSettlement(result.settlement());
                case ROUND_OVER, NOT_SEATED -> {
                    plugin.ui().onLeft(this, playerId);
                }
            }
        }
    }

    public static final class TurtleSoupQuitStrategy extends AbstractPlayerQuitStrategy {
        private final TurtleSoupGame soupGame;

        public TurtleSoupQuitStrategy(TurtleSoupGame game) {
            super(game);
            this.soupGame = game;
        }

        @Override
        public void onPlayerQuit(PlayerExt player, PlayerQuitReason reason) {
            soupGame.handleQuit(player, reason);
        }
    }
}
