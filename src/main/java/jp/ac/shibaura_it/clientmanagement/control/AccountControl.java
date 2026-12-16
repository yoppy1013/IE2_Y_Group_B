package jp.ac.shibaura_it.clientmanagement.control;

import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.communication.ClientManagementCommunication;
import jp.ac.shibaura_it.clientmanagement.databaseserver.DatabaseException;
import jp.ac.shibaura_it.clientmanagement.databaseserver.UserData;

public class AccountControl {
    /** DB に接続できないときにクライアントへ返すメッセージ */
    static final String DB_ERROR_MESSAGE = "サーバでエラーが起きました。しばらくしてからやり直してください";

    private LoginUserList loginUserList;
    private ClientManagementCommunication dbCommunication;

    public AccountControl(LoginUserList loginUserList, ClientManagementCommunication dbCommunication) {
        this.loginUserList = loginUserList;
        this.dbCommunication = dbCommunication;
    }


    /**
     * 新規登録する（UC001）。登録だけで、ログイン状態にはしない（loginUserList には入れない）。
     *
     * @return 成功なら "success"、失敗ならエラーメッセージ
     */
    public String signUp(String userName, String password) {
        String validationError = validateInput(userName, password);
        if (validationError != null) {
            return validationError;
        }
        try {
            if (dbCommunication.findAccount(userName) != null) {
                return "このユーザーネームは既に使用されています";
            }
            // 確かめたあとに同じユーザ名が先に登録された場合も false になる
            if (!dbCommunication.saveAccount(userName, password)) {
                return "このユーザーネームは既に使用されています";
            }
        } catch (DatabaseException e) {
            return DB_ERROR_MESSAGE;
        }
        return "success";
    }

    /**
     * ログインする（UC002）。
     *
     * @return 成功なら "success"、失敗ならエラーメッセージ
     */
    public String login(String userName, String password, String sessionId) {
        String validationError = validateInput(userName, password);
        if (validationError != null) {
            return validationError;
        }
        if (sessionId == null || sessionId.isBlank()) {
            return "セッションが無効です";
        }
        UserData account;
        try {
            account = dbCommunication.findAccount(userName);
        } catch (DatabaseException e) {
            return DB_ERROR_MESSAGE;
        }
        if (account == null || !account.matchesPassword(password)) {
            return "ユーザ名またはパスワードが違います";
        }
        if (loginUserList.isLoggedIn(userName)) {
            return "すでにログインしています";
        }
        LoginUser loginUser = new LoginUser(userName, sessionId);
        if (!loginUserList.add(loginUser)) {
            return "すでにログインしています";
        }
        return "success";
    }

    public void logout(LoginUser loginUser) {
        if (loginUser != null) {
            loginUserList.remove(loginUser);
        }
    }

    /**
     * ユーザ名とパスワードの形式を確かめる。
     *
     * @return 問題なければ null、問題があればエラーメッセージ
     */
    public String validateInput(String userName, String password) {
        if (userName == null || userName.isBlank() || password == null || password.isBlank()) {
            return "ユーザーネームとパスワードを入力してください";
        }
        // 設計書（UC001）のメッセージは「全角英数字」だが、半角英数字（A-Z, a-z, 0-9）で確かめている
        if (!userName.matches("[A-Za-z0-9]{1,20}") || !password.matches("[A-Za-z0-9]{1,20}")) {
            return "ユーザーネームとパスワードは半角英数字20文字以内で入力してください";
        }
        return null;
    }

    public LoginUserList getLoginUserList() {
        return loginUserList;
    }

    public void setLoginUserList(LoginUserList loginUserList) {
        this.loginUserList = loginUserList;
    }

    public ClientManagementCommunication getDbCommunication() {
        return dbCommunication;
    }

    public void setDbCommunication(ClientManagementCommunication dbCommunication) {
        this.dbCommunication = dbCommunication;
    }
}
