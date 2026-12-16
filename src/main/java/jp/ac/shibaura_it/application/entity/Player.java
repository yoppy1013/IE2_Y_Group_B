package jp.ac.shibaura_it.application.entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * ゲームに参加しているプレイヤー（クラス図 Player）。
 *
 * 手札は常に弱い順（Card の自然順序）に並べておく。
 * rank は「そのゲームで上がったときの身分」。上がるまでは null。
 */
public class Player {

    private final String user_name;
    private final List<Card> hand = new ArrayList<>();
    /** 役職（"A"〜"E"） */
    private String role;
    /** 手番の順番（1始まり） */
    private int turn_order;
    private Rank rank;
    /** 現在のフェーズで能力を使ったか */
    private boolean ability_used;
    /** 上がったか */
    private boolean is_finished;

    public Player(String user_name) {
        if (user_name == null || user_name.isEmpty()) {
            throw new IllegalArgumentException("ユーザ名が指定されていません");
        }
        this.user_name = user_name;
    }

    /**
     * 手札からカードを出す（手札から取り除く）。
     * 1枚でも手札にないカードが含まれていれば、何もせず false を返す。
     *
     * @param cards 出すカード
     * @return 取り除けたら true
     */
    public boolean playCards(List<Card> cards) {
        if (cards == null || cards.isEmpty() || !hasAll(cards)) {
            return false;
        }
        for (Card card : cards) {
            hand.remove(card);
        }
        return true;
    }

    /**
     * 指定したカードをすべて手札に持っているか（同じカードが2枚指定されたら2枚必要）。
     *
     * @param cards 調べるカード
     * @return すべて持っていれば true
     */
    public boolean hasAll(List<Card> cards) {
        List<Card> rest = new ArrayList<>(hand);
        for (Card card : cards) {
            if (!rest.remove(card)) {
                return false;
            }
        }
        return true;
    }

    /**
     * パスする。
     * パスの記録はフェーズ（Phase.addPass）が持つため、プレイヤー側で持つ状態はない。
     * 将来、プレイヤーごとにパス回数を数える場合などはここに処理を追加する。
     */
    public void pass() {
        // Phase 側で管理するため処理なし
    }

    /**
     * 能力を使用済みにする。
     *
     * @param params 能力に渡した内容（ログ用。使用済みかどうかの判定には使わない）
     */
    public void useAbility(String params) {
        this.ability_used = true;
    }

    /**
     * システムが自動でカードを1枚選ぶ（時間切れ時の自動選択に使う）。
     * 最も弱いカードを返す。手札がなければ null。
     *
     * @return 選んだカード（手札からは取り除かない）
     */
    public Card selectCard() {
        if (hand.isEmpty()) {
            return null;
        }
        return hand.get(0);
    }

    /** 手札にカードを1枚加える（並び順を保つ） */
    public void addCard(Card card) {
        hand.add(card);
        Collections.sort(hand);
    }

    /** 手札からカードを1枚取り除く（同じカードが複数あれば1枚だけ） */
    public void removeCard(Card card) {
        hand.remove(card);
    }

    public int getHandCount() {
        return hand.size();
    }

    /** 手札の最も弱いカード（なければ null） */
    public Card getWeakestCard() {
        return hand.isEmpty() ? null : hand.get(0);
    }

    /** 手札の最も強いカード（なければ null） */
    public Card getStrongestCard() {
        return hand.isEmpty() ? null : hand.get(hand.size() - 1);
    }

    /** 次のゲームのために手札・上がり・能力の状態を初期化する（役職・手番は別に決め直す） */
    public void resetForNewGame() {
        hand.clear();
        rank = null;
        ability_used = false;
        is_finished = false;
    }

    public String getUserName() {
        return user_name;
    }

    /** 手札（読み取り専用） */
    public List<Card> getHand() {
        return Collections.unmodifiableList(hand);
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public int getTurnOrder() {
        return turn_order;
    }

    public void setTurnOrder(int turn_order) {
        this.turn_order = turn_order;
    }

    public Rank getRank() {
        return rank;
    }

    public void setRank(Rank rank) {
        this.rank = rank;
    }

    public boolean isAbilityUsed() {
        return ability_used;
    }

    public void setAbilityUsed(boolean ability_used) {
        this.ability_used = ability_used;
    }

    public boolean isFinished() {
        return is_finished;
    }

    public void setFinished(boolean finished) {
        this.is_finished = finished;
    }

    @Override
    public String toString() {
        return user_name;
    }
}
