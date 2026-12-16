package jp.ac.shibaura_it.clientmanagement.control;

import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.communication.ClientManagementCommunication;

public class AccountControl {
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
        // TODO: DB アクセスができたら実装する（ClientManagementCommunication の findAccount・saveAccount。まだ未実装）
        //       1. findAccount(userName) で同じユーザ名があれば "このユーザーネームは既に使用されています" を返す
        //       2. なければ saveAccount(userName, password) で保存する
        return "アカウント登録は現在利用できません";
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
        // TODO: DB アクセスができたら実装する（ClientManagementCommunication の findAccount。まだ未実装）
        //       1. findAccount(userName) でアカウントを照合し、ないかパスワードが違えば
        //          "ユーザ名またはパスワードが違います" を返す
        //       2. 合っていれば loginUserList.add(new LoginUser(userName, sessionId)) でログイン状態にする
        return "ログインは現在利用できません";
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
