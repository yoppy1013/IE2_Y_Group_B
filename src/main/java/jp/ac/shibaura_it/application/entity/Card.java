package jp.ac.shibaura_it.application.entity;

import java.util.Objects;

/**
 * トランプ1枚（クラス図 Card）。
 *
 * 数字は 1（A）〜13（K）。ジョーカーは suit = null, number = 0 とする。
 * 強さ（革命なし）は 3 が最弱、2 が最強、ジョーカーはさらに上とする。
 *
 * 通信では「マーク1文字＋数字」のコードで表す（例: "S3", "H10", "D1"）。ジョーカーは "JK"。
 * 一度作ったカードは変更しない（役職Cで数字を変えるときは新しい Card を作って差し替える）。
 */
public final class Card implements Comparable<Card> {

    /** ジョーカーの通信用コード */
    public static final String JOKER_CODE = "JK";
    /** ジョーカーの強さ */
    public static final int JOKER_STRENGTH = 14;

    private final Suit suit;
    private final int number;
    private final boolean is_joker;

    /**
     * 通常のカードを作る。
     *
     * @param suit   マーク
     * @param number 数字（1〜13）
     */
    public Card(Suit suit, int number) {
        if (suit == null) {
            throw new IllegalArgumentException("マークが指定されていません");
        }
        if (number < 1 || number > 13) {
            throw new IllegalArgumentException("数字は1〜13で指定してください: " + number);
        }
        this.suit = suit;
        this.number = number;
        this.is_joker = false;
    }

    /** ジョーカー専用のコンストラクタ */
    private Card() {
        this.suit = null;
        this.number = 0;
        this.is_joker = true;
    }

    /** ジョーカーを作る */
    public static Card joker() {
        return new Card();
    }

    /**
     * 通信用コードからカードを作る。
     *
     * @param code "S3"・"H10"・"JK" など
     * @return カード
     * @throws IllegalArgumentException 形式が正しくない場合
     */
    public static Card fromCode(String code) {
        if (code == null || code.length() < 2) {
            throw new IllegalArgumentException("カードの形式が正しくありません: " + code);
        }
        if (JOKER_CODE.equals(code)) {
            return joker();
        }
        Suit suit = Suit.fromCode(code.substring(0, 1));
        try {
            return new Card(suit, Integer.parseInt(code.substring(1)));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("カードの形式が正しくありません: " + code, e);
        }
    }

    /** 通信用コードを返す */
    public String toCode() {
        return is_joker ? JOKER_CODE : suit.getCode() + number;
    }

    /**
     * 革命なしでの強さを返す。
     * 3 → 1, 4 → 2, …, K → 11, A → 12, 2 → 13, ジョーカー → 14。
     */
    public int getStrength() {
        if (is_joker) {
            return JOKER_STRENGTH;
        }
        return strengthOf(number);
    }

    /**
     * 数字から強さを求める（ジョーカー以外）。
     *
     * @param number 1〜13
     * @return 強さ（1〜13）
     */
    public static int strengthOf(int number) {
        // 3〜13 は 1〜11、1（A）は 12、2 は 13
        return (number >= 3) ? number - 2 : number + 11;
    }

    /**
     * 強さで比較する（革命は考えない）。強さが同じならマーク順で並べる。
     *
     * @param other 比較相手
     * @return this が弱ければ負、強ければ正
     */
    @Override
    public int compareTo(Card other) {
        int diff = Integer.compare(getStrength(), other.getStrength());
        if (diff != 0) {
            return diff;
        }
        if (is_joker || other.is_joker) {
            return 0;
        }
        return suit.compareTo(other.suit);
    }

    public Suit getSuit() {
        return suit;
    }

    public int getNumber() {
        return number;
    }

    public boolean isJoker() {
        return is_joker;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Card card)) {
            return false;
        }
        return number == card.number && is_joker == card.is_joker && suit == card.suit;
    }

    @Override
    public int hashCode() {
        return Objects.hash(suit, number, is_joker);
    }

    @Override
    public String toString() {
        return toCode();
    }
}
