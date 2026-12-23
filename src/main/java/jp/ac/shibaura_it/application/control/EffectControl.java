package jp.ac.shibaura_it.application.control;

import jp.ac.shibaura_it.application.entity.Card;
import jp.ac.shibaura_it.application.entity.Game;
import jp.ac.shibaura_it.application.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * カードの特殊効果と役職能力を適用する（クラス図 EffectControl / UC101・UC106）。
 *
 * カードの特殊効果（applyCardEffect）:
 *   8切り : 8 の組を出すと場が流れる（GameControl がフェーズを終える）
 *   7渡し : 7 の組を出した枚数だけ、次の人にカードを渡す（選択は UC103）
 *   10捨て: 10 の組を出した枚数だけ、カードを捨てる（選択は UC103）
 *   革命  : 4枚の組を出すと強さが逆になる（もう一度4枚出すと戻る）
 *   ※ジョーカーを含む組は、組の数字の効果が出る（例: 8＋JK は8切り）。ジョーカー単体は効果なし
 *
 * どちらのメソッドも結果を戻り値ではなくフィールド（last_effect / last_ability_result）に残す。
 * 能力の入力が正しくない場合は IllegalArgumentException を投げ、手札などは一切変更しない。
 */
public class EffectControl {

    /** 出したカードで起きる効果（革命は別に revolution_happened で表す） */
    public enum CardEffect {
        NONE, EIGHT_CUT, SEVEN_PASS, TEN_DISCARD
    }

    /**
     * 能力の結果。
     *
     * @param notice   全員に知らせる文
     * @param privates 本人などにだけ知らせる文（プレイヤー → 文）
     */
    public record AbilityResult(String notice, Map<Player, String> privates) {
    }

    private final Game game;

    private CardEffect last_effect = CardEffect.NONE;
    /** 7渡し・10捨てで渡す／捨てる枚数 */
    private int last_effect_count;
    private boolean revolution_happened;
    private AbilityResult last_ability_result;

    public EffectControl(Game game) {
        this.game = game;
    }

    /**
     * 出したカードの効果を判定し、革命なら強さを反転する。
     * 7渡し・10捨てのカード選択と8切りの場流しは、結果を見て GameControl が行う。
     */
    public void applyCardEffect(Player player, List<Card> cards) {
        last_effect = CardEffect.NONE;
        last_effect_count = 0;
        revolution_happened = false;

        if (cards.size() >= 4) {
            game.toggleRevolution();
            revolution_happened = true;
        }
        switch (JudgeControl.setNumber(cards)) {
            case 8 -> last_effect = CardEffect.EIGHT_CUT;
            case 7 -> {
                last_effect = CardEffect.SEVEN_PASS;
                last_effect_count = cards.size();
            }
            case 10 -> {
                last_effect = CardEffect.TEN_DISCARD;
                last_effect_count = cards.size();
            }
            default -> last_effect = CardEffect.NONE;
        }
    }

    /**
     * 役職能力を適用する。
     *
     * @param player        能力を使う人
     * @param target        役職A の交換相手（他の役職では null）
     * @param selected_cards 役職A は自分の手札から1枚、役職B は捨て札から1枚、
     *                       役職D は自分の手札から交換枚数分（getRoleDExchangeCount）、C は空
     * @throws IllegalArgumentException 入力が正しくない、または能力を使える状況でない場合
     */
    public void applyRoleAbility(Player player, Player target, List<Card> selected_cards) {
        List<Card> selected = (selected_cards == null) ? List.of() : selected_cards;
        String role = player.getRole();
        if (role == null) {
            throw new IllegalArgumentException("役職が割り振られていません");
        }
        last_ability_result = switch (role) {
            case "A" -> roleA(player, target, selected);
            case "B" -> roleB(player, selected);
            case "C" -> roleC(player);
            case "D" -> roleD(player, selected);
            default -> throw new IllegalArgumentException("不明な役職です: " + role);
        };
    }

    /** A：指定したプレイヤーと手札を1枚交換（自分のカードは選択、相手のカードはランダム） */
    private AbilityResult roleA(Player player, Player target, List<Card> selected) {
        if (target == null || target == player) {
            throw new IllegalArgumentException("交換する相手を選んでください");
        }
        if (target.isFinished() || target.getHandCount() == 0) {
            throw new IllegalArgumentException(target.getUserName() + " はすでに上がっています");
        }
        Card mine = requireOne(selected, "渡すカードを1枚選んでください");
        if (!player.hasAll(List.of(mine))) {
            throw new IllegalArgumentException("手札にないカードです");
        }
        List<Card> target_hand = target.getHand();
        Card theirs = target_hand.get(game.getRandom().nextInt(target_hand.size()));

        player.removeCard(mine);
        target.removeCard(theirs);
        player.addCard(theirs);
        target.addCard(mine);

        Map<Player, String> priv = new LinkedHashMap<>();
        priv.put(player, target.getUserName() + " に " + mine + " を渡し、" + theirs + " を受け取りました");
        priv.put(target, player.getUserName() + " の能力で " + theirs + " を渡し、" + mine + " を受け取りました");
        return new AbilityResult(player.getUserName() + " が役職Aの能力で " + target.getUserName()
                + " と手札を1枚交換しました", priv);
    }

    /** B：このフェーズの捨て札から1枚を手札に加える */
    private AbilityResult roleB(Player player, List<Card> selected) {
        Card card = requireOne(selected, "手札に加える捨て札を1枚選んでください");
        if (!game.getField().takeFromDiscard(card)) {
            throw new IllegalArgumentException("そのカードは捨て札にありません");
        }
        player.addCard(card);
        return new AbilityResult(player.getUserName() + " が役職Bの能力で捨て札から " + card
                + " を手札に加えました", Map.of());
    }

    /** C：手札の最弱カード1枚を、手札の最強カードと同じ数字にする（マークはそのまま。最強がジョーカーならジョーカーになる） */
    private AbilityResult roleC(Player player) {
        if (player.getHandCount() < 2) {
            throw new IllegalArgumentException("手札が2枚以上ないと使えません");
        }
        boolean rev = game.isRevolution();
        Card weakest = null;
        Card strongest = null;
        for (Card c : player.getHand()) {
            if (weakest == null || JudgeControl.effectiveStrength(c, rev) < JudgeControl.effectiveStrength(weakest, rev)) {
                weakest = c;
            }
            if (strongest == null || JudgeControl.effectiveStrength(c, rev) > JudgeControl.effectiveStrength(strongest, rev)) {
                strongest = c;
            }
        }
        if (JudgeControl.effectiveStrength(weakest, rev) == JudgeControl.effectiveStrength(strongest, rev)) {
            throw new IllegalArgumentException("最弱カードと最強カードが同じ強さのため使えません");
        }
        Card changed = strongest.isJoker() ? Card.joker() : new Card(weakest.getSuit(), strongest.getNumber());
        player.removeCard(weakest);
        player.addCard(changed);

        Map<Player, String> priv = new LinkedHashMap<>();
        priv.put(player, weakest + " が " + changed + " に変わりました");
        return new AbilityResult(player.getUserName() + " が役職Cの能力で最弱カードを強化しました", priv);
    }

    /**
     * 役職D で交換する枚数を返す（画面で「何枚選ぶか」を表示するときにも使う）。
     * 自分の手札の半分（小数点以下切り捨て）。上がっていない他プレイヤーの手札の合計がそれより少なければ、その合計。
     *
     * @return 交換枚数。0 なら能力を使えない
     */
    public int getRoleDExchangeCount(Player player) {
        int half = player.getHandCount() / 2;
        int others = 0;
        for (Player p : game.getPlayers()) {
            if (p != player && !p.isFinished()) {
                others += p.getHandCount();
            }
        }
        return Math.min(half, others);
    }

    /**
     * D：自分の手札の半分（小数点以下切り捨て）を、上がっていない他プレイヤー全員の手札のうちランダムなカードと交換する。
     * 渡すカードは自分で選び、受け取るカードと、渡したカードの行き先はランダムに決まる。
     * 交換の前後で、全員の手札枚数は変わらない。
     */
    private AbilityResult roleD(Player player, List<Card> selected) {
        if (player.getHandCount() < 2) {
            throw new IllegalArgumentException("手札が2枚以上ないと使えません");
        }
        int count = getRoleDExchangeCount(player);
        if (count == 0) {
            throw new IllegalArgumentException("交換できるプレイヤーがいません");
        }
        if (selected.size() != count) {
            throw new IllegalArgumentException("交換に出すカードを " + count + " 枚選んでください");
        }
        // 選んだカードがすべて手札にあり、同じカードを2回選んでいないか確かめる
        List<Card> rest = new ArrayList<>(player.getHand());
        for (Card c : selected) {
            if (!rest.remove(c)) {
                throw new IllegalArgumentException("手札にないカード、または同じカードが選ばれています");
            }
        }

        // 他プレイヤー全員の手札をまとめ、ランダムに count 枚選ぶ
        List<Player> owners = new ArrayList<>();
        List<Card> pool = new ArrayList<>();
        for (Player p : game.getPlayers()) {
            if (p != player && !p.isFinished()) {
                for (Card c : p.getHand()) {
                    owners.add(p);
                    pool.add(c);
                }
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < pool.size(); i++) {
            order.add(i);
        }
        Collections.shuffle(order, game.getRandom());

        // 渡すカードの順番もランダムにして、受け取ったカードの持ち主に1枚ずつ渡す
        List<Card> giving = new ArrayList<>(selected);
        Collections.shuffle(giving, game.getRandom());

        List<Card> received = new ArrayList<>();
        Map<Player, List<Card>> lost = new LinkedHashMap<>();
        Map<Player, List<Card>> gained = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            Player owner = owners.get(order.get(i));
            Card taken = pool.get(order.get(i));
            Card given = giving.get(i);
            received.add(taken);
            lost.computeIfAbsent(owner, k -> new ArrayList<>()).add(taken);
            gained.computeIfAbsent(owner, k -> new ArrayList<>()).add(given);
        }

        // ここまで手札は変更していない。ここから一度に入れ替える
        for (Card c : selected) {
            player.removeCard(c);
        }
        for (Map.Entry<Player, List<Card>> e : lost.entrySet()) {
            for (Card c : e.getValue()) {
                e.getKey().removeCard(c);
            }
        }
        for (Card c : received) {
            player.addCard(c);
        }
        for (Map.Entry<Player, List<Card>> e : gained.entrySet()) {
            for (Card c : e.getValue()) {
                e.getKey().addCard(c);
            }
        }

        Map<Player, String> priv = new LinkedHashMap<>();
        priv.put(player, joinCards(selected) + " を渡し、" + joinCards(received) + " を受け取りました");
        for (Player p : lost.keySet()) {
            priv.put(p, player.getUserName() + " の能力で " + joinCards(lost.get(p)) + " を渡し、"
                    + joinCards(gained.get(p)) + " を受け取りました");
        }
        return new AbilityResult(player.getUserName() + " が役職Dの能力で手札を " + count
                + " 枚交換しました", priv);
    }

    private static String joinCards(List<Card> cards) {
        StringJoiner joiner = new StringJoiner(", ");
        for (Card c : cards) {
            joiner.add(c.toString());
        }
        return joiner.toString();
    }

    private static Card requireOne(List<Card> selected, String message) {
        if (selected.size() != 1) {
            throw new IllegalArgumentException(message);
        }
        return selected.get(0);
    }

    public CardEffect getLastEffect() {
        return last_effect;
    }

    public int getLastEffectCount() {
        return last_effect_count;
    }

    public boolean isRevolutionHappened() {
        return revolution_happened;
    }

    public AbilityResult getLastAbilityResult() {
        return last_ability_result;
    }
}
