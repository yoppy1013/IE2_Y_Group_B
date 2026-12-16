package jp.ac.shibaura_it.application.control;

import jp.ac.shibaura_it.application.entity.Field;
import jp.ac.shibaura_it.application.entity.Phase;
import jp.ac.shibaura_it.application.entity.Player;

/**
 * フェーズの開始・終了を管理する（クラス図 PhaseControl / UC105）。
 */
public class PhaseControl {

    private final Phase phase;
    private final Field field;

    public PhaseControl(Phase phase, Field field) {
        this.phase = phase;
        this.field = field;
    }

    /**
     * 新しいフェーズを始める。
     *
     * @param parent このフェーズの親（最初にカードを出す人）
     */
    public void startPhase(Player parent) {
        phase.reset();
        phase.setParent(parent);
    }

    /** 場が流れる条件（最後に出した人以外の全員がパス）を満たしているか */
    public boolean isPhaseFinished() {
        phase.setLastPlayer(field.getLastPlayer());
        return phase.isAllPassed();
    }

    /** フェーズを終える（場を流し、パスの記録を消す） */
    public void endPhase() {
        field.clear();
        phase.reset();
    }

    public Phase getPhase() {
        return phase;
    }

    public Field getField() {
        return field;
    }
}
