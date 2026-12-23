package jp.ac.shibaura_it.clientmanagement.databaseserver;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UserDataTest {

    @Test
    @DisplayName("toStoredHash・fromStoredHash_保存した形から戻しても同じパスワードで照合できる")
    void storedHashRoundTrip() {
        UserData created = UserData.createHashed("taro", "pass123");
        String stored = created.toStoredHash();

        assertTrue(stored.startsWith("sha256$"));
        assertFalse(stored.contains("pass123"));
        UserData loaded = UserData.fromStoredHash("taro", stored);
        assertTrue(loaded.matchesPassword("pass123"));
        assertFalse(loaded.matchesPassword("pass124"));
    }

    @Test
    @DisplayName("fromStoredHash_形式が正しくなければどのパスワードとも一致しない")
    void invalidStoredHash() {
        for (String stored : new String[]{null, "", "pass123", "sha256$", "sha256$zz$abc", "md5$00$abc"}) {
            UserData loaded = UserData.fromStoredHash("taro", stored);
            assertFalse(loaded.matchesPassword("pass123"), stored);
            assertFalse(loaded.matchesPassword(stored == null ? "" : stored), stored);
        }
    }

    @Test
    @DisplayName("createHashed_同じパスワードでもソルトが違うので保存する文字列は毎回違う")
    void saltDiffers() {
        assertNotEquals(UserData.createHashed("a", "x").toStoredHash(), UserData.createHashed("a", "x").toStoredHash());
    }
}
