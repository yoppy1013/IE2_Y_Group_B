package jp.ac.shibaura_it.clientmanagement.entity;

/**
 * ルームの状態。
 * <p>
 * 設計図では Room の属性 {@code state: RoomState} として出てくるが、値の定義がないため、
 * UC005（ゲーム中は参加できない）と UC007（ゲーム中／待機中に setState する）から決めた。
 */
public enum RoomState {
    /** メンバーを待っている（参加できる） */
    WAITING,
    /** ゲーム中（参加できない） */
    IN_GAME
}
