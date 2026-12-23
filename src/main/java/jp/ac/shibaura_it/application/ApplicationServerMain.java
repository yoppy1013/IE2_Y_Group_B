package jp.ac.shibaura_it.application;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.Map;

/**
 * アプリケーションサーバの起動クラス（Spring Boot）。
 * <p>
 * クライアント管理サーバからの REST（http://localhost:8081/app/api/games）と、
 * クライアントとの WebSocket（ws://localhost:8081/app/game）を受け付ける。
 * <p>
 * プロファイル "app" を有効にして起動する（communication パッケージの @Profile("app") のクラスが有効になる）。
 * {@code @SpringBootApplication} は、このクラスがあるパッケージ（jp.ac.shibaura_it.application）の中だけを読み込むので、
 * クライアント管理サーバ・クライアントのクラスとは混ざらない。
 */
@SpringBootApplication
public class ApplicationServerMain {

    /** クライアント管理サーバ（8080, 8180）・クライアント（8082）と重ならない番号にする */
    public static final String SERVER_PORT = "8081";

    /** URL の先頭に付く名前（http://…:8081/app/api/games, ws://…:8081/app/game） */
    public static final String CONTEXT_PATH = "/app";

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(ApplicationServerMain.class);
        application.setAdditionalProfiles("app");
        // 3つのプログラムで application.properties が共通なので、このサーバの設定はここで決める
        // （起動オプション --server.port=8181 などで上書きできる）
        application.setDefaultProperties(Map.of(
                "server.port", SERVER_PORT,
                "server.servlet.context-path", CONTEXT_PATH,
                "spring.main.banner-mode", "off"));
        application.run(args);
    }
}
