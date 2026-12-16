package jp.ac.shibaura_it.client.boundaries;

/**
 * クライアント画面の表示と画面遷移を担う境界。
 */
public interface Boundary {

    void setScreen();

    void reloadScreen(String screen, String data);

    void screenTransition(String destination);
}
