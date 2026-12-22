package io.mczju.turtlesoup.game;

import com.github.mczjuops.mczjugamecore.MCZJUGameCore;
import com.github.mczjuops.mczjugamecore.game.GameState;
import com.github.mczjuops.mczjugamecore.game.strategy.wait.GameWaitStrategy;
import com.github.mczjuops.mczjugamecore.player.PlayerExt;
import com.github.mczjuops.mczjugamecore.player.party.Party;

/**
 * Unified 1–20 seat admission plus the waiting-room flow. Joining teleports to
 * the room/lobby spawn. The party leader / earliest member runs {@code /mgc start}
 * (MGC calls {@link #tryStart()}); only then does everyone choose a difficulty,
 * followed by the all-voted five-second countdown into MGC start.
 */
public final class TurtleSoupWaitStrategy extends GameWaitStrategy {
    public static final int MAX_SEATS = TurtleSoupGame.MAX_SEATS;
    private final TurtleSoupGame soupGame;

    public TurtleSoupWaitStrategy(TurtleSoupGame game) {
        super(game);
        this.soupGame = game;
    }

    @Override
    public boolean onPlayerJoin(PlayerExt player) {
        if (game.getState() != GameState.WAITING || game.getPlayers().size() > MAX_SEATS) {
            if (player != null) player.sender().warn("当前无法加入 TurtleSoup（房间状态或 20 席容量限制）。");
            return false;
        }
        soupGame.onWaitingJoin(player);
        return true;
    }

    @Override
    public boolean onPartyJoin(Party party) {
        if (game.getState() != GameState.WAITING || game.getPlayers().size() > MAX_SEATS) {
            if (party != null) party.sender().warn("当前无法整队加入 TurtleSoup（最多 20 个席位）。");
            return false;
        }
        soupGame.onWaitingParty(party == null ? java.util.List.of() : party.getAllPlayer());
        return true;
    }

    @Override
    public void onPlayerLeave(PlayerExt player) {
        soupGame.onWaitingLeave(player);
        if (game.getState() == GameState.WAITING && game.getPlayers().isEmpty()) {
            MCZJUGameCore.getGameManager().cancelGame(game);
        }
    }

    @Override
    public void tryStart() {
        if (game.getState() == GameState.WAITING) {
            soupGame.tryStartFromWait();
        }
    }
}
