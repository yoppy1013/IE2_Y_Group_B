package jp.ac.shibaura_it.application.control;

import jp.ac.shibaura_it.application.entity.Card;
import jp.ac.shibaura_it.application.entity.Game;
import jp.ac.shibaura_it.application.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** EffectControl（カードの効果・役職能力）の単体テスト */
class EffectControlTest {

    private Game game;
    private EffectControl effect;
    private Player taro;
    private Player hanako;
    private Player jiro;
    private Player saburo;

    @BeforeEach
    void setUp() {
        taro = new Player("taro");
        hanako = new Player("hanako");
        jiro = new Player("jiro");
        saburo = new Player("saburo");
        List<Player> players = List.of(taro, hanako, jiro, saburo);
        for (int i = 0; i < players.size(); i++) {
            players.get(i).setTurnOrder(i + 1);
        }
        game = new Game("123456", taro, players, new Random(1));
        game.start();
        // テストしやすいように手札を決め直す
        for (Player p : players) {
            p.resetForNewGame();
        }
        hand(taro, "S3", "H7", "D2");
        hand(hanako, "C4", "C5");
        hand(jiro, "S6");
        hand(saburo, "H1", "JK");
        effect = new EffectControl(game);
    }

    private static void hand(Player p, String... codes) {
        for (String code : codes) {
            p.addCard(Card.fromCode(code));
        }
    }

    private static List<Card> cards(String... codes) {
        return java.util.Arrays.stream(codes).map(Card::fromCode).toList();
    }

    @Test
    void カード効果_8切り_7渡し_10捨て() {
        effect.applyCardEffect(taro, cards("S8"));
        assertEquals(EffectControl.CardEffect.EIGHT_CUT, effect.getLastEffect());
        effect.applyCardEffect(taro, cards("S7", "JK"));
        assertEquals(EffectControl.CardEffect.SEVEN_PASS, effect.getLastEffect());
        assertEquals(2, effect.getLastEffectCount());
        effect.applyCardEffect(taro, cards("S10"));
        assertEquals(EffectControl.CardEffect.TEN_DISCARD, effect.getLastEffect());
        effect.applyCardEffect(taro, cards("JK"));
        assertEquals(EffectControl.CardEffect.NONE, effect.getLastEffect());
    }

    @Test
    void 四枚出しで革命_もう一度で元に戻る() {
        assertFalse(game.isRevolution());
        effect.applyCardEffect(taro, cards("S5", "H5", "D5", "C5"));
        assertTrue(game.isRevolution());
        assertTrue(effect.isRevolutionHappened());
        effect.applyCardEffect(taro, cards("S6", "H6", "D6", "JK"));
        assertFalse(game.isRevolution());
    }

    @Test
    void 役職A_相手と1枚交換して枚数は変わらない() {
        taro.setRole("A");
        effect.applyRoleAbility(taro, hanako, cards("S3"));
        assertEquals(3, taro.getHandCount());
        assertEquals(2, hanako.getHandCount());
        assertTrue(hanako.getHand().contains(Card.fromCode("S3")));
        assertFalse(taro.getHand().contains(Card.fromCode("S3")));
        assertNotNull(effect.getLastAbilityResult().privates().get(hanako));
    }

    @Test
    void 役職A_相手なし_自分自身_手札にないカードは不可() {
        taro.setRole("A");
        assertThrows(IllegalArgumentException.class, () -> effect.applyRoleAbility(taro, null, cards("S3")));
        assertThrows(IllegalArgumentException.class, () -> effect.applyRoleAbility(taro, taro, cards("S3")));
        assertThrows(IllegalArgumentException.class, () -> effect.applyRoleAbility(taro, hanako, cards("S4")));
        assertEquals(3, taro.getHandCount());
    }

    @Test
    void 役職B_捨て札から1枚拾う() {
        taro.setRole("B");
        game.getField().place(cards("S9"), jiro);
        game.getField().place(cards("S12"), hanako); // S9 は捨て札へ
        effect.applyRoleAbility(taro, null, cards("S9"));
        assertTrue(taro.getHand().contains(Card.fromCode("S9")));
        assertTrue(game.getField().getDiscardCard().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> effect.applyRoleAbility(taro, null, cards("S12")));
    }

    @Test
    void 役職B_前フェーズの捨て札は拾えず場には残る() {
        taro.setRole("B");
        game.getField().place(cards("S8"), jiro);
        game.getField().clear();
        game.getField().discard(cards("S3"));

        assertThrows(IllegalArgumentException.class, () -> effect.applyRoleAbility(taro, null, cards("S8")));
        assertTrue(game.getField().getDiscardCard().contains(Card.fromCode("S8")));
        effect.applyRoleAbility(taro, null, cards("S3"));
        assertFalse(game.getField().getDiscardCard().contains(Card.fromCode("S3")));
    }

    @Test
    void 次のゲームでは公開捨て札をリセットする() {
        game.getField().discard(cards("S3"));
        game.nextGame();
        assertTrue(game.getField().getDiscardCard().isEmpty());
        assertTrue(game.getField().getPhaseDiscardCard().isEmpty());
    }

    @Test
    void 役職C_最弱カードが最強カードと同じ数字になる() {
        taro.setRole("C");
        effect.applyRoleAbility(taro, null, List.of());
        assertFalse(taro.getHand().contains(Card.fromCode("S3")));
        assertTrue(taro.getHand().contains(Card.fromCode("S2"))); // マークはそのまま、数字は2
        assertEquals(3, taro.getHandCount());
    }

    @Test
    void 役職C_最強がジョーカーならジョーカーになる() {
        saburo.setRole("C");
        effect.applyRoleAbility(saburo, null, List.of());
        assertEquals(2, saburo.getHand().stream().filter(Card::isJoker).count());
    }

    @Test
    void 役職D_選んだカードを交換し全員の枚数は変わらない() {
        taro.setRole("D");
        hand(taro, "H8");
        List<Player> players = game.getPlayers();
        List<Integer> counts = players.stream().map(Player::getHandCount).toList();
        effect.applyRoleAbility(taro, null, cards("S3", "H7"));
        EffectControl.AbilityResult r = effect.getLastAbilityResult();
        assertEquals(counts, players.stream().map(Player::getHandCount).toList());
        assertFalse(taro.getHand().contains(Card.fromCode("S3")));
        assertFalse(taro.getHand().contains(Card.fromCode("H7")));
        assertTrue(players.stream().filter(p -> p != taro)
                .anyMatch(p -> p.getHand().contains(Card.fromCode("S3"))));
        assertTrue(players.stream().filter(p -> p != taro)
                .anyMatch(p -> p.getHand().contains(Card.fromCode("H7"))));
        assertNotNull(r.privates().get(taro));
    }

    @Test
    void 役職D_相手のカードが少なければ交換枚数を減らす() {
        taro.setRole("D");
        hand(taro, "H8", "D9");
        hanako.removeCard(Card.fromCode("C5"));
        jiro.setFinished(true);
        saburo.setFinished(true);
        assertEquals(1, effect.getRoleDExchangeCount(taro));
        effect.applyRoleAbility(taro, null, cards("S3"));
        assertTrue(taro.getHand().contains(Card.fromCode("C4")));
        assertTrue(hanako.getHand().contains(Card.fromCode("S3")));
        assertEquals(5, taro.getHandCount());
        assertEquals(1, hanako.getHandCount());
        assertEquals(cards("S6"), jiro.getHand());
        assertEquals(cards("H1", "JK"), saburo.getHand());
    }

    @Test
    void 役職D_不正な選択や交換相手なしでは手札を変更しない() {
        taro.setRole("D");
        hand(taro, "H8");
        List<Player> players = game.getPlayers();
        List<List<Card>> before = players.stream().map(p -> List.copyOf(p.getHand())).toList();
        for (List<Card> selection : List.of(cards("S3"), cards("S3", "S3"), cards("S3", "C4"))) {
            assertThrows(IllegalArgumentException.class, () -> effect.applyRoleAbility(taro, null, selection));
            assertEquals(before, players.stream().map(p -> List.copyOf(p.getHand())).toList());
        }
        hanako.setFinished(true);
        jiro.setFinished(true);
        saburo.setFinished(true);
        assertThrows(IllegalArgumentException.class, () -> effect.applyRoleAbility(taro, null, List.of()));
        assertEquals(before, players.stream().map(p -> List.copyOf(p.getHand())).toList());
    }

    @Test
    void 役職E_はもうない() {
        hanako.setRole("E");
        assertThrows(IllegalArgumentException.class, () -> effect.applyRoleAbility(hanako, null, cards("C5")));
    }
}
