package jp.ac.shibaura_it.application.control;

import jp.ac.shibaura_it.application.entity.Card;
import jp.ac.shibaura_it.application.entity.Field;
import jp.ac.shibaura_it.application.entity.Game;
import jp.ac.shibaura_it.application.entity.GameState;
import jp.ac.shibaura_it.application.entity.Player;

import java.util.List;

/**
 * カードを出せるか・パスできるか・能力を使えるか・ゲームが終わったかを判定する（クラス図 JudgeControl）。
 *
 * 出せる組のルール：
 *   ・同じ数字のカード 1〜4 枚（ジョーカーは任意の数字の代わりになる）
 *   ・場にカードがあるときは、同じ枚数で、より強い組だけ出せる（革命中は強さが逆）
 *   ・ジョーカー1枚だけで出すと最強（革命中も最強）。場のジョーカー単体には何も出せない
 *
 * 「自分の手番かどうか」は GameControl が判定する（JudgeControl は手番を持たないため）。
 */
public class JudgeControl {

    /** 組が正しくないことを表す setNumber の戻り値 */
    public static final int INVALID = -1;
    /** ジョーカー単体を表す setNumber の戻り値 */
    public static final int JOKER_ONLY = 0;

    private final Game game;

    public JudgeControl(Game game) {
        this.game = game;
    }

    /**
     * カードを出せるか。
     *
     * @param player 出す人
     * @param cards  出すカード
     * @return 出せれば true
     */
    public boolean canPlay(Player player, List<Card> cards) {
        return checkPlay(player, cards) == null;
    }

    /**
     * カードを出せない理由を返す（出せるなら null）。画面に表示するエラー文に使う。
     */
    public String checkPlay(Player player, List<Card> cards) {
        if (game.getState() != GameState.PLAYING) {
            return "現在はカードを出せません";
        }
        if (player.isFinished()) {
            return "すでに上がっています";
        }
        if (game.getPhase().hasPassed(player)) {
            return "このフェーズではすでにパスしています";
        }
        if (cards == null || cards.isEmpty()) {
            return "カードが選ばれていません";
        }
        if (cards.size() > 4) {
            return "一度に出せるのは4枚までです";
        }
        if (!player.hasAll(cards)) {
            return "手札にないカードが含まれています";
        }
        if (setNumber(cards) == INVALID) {
            return "同じ数字のカードしか同時に出せません";
        }
        Field field = game.getField();
        if (field.isEmpty()) {
            return null;
        }
        List<Card> top = field.getLatest();
        if (cards.size() != top.size()) {
            return "場と同じ枚数（" + top.size() + "枚）で出してください";
        }
        if (!isStronger(cards, top, game.isRevolution())) {
            return "場のカードより強いカードを出してください";
        }
        return null;
    }

    /**
     * パスできるか。まだ上がっておらず、このフェーズでまだパスしていなければパスできる（親もパスできる）。
     */
    public boolean canPass(Player player) {
        return game.getState() == GameState.PLAYING
                && !player.isFinished()
                && !game.getPhase().hasPassed(player)
                && !game.getField().isEmpty();
    }

    /**
     * 能力を使えるか。役職があり、上がっておらず、このフェーズでまだ使っていなければ使える。
     */
    public boolean canUseAbility(Player player) {
        return game.getState() == GameState.PLAYING
                && player.getRole() != null
                && !player.isFinished()
                && !player.isAbilityUsed()
                && !game.getPhase().hasPassed(player);
    }

    /** 3人が上がった（残り1人以下になった）らゲーム終了 */
    public boolean isGameFinished() {
        return game.getActivePlayers().size() <= 1;
    }

    // ---------- 以下は他のクラスからも使う判定用の関数 ----------

    /**
     * 組の数字を求める。
     *
     * @return 組の数字（1〜13）。ジョーカーのみなら JOKER_ONLY、同じ数字でなければ INVALID
     */
    public static int setNumber(List<Card> cards) {
        if (cards == null || cards.isEmpty()) {
            return INVALID;
        }
        int number = JOKER_ONLY;
        for (Card card : cards) {
            if (card.isJoker()) {
                continue;
            }
            if (number == JOKER_ONLY) {
                number = card.getNumber();
            } else if (number != card.getNumber()) {
                return INVALID;
            }
        }
        return number;
    }

    /**
     * 出す組が場の組より強いか（枚数が同じことは呼び出し側で確認しておく）。
     *
     * @param cards      出す組
     * @param top        場の組
     * @param revolution 革命中か
     */
    public static boolean isStronger(List<Card> cards, List<Card> top, boolean revolution) {
        int top_number = setNumber(top);
        int new_number = setNumber(cards);
        if (top_number == JOKER_ONLY) {
            return false; // ジョーカー単体には何も出せない
        }
        if (new_number == JOKER_ONLY) {
            return true; // ジョーカー単体は最強
        }
        int diff = Card.strengthOf(new_number) - Card.strengthOf(top_number);
        return revolution ? diff < 0 : diff > 0;
    }

    /**
     * 革命を考えたカード1枚の強さ。大きいほど強い。ジョーカーは常に最強。
     * 役職C（最弱・最強のカード）と役職E（より強いカードを持つか）で使う。
     */
    public static int effectiveStrength(Card card, boolean revolution) {
        if (card.isJoker()) {
            return Card.JOKER_STRENGTH;
        }
        int s = card.getStrength();
        return revolution ? (Card.JOKER_STRENGTH - s) : s;
    }
}
