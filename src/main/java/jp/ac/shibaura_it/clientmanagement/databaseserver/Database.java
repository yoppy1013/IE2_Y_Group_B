package jp.ac.shibaura_it.clientmanagement.databaseserver;

import java.util.List;

/**
 * アカウントと戦績の保存先。
 * <ul>
 *   <li>{@link MySqlDatabase}：班の MySQL（cm.storage=mysql）</li>
 *   <li>{@link MemoryDatabase}：サーバのメモリ（cm.storage=memory。VPN につながないときやテスト用。再起動で消える）</li>
 * </ul>
 * DB に接続できないなどで処理できなかったときは {@link DatabaseException} を投げる。
 */
public interface Database {

    /** @return そのユーザ名のアカウント。なければ null */
    UserData findAccount(String userName);

    /**
     * アカウントを保存する。パスワードはハッシュ化して保存する。
     *
     * @return 保存できたら true。同じユーザ名がすでにあれば false
     */
    boolean saveAccount(String userName, String password);

    /** @return そのユーザの戦績（古い順）。なければ空のリスト */
    List<ResultData> findMatchResults(String userName);

    /**
     * 1回のゲームの戦績（参加者全員分）をまとめて保存する。
     *
     * @return 保存できたら true。内容が正しくない（登録されていないユーザがいる など）なら false で、何も保存しない
     */
    boolean saveMatchResults(List<ResultData> results);
}
