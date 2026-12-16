package jp.ac.shibaura_it.clientmanagement.control;

import jp.ac.shibaura_it.clientmanagement.communication.ClientManagementCommunication;
import jp.ac.shibaura_it.clientmanagement.databaseserver.ResultData;

import java.util.List;

/**
 * 戦績の取得・保存と、勝率の計算を行う（UC008）。
 * <p>
 * DB へのアクセス（ClientManagementCommunication の findMatchResults・saveMatchResult）がまだないので、
 * getResults・saveResults は TODO にしてある。
 */
public class ResultControl {
    private ClientManagementCommunication dbCommunication;

    public ResultControl(ClientManagementCommunication dbCommunication) {
        this.dbCommunication = dbCommunication;
    }

    /**
     * ユーザの戦績を取得する（UC008）。
     *
     * @return 戦績の一覧。1件もなければ空のリスト
     */
    public List<ResultData> getResults(String userName) {
        if (userName == null || userName.isBlank()) {
            return List.of();
        }
        return dbCommunication.findMatchResults(userName);
    }

    /**
     * 戦績を保存する（App からゲームの結果を受け取ったとき）。
     *
     * @return 保存できたら true
     */
    public boolean saveResults(List<ResultData> results) {
        if (results == null || results.isEmpty()) {
            return false;
        }
        boolean saved = true;
        for (ResultData result : results) {
            if (result == null || !dbCommunication.saveMatchResult(result)) {
                saved = false;
            }
        }
        return saved;
    }

    /**
     * 勝率を計算する（UC008）。1番に上がった（大富豪になった）回数 ÷ ゲーム数。
     *
     * @return 0.0〜1.0。戦績が1件もなければ 0.0
     */
    public double calculateWinRate(List<ResultData> results) {
        if (results == null || results.isEmpty()) {
            return 0.0;
        }
        long wins = results.stream().filter(ResultData::isWin).count();
        return (double) wins / results.size();
    }

    public ClientManagementCommunication getDbCommunication() {
        return dbCommunication;
    }

    public void setDbCommunication(ClientManagementCommunication dbCommunication) {
        this.dbCommunication = dbCommunication;
    }
}
