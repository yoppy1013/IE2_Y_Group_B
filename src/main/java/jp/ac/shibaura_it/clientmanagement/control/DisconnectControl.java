package jp.ac.shibaura_it.clientmanagement.control;

import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;

/**
 * クライアントの切断を処理する。
 * ルームに入っていれば退出させ（ホストならルームを解散する）、ログイン状態を外す。
 */
public class DisconnectControl {
    private LoginUserList loginUserList;
    private AccountControl accountControl;
    private RoomControl roomControl;

    public DisconnectControl(LoginUserList loginUserList, AccountControl accountControl, RoomControl roomControl) {
        this.loginUserList = loginUserList;
        this.accountControl = accountControl;
        this.roomControl = roomControl;
    }

    /**
     * 切断されたセッションのユーザを、ルームから退出させてログアウトする。
     * ログインしていないセッションなら何もしない。
     *
     * @param sessionId 切断された WebSocket のセッションID
     */
    public void handleDisconnect(String sessionId) {
        LoginUser loginUser = loginUserList.findBySessionId(sessionId);
        if (loginUser == null) {
            return;
        }
        roomControl.leaveRoom(loginUser);
        accountControl.logout(loginUser);
    }

    public LoginUserList getLoginUserList() {
        return loginUserList;
    }

    public void setLoginUserList(LoginUserList loginUserList) {
        this.loginUserList = loginUserList;
    }

    public AccountControl getAccountControl() {
        return accountControl;
    }

    public void setAccountControl(AccountControl accountControl) {
        this.accountControl = accountControl;
    }

    public RoomControl getRoomControl() {
        return roomControl;
    }

    public void setRoomControl(RoomControl roomControl) {
        this.roomControl = roomControl;
    }
}
