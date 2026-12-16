package jp.ac.shibaura_it.clientmanagement;

import jp.ac.shibaura_it.clientmanagement.communication.ClientManagementCommunication;
import jp.ac.shibaura_it.clientmanagement.control.AccountControl;
import jp.ac.shibaura_it.clientmanagement.control.DisconnectControl;
import jp.ac.shibaura_it.clientmanagement.control.ResultControl;
import jp.ac.shibaura_it.clientmanagement.control.RoomControl;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.entity.RoomList;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.socket.config.annotation.EnableWebSocket;

import java.util.Map;

/**
 * クライアント管理サーバの起動クラス（Spring Boot）。
 * <p>
 * クライアントとの WebSocket（ws://localhost:8083/lobby/ws）を受け付ける。
 * ClientManagementCommunication は WebSocketConfigurer なので、Bean にして {@code @EnableWebSocket} を付けると
 * 自分を /lobby/ws に登録する。
 * <p>
 * プロファイル "clientmanagement" を有効にして起動する（application-clientmanagement.properties が読まれる）。
 * {@code @SpringBootApplication} は、このクラスがあるパッケージ（jp.ac.shibaura_it.clientmanagement）の中だけを読み込むので、
 * アプリケーションサーバ・クライアントのクラスとは混ざらない。
 */
@SpringBootApplication
@EnableWebSocket
public class ClientManagementMain {

    /**
     * アプリケーションサーバ（8081）・クライアント（8082）と重ならない番号にする。
     * 8080 はほかのソフトがよく使っていて起動に失敗しやすいので避けた
     */
    public static final String SERVER_PORT = "8083";

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(ClientManagementMain.class);
        application.setAdditionalProfiles("clientmanagement");
        // 3つのプログラムで application.properties が共通なので、このサーバの設定はここで決める
        // （起動オプション --server.port=8183 などで上書きできる）
        application.setDefaultProperties(Map.of(
                "server.port", SERVER_PORT,
                "spring.main.banner-mode", "off"));
        application.run(args);
    }

    // ---- entity（ログイン中のユーザ・ルームの一覧は、サーバ全体で1つずつ） ----

    @Bean
    public LoginUserList loginUserList() {
        return new LoginUserList();
    }

    @Bean
    public RoomList roomList() {
        return new RoomList();
    }

    // ---- communication ----

    /**
     * @param appServerUrl アプリケーションサーバの REST の基準 URL（application-clientmanagement.properties の app.url）
     */
    @Bean
    public ClientManagementCommunication clientManagementCommunication(
            @Value("${app.url:http://localhost:8081/app}") String appServerUrl, LoginUserList loginUserList) {
        return new ClientManagementCommunication(appServerUrl, loginUserList);
    }

    // ---- control ----
    // ClientManagementCommunication から呼び出す部分は、まだ通信クラス側で「判断待ち」になっている

    @Bean
    public AccountControl accountControl(LoginUserList loginUserList, ClientManagementCommunication communication) {
        AccountControl control = new AccountControl(loginUserList, communication);
        communication.setAccountControl(control);
        return control;
    }

    @Bean
    public RoomControl roomControl(RoomList roomList, ClientManagementCommunication communication) {
        RoomControl control = new RoomControl(roomList, communication);
        communication.setRoomControl(control);
        return control;
    }

    @Bean
    public DisconnectControl disconnectControl(LoginUserList loginUserList, AccountControl accountControl,
                                               RoomControl roomControl, ClientManagementCommunication communication) {
        DisconnectControl control = new DisconnectControl(loginUserList, accountControl, roomControl);
        communication.setDisconnectControl(control);
        return control;
    }

    @Bean
    public ResultControl resultControl(ClientManagementCommunication communication) {
        ResultControl control = new ResultControl(communication);
        communication.setResultControl(control);
        return control;
    }
}
