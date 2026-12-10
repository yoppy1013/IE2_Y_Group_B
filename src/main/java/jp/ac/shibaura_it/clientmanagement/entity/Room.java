package jp.ac.shibaura_it.clientmanagement.entity;

import java.util.ArrayList;
import java.util.List;

/**
 * ルーム1つを表すエンティティ。
 * <p>
 * このクラスはメンバーの一覧と状態を持つだけで、判断はしない。
 * 「満員か・ゲーム中か」の確認、メンバーの current_room の設定・解除、
 * ホストが退出・切断したときの解散は RoomControl が行う（UC004〜UC006）。
 * <p>
 * メソッドは synchronized にしている。RoomControl が isFull() を確かめたあとに別の人が先に入っても、
 * addMember の中で満員を確かめ直すので、5人目は入らない。
 */
public final class Room {

    /** 1ルームの最大人数 */
    public static final int MAX_MEMBERS = 4;

    /** 合言葉（ルームを一意に識別する） */
    private final String password;

    /** ルームを作成したユーザ */
    private final LoginUser host;

    /** 参加メンバー（ホストを含む。参加した順） */
    private final List<LoginUser> members = new ArrayList<>();

    private RoomState state = RoomState.WAITING;

    /**
     * ルームを作成する（UC004 の 3.1）。ホストは最初のメンバーとして入る。状態は待機中。
     * host の current_room は変更しない（RoomControl が設定する。UC004 の 3.3）。
     *
     * @param password 合言葉（null・空白だけは不可）
     * @param host     作成したユーザ（null は不可）
     * @throws IllegalArgumentException 引数が正しくないとき
     */
    public Room(String password, LoginUser host) {
        this.password = LoginUser.requireNotBlank(password, "password");
        if (host == null) {
            throw new IllegalArgumentException("host は null にできません");
        }
        this.host = host;
        members.add(host);
    }

    public String getPassword() {
        return password;
    }

    public LoginUser getHost() {
        return host;
    }

    /** @return その時点のメンバー（コピー。変更できない。参加した順） */
    public synchronized List<LoginUser> getMembers() {
        return List.copyOf(members);
    }

    /**
     * メンバーを追加する（UC005 の 7.1）。login_user の current_room は変更しない（RoomControl が設定する）。
     * <p>
     * 設計図の戻り値は void。RoomControl が isFull()・isInGame() を確かめたあとに
     * 別の人が先に入った場合などに備えて、追加できなかったことを戻り値で知らせる。
     * <p>
     * false が返ったときは、理由を戻り値では区別しないので、呼び出し側（RoomControl）が
     * {@link #isFull()}・{@link #isInGame()} で確かめ直して、JOIN_FAILED の結果コード（FULL／IN_GAME）を選ぶ。
     * どちらでもなければ、すでにメンバーになっている。
     * <pre>
     * if (!room.addMember(login_user)) {
     *     if (room.isFull()) { ... FULL ... }
     *     else if (room.isInGame()) { ... IN_GAME ... }
     *     else { ... すでにメンバー（決まった結果コードはない） ... }
     * }
     * </pre>
     * （確かめ直す間にもメンバーや状態は変わりうるが、そのときの状態に合った結果コードになる）
     *
     * @return 追加できたら true。満員・ゲーム中・すでにメンバーのときは false
     * @throws IllegalArgumentException login_user が null のとき
     */
    public synchronized boolean addMember(LoginUser login_user) {
        if (login_user == null) {
            throw new IllegalArgumentException("login_user は null にできません");
        }
        if (members.size() >= MAX_MEMBERS || state == RoomState.IN_GAME || members.contains(login_user)) {
            return false;
        }
        members.add(login_user);
        return true;
    }

    /**
     * メンバーを削除する（UC006 の 4.3）。login_user の current_room は変更しない（RoomControl が null にする）。
     * ホストを削除しても解散はしない（解散は RoomControl.dissolveRoom が行う）。
     *
     * @return 削除できたら true。メンバーでない・null なら false
     */
    public synchronized boolean removeMember(LoginUser login_user) {
        return members.remove(login_user);
    }

    /** @return login_user がこのルームのホスト（同じインスタンス）なら true */
    public boolean isHost(LoginUser login_user) {
        return login_user != null && host == login_user;
    }

    public synchronized boolean isFull() {
        return members.size() >= MAX_MEMBERS;
    }

    public synchronized boolean isInGame() {
        return state == RoomState.IN_GAME;
    }

    public synchronized RoomState getState() {
        return state;
    }

    /**
     * 状態を変える（UC007：ゲーム開始で IN_GAME、開始失敗・ゲーム終了で WAITING）。
     *
     * @throws IllegalArgumentException state が null のとき
     */
    public synchronized void setState(RoomState state) {
        if (state == null) {
            throw new IllegalArgumentException("state は null にできません");
        }
        this.state = state;
    }

    /** @return その時点のメンバーのユーザ名（参加した順。ROOM_UPDATED の参加メンバーに使える） */
    public synchronized List<String> getMemberNames() {
        List<String> names = new ArrayList<>(members.size());
        for (LoginUser member : members) {
            names.add(member.getUserName());
        }
        return names;
    }

    @Override
    public synchronized String toString() {
        return "Room{password=" + password
                + ", host=" + host.getUserName()
                + ", members=" + getMemberNames()
                + ", state=" + state + "}";
    }
}
