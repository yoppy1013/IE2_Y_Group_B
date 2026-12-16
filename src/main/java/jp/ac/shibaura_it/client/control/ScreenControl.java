package jp.ac.shibaura_it.client.control;

import jp.ac.shibaura_it.client.boundaries.Boundary;
import jp.ac.shibaura_it.client.communication.ClientCommunication;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * クライアントの画面を管理するクラス（クラス図 ScreenControl）。
 * <p>
 * 現在の画面（Boundary）を1つ持ち、その表示を指示する。
 * ボタンの処理や画面ごとの切り替え（screenTransition など）は Boundary が行う。
 * <pre>
 * ScreenControl screen_control = new ScreenControl(main_frame, cc);
 * screen_control.setCurrentScreen(boundary);
 * screen_control.showScreen();
 * </pre>
 */
public class ScreenControl {

    /** 現在の画面。通信のスレッドからも参照されるため volatile にする */
    private volatile Boundary current_screen;

    /** 画面を載せる土台のパネル */
    private final JPanel main_frame;

    /** サーバとの通信。クラス図の関連に合わせて保持する（クラス図の3つのメソッドでは使わない） */
    private final ClientCommunication cc;

    /**
     * @param main_frame 画面を載せる土台のパネル
     * @param cc         サーバとの通信（Boundary に渡すものと同じインスタンス）
     * @throws IllegalArgumentException 引数が null のとき
     */
    public ScreenControl(JPanel main_frame, ClientCommunication cc) {
        if (main_frame == null || cc == null) {
            throw new IllegalArgumentException("main_frame と cc は null にできません");
        }
        this.main_frame = main_frame;
        this.cc = cc;
    }

    /**
     * 現在の画面を表示する。
     * Swing の部品は専用のスレッド（EDT）で操作する必要があるため、
     * 通信のスレッドなどから呼ばれたときは EDT に処理を任せて先に戻る。
     *
     * @throws IllegalStateException 現在の画面が設定されていないとき
     */
    public void showScreen() {
        Boundary screen = current_screen;
        if (screen == null) {
            throw new IllegalStateException("先に setCurrentScreen で画面を設定してください");
        }
        if (SwingUtilities.isEventDispatchThread()) {
            display(screen);
        } else {
            SwingUtilities.invokeLater(() -> {
                if (screen == current_screen) {
                    display(screen);
                }
            });
        }
    }

    /**
     * 現在の画面を設定する。表示は {@link #showScreen()} で行う。
     *
     * @param current_screen 現在の画面
     * @throws IllegalArgumentException current_screen が null のとき
     */
    public void setCurrentScreen(Boundary current_screen) {
        if (current_screen == null) {
            throw new IllegalArgumentException("current_screen は null にできません");
        }
        this.current_screen = current_screen;
    }

    /** @return 現在の画面。まだ設定されていなければ null */
    public Boundary getCurrentScreen() {
        return current_screen;
    }

    /** 画面を組み立てて、土台のパネルを描き直す（EDT で呼ぶ） */
    private void display(Boundary screen) {
        screen.setScreen();
        main_frame.revalidate();
        main_frame.repaint();
    }
}
