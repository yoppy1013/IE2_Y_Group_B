package jp.ac.shibaura_it.clientmanagement.control;

import jp.ac.shibaura_it.clientmanagement.communication.ClientManagementCommunication;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import jp.ac.shibaura_it.clientmanagement.entity.RoomList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DisconnectControlTest {

    private LoginUserList loginUserList;
    private RoomList roomList;
    private RecordingCommunication comm;
    private RoomControl roomControl;
    private DisconnectControl disconnectControl;

    private final LoginUser taro = new LoginUser("taro", "s1");
    private final LoginUser hanako = new LoginUser("hanako", "s2");

    @BeforeEach
    void setUp() {
        loginUserList = new LoginUserList();
        roomList = new RoomList();
        comm = new RecordingCommunication();
        roomControl = new RoomControl(roomList, comm);
        AccountControl accountControl = new AccountControl(loginUserList, comm);
        disconnectControl = new DisconnectControl(loginUserList, accountControl, roomControl);
        loginUserList.add(taro);
        loginUserList.add(hanako);
    }

    @Test
    @DisplayName("handleDisconnect_ホストが切断するとルームを解散し、ログアウトする")
    void host() {
        Room room = roomControl.createRoom(taro);
        roomControl.joinRoom(hanako, room.getPassword());

        disconnectControl.handleDisconnect("s1");

        assertFalse(loginUserList.isLoggedIn("taro"));
        assertTrue(loginUserList.isLoggedIn("hanako"));
        assertNull(roomList.findByPassword(room.getPassword()));
        assertNull(hanako.getCurrentRoom());
        assertEquals(1, comm.sentOfType(ClientManagementCommunication.ROOM_DISSOLVED).size());
    }

    @Test
    @DisplayName("handleDisconnect_メンバーが切断すると退出し、残りに ROOM_UPDATED を送る")
    void member() {
        Room room = roomControl.createRoom(taro);
        roomControl.joinRoom(hanako, room.getPassword());
        comm.sent.clear();

        disconnectControl.handleDisconnect("s2");

        assertFalse(loginUserList.isLoggedIn("hanako"));
        assertEquals(List.of("taro"), room.getMemberNames());
        assertEquals(List.of("taro"), comm.sentOfType(ClientManagementCommunication.ROOM_UPDATED)
                .stream().map(RecordingCommunication.Sent::to).toList());
    }

    @Test
    @DisplayName("handleDisconnect_ルームに入っていなければログアウトだけする")
    void notInRoom() {
        disconnectControl.handleDisconnect("s2");

        assertFalse(loginUserList.isLoggedIn("hanako"));
        assertTrue(comm.sent.isEmpty());
    }

    @Test
    @DisplayName("handleDisconnect_ログインしていないセッションなら何もしない")
    void notLoggedIn() {
        disconnectControl.handleDisconnect("unknown");

        assertEquals(2, loginUserList.size());
    }
}
