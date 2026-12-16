package jp.ac.shibaura_it.client;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.Map;

/**
 * クライアントの起動クラス（Spring Boot）。
 * <p>
 * 画面のファイル（resources/client/static の HTML・CSS・JavaScript）をブラウザに配るだけの Web サーバを立ち上げる。
 * ブラウザで http://localhost:8082 を開くとスタート画面が表示される。
 * <p>
 * 画面の制御とサーバとの通信は、ブラウザの JavaScript（static/js）が行う。
 * <pre>
 * ブラウザ ── WebSocket ──→ クライアント管理サーバ（ws://localhost:8080/lobby/ws）
 *         └─ WebSocket ──→ アプリケーションサーバ（ゲームの開始時にクライアント管理サーバから URL が届く）
 * </pre>
 * {@code @SpringBootApplication} は、このクラスがあるパッケージ（jp.ac.shibaura_it.client）の中だけを読み込むので、
 * アプリケーションサーバ・クライアント管理サーバのクラスとは混ざらない。
 */
@SpringBootApplication
public class ClientMain {

    /** ブラウザで開くポート番号。クライアント管理サーバ（8080, 8180）・アプリケーションサーバ（8081, 8181）と重ならない番号にする。 */
    public static final String SERVER_PORT = "8082";

    /** 画面のファイルの置き場所。3つのプログラムで resources を共有しているので、client の下に分けて置く。 */
    public static final String STATIC_LOCATION = "classpath:/client/static/";

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(ClientMain.class);
        // 3つのプログラムで application.properties が共通なので、クライアントの設定はここで決める
        application.setDefaultProperties(Map.of(
                "server.port", SERVER_PORT,
                "spring.web.resources.static-locations", STATIC_LOCATION,
                "spring.main.banner-mode", "off"));
        application.run(args);
        System.out.println("クライアントを起動しました。ブラウザで http://localhost:" + SERVER_PORT + " を開いてください。");
    }
}
