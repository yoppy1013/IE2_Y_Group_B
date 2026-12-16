package jp.ac.shibaura_it.application.entity;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * フェーズ（カードを出してから場が流れるまで）の状態（クラス図 Phase）。
 *
 * parent : このフェーズの親（最初にカードを出す人）
 * passed : このフェーズでパスしたプレイヤー（一度パスした人はフェーズ終了まで出せない）
 */
public class Phase {

    /** 同じゲームの参加者全員（Game と同じリストを参照する） */
    private final List<Player> players;
    private Player parent;
    private final Set<Player> passed = new LinkedHashSet<>();
    /** 最後にカードを出した人（Field.last_player と同じ。isAllPassed の判定に使う） */
    private Player last_player;

    public Phase(List<Player> players) {
        this.players = players;
    }

    /** パスを記録する */
    public void addPass(Player player) {
        passed.add(player);
    }

    /** このフェーズでパスしたか */
    public boolean hasPassed(Player player) {
        return passed.contains(player);
    }

    /**
     * 場が流れる条件を満たしているか。
     * 「まだ上がっていないプレイヤーのうち、最後にカードを出した人以外の全員」がパスしていれば true。
     * 最後に出した人がすでに上がっていれば、残っている全員のパスが必要。
     * 誰もカードを出していない場合も、残っている全員がパスすれば true（親もパスできるため）。
     */
    public boolean isAllPassed() {
        boolean anyone = false;
        for (Player p : players) {
            if (p.isFinished() || p == last_player) {
                continue;
            }
            anyone = true;
            if (!passed.contains(p)) {
                return false;
            }
        }
        return anyone || last_player != null;
    }

    /** 新しいフェーズのために状態を消す */
    public void reset() {
        passed.clear();
        parent = null;
        last_player = null;
    }

    public Player getParent() {
        return parent;
    }

    public void setParent(Player parent) {
        this.parent = parent;
    }

    public Player getLastPlayer() {
        return last_player;
    }

    public void setLastPlayer(Player last_player) {
        this.last_player = last_player;
    }

    public Set<Player> getPassed() {
        return Collections.unmodifiableSet(passed);
    }
}
