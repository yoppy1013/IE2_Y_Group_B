package jp.ac.shibaura_it.clientmanagement.databaseserver;

/**
 * 戦績1件（1回のゲームでの、1人の結果）。
 * <p>
 * 設計図の属性（SessionID・SessionPassword）は戦績の中身に合わないので、
 * App が送ってくる戦績（GameResult.toRecord() の JSON）の1行に合わせた。
 */
public class ResultData {

    /** 合言葉（どのルームのゲームか） */
    private final String roomCode;

    /** そのルームで何回目のゲームか */
    private final int gameCount;

    /** 終わった日時（"yyyy-MM-dd HH:mm:ss"） */
    private final String finishedAt;

    private final String userName;

    /** 身分（DAIHUGO・FUGO・HINMIN・DAIHINMIN） */
    private final String rank;

    /** 上がった順位（1〜4） */
    private final int order;

    /** 役職（A〜D など）。App が送ってこないときは null。MySQL の game_results.role は必須 */
    private final String role;

    public ResultData(String roomCode, int gameCount, String finishedAt, String userName, String rank, int order) {
        this(roomCode, gameCount, finishedAt, userName, rank, order, null);
    }

    public ResultData(String roomCode, int gameCount, String finishedAt, String userName, String rank, int order,
                      String role) {
        this.roomCode = roomCode;
        this.gameCount = gameCount;
        this.finishedAt = finishedAt;
        this.userName = userName;
        this.rank = rank;
        this.order = order;
        this.role = role;
    }

    public String getRoomCode() {
        return roomCode;
    }

    public int getGameCount() {
        return gameCount;
    }

    public String getFinishedAt() {
        return finishedAt;
    }

    public String getUserName() {
        return userName;
    }

    public String getRank() {
        return rank;
    }

    public int getOrder() {
        return order;
    }

    public String getRole() {
        return role;
    }

    /** @return 1番に上がった（大富豪になった）なら true。勝率の「勝ち」として数える */
    public boolean isWin() {
        return order == 1;
    }
}
