package jp.ac.shibaura_it.application.control;

import jp.ac.shibaura_it.application.communication.LobbyApiClient;
import jp.ac.shibaura_it.application.entity.Game;
import jp.ac.shibaura_it.application.entity.GameResult;
import jp.ac.shibaura_it.application.entity.Player;
import jp.ac.shibaura_it.application.entity.Rank;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

/**
 * 順位を確定し、結果を作って保存する（クラス図 ResultControl / UC107）。
 *
 * 戦績の保存先：アプリケーションサーバは DB に直接つながず、クライアント管理サーバの REST API に送る
 * （LobbyApiClient）。どちらのサーバが DB に書くかは班で最終決定すること。
 */
public class ResultControl {

    private final Game game;
    private final LobbyApiClient lobby_api_client;
    private GameResult result;

    public ResultControl(Game game, LobbyApiClient lobby_api_client) {
        this.game = game;
        this.lobby_api_client = lobby_api_client;
    }

    /** まだ上がっていない人（最後の1人）を大貧民にして、全員の身分を確定する */
    public void determineRanks() {
        for (Player p : game.getActivePlayers()) {
            p.setFinished(true);
            p.setRank(Rank.ofOrder(game.getFinishedCount() - 1));
        }
    }

    /** 確定した身分から結果を作る（身分の高い順に並べる） */
    public GameResult createResult() {
        List<Player> sorted = new ArrayList<>(game.getPlayers());
        sorted.sort(Comparator.comparingInt(p -> p.getRank() == null ? Integer.MAX_VALUE : p.getRank().ordinal()));
        result = new GameResult(game.getRoomCode(), game.getGameCount());
        for (Player p : sorted) {
            if (p.getRank() != null) {
                result.addResult(p, p.getRank(),p.getRole());
            }
        }
        result.setFinishedAt(new Date());
        return result;
    }

    /**
     * 結果を保存する（クライアント管理サーバへ送る）。
     *
     * @return 保存できたら true。結果がない・通信できない場合は false
     */
    public boolean saveResult() {
        if (result == null || lobby_api_client == null) {
            return false;
        }
        return lobby_api_client.postResult(result.toRecord());
    }

    public GameResult getResult() {
        return result;
    }
}
