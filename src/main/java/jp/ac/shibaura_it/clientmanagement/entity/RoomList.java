package jp.ac.shibaura_it.clientmanagement.entity;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 存在するルームの一覧。合言葉をキーにして管理する。
 * <p>
 * 複数の接続から同時に呼ばれるので、ConcurrentHashMap で持つ。
 * 設計図の属性は {@code rooms: List<Room>} だが、合言葉ですぐ引けるように Map にした。
 */
public class RoomList {

    private final ConcurrentHashMap<String, Room> rooms = new ConcurrentHashMap<>();

    /**
     * ルームを追加する（UC004 の 3.2）。
     * <p>
     * 設計図の戻り値は void。「isPasswordUsed で確かめてから add する」の間に
     * 同じ合言葉が先に登録された場合に備えて、追加できなかったことを戻り値で知らせる。
     *
     * @return 追加できたら true。同じ合言葉のルームがすでにあれば false
     * @throws IllegalArgumentException room が null のとき
     */
    public boolean add(Room room) {
        if (room == null) {
            throw new IllegalArgumentException("room は null にできません");
        }
        return rooms.putIfAbsent(room.getPassword(), room) == null;
    }

    /**
     * ルームを削除する（UC006 の A2.5）。同じ合言葉でも、渡したものと別のルームなら削除しない。
     *
     * @return 削除できたら true。一覧にない・null なら false
     */
    public boolean remove(Room room) {
        if (room == null) {
            return false;
        }
        return rooms.remove(room.getPassword(), room);
    }

    /** @return 該当するルーム。なければ null */
    public Room findByPassword(String password) {
        return password == null ? null : rooms.get(password);
    }

    /** @return その合言葉のルームがすでにあれば true */
    public boolean isPasswordUsed(String password) {
        return password != null && rooms.containsKey(password);
    }

    /** @return ルームの数 */
    public int size() {
        return rooms.size();
    }

    /** @return その時点のルームの一覧（コピー。変更できない） */
    public List<Room> getAll() {
        return List.copyOf(rooms.values());
    }
}
