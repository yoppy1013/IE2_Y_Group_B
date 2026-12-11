package jp.ac.shibaura_it.clientmanagement.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LoginUserTest {

    @Test
    @DisplayName("constructor_通常の値で生成できる")
    void constructorAcceptsValidValues() {
        LoginUser user = new LoginUser("alice", "s1");
        assertEquals("alice", user.getUserName());
        assertEquals("s1", user.getSessionId());
        assertNull(user.getCurrentRoom());
        assertFalse(user.isInRoom());
    }

    @Test
    @DisplayName("constructor_nullや空文字は例外")
    void constructorRejectsNullOrEmpty() {
        assertThrows(IllegalArgumentException.class, () -> new LoginUser(null, "s1"));
        assertThrows(IllegalArgumentException.class, () -> new LoginUser("alice", null));
        assertThrows(IllegalArgumentException.class, () -> new LoginUser("", "s1"));
        assertThrows(IllegalArgumentException.class, () -> new LoginUser("alice", "  "));
    }

    @Test
    @DisplayName("setCurrentRoom_設定と解除ができる")
    void setCurrentRoomSetsAndClears() {
        LoginUser user = new LoginUser("alice", "s1");
        Room room = new Room("1234", new LoginUser("host", "s0"));

        user.setCurrentRoom(room);
        assertSame(room, user.getCurrentRoom());
        assertTrue(user.isInRoom());

        user.setCurrentRoom(null);
        assertNull(user.getCurrentRoom());
        assertFalse(user.isInRoom());
    }

    @Test
    @DisplayName("toString_パスワードを含まずルームは合言葉で表す")
    void toStringShowsRoomByPasswordOnly() {
        LoginUser user = new LoginUser("alice", "s1");
        assertTrue(user.toString().contains("なし"));
        user.setCurrentRoom(new Room("1234", user));
        assertTrue(user.toString().contains("1234"));
    }
}
