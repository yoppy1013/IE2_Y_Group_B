package jp.ac.shibaura_it.clientmanagement.databaseserver;

/**
 * DB に接続できない・SQL が失敗したなど、保存先の都合で処理できなかったときの例外。
 * 「アカウントがない」「同じユーザ名がある」などの正常な結果では投げない。
 */
public class DatabaseException extends RuntimeException {

    public DatabaseException(String message, Throwable cause) {
        super(message, cause);
    }
}
