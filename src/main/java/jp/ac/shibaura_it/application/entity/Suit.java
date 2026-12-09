package jp.ac.shibaura_it.application.entity;

/**
 * カードのマーク（クラス図 Suit）。
 * 通信では1文字のコード（S / C / H / D）で表す。
 */
public enum Suit {
    SPADE("S"),
    CLUB("C"),
    HEART("H"),
    DIAMOND("D");

    /** 通信用の1文字コード */
    private final String code;

    Suit(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    /**
     * 1文字コードからマークを求める。
     *
     * @param code "S" / "C" / "H" / "D"
     * @return 対応するマーク
     * @throws IllegalArgumentException 該当するマークがない場合
     */
    public static Suit fromCode(String code) {
        for (Suit suit : values()) {
            if (suit.code.equals(code)) {
                return suit;
            }
        }
        throw new IllegalArgumentException("不明なマークです: " + code);
    }
}
