package io.mczju.turtlesoup.round;

import com.google.gson.JsonObject;
import io.mczju.turtlesoup.knowledge.AnswerEvaluator;
import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Main-thread-confined authoritative state for one running round.
 *
 * <p>There are no turns or queues: each submit call is one acceptance step.
 * A correct guess changes the session to SETTLED inside that same call, so no
 * later submit can record or settle a second winner. Offline seats remain in
 * {@link #seats} until a voluntary leave or settlement.</p>
 */
public final class RoundSession {
    public static final int MAX_SEATS = 20;
    public static final long ACTION_COOLDOWN_MILLIS = 5_000L;

    private final long roundId;
    private final KnowledgeSnapshot snapshot;
    private final Difficulty difficulty;
    private final String secretItemId;
    private final long startedAtMillis;
    private final long deadlineMillis;
    private final int durationMinutes;

    private final Map<UUID, Seat> seats = new LinkedHashMap<>();
    private final Set<UUID> leftPlayers = new LinkedHashSet<>();
    private final List<ActionEntry> history = new ArrayList<>();
    private final Set<String> askedQuestions = new HashSet<>();
    private final Map<UUID, Long> actionCooldownUntil = new HashMap<>();
    private long nextSequence = 1;
    private RoundState state = RoundState.RUNNING;
    private RoundSettlement settlement;

    public RoundSession(long roundId, KnowledgeSnapshot snapshot, Difficulty difficulty,
                        String secretItemId, long startedAtMillis, int durationMinutes) {
        if (snapshot == null || difficulty == null || secretItemId == null) {
            throw new IllegalArgumentException("round dependencies must not be null");
        }
        if (!snapshot.hasItem(secretItemId)) {
            throw new IllegalArgumentException("secret is outside the survival pool: " + secretItemId);
        }
        if (!difficulty.name().equals(snapshot.difficulty(secretItemId))) {
            throw new IllegalArgumentException("secret does not belong to the selected difficulty pool");
        }
        if (durationMinutes < 5 || durationMinutes > 20) {
            throw new IllegalArgumentException("durationMinutes must be 5..20");
        }
        this.roundId = roundId;
        this.snapshot = snapshot;
        this.difficulty = difficulty;
        this.secretItemId = secretItemId;
        this.startedAtMillis = startedAtMillis;
        this.durationMinutes = durationMinutes;
        this.deadlineMillis = Math.addExact(startedAtMillis, durationMinutes * 60_000L);
    }

    public long roundId() { return roundId; }
    public KnowledgeSnapshot snapshot() { return snapshot; }
    public Difficulty difficulty() { return difficulty; }
    public String secretItemId() { return secretItemId; }
    public long startedAtMillis() { return startedAtMillis; }
    public long deadlineMillis() { return deadlineMillis; }
    public int durationMinutes() { return durationMinutes; }
    public RoundState state() { return state; }
    public boolean isRunning() { return state == RoundState.RUNNING; }
    public boolean isSettled() { return state == RoundState.SETTLED; }
    public Optional<RoundSettlement> settlement() { return Optional.ofNullable(settlement); }
    public int seatCount() { return seats.size(); }
    public int onlineSeatCount() { return (int) seats.values().stream().filter(Seat::online).count(); }
    public Set<UUID> leftPlayers() { return Collections.unmodifiableSet(leftPlayers); }
    public List<ActionEntry> history() { return Collections.unmodifiableList(history); }
    public List<ActionEntry> historyPage(int offset, int limit) {
        if (offset < 0 || limit < 1) return List.of();
        if (offset >= history.size()) return List.of();
        return List.copyOf(history.subList(offset, Math.min(history.size(), offset + limit)));
    }
    public List<Seat.SeatView> seatsView() {
        return seats.values().stream().map(Seat::view).toList();
    }
    public Optional<Seat.SeatView> seat(UUID playerId) {
        Seat seat = seats.get(playerId);
        return seat == null ? Optional.empty() : Optional.of(seat.view());
    }
    public Optional<Seat.SeatView> seatByName(String name) {
        if (name == null) return Optional.empty();
        return seats.values().stream().filter(s -> s.name().equals(name)).findFirst().map(Seat::view);
    }

    /** State label for history pages; reads only round-owned snapshots, never online player objects. */
    public String statusLabel(UUID playerId) {
        if (leftPlayers.contains(playerId)) return "已离开";
        Seat seat = seats.get(playerId);
        if (seat == null) return "已离开";
        return seat.online() ? "在线" : "已离线（席位保留）";
    }

    /**
     * MGC invokes the same mid-join hook for a brand-new or auto-reconnected member.
     * A left player is never allowed to re-enter this round.
     */
    public JoinStatus joinOrReconnect(UUID playerId, String name) {
        if (state != RoundState.RUNNING || playerId == null) return JoinStatus.REJECTED;
        if (leftPlayers.contains(playerId)) return JoinStatus.REJECTED;
        Seat existing = seats.get(playerId);
        if (existing != null) {
            if (existing.online()) return JoinStatus.REJECTED;
            existing.setOnline(true);
            existing.rename(name);
            return JoinStatus.RECONNECTED;
        }
        if (seats.size() >= MAX_SEATS) return JoinStatus.REJECTED;
        seats.put(playerId, new Seat(playerId, name, true));
        return JoinStatus.NEW;
    }

    /**
     * Revert a just-accepted admission if the host could not finish installation
     * of the loadout before returning to MGC. No loss, history, or left flag is made.
     */
    public void rollbackAdmission(UUID playerId, JoinStatus status) {
        if (status == JoinStatus.NEW) {
            Seat seat = seats.get(playerId);
            if (seat != null && seat.questions() == 0 && seat.guesses() == 0) seats.remove(playerId);
        } else if (status == JoinStatus.RECONNECTED) {
            Seat seat = seats.get(playerId);
            if (seat != null) seat.setOnline(false);
        }
    }

    /** A network disconnect retains the seat, its counters and capacity until the deadline. */
    public boolean disconnect(UUID playerId) {
        if (state != RoundState.RUNNING) return false;
        Seat seat = seats.get(playerId);
        if (seat == null) return false;
        seat.setOnline(false);
        return true;
    }

    /**
     * Voluntary leave (command or quick-item confirmation) is an immediate loss.
     * The loss uses the pre-removal seat count for its context bucket.
     */
    public LeaveResult voluntaryLeave(UUID playerId, long nowMillis) {
        Optional<RoundSettlement> timeout = expireIfDue(nowMillis);
        if (timeout.isPresent()) {
            return new LeaveResult(LeaveResult.Status.SETTLED_BY_TIMEOUT, null, timeout.get(), false);
        }
        if (state != RoundState.RUNNING) {
            return new LeaveResult(LeaveResult.Status.ROUND_OVER, null, null, false);
        }
        Seat seat = seats.get(playerId);
        if (seat == null) {
            return new LeaveResult(LeaveResult.Status.NOT_SEATED, null, null, false);
        }
        PlayerContext context = PlayerContext.ofSeatCount(seats.size());
        PlayerResult loss = new PlayerResult(playerId, seat.name(), PlayerResult.Outcome.LOSS, context);
        seats.remove(playerId);
        leftPlayers.add(playerId);
        actionCooldownUntil.remove(playerId);
        if (seats.isEmpty()) {
            state = RoundState.EMPTY;
            return new LeaveResult(LeaveResult.Status.APPLIED, loss, null, true);
        }
        return new LeaveResult(LeaveResult.Status.APPLIED, loss, null, false);
    }

    /** Abort/cancel paths never manufacture results for unsettled seats. */
    public boolean abort() {
        if (state != RoundState.RUNNING) return false;
        state = RoundState.ABORTED;
        return true;
    }

    /** Single authoritative deadline check; call before every submission and by the task. */
    public Optional<RoundSettlement> expireIfDue(long nowMillis) {
        if (state != RoundState.RUNNING) return Optional.empty();
        if (seats.isEmpty()) return Optional.empty();
        if (nowMillis < deadlineMillis) return Optional.empty();
        return Optional.of(settleTimeout(nowMillis));
    }

    public Submission submitQuestion(UUID playerId, String name, JsonObject leaf, Integer number,
                                     String ingredientId, long nowMillis) {
        return submitQuestion(playerId, name, leaf, number, ingredientId, nowMillis, ACTION_COOLDOWN_MILLIS);
    }

    public Submission submitQuestion(UUID playerId, String name, JsonObject leaf, Integer number,
                                     String ingredientId, long nowMillis, long cooldownMillis) {
        Optional<RoundSettlement> timeout = expireIfDue(nowMillis);
        if (timeout.isPresent()) {
            return new Submission(Submission.Status.TIMED_OUT, null, timeout.get(), timeout.get().context());
        }
        if (state != RoundState.RUNNING) return new Submission(Submission.Status.ROUND_OVER, null, null, null);
        Seat seat = seats.get(playerId);
        if (seat == null) return new Submission(Submission.Status.NOT_SEATED, null, null, null);
        if (!seat.online()) return new Submission(Submission.Status.OFFLINE, null, null, null);
        if (cooldownMillis > 0) {
            Long allowedAt = actionCooldownUntil.get(playerId);
            if (allowedAt != null && nowMillis < allowedAt) {
                return new Submission(Submission.Status.COOLDOWN, null, null, null);
            }
        }
        if (name != null && !name.isBlank()) seat.rename(name);
        if (leaf == null) return new Submission(Submission.Status.INVALID_QUESTION, null, null, null);
        AnswerEvaluator.Answer answer;
        String content;
        try {
            answer = AnswerEvaluator.evaluate(snapshot, secretItemId, leaf, number, ingredientId);
            content = AnswerEvaluator.renderQuestion(snapshot, leaf, number, ingredientId);
        } catch (IllegalArgumentException ex) {
            return new Submission(Submission.Status.INVALID_QUESTION, null, null, null);
        }
        String questionKey = content.trim();
        if (askedQuestions.contains(questionKey)) {
            return new Submission(Submission.Status.ALREADY_ASKED, null, null, null);
        }
        PlayerContext context = PlayerContext.ofSeatCount(seats.size());
        seat.incrementQuestions();
        String iconItemId = leaf.has("icon") && leaf.get("icon").isJsonPrimitive()
                ? leaf.get("icon").getAsString() : "minecraft:compass";
        ActionEntry entry = new ActionEntry(nextSequence++, playerId, seat.name(), nowMillis,
                ActionEntry.ActionKind.QUESTION, content, answer, false, context, iconItemId);
        history.add(entry);
        askedQuestions.add(questionKey);
        if (cooldownMillis > 0) {
            actionCooldownUntil.put(playerId, Math.addExact(nowMillis, cooldownMillis));
        }
        return new Submission(Submission.Status.ACCEPTED, entry, null, context);
    }

    public Submission submitGuess(UUID playerId, String name, String guessedItemId, long nowMillis) {
        return submitGuess(playerId, name, guessedItemId, nowMillis, ACTION_COOLDOWN_MILLIS);
    }

    public Submission submitGuess(UUID playerId, String name, String guessedItemId, long nowMillis,
                                  long cooldownMillis) {
        Optional<RoundSettlement> timeout = expireIfDue(nowMillis);
        if (timeout.isPresent()) {
            return new Submission(Submission.Status.TIMED_OUT, null, timeout.get(), timeout.get().context());
        }
        if (state != RoundState.RUNNING) return new Submission(Submission.Status.ROUND_OVER, null, null, null);
        Seat seat = seats.get(playerId);
        if (seat == null) return new Submission(Submission.Status.NOT_SEATED, null, null, null);
        if (!seat.online()) return new Submission(Submission.Status.OFFLINE, null, null, null);
        if (cooldownMillis > 0) {
            Long allowedAt = actionCooldownUntil.get(playerId);
            if (allowedAt != null && nowMillis < allowedAt) {
                return new Submission(Submission.Status.COOLDOWN, null, null, null);
            }
        }
        if (guessedItemId == null || !snapshot.hasItem(guessedItemId)) {
            return new Submission(Submission.Status.INVALID_ITEM, null, null, null);
        }
        PlayerContext context = PlayerContext.ofSeatCount(seats.size());
        seat.incrementGuesses();
        if (cooldownMillis > 0) {
            actionCooldownUntil.put(playerId, Math.addExact(nowMillis, cooldownMillis));
        }
        boolean correct = secretItemId.equals(guessedItemId);
        ActionEntry entry = new ActionEntry(nextSequence++, playerId, seat.name(), nowMillis,
                ActionEntry.ActionKind.GUESS, "猜 " + snapshot.zhName(guessedItemId),
                correct ? AnswerEvaluator.Answer.YES : AnswerEvaluator.Answer.NO, correct, context,
                guessedItemId);
        history.add(entry);
        RoundSettlement result = correct ? settleCorrectGuess(playerId, nowMillis) : null;
        return new Submission(Submission.Status.ACCEPTED, entry, result, context);
    }

    /** Remaining per-seat action cooldown (question and guess share it); zero means ready. */
    public long actionCooldownRemaining(UUID playerId, long nowMillis) {
        Long allowedAt = actionCooldownUntil.get(playerId);
        if (allowedAt == null) return 0L;
        return Math.max(0L, allowedAt - nowMillis);
    }

    private RoundSettlement settleCorrectGuess(UUID winnerId, long nowMillis) {
        List<PlayerResult> results = new ArrayList<>();
        int count = seats.size();
        PlayerContext context = PlayerContext.ofSeatCount(count);
        for (Seat seat : seats.values()) {
            results.add(new PlayerResult(seat.playerId(), seat.name(),
                    seat.playerId().equals(winnerId) ? PlayerResult.Outcome.WIN : PlayerResult.Outcome.LOSS,
                    context));
        }
        settlement = new RoundSettlement(roundId, RoundSettlement.Reason.CORRECT_GUESS, winnerId,
                secretItemId, nowMillis, count, context, results);
        state = RoundState.SETTLED;
        return settlement;
    }

    private RoundSettlement settleTimeout(long nowMillis) {
        List<PlayerResult> results = new ArrayList<>();
        int count = seats.size();
        PlayerContext context = PlayerContext.ofSeatCount(count);
        for (Seat seat : seats.values()) {
            results.add(new PlayerResult(seat.playerId(), seat.name(), PlayerResult.Outcome.LOSS, context));
        }
        settlement = new RoundSettlement(roundId, RoundSettlement.Reason.TIMEOUT, null,
                secretItemId, nowMillis, count, context, results);
        state = RoundState.SETTLED;
        return settlement;
    }

    private static String sanitizeName(String name) {
        return name == null || name.isBlank() ? "未知玩家" : name;
    }

    public enum RoundState { RUNNING, SETTLED, EMPTY, ABORTED }

    public enum JoinStatus { NEW, RECONNECTED, REJECTED }
}
