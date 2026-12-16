package jp.ac.shibaura_it.clientmanagement.control;

import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AccountControlTest {

    private LoginUserList loginUserList;
    private RecordingCommunication communication;
    private AccountControl accountControl;

    @BeforeEach
    void setUp() {
        loginUserList = new LoginUserList();
        communication = new RecordingCommunication();
        accountControl = new AccountControl(loginUserList, communication);
    }

    @Test
    void signUpSavesAccountAndRejectsDuplicateUserName() {
        assertEquals("success", accountControl.signUp("taro", "password"));
        assertEquals("このユーザーネームは既に使用されています",
                accountControl.signUp("taro", "other"));
    }

    @Test
    void loginAuthenticatesPasswordAndRegistersSession() {
        accountControl.signUp("taro", "password");

        assertEquals("success", accountControl.login("taro", "password", "s1"));
        assertEquals("taro", loginUserList.findBySessionId("s1").getUserName());
        assertEquals("ユーザ名またはパスワードが違います",
                accountControl.login("taro", "wrong", "s2"));
    }

    @Test
    void loginRejectsSecondLoginAndInvalidInput() {
        accountControl.signUp("taro", "password");
        assertEquals("success", accountControl.login("taro", "password", "s1"));
        assertEquals("すでにログインしています",
                accountControl.login("taro", "password", "s2"));
        assertEquals("ユーザーネームとパスワードを入力してください",
                accountControl.login("", "password", "s3"));
    }
}
