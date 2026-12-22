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
import com.github.mczjuops.mczjugamecore.utils.VoiceGroupUtil;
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
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    /** 0 = F#3 ... 24 = F#5, the vanilla note-block pitch indices. */
    private static final int[] VICTORY_GUITAR_NOTES = {
            17, 15, 12, 19, 17, 15, 12, 10, 7, 5, 3, 0, 3, 5, 6, 7, 10, 11, 12
    };
    private static final int[] WRONG_GUESS_TRUMPET_NOTES = {11, 10, 9, 8}; // F4 E4 D#4 D4

    private final TurtleSoupWaitStrategy waitStrategy = new TurtleSoupWaitStrategy(this);
    private final DifficultyVote vote = new DifficultyVote();
    private final LinkedHashMap<UUID, Long> joinOrder = new LinkedHashMap<>();
    private long joinCounter;
    private UUID hostId;
    private boolean selectionOpen;
    private UUID pendingStartRequester;
    private BukkitTask countdownTask;
    private BukkitTask countdownBarTask;
    private long countdownEndsAtMillis;
    private int countdownGeneration;
    /** Pre-join locations for the return fallback chain; cleared when the game is cleaned up. */
    private final Map<UUID, Location> joinLocations = new HashMap<>();
    private UUID commonVoiceGroupId;
    private final Set<UUID> commonVoiceMembers = new HashSet<>();
    private KnowledgeSnapshot snapshot;
    private boolean initialised;
    private Difficulty lockedDifficulty;
    private String preselectedSecret;
    private RoundSession round;
    private BukkitTask deadlineTask;
    private BukkitTask actionBarTask;
    private boolean lastMinuteAnnounced;
    private boolean settlementHandled;
    private RuleBookStore.RuleBook activeRuleBook;
    /** Short-lived ActionBar messages that must survive the one-second status refresh. */
    private final Map<UUID, ActionBarNotice> actionBarNotices = new HashMap<>();

    private record ActionBarNotice(String text, long untilMillis) {
    }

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
        removeVoiceGroup();
        joinLocations.clear();
        joinOrder.clear();
        joinCounter = 0L;
        hostId = null;
        selectionOpen = false;
        pendingStartRequester = null;
        round = null;
        lockedDifficulty = null;
        preselectedSecret = null;
        settlementHandled = false;
        actionBarNotices.clear();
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
                abortFromStart("尚无有效难度选择或谜底，未开始对局");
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
        syncVoiceGroup();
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
        returnPlayersToLobby();
        removeVoiceGroup();
        if (round != null && round.isRunning()) {
            round.abort();
        }
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin != null) plugin.ui().cleanup(this);
        round = null;
        lockedDifficulty = null;
        preselectedSecret = null;
        activeRuleBook = null;
        actionBarNotices.clear();
        vote.clear();
        joinLocations.clear();
        joinOrder.clear();
        joinCounter = 0L;
        hostId = null;
        selectionOpen = false;
        pendingStartRequester = null;
        initialised = false;
        settlementHandled = false;
    }

    private void rememberJoinLocation(Player player) {
        if (player != null) joinLocations.putIfAbsent(player.getUniqueId(), player.getLocation());
    }

    /** End/abort/cancel: every still-registered online member goes to the return chain. */
    private void returnPlayersToLobby() {
        for (PlayerExt member : getPlayers()) {
            if (member.getGame() != this) continue;
            Player player = member.player();
            if (player != null && player.isOnline()) {
                TurtleSoupRoom.teleportReturn(this, player, joinLocations.get(player.getUniqueId()));
            }
        }
    }

    /**
     * One shared public voice group for the whole waiting/running room, using MGC's
     * VoiceGroupUtil. It is a graceful no-op when Simple Voice Chat is unavailable;
     * the group is re-created whenever the online member set changes and removed on cleanup.
     */
    private void syncVoiceGroup() {
        List<PlayerExt> online = new ArrayList<>();
        Set<UUID> ids = new HashSet<>();
        for (PlayerExt member : getPlayers()) {
            if (member.getGame() != this) continue;
            Player player = member.player();
            if (player == null || !player.isOnline()) continue;
            online.add(member);
            ids.add(member.getUniqueId());
        }
        if (ids.equals(commonVoiceMembers)) return;
        removeVoiceGroup();
        if (online.isEmpty()) return;
        String roomName = getGameRoom() != null && getGameRoom().getRoomName() != null
                ? getGameRoom().getRoomName() : "default";
        try {
            commonVoiceGroupId = VoiceGroupUtil.createGroup("TurtleSoup-" + roomName + "-公共", online).orElse(null);
        } catch (RuntimeException ex) {
            commonVoiceGroupId = null;
            TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
            if (plugin != null) plugin.getLogger().warning("创建公共语音组失败: " + ex.getMessage());
        }
        commonVoiceMembers.addAll(ids);
    }

    private void removeVoiceGroup() {
        if (commonVoiceGroupId != null) {
            try {
                VoiceGroupUtil.removeGroup(commonVoiceGroupId);
            } catch (RuntimeException ex) {
                TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
                if (plugin != null) plugin.getLogger().warning("清理公共语音组失败: " + ex.getMessage());
            }
            commonVoiceGroupId = null;
        }
        commonVoiceMembers.clear();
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
            player.sender().success("已在剩余容量内中途加入。你的本局计数从零开始，难度和截止时间不会重抽/重置。");
        } else {
            player.sender().success("已重连回原席位，计数与截止时间保持不变。");
        }
        if (status == RoundSession.JoinStatus.NEW) rememberJoinLocation(player.player());
        else joinLocations.putIfAbsent(player.getUniqueId(), player.player().getLocation());
        TurtleSoupRoom.teleportWait(this, player.player());
        syncVoiceGroup();
        plugin.ui().onJoinedRound(this, player);
        return true;
    }

    private void recordJoinOrder(UUID playerId) {
        if (playerId != null) joinOrder.putIfAbsent(playerId, ++joinCounter);
    }

    /** If the earliest joined member is in a party, that party's leader is the host. */
    private UUID effectiveHost(UUID candidateId) {
        if (candidateId == null) return null;
        for (PlayerExt member : getPlayers()) {
            if (member.getGame() != this || !member.getUniqueId().equals(candidateId)) continue;
            if (member.isInParty()) {
                var party = member.getParty();
                if (party != null && party.getLeader() != null
                        && party.getLeader().getGame() == this
                        && participantIds().contains(party.getLeader().getUniqueId())) {
                    return party.getLeader().getUniqueId();
                }
            }
        }
        return candidateId;
    }

    private void ensureHost(UUID candidateId) {
        if (hostId == null && candidateId != null) hostId = effectiveHost(candidateId);
    }

    private void promoteHostIfNeeded() {
        Set<UUID> ids = new HashSet<>(participantIds());
        if (hostId != null && ids.contains(hostId)) return;
        hostId = null;
        UUID earliest = null;
        long best = Long.MAX_VALUE;
        for (PlayerExt member : getPlayers()) {
            if (member.getGame() != this) continue;
            Long seq = joinOrder.get(member.getUniqueId());
            if (seq != null && seq < best) {
                best = seq;
                earliest = member.getUniqueId();
            }
        }
        if (earliest != null) hostId = effectiveHost(earliest);
    }

    public UUID hostId() {
        return hostId;
    }

    /** Captured by a PlayerCommandPreprocessEvent listener right before MGC's /mgc start runs. */
    public void recordStartRequester(UUID playerId) {
        if (getState() == GameState.WAITING) pendingStartRequester = playerId;
    }

    /** Waiting-room side of MGC's onPlayerJoin (the member is already in getPlayers()). */
    void onWaitingJoin(PlayerExt player) {
        if (getState() != GameState.WAITING || player == null || player.getGame() != this) return;
        recordJoinOrder(player.getUniqueId());
        ensureHost(player.getUniqueId());
        rememberJoinLocation(player.player());
        TurtleSoupRoom.teleportWait(this, player.player());
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (selectionOpen) {
            if (plugin != null) plugin.ui().openVote(this, player.player());
            onWaitingChanged();
        } else {
            player.sender().info("等待队长或最先加入房间的玩家输入 /mgc start 后，所有人再选择难度。");
        }
        syncVoiceGroup();
    }

    void onWaitingParty(List<PlayerExt> newPlayers) {
        if (getState() != GameState.WAITING || newPlayers == null || newPlayers.isEmpty()) return;
        List<PlayerExt> accepted = new ArrayList<>();
        for (PlayerExt player : newPlayers) {
            if (player == null || player.getGame() != this) continue;
            accepted.add(player);
            recordJoinOrder(player.getUniqueId());
        }
        if (hostId == null && !accepted.isEmpty()) {
            UUID candidate = accepted.get(0).getUniqueId();
            for (PlayerExt player : accepted) {
                if (player.isPartyLeader()) {
                    candidate = player.getUniqueId();
                    break;
                }
            }
            ensureHost(candidate);
        }
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        for (PlayerExt player : accepted) {
            rememberJoinLocation(player.player());
            TurtleSoupRoom.teleportWait(this, player.player());
            if (selectionOpen && plugin != null) plugin.ui().openVote(this, player.player());
        }
        if (!selectionOpen) {
            for (PlayerExt player : accepted) {
                player.sender().info("等待队长或最先加入房间的玩家输入 /mgc start 后，所有人再选择难度。");
            }
        }
        syncVoiceGroup();
        if (selectionOpen) onWaitingChanged();
    }

    void onWaitingLeave(PlayerExt player) {
        if (player == null) return;
        UUID playerId = player.getUniqueId();
        vote.remove(playerId);
        joinOrder.remove(playerId);
        promoteHostIfNeeded();
        if (getState() == GameState.WAITING) {
            if (player.player() != null && player.player().isOnline()) {
                TurtleSoupRoom.teleportReturn(this, player.player(), joinLocations.remove(playerId));
            }
            syncVoiceGroup();
            if (selectionOpen) onWaitingChanged();
        } else {
            joinLocations.remove(playerId);
        }
    }

    void onWaitingChanged() {
        if (getState() != GameState.WAITING || !initialised) return;
        List<UUID> ids = participantIds();
        vote.retainAll(ids);
        cancelCountdown();
        if (!selectionOpen || ids.isEmpty()) return;
        int voted = (int) ids.stream().filter(vote::hasVoted).count();
        if (vote.allVoted(ids)) {
            TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
            if (plugin == null || plugin.ruleBooks().current().isEmpty()) {
                broadcastVoteStatus("已选择 " + voted + "/" + ids.size()
                        + "，但管理员尚未上传规则书，暂时不会开始。上传后将自动继续倒计时。");
                return;
            }
            scheduleCountdown();
            broadcastVoteStatus("全员已选择难度（" + voted + "/" + ids.size() + "），"
                    + (VOTE_COUNTDOWN_TICKS / 20) + " 秒后开始。");
        } else {
            broadcastVoteStatus("难度选择中：已选择 " + voted + "/" + ids.size() + "（普通 "
                    + vote.count(Difficulty.NORMAL) + " / 困难 " + vote.count(Difficulty.HARD)
                    + " / 专家 " + vote.count(Difficulty.EXPERT) + "）。所有人选择后 5 秒自动开始。");
        }
    }

    boolean castVote(PlayerExt player, Difficulty difficulty) {
        if (getState() != GameState.WAITING || !initialised || player == null
                || player.getGame() != this || difficulty == null) return false;
        if (!participantIds().contains(player.getUniqueId())) return false;
        if (!selectionOpen) {
            player.sender().warn("尚未开始难度选择：请等待队长或最先加入的玩家输入 /mgc start。");
            return false;
        }
        vote.vote(player.getUniqueId(), difficulty);
        player.sender().success("已选择难度：" + difficulty.label() + "。");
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
            if (!selectionOpen) return;
            List<UUID> ids = participantIds();
            if (ids.isEmpty() || !vote.allVoted(ids) || !isCurrentRegisteredInstance()) return;
            if (plugin.ruleBooks().current().isEmpty() || snapshot == null) return;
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
                            "全员已选择难度，倒计时 " + seconds + " 秒"));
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

    /**
     * {@code /mgc start} gate: the party leader or earliest room member opens the
     * difficulty phase; after that every participant chooses a difficulty and the
     * all-voted five-second countdown asks MGC to start. We never call onGameStart directly.
     */
    public boolean tryStartFromWait() {
        if (getState() != GameState.WAITING || !initialised || !isCurrentRegisteredInstance()) return false;
        List<UUID> ids = participantIds();
        if (ids.isEmpty()) {
            sender.warn("房间内没有玩家，无法开始。");
            return false;
        }
        UUID requester = pendingStartRequester;
        pendingStartRequester = null;
        if (selectionOpen) {
            sender.info("难度选择已经开始，请等待全员选择后自动开局。");
            return false;
        }
        promoteHostIfNeeded();
        if (requester != null && hostId != null && !hostId.equals(requester)) {
            sender.warn("只有队长或最先加入房间的玩家可以输入 /mgc start 发起难度选择。");
            return false;
        }
        selectionOpen = true;
        vote.clear();
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin != null) {
            for (PlayerExt member : getPlayers()) {
                if (member.getGame() == this) plugin.ui().openVote(this, member.player());
            }
        }
        sender.info("开始难度选择：请所有参与者选择难度；全员选择后 5 秒自动开始。");
        onWaitingChanged();
        return true;
    }

    private void broadcastVoteStatus(String text) {
        if (getState() == GameState.WAITING) sender.info(text);
    }

    /** Admin rule-book upload refreshes waiting-room status without changing any locked round. */
    public void refreshWaitingStatus() {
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
        long cooldown = guessAssistEnabled() ? RoundSession.ACTION_COOLDOWN_MILLIS : 0L;
        Submission submission = round.submitQuestion(player.getUniqueId(), player.getName(), leaf, number,
                ingredientId, System.currentTimeMillis(), cooldown);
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
        long cooldown = guessAssistEnabled() ? RoundSession.ACTION_COOLDOWN_MILLIS : 0L;
        Submission submission = round.submitGuess(player.getUniqueId(), player.getName(), guessedItemId,
                System.currentTimeMillis(), cooldown);
        handleSubmission(player, submission);
        return submission;
    }

    /** Toggle for the shared 5s question/guess cooldown and compact guess feedback (admin command). */
    public boolean guessAssistEnabled() {
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        return plugin != null && plugin.gameSettings().guessAssistEnabled();
    }

    public long actionCooldownRemaining(Player player, long nowMillis) {
        if (!guessAssistEnabled() || player == null || round == null) return 0L;
        return round.actionCooldownRemaining(player.getUniqueId(), nowMillis);
    }

    /** Apply the shared cooldown group to both the question and guess quick items. */
    private void applyActionItemCooldown(Player player) {
        if (player == null || !player.isOnline()) return;
        int ticks = (int) Math.max(1L, (RoundSession.ACTION_COOLDOWN_MILLIS + 49L) / 50L);
        ItemStack question = player.getInventory().getItem(0);
        ItemStack guess = player.getInventory().getItem(1);
        if (question != null && !question.getType().isAir()) player.setCooldown(question, ticks);
        if (guess != null && !guess.getType().isAir()) player.setCooldown(guess, ticks);
    }

    public void clearActionItemCooldown(Player player) {
        if (player == null || !player.isOnline()) return;
        ItemStack question = player.getInventory().getItem(0);
        ItemStack guess = player.getInventory().getItem(1);
        if (question != null && !question.getType().isAir()) player.setCooldown(question, 0);
        if (guess != null && !guess.getType().isAir()) player.setCooldown(guess, 0);
    }

    /** Admin turned the feature off: clear any already-visible item cooldown overlays too. */
    public void clearActionCooldownOverlaysForMembers() {
        for (PlayerExt member : getPlayers()) {
            if (member.getGame() == this && member.player().isOnline()) {
                clearActionItemCooldown(member.player());
            }
        }
    }

    /** Show a short ActionBar notice and keep the timer loop from overwriting it. */
    public void showActionBar(Player player, String text, long durationMillis) {
        if (player == null || !player.isOnline()) return;
        long until = System.currentTimeMillis() + Math.max(1L, durationMillis);
        actionBarNotices.put(player.getUniqueId(), new ActionBarNotice(text, until));
        player.sendActionBar(net.kyori.adventure.text.Component.text(text));
    }

    private void handleSubmission(Player player, Submission submission) {
        if (submission == null) return;
        if (submission.status() == Submission.Status.TIMED_OUT) {
            handleSettlement(submission.settlement());
            return;
        }
        if (submission.status() == Submission.Status.COOLDOWN) {
            long remaining = round == null ? 0L : round.actionCooldownRemaining(player.getUniqueId(), System.currentTimeMillis());
            showActionBar(player, String.format("冷却中，还需 %.1f 秒", remaining / 1000.0), 1_500L);
            return;
        }
        if (submission.status() == Submission.Status.ALREADY_ASKED) {
            showActionBar(player, "这个问题已经被回答过了", 2_500L);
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
        if (guessAssistEnabled()) applyActionItemCooldown(player);
        var action = submission.action();
        String answer = action.answer().chinese();
        sender.info("<white>#" + action.sequence() + " " + action.playerName() + "："
                + action.content() + " <gray>→</gray> <yellow>" + answer + "</yellow>");
        if (action.kind() == io.mczju.turtlesoup.round.ActionEntry.ActionKind.QUESTION) {
            TurtleSoupDataService.recordQuestion(action.playerId(), action.context());
            playQuestionAnswerSounds(action.answer());
        } else {
            TurtleSoupDataService.recordGuess(action.playerId(), action.context());
            if (!action.correct()) playWrongGuessSounds();
            if (guessAssistEnabled()) {
                // Keep the guess shortcut experience, but always broadcast the guess in chat too.
                player.closeInventory();
                showActionBar(player, "猜测结果：" + action.content() + " → " + action.answer().chinese(), 2_500L);
            }
        }
        if (submission.settlement() != null) {
            handleSettlement(submission.settlement());
        }
    }

    private List<UUID> onlineSeatIds(RoundSession session) {
        List<UUID> ids = new ArrayList<>();
        if (session == null) return ids;
        for (var seat : session.seatsView()) {
            if (!seat.online()) continue;
            Player player = Bukkit.getPlayer(seat.playerId());
            if (player != null && player.isOnline()) ids.add(seat.playerId());
        }
        return ids;
    }

    private void playToUuids(Collection<UUID> playerIds, Sound sound, float pitch) {
        for (UUID id : playerIds) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) continue;
            player.playSound(player.getLocation(), sound, 1.0F, pitch);
        }
    }

    /** Delayed round-bound sound: do not leak it to the lobby if the round has ended. */
    private void scheduleRoundSound(RoundSession expected, Collection<UUID> playerIds,
                                    long delayTicks, Sound sound, float pitch) {
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin == null) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (round != expected || !expected.isRunning()) return;
            playToUuids(playerIds, sound, pitch);
        }, delayTicks);
    }

    private static float notePitch(int noteIndex) {
        return (float) Math.pow(2.0, (noteIndex - 12) / 12.0);
    }

    private void playQuestionAnswerSounds(io.mczju.turtlesoup.knowledge.AnswerEvaluator.Answer answer) {
        RoundSession session = round;
        if (session == null || !session.isRunning()) return;
        List<UUID> ids = onlineSeatIds(session);
        if (ids.isEmpty()) return;
        if (answer == io.mczju.turtlesoup.knowledge.AnswerEvaluator.Answer.YES) {
            playToUuids(ids, Sound.ENTITY_ARROW_HIT_PLAYER, 1.0F);
            playToUuids(ids, Sound.ENTITY_VILLAGER_YES, 1.0F);
        } else if (answer == io.mczju.turtlesoup.knowledge.AnswerEvaluator.Answer.NO) {
            playToUuids(ids, Sound.ENTITY_VILLAGER_NO, 1.0F);
            playToUuids(ids, Sound.BLOCK_NOTE_BLOCK_DIDGERIDOO, 1.0F);
            scheduleRoundSound(session, ids, 2L, Sound.BLOCK_NOTE_BLOCK_DIDGERIDOO, 1.0F);
        }
    }

    private void playWrongGuessSounds() {
        RoundSession session = round;
        if (session == null || !session.isRunning()) return;
        List<UUID> ids = onlineSeatIds(session);
        if (ids.isEmpty()) return;
        for (int i = 0; i < WRONG_GUESS_TRUMPET_NOTES.length; i++) {
            long delay = i * 10L;
            float pitch = notePitch(WRONG_GUESS_TRUMPET_NOTES[i]);
            if (delay == 0L) playToUuids(ids, Sound.BLOCK_NOTE_BLOCK_TRUMPET, pitch);
            else scheduleRoundSound(session, ids, delay, Sound.BLOCK_NOTE_BLOCK_TRUMPET, pitch);
        }
    }

    /** One-second delay: winner title + pling melody; gaps stay 2 ticks through note 11, then slow from note 12. */
    private void scheduleVictoryCeremony(TurtleSoupPlugin plugin, List<UUID> audience,
                                         RoundSettlement settlement) {
        String winnerName = settlement.results().stream()
                .filter(result -> result.outcome() == PlayerResult.Outcome.WIN)
                .map(PlayerResult::nameSnapshot).findFirst().orElse("未知玩家");
        String secret = snapshot.zhName(settlement.secretItemId()) + "（" + settlement.secretItemId() + "）";
        long at = 20L;
        for (int i = 0; i < VICTORY_GUITAR_NOTES.length; i++) {
            final int note = VICTORY_GUITAR_NOTES[i];
            final boolean first = i == 0;
            long when = at;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!plugin.isEnabled()) return;
                if (first) {
                    for (UUID id : audience) {
                        Player player = Bukkit.getPlayer(id);
                        if (player == null || !player.isOnline()) continue;
                        player.showTitle(net.kyori.adventure.title.Title.title(
                                net.kyori.adventure.text.Component.text("获胜者：" + winnerName),
                                net.kyori.adventure.text.Component.text("答案是 " + secret)));
                    }
                }
                playToUuids(audience, Sound.BLOCK_NOTE_BLOCK_PLING, notePitch(note));
            }, when);
            // First 11 gaps are 2 ticks; from the 12th note (index 11) on, every two
            // notes add one tick: 3,3,4,4,5,5... (ritardando starts at note 12).
            at += i < 11 ? 2L : 3L + ((i - 11) / 2);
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
            actionBarNotices.entrySet().removeIf(entry -> entry.getValue().untilMillis() <= now);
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
                ActionBarNotice notice = actionBarNotices.get(member.getUniqueId());
                String text = notice != null ? notice.text()
                        : "剩余 " + time + " ｜ 已提问 " + seat.questions() + " ｜ 已猜测 " + seat.guesses();
                member.player().sendActionBar(net.kyori.adventure.text.Component.text(text));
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
        List<UUID> audience = onlineSeatIds(round);
        String secret = snapshot.zhName(settlement.secretItemId()) + "（" + settlement.secretItemId() + "）";
        if (settlement.reason() == RoundSettlement.Reason.CORRECT_GUESS) {
            sender.success("猜中了！答案就是 <gold>" + secret + "</gold>。");
            playToUuids(audience, Sound.ENTITY_PLAYER_LEVELUP, 1.0F);
        } else {
            sender.warn("时间到！谜底是 <gold>" + secret + "</gold>。没有胜者，所有仍持有席位的玩家判负。");
        }
        for (PlayerResult result : settlement.results()) {
            reportResult(result);
        }
        TurtleSoupPlugin plugin = TurtleSoupPlugin.getInstance();
        if (plugin != null) plugin.ui().onRoundEnded(this);
        MCZJUGameCore.getGameManager().endGame(this);
        if (plugin != null && settlement.reason() == RoundSettlement.Reason.CORRECT_GUESS) {
            scheduleVictoryCeremony(plugin, audience, settlement);
        }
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
                actionBarNotices.remove(playerId);
                sender.info("<yellow>" + player.getName() + "</yellow> 断线：保留席位、计数与截止时间，不记负。");
                plugin.ui().onDisconnected(this, playerId);
                syncVoiceGroup();
            }
            return;
        }
        if (reason == PlayerQuitReason.COMMAND_QUIT) {
            LeaveResult result = current.voluntaryLeave(playerId, System.currentTimeMillis());
            switch (result.status()) {
                case APPLIED -> {
                    reportResult(result.loss());
                    actionBarNotices.remove(playerId);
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
            syncVoiceGroup();
            if (player.player() != null && player.player().isOnline()) {
                TurtleSoupRoom.teleportReturn(this, player.player(), joinLocations.remove(playerId));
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
