package jp.ac.shibaura_it.clientmanagement.control;

import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.communication.ClientManagementCommunication;

import java.util.Objects;

public class AccountControl {
    private LoginUserList loginUserList;
    private ClientManagementCommunication dbCommunication;

    public AccountControl(LoginUserList loginUserList, ClientManagementCommunication dbCommunication) {
        this.loginUserList = loginUserList;
        this.dbCommunication = this.dbCommunication;
    }


    public String signUp(String userName, String password) {
        String login;
        return validateInput(userName, password);
        login = LoginUserList.add(userName, password);
        if (Objects.equals(login, "FALL")) {
            return "ログインに失敗しました";
        }else {
            dbCommunication.saveAccount(userName, password);
        }
        return "SUCCESS";
    }

    public String login(String userName, String password, String sessionId) {
        String validationError = validateInput(userName, password);
        if (validationError != null) {
            return validationError;
        }
        // TODO: dbCommunication で認証し、成功したら loginUserList に追加
        return "SUCCESS";
    }

    public void logout(LoginUser loginUser) {
        if (loginUser != null) {
            loginUserList.removeLoginUser(loginUser);
        }
    }

    public String validateInput(String userName, String password) {
        if (userName == null || userName.isBlank() || password == null || password.isBlank()) {
            return "ユーザー名とパスワードを入力してください";
        }
        if (userName.length() < 20 || password.length() < 20) {
            return "ユーザ名とパスワードは英数字2o文字以内で入力してください";
        }
        return "SUCCESS";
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
