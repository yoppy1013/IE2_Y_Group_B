package jp.ac.shibaura_it.application.communication;

import jp.ac.shibaura_it.application.control.GameControl;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 実行中のゲーム（合言葉 → GameControl）の一覧（クラス図にない補助クラス）。
 * REST でゲームが作られたときに登録し、WebSocket で参加してきたクライアントをここから探して結び付ける。
 */
public final class GameRegistry {

    private static final Map<String, GameControl> GAMES = new ConcurrentHashMap<>();

    private GameRegistry() {
    }

    /**
     * ゲームを登録する。
     *
     * @return 登録できたら true。同じ合言葉のゲームがすでにあれば false
     */
    public static boolean register(String room_code, GameControl game_control) {
        return GAMES.putIfAbsent(room_code, game_control) == null;
    }

    public static Optional<GameControl> find(String room_code) {
        if (room_code == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(GAMES.get(room_code));
    }

    /** 指定した GameControl が登録されている場合だけ取り除く */
    public static boolean remove(String room_code, GameControl game_control) {
        return GAMES.remove(room_code, game_control);
    }

    public static int size() {
        return GAMES.size();
    }

    /** すべて取り除く（単体テスト用） */
    public static void clear() {
        GAMES.clear();
    }
}
