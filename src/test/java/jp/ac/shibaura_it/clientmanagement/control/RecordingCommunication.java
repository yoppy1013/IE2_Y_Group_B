package jp.ac.shibaura_it.clientmanagement.control;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jp.ac.shibaura_it.clientmanagement.communication.ClientManagementCommunication;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Control のテスト用。送信と App への要求を実際には行わず、記録する。
 */
class RecordingCommunication extends ClientManagementCommunication {

    /** 送ったメッセージ（宛先のユーザ名と、解析した JSON） */
    record Sent(String to, JsonObject message) {
        String type() {
            return message.get("type").getAsString();
        }

        JsonObject data() {
            return message.getAsJsonObject("data");
        }
    }

    final List<Sent> sent = new ArrayList<>();
    final List<String> requestBodies = new ArrayList<>();
    final List<String> requestEndpoints = new ArrayList<>();

    /** App の応答。null なら要求を失敗させる */
    String appResponse = "{\"roomCode\":\"000000\",\"wsUrl\":\"ws://app:8081/app/game\"}";
    Runnable requestAction;

    RecordingCommunication() {
        super(null, new LoginUserList());
    }

    @Override
    public boolean sendMessage(LoginUser loginUser, String msg) {
        sent.add(new Sent(loginUser.getUserName(), JsonParser.parseString(msg).getAsJsonObject()));
        return true;
    }

    @Override
    public String sendRequest(String endpoint, Object body) throws IOException {
        requestEndpoints.add(endpoint);
        requestBodies.add(new com.google.gson.Gson().toJson(body));
        Runnable action = requestAction;
        requestAction = null;
        if (action != null) {
            action.run();
        }
        if (appResponse == null) {
            throw new IOException("App に接続できません（テスト）");
        }
        return appResponse;
    }

    List<Sent> sentOfType(String type) {
        return sent.stream().filter(s -> s.type().equals(type)).toList();
    }
}
