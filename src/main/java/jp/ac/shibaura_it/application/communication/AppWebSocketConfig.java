package jp.ac.shibaura_it.application.communication;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.socket.server.standard.ServerEndpointExporter;

/**
 * AppCommunication（@ServerEndpoint）を Spring Boot の Tomcat に登録する設定（クラス図にない補助クラス）。
 *
 * プロファイル "app"（ApplicationServerMain で起動したとき）だけ有効。
 * jp.ac.shibaura_it.Main など他のサーバを起動したときに、アプリケーションサーバの機能が混ざらないようにするため。
 */
@Configuration
@Profile("app")
public class AppWebSocketConfig {

    @Bean
    public ServerEndpointExporter serverEndpointExporter() {
        ServerEndpointExporter exporter = new ServerEndpointExporter();
        // AppCommunication は Spring の Bean にせず、接続ごとに新しいインスタンスを作らせる
        exporter.setAnnotatedEndpointClasses(AppCommunication.class);
        return exporter;
    }
}
