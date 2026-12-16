package jp.ac.shibaura_it.application.entity;

/**
 * ゲームの状態（クラス図 GameState）。
 * WAITING : 参加者の接続待ち、または結果表示後にホストの選択（続行／終了）を待っている
 * PLAYING : 対戦中（カード交換・7渡し・10捨ての選択待ちも含む）
 * FINISHED: ゲームを終了した（ルーム画面へ戻る）
 */
public enum GameState {
    WAITING,
    PLAYING,
    FINISHED
}
