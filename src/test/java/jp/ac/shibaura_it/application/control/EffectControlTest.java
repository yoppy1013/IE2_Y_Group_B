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
    void 役職D_他の1人の手札を本人だけに知らせ全員の手札は変わらない() {
        taro.setRole("D");
        List<Player> players = game.getPlayers();
        List<List<Card>> before = players.stream().map(p -> List.copyOf(p.getHand())).toList();
        effect.applyRoleAbility(taro, null, List.of());
        EffectControl.AbilityResult r = effect.getLastAbilityResult();
        assertEquals(before, players.stream().map(p -> List.copyOf(p.getHand())).toList());
        assertEquals(java.util.Set.of(taro), r.privates().keySet());
        Player seen = players.stream().filter(p -> p != taro)
                .filter(p -> r.privates().get(taro).startsWith(p.getUserName() + " の手札: "))
                .findFirst().orElseThrow();
        String expected = seen.getUserName() + " の手札: "
                + String.join(" ", seen.getHand().stream().map(Card::toCode).toList());
        assertEquals(expected, r.privates().get(taro));
        assertEquals("taro が役職Dの能力で " + seen.getUserName() + " の手札を見ました", r.notice());
    }

    @Test
    void 役職D_上がった人と手札のない人は対象外で自分の手札が1枚でも使える() {
        taro.setRole("D");
        taro.removeCard(Card.fromCode("H7"));
        taro.removeCard(Card.fromCode("D2"));
        jiro.setFinished(true);
        saburo.removeCard(Card.fromCode("H1"));
        saburo.removeCard(Card.fromCode("JK"));
        List<List<Card>> before = game.getPlayers().stream().map(p -> List.copyOf(p.getHand())).toList();
        for (int i = 0; i < 10; i++) {
            effect.applyRoleAbility(taro, null, List.of());
            assertEquals("hanako の手札: C4 C5", effect.getLastAbilityResult().privates().get(taro));
            assertEquals(java.util.Set.of(taro), effect.getLastAbilityResult().privates().keySet());
            assertEquals(before, game.getPlayers().stream().map(p -> List.copyOf(p.getHand())).toList());
        }
    }

    @Test
    void 役職D_対象がいなければ手札を変更せず失敗する() {
        taro.setRole("D");
        List<Player> players = game.getPlayers();
        hanako.setFinished(true);
        jiro.setFinished(true);
        saburo.removeCard(Card.fromCode("H1"));
        saburo.removeCard(Card.fromCode("JK"));
        List<List<Card>> before = players.stream().map(p -> List.copyOf(p.getHand())).toList();
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> effect.applyRoleAbility(taro, null, List.of()));
        assertEquals("手札を見られるプレイヤーがいません", error.getMessage());
        assertEquals(before, players.stream().map(p -> List.copyOf(p.getHand())).toList());
    }

    @Test
    void 役職E_はもうない() {
        hanako.setRole("E");
        assertThrows(IllegalArgumentException.class, () -> effect.applyRoleAbility(hanako, null, cards("C5")));
    }
}
