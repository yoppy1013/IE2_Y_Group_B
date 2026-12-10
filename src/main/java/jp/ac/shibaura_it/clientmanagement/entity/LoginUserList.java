package jp.ac.shibaura_it.clientmanagement.entity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ログイン中のユーザの一覧。
 * <p>
 * ログイン状態は DB に持たず、このクラス（メモリ上）だけで持つ。
 * サーバが異常終了しても「ログイン中」が DB に残らないようにするため。
 * <p>
 * WebSocket の受信処理は接続ごとに別のスレッドから呼ばれうるので、すべてのメソッドを synchronized にしている。
 * 設計図の属性は {@code loginUsers: List<LoginUser>} だが、ユーザ名とセッションIDの両方で
 * すぐ引けるように、Map を2つ持つ形にした。
 */
public class LoginUserList {

    private final Map<String, LoginUser> by_session_id = new HashMap<>();
    private final Map<String, LoginUser> by_user_name = new HashMap<>();

    /**
     * ログインユーザを追加する（UC002 の add(LoginUser)）。
     * <p>
     * 設計図の戻り値は void。「isLoggedIn で確かめてから add する」の間に
     * 同じユーザ名で同時にログインされた場合に備えて、追加できなかったことを戻り値で知らせる。
     *
     * @return 追加できたら true。同じユーザ名がすでにログイン中、または同じセッションがログイン済みなら false
     * @throws IllegalArgumentException login_user が null のとき
     */
    public synchronized boolean add(LoginUser login_user) {
        if (login_user == null) {
            throw new IllegalArgumentException("login_user は null にできません");
        }
        if (by_user_name.containsKey(login_user.getUserName())
                || by_session_id.containsKey(login_user.getSessionId())) {
            return false;
        }
        by_session_id.put(login_user.getSessionId(), login_user);
        by_user_name.put(login_user.getUserName(), login_user);
        return true;
    }

    /**
     * ログインユーザを削除する（ログアウト・切断のとき）。
     * 同じユーザ名・セッションIDでも、渡したものと別のインスタンスなら削除しない。
     *
     * @return 削除できたら true。一覧にいない・null なら false
     */
    public synchronized boolean remove(LoginUser login_user) {
        if (login_user == null || by_session_id.get(login_user.getSessionId()) != login_user) {
            return false;
        }
        by_session_id.remove(login_user.getSessionId());
        by_user_name.remove(login_user.getUserName());
        return true;
    }

    /** @return そのユーザ名がログイン中なら true（二重ログインの確認に使う） */
    public synchronized boolean isLoggedIn(String user_name) {
        return user_name != null && by_user_name.containsKey(user_name);
    }

    /** @return 該当するユーザ。いなければ null */
    public synchronized LoginUser findByUserName(String user_name) {
        return user_name == null ? null : by_user_name.get(user_name);
    }

    /** @return 該当するユーザ。いなければ null */
    public synchronized LoginUser findBySessionId(String session_id) {
        return session_id == null ? null : by_session_id.get(session_id);
    }

    /** @return ログイン中の人数 */
    public synchronized int size() {
        return by_session_id.size();
    }

    /** @return その時点のログインユーザの一覧（コピー。変更できない） */
    public synchronized List<LoginUser> getAll() {
        return List.copyOf(by_session_id.values());
    }
}
