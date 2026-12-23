package jp.ac.shibaura_it.clientmanagement.databaseserver;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MemoryDatabaseTest {
    @Test
    void rejectsUnregisteredParticipantsWithoutSavingAnyResults() {
        MemoryDatabase database = new MemoryDatabase();
        assertTrue(database.saveAccount("taro", "password"));
        ResultData registered = new ResultData("123456", 1, "2026-12-16 12:00:00", "taro", "DAIHUGO", 1);
        ResultData unregistered = new ResultData("123456", 1, "2026-12-16 12:00:00", "hanako", "FUGO", 2);

        assertTrue(database.saveMatchResults(List.of(registered)));
        assertFalse(database.saveMatchResults(List.of(registered, unregistered)));
        assertFalse(database.saveMatchResults(List.of(unregistered, registered)));
        assertFalse(database.saveMatchResults(Arrays.asList(registered, null)));
        assertEquals(List.of(registered), database.findMatchResults("taro"));
        assertTrue(database.findMatchResults("hanako").isEmpty());

        assertTrue(database.saveAccount("hanako", "password"));
        assertTrue(database.saveMatchResults(List.of(registered, unregistered)));
        assertEquals(List.of(registered, registered), database.findMatchResults("taro"));
        assertEquals(List.of(unregistered), database.findMatchResults("hanako"));
    }
}
