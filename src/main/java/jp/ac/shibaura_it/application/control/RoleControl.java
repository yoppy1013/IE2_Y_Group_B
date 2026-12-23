package jp.ac.shibaura_it.application.control;

import jp.ac.shibaura_it.application.entity.Player;
import jp.ac.shibaura_it.application.entity.Rank;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * 役職と手番を割り振る（クラス図 RoleControl / UC104）。
 *
 * 役職は A〜E の5種類から、4人に重ならないようにランダムに割り振る（1つは誰にも割り振られない）。
 * 手番は1戦目はランダム、2戦目以降は前のゲームの身分順（大富豪 → 富豪 → 貧民 → 大貧民）。
 */
public class RoleControl {

    /** 役職は4種類（4人に1つずつ、重複なしで割り振る。DB の game_results.role も A〜D） */
    private final List<String> role_list = List.of("A", "B", "C", "D");
    private final Random random;

    public RoleControl(Random random) {
        this.random = random;
    }

    /** 役職をランダムに割り振る（全員異なる役職になる） */
    public void assignRoles(List<Player> players) {
        if (players.size() > role_list.size()) {
            throw new IllegalArgumentException("役職の種類より参加者が多いです");
        }
        List<String> roles = new ArrayList<>(role_list);
        Collections.shuffle(roles, random);
        for (int i = 0; i < players.size(); i++) {
            players.get(i).setRole(roles.get(i));
        }
    }

    /**
     * 手番を割り振る（Player.turn_order に 1〜4 を設定する）。
     *
     * @param players   参加者（このリスト自体の並びは変えない）
     * @param game_count これから始めるのが何戦目か
     */
    public void assignTurnOrder(List<Player> players, int game_count) {
        List<Player> order = new ArrayList<>(players);
        if (game_count <= 1) {
            Collections.shuffle(order, random);
        } else {
            // 前のゲームの身分順。身分がない人（通常はいない）は最後
            order.sort(Comparator.comparingInt(p -> p.getRank() == null ? Rank.values().length : p.getRank().ordinal()));
        }
        for (int i = 0; i < order.size(); i++) {
            order.get(i).setTurnOrder(i + 1);
        }
    }

    public List<String> getRoleList() {
        return role_list;
    }

    /** 役職の説明（画面表示用） */
    public static String describe(String role) {
        if (role == null) {
            return "";
        }
        return switch (role) {
            case "A" -> "指定したプレイヤーと手札を1枚交換する（自分は選択、相手はランダム）";
            case "B" -> "このフェーズの捨て札から1枚を手札に加える";
            case "C" -> "手札の最弱カード1枚を、手札の最強カードと同じ数字にする";
            case "D" -> "上がっていない他のプレイヤーからランダムに1人の手札を自分だけが見る（カード選択は不要）";
            default -> "";
        };
    }
}
