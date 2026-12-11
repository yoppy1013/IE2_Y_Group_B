package jp.ac.shibaura_it.clientmanagement.entity;

/**
 * ログイン中のユーザ1人を表すエンティティ。
 * <p>
 * WebSocket のセッションそのものは持たず、セッションID（文字列）だけを持つ。
 * current_room の設定・解除は RoomControl が行う（UC004 の 3.3、UC005 の 7.2、UC006 の 4.4）。
 * <p>
 * equals・hashCode は上書きしていない。同じユーザ名でも、別のインスタンスは別のユーザとして扱う
 * （ログアウトして再ログインした人を、前のログインと取り違えないため）。
 */
public class LoginUser {

    /** ユーザ名（ログインIDと同じものとして扱う） */
    private final String user_name;

    /** WebSocket のセッションID */
    private final String session_id;

    /** 参加中のルーム。どのルームにも入っていなければ null。別のスレッドから読まれるので volatile */
    private volatile Room current_room;

    /**
     * @param user_name  ユーザ名（null・空白だけは不可）
     * @param session_id WebSocket のセッションID（null・空白だけは不可）
     * @throws IllegalArgumentException 引数が null・空白だけのとき
     */
    public LoginUser(String user_name, String session_id) {
        this.user_name = requireNotBlank(user_name, "user_name");
        this.session_id = requireNotBlank(session_id, "session_id");
    }

    public String getUserName() {
        return user_name;
    }

    public String getSessionId() {
        return session_id;
    }

    /** @return 参加中のルーム。どのルームにも入っていなければ null */
    public Room getCurrentRoom() {
        return current_room;
    }

    /** @param room 参加したルーム。退出したとき・解散したときは null を渡す */
    public void setCurrentRoom(Room room) {
        this.current_room = room;
    }

    /** @return いずれかのルームに入っていれば true */
    public boolean isInRoom() {
        return current_room != null;
    }

    @Override
    public String toString() {
        Room room = current_room;
        return "LoginUser{user_name=" + user_name
                + ", session_id=" + session_id
                + ", current_room=" + (room == null ? "なし" : room.getPassword()) + "}";
    }

    /** null・空白だけの文字列なら IllegalArgumentException にする（entity 共通の確認） */
    static String requireNotBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " は null・空にできません");
        }
        return value;
    }
}
