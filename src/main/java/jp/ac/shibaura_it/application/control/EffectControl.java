package jp.ac.shibaura_it.application.control;

import jp.ac.shibaura_it.application.entity.Card;
import jp.ac.shibaura_it.application.entity.Game;
import jp.ac.shibaura_it.application.entity.Player;

import java.util.ArrayList;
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
     * @param selected_cards 役職A・E は自分の手札から1枚、役職B は捨て札から1枚、C・D は空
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
            case "D" -> roleD(player);
            case "E" -> roleE(player, selected);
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

    /** D：ランダムな他プレイヤー1人の手札をすべて見る */
    private AbilityResult roleD(Player player) {
        List<Player> candidates = new ArrayList<>();
        for (Player p : game.getPlayers()) {
            if (p != player && !p.isFinished() && p.getHandCount() > 0) {
                candidates.add(p);
            }
        }
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException("手札を見られるプレイヤーがいません");
        }
        Player seen = candidates.get(game.getRandom().nextInt(candidates.size()));
        StringJoiner hand = new StringJoiner(" ");
        for (Card c : seen.getHand()) {
            hand.add(c.toCode());
        }
        Map<Player, String> priv = new LinkedHashMap<>();
        priv.put(player, seen.getUserName() + " の手札: " + hand);
        return new AbilityResult(player.getUserName() + " が役職Dの能力で " + seen.getUserName()
                + " の手札を見ました", priv);
    }

    /** E：選んだ1枚より強いカードを、他の各プレイヤーが持っているかを知る */
    private AbilityResult roleE(Player player, List<Card> selected) {
        Card base = requireOne(selected, "基準にするカードを1枚選んでください");
        if (!player.hasAll(List.of(base))) {
            throw new IllegalArgumentException("手札にないカードです");
        }
        boolean rev = game.isRevolution();
        int base_strength = JudgeControl.effectiveStrength(base, rev);
        StringJoiner sj = new StringJoiner(" / ");
        for (Player p : game.getPlayers()) {
            if (p == player || p.isFinished()) {
                continue;
            }
            boolean has = false;
            for (Card c : p.getHand()) {
                if (JudgeControl.effectiveStrength(c, rev) > base_strength) {
                    has = true;
                    break;
                }
            }
            sj.add(p.getUserName() + ": " + (has ? "あり" : "なし"));
        }
        Map<Player, String> priv = new LinkedHashMap<>();
        priv.put(player, base + " より強いカード → " + sj);
        return new AbilityResult(player.getUserName() + " が役職Eの能力を使いました", priv);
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
