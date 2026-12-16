package jp.ac.shibaura_it.application.entity;

/**
 * 身分（クラス図 Rank）。上がった順に DAIHUGO → FUGO → HINMIN → DAIHINMIN となる。
 */
public enum Rank {
    DAIHUGO("大富豪"),
    FUGO("富豪"),
    HINMIN("貧民"),
    DAIHINMIN("大貧民");

    /** 画面表示用の名前 */
    private final String display_name;

    Rank(String display_name) {
        this.display_name = display_name;
    }

    public String getDisplayName() {
        return display_name;
    }

    /**
     * 上がった順位（0始まり）から身分を求める。
     *
     * @param order 0 なら1番目に上がった人
     * @return 身分
     */
    public static Rank ofOrder(int order) {
        return values()[order];
    }
}
