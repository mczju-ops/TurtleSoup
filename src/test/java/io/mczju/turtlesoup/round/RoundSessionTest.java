package io.mczju.turtlesoup.round;

import com.google.gson.JsonObject;
import io.mczju.turtlesoup.knowledge.AnswerEvaluator;
import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoundSessionTest {
    private static KnowledgeSnapshot snapshot;
    private static final long START = 1_000_000L;
    private static final long DEADLINE = START + 5 * 60_000L;

    @BeforeAll
    static void loadSnapshot() {
        snapshot = KnowledgeSnapshot.loadBundled();
    }

    private RoundSession session(String secret) {
        return new RoundSession(42L, snapshot, Difficulty.valueOf(snapshot.difficulty(secret)), secret, START, 5);
    }

    private JsonObject leaf(String key) {
        JsonObject leaf = snapshot.leafByKey(key);
        assertNotNull(leaf, key);
        return leaf;
    }

    @Test
    void questionsAndGuessesAreSerialAndFirstCorrectGuessLocksOneWinner() {
        RoundSession round = session("minecraft:dirt");
        UUID alice = UUID.randomUUID(), bob = UUID.randomUUID();
        assertEquals(RoundSession.JoinStatus.NEW, round.joinOrReconnect(alice, "Alice"));
        assertEquals(RoundSession.JoinStatus.NEW, round.joinOrReconnect(bob, "Bob"));

        Submission q1 = round.submitQuestion(alice, "Alice", leaf("feature.stackable"), null, null, START + 1);
        Submission q2 = round.submitQuestion(alice, "Alice", leaf("feature.stackable"), null, null, START + 1);
        Submission wrong = round.submitGuess(bob, "Bob", "minecraft:stone", START + 2);
        Submission win = round.submitGuess(bob, "Bob", "minecraft:dirt", START + 2);
        Submission late = round.submitGuess(alice, "Alice", "minecraft:dirt", START + 2);

        assertEquals(Submission.Status.ACCEPTED, q1.status());
        assertEquals(AnswerEvaluator.Answer.YES, q1.action().answer());
        assertEquals(1L, q1.action().sequence());
        assertEquals(2L, q2.action().sequence());
        assertEquals(AnswerEvaluator.Answer.NO, wrong.action().answer());
        assertEquals(3L, wrong.action().sequence());
        assertEquals(Submission.Status.ACCEPTED, win.status());
        assertTrue(win.action().correct());
        assertEquals(Submission.Status.ROUND_OVER, late.status());
        assertNull(late.action());

        RoundSettlement settlement = win.settlement();
        assertNotNull(settlement);
        assertEquals(42L, settlement.roundId());
        assertEquals(RoundSettlement.Reason.CORRECT_GUESS, settlement.reason());
        assertEquals(bob, settlement.winnerId());
        assertEquals(bob, round.seat(bob).orElseThrow().playerId());
        assertEquals(2, settlement.results().size());
        assertEquals(PlayerResult.Outcome.WIN, settlement.results().stream()
                .filter(r -> r.playerId().equals(bob)).findFirst().orElseThrow().outcome());
        assertEquals(PlayerResult.Outcome.LOSS, settlement.results().stream()
                .filter(r -> r.playerId().equals(alice)).findFirst().orElseThrow().outcome());
        assertEquals(2, round.seat(alice).orElseThrow().questions());
        assertEquals(0, round.seat(alice).orElseThrow().guesses());
        assertEquals(2, round.seat(bob).orElseThrow().guesses());
        assertEquals(4, round.history().size());
        assertEquals(1, round.history().stream().filter(ActionEntry::correct).count());
    }

    @Test
    void seatContextChangesOnlyForSubsequentEventsAndOfflineRetainsCapacity() {
        RoundSession round = session("minecraft:dirt");
        UUID alice = UUID.randomUUID(), bob = UUID.randomUUID();
        round.joinOrReconnect(alice, "Alice");
        Submission single = round.submitQuestion(alice, "Alice", leaf("feature.container"), null, null, START + 10);
        assertEquals(PlayerContext.SINGLE, single.context());
        assertEquals(Submission.Status.ACCEPTED, single.status());

        assertEquals(RoundSession.JoinStatus.NEW, round.joinOrReconnect(bob, "Bob"));
        Submission multi = round.submitGuess(alice, "Alice", "minecraft:stone", START + 20);
        assertEquals(PlayerContext.MULTI, multi.context());
        assertEquals(PlayerContext.SINGLE, single.action().context(), "old events keep their bucket");

        assertTrue(round.disconnect(alice));
        assertEquals(2, round.seatCount());
        assertEquals(1, round.onlineSeatCount());
        Submission afterDisconnect = round.submitGuess(bob, "Bob", "minecraft:stone", START + 30);
        assertEquals(Submission.Status.ACCEPTED, afterDisconnect.status());
        assertEquals(PlayerContext.MULTI, afterDisconnect.context());

        assertEquals(RoundSession.JoinStatus.RECONNECTED, round.joinOrReconnect(alice, "Alice2"));
        assertEquals("Alice2", round.seat(alice).orElseThrow().name());
        assertEquals(1, round.seat(alice).orElseThrow().guesses(), "wrong guess before disconnect keeps its count");
        assertEquals(1, round.seat(alice).orElseThrow().questions());
        assertEquals(PlayerContext.MULTI, round.submitQuestion(bob, "Bob", leaf("action.use"), null, null, START + 40).context());
    }

    @Test
    void deadlineIsCheckedBeforeAcceptanceAndSettlesOfflineSeats() {
        RoundSession round = session("minecraft:dirt");
        UUID alice = UUID.randomUUID(), bob = UUID.randomUUID();
        round.joinOrReconnect(alice, "Alice");
        round.joinOrReconnect(bob, "Bob");
        round.disconnect(bob);

        Submission edge = round.submitQuestion(alice, "Alice", leaf("action.use"), null, null, DEADLINE - 1);
        assertEquals(Submission.Status.ACCEPTED, edge.status());
        Submission past = round.submitQuestion(alice, "Alice", leaf("action.use"), null, null, DEADLINE);
        assertEquals(Submission.Status.TIMED_OUT, past.status());
        assertNotNull(past.settlement());
        assertEquals(RoundSettlement.Reason.TIMEOUT, past.settlement().reason());
        assertNull(past.settlement().winnerId());
        assertEquals(2, past.settlement().results().size());
        assertEquals(Set.of(PlayerResult.Outcome.LOSS),
                new HashSet<>(past.settlement().results().stream().map(PlayerResult::outcome).toList()));
        assertEquals(PlayerContext.MULTI, past.settlement().context());
        assertEquals(1, round.history().size(), "late submission is not recorded");
        assertEquals(Submission.Status.ROUND_OVER,
                round.submitGuess(alice, "Alice", "minecraft:dirt", DEADLINE + 1).status());
        assertTrue(round.expireIfDue(DEADLINE + 10).isEmpty(), "timeout settles once");
        assertEquals(LeaveResult.Status.ROUND_OVER, round.voluntaryLeave(alice, DEADLINE + 2).status());
    }

    @Test
    void allOnlineDisconnectedStillKeepsSeatsUntilOriginalDeadline() {
        RoundSession round = session("minecraft:dirt");
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        round.joinOrReconnect(a, "A");
        round.joinOrReconnect(b, "B");
        round.disconnect(a);
        round.disconnect(b);
        assertEquals(0, round.onlineSeatCount());
        assertEquals(2, round.seatCount());
        assertEquals(Submission.Status.OFFLINE, round.submitGuess(a, "A", "minecraft:dirt", START + 50).status());
        assertTrue(round.expireIfDue(DEADLINE - 1).isEmpty());
        RoundSettlement settlement = round.expireIfDue(DEADLINE).orElseThrow();
        assertEquals(2, settlement.results().size());
        assertEquals(PlayerContext.MULTI, settlement.context());
    }

    @Test
    void voluntaryLeaveUsesPreRemovalCountAndForbidsRejoiningSameRound() {
        RoundSession round = session("minecraft:dirt");
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        round.joinOrReconnect(a, "A");
        round.joinOrReconnect(b, "B");
        round.submitQuestion(a, "A", leaf("action.use"), null, null, START + 5);
        LeaveResult leftA = round.voluntaryLeave(a, START + 6);
        assertEquals(LeaveResult.Status.APPLIED, leftA.status());
        assertEquals(PlayerContext.MULTI, leftA.loss().context());
        assertEquals(1, round.seatCount());
        assertTrue(round.seat(b).isPresent());
        assertEquals(RoundSession.JoinStatus.REJECTED, round.joinOrReconnect(a, "A"));
        assertEquals(LeaveResult.Status.NOT_SEATED, round.voluntaryLeave(a, START + 7).status());
        assertEquals(Submission.Status.NOT_SEATED, round.submitQuestion(a, "A", leaf("action.use"), null, null, START + 7).status());
        assertEquals(1, round.history().size(), "left player's history stays");
        assertEquals("已离开", round.statusLabel(a));

        LeaveResult leftB = round.voluntaryLeave(b, START + 8);
        assertEquals(LeaveResult.Status.APPLIED, leftB.status());
        assertEquals(PlayerContext.SINGLE, leftB.loss().context(), "context uses pre-removal count");
        assertTrue(leftB.endedEmpty());
        assertEquals(RoundSession.RoundState.EMPTY, round.state());
        assertEquals(1, round.history().size(), "leave losses are not public action history rows");
        assertTrue(round.expireIfDue(DEADLINE).isEmpty(), "empty-by-leave never produces timeout losses");
    }

    @Test
    void abortNeverFabricatesResultsAndSessionCannotContinue() {
        RoundSession round = session("minecraft:dirt");
        UUID a = UUID.randomUUID();
        round.joinOrReconnect(a, "A");
        assertTrue(round.abort());
        assertFalse(round.abort());
        assertTrue(round.settlement().isEmpty());
        assertEquals(Submission.Status.ROUND_OVER, round.submitGuess(a, "A", "minecraft:dirt", START + 2).status());
        assertTrue(round.expireIfDue(DEADLINE + 100).isEmpty());
        assertEquals(RoundSession.RoundState.ABORTED, round.state());
    }

    @Test
    void historyStoresSubmitTimeNamesAndServesStatusWithoutOnlineObjects() {
        RoundSession round = session("minecraft:dirt");
        UUID a = UUID.randomUUID();
        round.joinOrReconnect(a, "OldName");
        Submission q = round.submitQuestion(a, "OldName", leaf("action.use"), null, null, START + 1);
        assertEquals("OldName", q.action().playerName());
        round.disconnect(a);
        assertEquals("已离线（席位保留）", round.statusLabel(a));
        assertEquals(RoundSession.JoinStatus.RECONNECTED, round.joinOrReconnect(a, "NewName"));
        assertEquals("OldName", round.history().get(0).playerName());
        assertEquals("NewName", round.submitQuestion(a, "NewName", leaf("action.use"), null, null, START + 2).action().playerName());
        round.voluntaryLeave(a, START + 3);
        assertEquals("已离开", round.statusLabel(a));
        assertEquals(2, round.history().size());
        assertEquals("OldName", round.historyPage(0, 1).get(0).playerName());
    }

    @Test
    void numericAttributeIngredientAndHarvestLeavesResolveDeterministically() {
        RoundSession round = session("minecraft:oak_planks");
        UUID a = UUID.randomUUID();
        round.joinOrReconnect(a, "A");

        JsonObject eq = snapshot.leafCatalog("number.stack.eq");
        Submission num = round.submitQuestion(a, "A", eq, 64, null, START + 1);
        assertEquals(Submission.Status.ACCEPTED, num.status());
        assertEquals(AnswerEvaluator.Answer.YES, num.action().answer());
        assertEquals("它的堆叠上限等于64吗？", num.action().content());
        assertEquals(AnswerEvaluator.Answer.NO,
                round.submitQuestion(a, "A", eq, 63, null, START + 2).action().answer());

        Submission ingredientYes = round.submitQuestion(a, "A", snapshot.leafCatalog("ingredient.crafting"),
                null, "minecraft:oak_log", START + 3);
        assertEquals(AnswerEvaluator.Answer.YES, ingredientYes.action().answer());
        Submission ingredientNo = round.submitQuestion(a, "A", snapshot.leafCatalog("ingredient.crafting"),
                null, "minecraft:dirt", START + 4);
        assertEquals(AnswerEvaluator.Answer.NO, ingredientNo.action().answer());
        assertTrue(ingredientYes.action().content().contains("橡木原木"));

        Submission attr = round.submitQuestion(a, "A", snapshot.leafCatalog("attribute.color.blue"), null, null, START + 5);
        assertEquals(AnswerEvaluator.Answer.UNAVAILABLE, attr.action().answer());
        Submission numberUnavailable = round.submitQuestion(a, "A",
                snapshot.leafCatalog("number.durability.eq"), 10, null, START + 6);
        assertEquals(AnswerEvaluator.Answer.UNAVAILABLE, numberUnavailable.action().answer());
        Submission harvestYes = round.submitQuestion(a, "A",
                snapshot.leafCatalog("harvest.faster.iron_axe"), null, null, START + 7);
        assertNotNull(harvestYes);
        assertEquals(AnswerEvaluator.Answer.YES, harvestYes.action().answer());
        Submission harvestUnavailable = round.submitQuestion(a, "A",
                snapshot.leafCatalog("harvest.faster.iron_pickaxe"), null, null, START + 8);
        assertEquals(AnswerEvaluator.Answer.NO, harvestUnavailable.action().answer());
    }

    @Test
    void invalidInputsNeverCountOrEnterHistory() {
        RoundSession round = session("minecraft:dirt");
        UUID a = UUID.randomUUID();
        assertEquals(Submission.Status.NOT_SEATED,
                round.submitGuess(a, "A", "minecraft:dirt", START).status());
        round.joinOrReconnect(a, "A");
        assertEquals(Submission.Status.INVALID_ITEM,
                round.submitGuess(a, "A", "minecraft:command_block", START + 1).status());
        assertEquals(Submission.Status.INVALID_QUESTION,
                round.submitQuestion(a, "A", snapshot.leafCatalog("ingredient.crafting"), null, null, START + 2).status());
        assertEquals(Submission.Status.INVALID_QUESTION,
                round.submitQuestion(a, "A", snapshot.leafCatalog("number.stack.eq"), null, null, START + 3).status());
        assertEquals(0, round.history().size());
        assertEquals(0, round.seat(a).orElseThrow().guesses());
        assertEquals(0, round.seat(a).orElseThrow().questions());

        UUID b = UUID.randomUUID();
        round.joinOrReconnect(b, "B");
        round.disconnect(b);
        assertEquals(Submission.Status.OFFLINE,
                round.submitGuess(b, "B", "minecraft:dirt", START + 4).status());
        assertEquals(0, round.history().size());
    }

    @Test
    void negativePlayerContextAndInputLimitsAreRejectedByConstruction() {
        assertThrows(IllegalArgumentException.class, () -> PlayerContext.ofSeatCount(0));
        assertThrows(IllegalArgumentException.class, () -> new RoundSession(1L, snapshot, Difficulty.EXPERT,
                "minecraft:dirt", START, 5));
        assertThrows(IllegalArgumentException.class, () -> new RoundSession(1L, snapshot, Difficulty.NORMAL,
                "minecraft:dirt", START, 4));
        assertThrows(IllegalArgumentException.class, () -> new RoundSession(1L, snapshot, Difficulty.NORMAL,
                "minecraft:dirt", START, 21));
    }

    @Test
    void failedLoadoutAdmissionRollbackDoesNotCreateASeatOrLoss() {
        RoundSession round = session("minecraft:dirt");
        UUID a = UUID.randomUUID();
        RoundSession.JoinStatus joined = round.joinOrReconnect(a, "A");
        assertEquals(RoundSession.JoinStatus.NEW, joined);
        round.rollbackAdmission(a, joined);
        assertTrue(round.seat(a).isEmpty());
        assertEquals(0, round.seatCount());
        assertEquals(RoundSession.JoinStatus.NEW, round.joinOrReconnect(a, "A"));
        round.disconnect(a);
        RoundSession.JoinStatus restored = round.joinOrReconnect(a, "A");
        assertEquals(RoundSession.JoinStatus.RECONNECTED, restored);
        round.rollbackAdmission(a, restored);
        assertTrue(round.seat(a).orElseThrow().online() == false);
        assertEquals(1, round.seatCount(), "a failed reconnect retains the offline reservation");
    }

    @Test
    void offlineReservedSeatsStillOccupyTheTwentySeatCapacity() {
        RoundSession round = session("minecraft:dirt");
        UUID first = UUID.randomUUID();
        for (int i = 0; i < 20; i++) {
            UUID id = i == 0 ? first : UUID.randomUUID();
            assertEquals(RoundSession.JoinStatus.NEW, round.joinOrReconnect(id, "P" + i));
        }
        assertEquals(20, round.seatCount());
        UUID twentyFirst = UUID.randomUUID();
        assertEquals(RoundSession.JoinStatus.REJECTED, round.joinOrReconnect(twentyFirst, "Extra"));
        round.disconnect(first);
        assertEquals(RoundSession.JoinStatus.REJECTED, round.joinOrReconnect(twentyFirst, "Extra"),
                "offline seat still occupies capacity");
        LeaveResult left = round.voluntaryLeave(first, START + 1);
        assertEquals(LeaveResult.Status.APPLIED, left.status());
        assertEquals(19, round.seatCount());
        assertEquals(RoundSession.JoinStatus.NEW, round.joinOrReconnect(twentyFirst, "Extra"));
        assertEquals(RoundSession.JoinStatus.REJECTED, round.joinOrReconnect(first, "P0"),
                "voluntary leaver cannot rejoin this round");
    }
}
