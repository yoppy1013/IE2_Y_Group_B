package jp.ac.shibaura_it.application.control;

import jp.ac.shibaura_it.application.entity.Card;
import jp.ac.shibaura_it.application.entity.Game;
import jp.ac.shibaura_it.application.entity.Player;
import jp.ac.shibaura_it.application.entity.Suit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JudgeControl の単体テスト */
class JudgeControlTest {

    private Game game;
    private JudgeControl judge;
    private Player taro;
    private Player hanako;

    @BeforeEach
    void setUp() {
        taro = new Player("taro");
        hanako = new Player("hanako");
        List<Player> players = List.of(taro, hanako, new Player("jiro"), new Player("saburo"));
        for (int i = 0; i < players.size(); i++) {
            players.get(i).setTurnOrder(i + 1);
        }
        game = new Game("123456", taro, players, new Random(1));
        game.start();
        judge = new JudgeControl(game);
    }

    private static Card c(String code) {
        return Card.fromCode(code);
    }

    @Test
    void 組の数字の判定() {
        assertEquals(5, JudgeControl.setNumber(List.of(c("S5"), c("H5"))));
        assertEquals(5, JudgeControl.setNumber(List.of(c("S5"), c("JK"))));
        assertEquals(JudgeControl.JOKER_ONLY, JudgeControl.setNumber(List.of(c("JK"))));
        assertEquals(JudgeControl.INVALID, JudgeControl.setNumber(List.of(c("S5"), c("H6"))));
        assertEquals(JudgeControl.INVALID, JudgeControl.setNumber(List.of()));
    }

    @Test
    void 強さの比較_通常と革命() {
        assertTrue(JudgeControl.isStronger(List.of(c("S2")), List.of(c("H1")), false));
        assertFalse(JudgeControl.isStronger(List.of(c("S3")), List.of(c("H4")), false));
        assertTrue(JudgeControl.isStronger(List.of(c("S3")), List.of(c("H4")), true));
        assertFalse(JudgeControl.isStronger(List.of(c("S4")), List.of(c("H4")), false)); // 同じ強さは出せない
    }

    @Test
    void ジョーカー単体は最強で_場のジョーカー単体には何も出せない() {
        assertTrue(JudgeControl.isStronger(List.of(c("JK")), List.of(c("S2")), false));
        assertTrue(JudgeControl.isStronger(List.of(c("JK")), List.of(c("S3")), true));
        assertFalse(JudgeControl.isStronger(List.of(c("S2")), List.of(c("JK")), false));
    }

    @Test
    void 場と枚数が違うと出せない() {
        Player p = game.getPlayers().get(0);
        Card first = p.getHand().get(0);
        game.getField().place(List.of(c("S3"), c("H3")), hanako);
        assertNotNull(judge.checkPlay(p, List.of(first)));
    }

    @Test
    void 手札にないカード_違う数字の組は出せない() {
        Player p = game.getPlayers().get(0);
        Card not_mine = null;
        for (Card card : Game.createDeck()) {
            if (!p.getHand().contains(card)) {
                not_mine = card;
                break;
            }
        }
        assertFalse(judge.canPlay(p, List.of(not_mine)));
        assertFalse(judge.canPlay(p, List.of()));
        assertTrue(judge.canPlay(p, List.of(p.getHand().get(0))));
    }

    @Test
    void パスと能力はフェーズ内で1度まで() {
        Player p = game.getPlayers().get(0);
        p.setRole("A");
        assertFalse(judge.canPass(p)); // 場が空のときはパスできない
        game.getField().place(List.of(c("S3")), hanako);
        assertTrue(judge.canPass(p));
        assertTrue(judge.canUseAbility(p));
        p.useAbility("{}");
        assertFalse(judge.canUseAbility(p));
        game.getPhase().addPass(p);
        assertFalse(judge.canPass(p));
    }

    @Test
    void 残り1人でゲーム終了() {
        assertFalse(judge.isGameFinished());
        game.getPlayers().get(0).setFinished(true);
        game.getPlayers().get(1).setFinished(true);
        assertFalse(judge.isGameFinished());
        game.getPlayers().get(2).setFinished(true);
        assertTrue(judge.isGameFinished());
    }

    @Test
    void 革命中の実質の強さ() {
        assertTrue(JudgeControl.effectiveStrength(c("S3"), true) > JudgeControl.effectiveStrength(c("S2"), true));
        assertEquals(Card.JOKER_STRENGTH, JudgeControl.effectiveStrength(c("JK"), true));
        assertTrue(JudgeControl.effectiveStrength(new Card(Suit.CLUB, 2), false) > JudgeControl.effectiveStrength(c("S3"), false));
    }
}
