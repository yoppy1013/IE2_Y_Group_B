package jp.ac.shibaura_it.clientmanagement.databaseserver;

/**
 * アカウント1件（DB のユーザ表の1行）。
 * UC001 の saveAccount で保存し、UC002 の findAccount で照合に使う。
 */
public class UserData {

    /** ユーザ名（ログインID） */
    private final String userId;

    /** パスワード */
    private final String userPassword;

    public UserData(String userId, String userPassword) {
        this.userId = userId;
        this.userPassword = userPassword;
    }

    public String getUserId() {
        return userId;
    }

    public String getUserPassword() {
        return userPassword;
    }

    /** @return password がこのアカウントのパスワードと一致すれば true（UC002 の照合） */
    public boolean matchesPassword(String password) {
        return userPassword != null && userPassword.equals(password);
    }

    @Override
    public String toString() {
        // パスワードはログに出さない
        return "UserData{userId=" + userId + "}";
    }
}
