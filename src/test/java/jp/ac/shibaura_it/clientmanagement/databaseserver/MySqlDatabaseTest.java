package jp.ac.shibaura_it.clientmanagement.databaseserver;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class MySqlDatabaseTest {
    @Test
    void preservesRoomAndMatchNumberAcrossGames() throws Exception {
        String url = System.getenv("TEST_MYSQL_URL");
        assumeTrue(url != null && url.endsWith("/"));
        String user = System.getenv().getOrDefault("TEST_MYSQL_USER", "root");
        String password = System.getenv().getOrDefault("TEST_MYSQL_PASSWORD", "");
        String schema = "result_test_" + UUID.randomUUID().toString().replace("-", "");

        try (Connection admin = DriverManager.getConnection(url, user, password);
             Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + schema);
            try {
                MySqlDatabase database = new MySqlDatabase(url + schema, user, password);
                try (Connection connection = DriverManager.getConnection(url + schema, user, password);
                     Statement setup = connection.createStatement();
                     InputStream migration = getClass().getResourceAsStream("/db/add-game-room-info.sql")) {
                    setup.execute("CREATE TABLE users (id INT AUTO_INCREMENT PRIMARY KEY, username VARCHAR(255) UNIQUE, password_hash VARCHAR(255))");
                    setup.execute("CREATE TABLE games (id INT AUTO_INCREMENT PRIMARY KEY, played_at DATETIME DEFAULT CURRENT_TIMESTAMP)");
                    setup.execute("CREATE TABLE game_results (id INT AUTO_INCREMENT PRIMARY KEY, game_id INT, user_id INT, finish_rank INT, role VARCHAR(10))");
                    assertTrue(database.saveAccount("old", "password"));
                    setup.execute("INSERT INTO games (played_at) VALUES ('1999-01-01 12:00:00')");
                    setup.execute("INSERT INTO game_results (game_id, user_id, finish_rank, role) "
                            + "SELECT 1, id, 1, 'A' FROM users WHERE username = 'old'");
                    assertThrows(DatabaseException.class, database::checkConnection);
                    assertNotNull(migration);
                    setup.execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
                }
                database.checkConnection();
                ResultData legacy = database.findMatchResults("old").get(0);
                assertNull(legacy.getRoomCode());
                assertEquals(0, legacy.getGameCount());
                assertTrue(database.saveAccount("taro", "password"));
                assertTrue(database.saveAccount("hanako", "password"));
                ResultData first = new ResultData("000123", 1, "2000-01-01 12:00:00", "taro", "DAIHUGO", 1, "A");
                ResultData second = new ResultData("other-room", 1, null, "taro", "FUGO", 2, "B");
                ResultData third = new ResultData("000123", 2, "2001-01-01 12:00:00", "taro", "FUGO", 2, "B");
                ResultData other = new ResultData("000123", 1, first.getFinishedAt(), "hanako", "FUGO", 2, "B");

                assertTrue(database.saveMatchResults(List.of(first, other)));
                assertTrue(database.saveMatchResults(List.of(third)));
                assertTrue(database.saveMatchResults(List.of(second)));
                assertFalse(database.saveMatchResults(List.of(first, second)));
                assertFalse(database.saveMatchResults(List.of(first,
                        new ResultData("000123", 2, first.getFinishedAt(), "hanako", "FUGO", 2, "B"))));
                List<ResultData> results = database.findMatchResults("taro");
                assertEquals(3, results.size());
                assertEquals("000123", results.get(0).getRoomCode());
                assertEquals(1, results.get(0).getGameCount());
                assertEquals(first.getFinishedAt(), results.get(0).getFinishedAt());
                assertEquals("000123", results.get(1).getRoomCode());
                assertEquals(2, results.get(1).getGameCount());
                assertEquals("other-room", results.get(2).getRoomCode());
                assertEquals(1, results.get(2).getGameCount());
                assertNotNull(results.get(2).getFinishedAt());
                assertEquals("000123", database.findMatchResults("hanako").get(0).getRoomCode());
            } finally {
                statement.execute("DROP DATABASE " + schema);
            }
        }
    }
}
