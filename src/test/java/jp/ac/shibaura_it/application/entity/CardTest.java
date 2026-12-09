package jp.ac.shibaura_it.application.entity;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Card・Game の山札の単体テスト */
class CardTest {

    @Test
    void 強さは3が最弱で2が最強_ジョーカーはさらに上() {
        assertEquals(1, new Card(Suit.SPADE, 3).getStrength());
        assertEquals(11, new Card(Suit.SPADE, 13).getStrength());
        assertEquals(12, new Card(Suit.SPADE, 1).getStrength());
        assertEquals(13, new Card(Suit.SPADE, 2).getStrength());
        assertEquals(Card.JOKER_STRENGTH, Card.joker().getStrength());
        assertTrue(new Card(Suit.HEART, 2).compareTo(new Card(Suit.HEART, 1)) > 0);
        assertTrue(Card.joker().compareTo(new Card(Suit.HEART, 2)) > 0);
    }

    @Test
    void 通信用コードとの相互変換() {
        assertEquals("S3", new Card(Suit.SPADE, 3).toCode());
        assertEquals("H10", new Card(Suit.HEART, 10).toCode());
        assertEquals("JK", Card.joker().toCode());
        assertEquals(new Card(Suit.DIAMOND, 12), Card.fromCode("D12"));
        assertTrue(Card.fromCode("JK").isJoker());
    }

    @Test
    void 不正なコードは例外() {
        assertThrows(IllegalArgumentException.class, () -> Card.fromCode("X3"));
        assertThrows(IllegalArgumentException.class, () -> Card.fromCode("S14"));
        assertThrows(IllegalArgumentException.class, () -> Card.fromCode("S"));
        assertThrows(IllegalArgumentException.class, () -> Card.fromCode(null));
    }

    @Test
    void 山札はジョーカー1枚を含む重複なしの53枚() {
        List<Card> deck = Game.createDeck();
        assertEquals(53, deck.size());
        assertEquals(53, new HashSet<>(deck).size());
        assertEquals(1, deck.stream().filter(Card::isJoker).count());
    }

    @Test
    void プレイヤーは持っていないカードを出せない() {
        Player p = new Player("taro");
        p.addCard(new Card(Suit.SPADE, 5));
        assertFalse(p.playCards(List.of(new Card(Suit.HEART, 5))));
        assertEquals(1, p.getHandCount());
        assertTrue(p.playCards(List.of(new Card(Suit.SPADE, 5))));
        assertEquals(0, p.getHandCount());
    }
}
