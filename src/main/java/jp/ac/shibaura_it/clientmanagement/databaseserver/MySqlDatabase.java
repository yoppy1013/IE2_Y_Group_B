package jp.ac.shibaura_it.clientmanagement.databaseserver;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;

/**
 * 班の MySQL に保存する {@link Database}（cm.storage=mysql）。
 * <p>
 * 使う表（班で作成済み）：
 * <ul>
 *   <li>users(id, username, password_hash, created_at)</li>
 *   <li>games(id, played_at, room_code, game_count)：1回のゲーム</li>
 *   <li>game_results(id, game_id, user_id, finish_rank, title, role)：ゲームごとの各ユーザの結果。title は順位から自動で決まる</li>
 * </ul>
 * パスワードは "sha256$ソルト$ハッシュ" の形で users.password_hash に入れる（{@link UserData#toStoredHash()}）。
 * <p>
 * 呼ばれるたびに接続を開いて閉じる（利用者が少ないので接続プールは使わない）。
 */
public class MySqlDatabase implements Database {

    /** MySQL の重複キーのエラー番号（同じユーザ名の同時登録など） */
    private static final int ER_DUP_ENTRY = 1062;

    private static final DateTimeFormatter FINISHED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** game_results.finish_rank（1〜4）から ResultData の身分の名前へ */
    private static final String[] RANK_NAMES = {"DAIHUGO", "FUGO", "HINMIN", "DAIHINMIN"};

    private final String url;
    private final Properties connectionProperties = new Properties();

    /**
     * @param url      JDBC の URL（例：jdbc:mysql://sql.yamazaki.se.shibaura-it.ac.jp:13308/db_group_b）
     * @param user     ユーザ名
     * @param password パスワード
     */
    public MySqlDatabase(String url, String user, String password) {
        this.url = url;
        connectionProperties.setProperty("user", user == null ? "" : user);
        connectionProperties.setProperty("password", password == null ? "" : password);
        // VPN が切れているときに長く待たないようにする（ミリ秒）
        connectionProperties.setProperty("connectTimeout", "5000");
        connectionProperties.setProperty("socketTimeout", "10000");
        connectionProperties.setProperty("characterEncoding", "UTF-8");
        // DATETIME を日本時間のまま読み書きする
        connectionProperties.setProperty("connectionTimeZone", "Asia/Tokyo");
    }

    /**
     * 接続できるか・必要な表があるかを確かめる（起動時に呼ぶ）。
     *
     * @throws DatabaseException 接続できないとき、表が足りないとき
     */
    public void checkConnection() {
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            statement.executeQuery("SELECT games.room_code, games.game_count FROM users, games, game_results LIMIT 0").close();
        } catch (SQLException e) {
            throw new DatabaseException("DB に接続できないか、必要な表・列がありません：" + e.getMessage(), e);
        }
    }

    @Override
    public UserData findAccount(String userName) {
        if (userName == null) {
            return null;
        }
        String sql = "SELECT username, password_hash FROM users WHERE username = ?";
        try (Connection connection = open(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, userName);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) {
                    return null;
                }
                return UserData.fromStoredHash(row.getString("username"), row.getString("password_hash"));
            }
        } catch (SQLException e) {
            throw new DatabaseException("アカウントを取得できませんでした", e);
        }
    }

    @Override
    public boolean saveAccount(String userName, String password) {
        if (userName == null || password == null) {
            return false;
        }
        String sql = "INSERT INTO users (username, password_hash) VALUES (?, ?)";
        try (Connection connection = open(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, userName);
            statement.setString(2, UserData.createHashed(userName, password).toStoredHash());
            statement.executeUpdate();
            return true;
        } catch (SQLIntegrityConstraintViolationException e) {
            // 同じユーザ名がすでにある（確かめたあとに別の人が先に登録した場合も含む）
            if (e.getErrorCode() == ER_DUP_ENTRY) {
                return false;
            }
            throw new DatabaseException("アカウントを保存できませんでした", e);
        } catch (SQLException e) {
            throw new DatabaseException("アカウントを保存できませんでした", e);
        }
    }

    @Override
    public List<ResultData> findMatchResults(String userName) {
        if (userName == null) {
            return List.of();
        }
        String sql = "SELECT g.room_code, g.game_count, g.played_at, r.finish_rank, r.role"
                + " FROM game_results r"
                + " JOIN games g ON g.id = r.game_id"
                + " JOIN users u ON u.id = r.user_id"
                + " WHERE u.username = ?"
                + " ORDER BY g.played_at, g.id";
        try (Connection connection = open(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, userName);
            List<ResultData> results = new ArrayList<>();
            try (ResultSet row = statement.executeQuery()) {
                while (row.next()) {
                    int order = row.getInt("finish_rank");
                    Timestamp playedAt = row.getTimestamp("played_at");
                    results.add(new ResultData(
                            row.getString("room_code"),
                            row.getInt("game_count"),
                            playedAt == null ? null : playedAt.toLocalDateTime().format(FINISHED_AT),
                            userName,
                            order >= 1 && order <= RANK_NAMES.length ? RANK_NAMES[order - 1] : null,
                            order,
                            row.getString("role")));
                }
            }
            return results;
        } catch (SQLException e) {
            throw new DatabaseException("戦績を取得できませんでした", e);
        }
    }

    /**
     * games に1行、game_results に参加者の人数分を、1つのトランザクションで入れる。
     * 登録されていないユーザがいる・役職がない・順位や役職が重複しているなど、表の制約に合わなければ何も保存しない。
     */
    @Override
    public boolean saveMatchResults(List<ResultData> results) {
        if (results == null || results.isEmpty()) {
            return false;
        }
        for (ResultData result : results) {
            if (result == null || result.getUserName() == null || result.getRole() == null
                    || !Objects.equals(result.getRoomCode(), results.get(0).getRoomCode())
                    || result.getGameCount() != results.get(0).getGameCount()) {
                return false;
            }
        }
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                Map<String, Integer> userIds = findUserIds(connection, results);
                if (userIds == null) {
                    connection.rollback();
                    return false;
                }
                int gameId = insertGame(connection, results.get(0));
                String sql = "INSERT INTO game_results (game_id, user_id, finish_rank, role) VALUES (?, ?, ?, ?)";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    for (ResultData result : results) {
                        statement.setInt(1, gameId);
                        statement.setInt(2, userIds.get(result.getUserName()));
                        statement.setInt(3, result.getOrder());
                        statement.setString(4, result.getRole());
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }
                connection.commit();
                return true;
            } catch (SQLException e) {
                connection.rollback();
                // 制約違反（順位が範囲外・重複、役職が A〜D 以外 など）は内容の誤りとして false にする
                if (isConstraintViolation(e)) {
                    return false;
                }
                throw e;
            }
        } catch (SQLException e) {
            throw new DatabaseException("戦績を保存できませんでした", e);
        }
    }

    /** @return ユーザ名 → users.id。1人でも登録されていなければ null */
    private static Map<String, Integer> findUserIds(Connection connection, List<ResultData> results)
            throws SQLException {
        Map<String, Integer> ids = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT id FROM users WHERE username = ?")) {
            for (ResultData result : results) {
                statement.setString(1, result.getUserName());
                try (ResultSet row = statement.executeQuery()) {
                    if (!row.next()) {
                        return null;
                    }
                    ids.put(result.getUserName(), row.getInt(1));
                }
            }
        }
        return ids;
    }

    /** games に1行入れて、その id を返す。finishedAt が読めなければ今の日時にする（DB の既定値） */
    private static int insertGame(Connection connection, ResultData result) throws SQLException {
        LocalDateTime playedAt = parseFinishedAt(result.getFinishedAt());
        String sql = playedAt == null
                ? "INSERT INTO games (room_code, game_count) VALUES (?, ?)"
                : "INSERT INTO games (room_code, game_count, played_at) VALUES (?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, result.getRoomCode());
            statement.setInt(2, result.getGameCount());
            if (playedAt != null) {
                statement.setTimestamp(3, Timestamp.valueOf(playedAt));
            }
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("games の id を取得できませんでした");
                }
                return keys.getInt(1);
            }
        }
    }

    private static LocalDateTime parseFinishedAt(String finishedAt) {
        if (finishedAt == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(finishedAt, FINISHED_AT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** MySQL のエラー番号：enum にない値など（Data truncated） */
    private static final int WARN_DATA_TRUNCATED = 1265;
    /** MySQL のエラー番号：CHECK 制約違反 */
    private static final int ER_CHECK_CONSTRAINT_VIOLATED = 3819;

    /**
     * 表の制約に合わない内容だったか（重複・外部キー・CHECK 制約・enum にない値 など）。
     * SQLSTATE 23xx は整合性違反、22xx はデータの誤り。
     * executeBatch の失敗は BatchUpdateException に包まれるので、原因の例外までたどって確かめる。
     */
    private static boolean isConstraintViolation(SQLException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                String state = sql.getSQLState();
                if (sql instanceof SQLIntegrityConstraintViolationException
                        || sql.getErrorCode() == WARN_DATA_TRUNCATED
                        || sql.getErrorCode() == ER_CHECK_CONSTRAINT_VIOLATED
                        || (state != null && (state.startsWith("23") || state.startsWith("22")))) {
                    return true;
                }
            }
        }
        return false;
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url, connectionProperties);
    }
}
