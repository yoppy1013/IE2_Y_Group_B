package jp.ac.shibaura_it.application.entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 場（クラス図 Field）。
 *
 * current_cards : 場の一番上にある（最後に出された）カード
 * last_player   : 最後にカードを出したプレイヤー
 * discard_card  : このゲームの捨て札（流れたカードと10捨てで捨てたカード）。全員に公開する
 * phase_discard_card : このフェーズに捨てられ、役職Bが拾えるカード
 */
public class Field {

    private final List<Card> current_cards = new ArrayList<>();
    private Player last_player;
    private final List<Card> discard_card = new ArrayList<>();
    private final List<Card> phase_discard_card = new ArrayList<>();

    /**
     * 場にカードを出す。それまで場にあったカードは捨て札へ移す。
     *
     * @param cards  出すカード
     * @param player 出したプレイヤー
     */
    public void place(List<Card> cards, Player player) {
        discard_card.addAll(current_cards);
        phase_discard_card.addAll(current_cards);
        current_cards.clear();
        current_cards.addAll(cards);
        last_player = player;
    }

    /** 10捨てなどで捨てたカードを捨て札に加える */
    public void discard(List<Card> cards) {
        discard_card.addAll(cards);
        phase_discard_card.addAll(cards);
    }

    /** このフェーズの捨て札から1枚取り除く（役職B）。取り除けたら true */
    public boolean takeFromDiscard(Card card) {
        if (!phase_discard_card.remove(card)) {
            return false;
        }
        discard_card.remove(card);
        return true;
    }

    /** 場を流し、このフェーズの取得可能な捨て札を消す（公開捨て札はゲームの間ずっと残す） */
    public void clear() {
        discard_card.addAll(current_cards);
        current_cards.clear();
        last_player = null;
        phase_discard_card.clear();
    }

    /** 新しいゲームを始めるときに、場と捨て札をすべて消す */
    public void resetAll() {
        current_cards.clear();
        discard_card.clear();
        phase_discard_card.clear();
        last_player = null;
    }

    /** 場の一番上のカード（読み取り専用） */
    public List<Card> getLatest() {
        return Collections.unmodifiableList(current_cards);
    }

    public boolean isEmpty() {
        return current_cards.isEmpty();
    }

    public Player getLastPlayer() {
        return last_player;
    }

    /** このゲームの捨て札（読み取り専用） */
    public List<Card> getDiscardCard() {
        return Collections.unmodifiableList(discard_card);
    }

    /** このフェーズに捨てられたカード（読み取り専用） */
    public List<Card> getPhaseDiscardCard() {
        return Collections.unmodifiableList(phase_discard_card);
    }
}
