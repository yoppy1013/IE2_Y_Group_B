
/**
 * ルーム画面とシステム内部の処理を仲介するクラス
 *
 * RoomScreenからの操作を受け取り、
 * ClientCommunicationを通じてサーバに処理を依頼する。
 */
class RoomBoundary {

    /**
     * @param {ClientCommunication} clientCommunication
     * @param {ScreenControl} screenControl
     */
    constructor(clientCommunication, screenControl) {

        this.clientCommunication = clientCommunication;
        this.screenControl = screenControl;

        // 対応する画面
        this.roomScreen = null;
    }

    /**
     * RoomScreenを設定する。
     * @param {RoomScreen} roomScreen
     */
    setRoomScreen(roomScreen) {
        this.roomScreen = roomScreen;
    }

    /**
     * ルーム待機画面を表示する。
     * @param {Object} roomInfo
     */
    setScreen(roomInfo) {

        if (this.roomScreen === null) {
            throw new Error("RoomScreenが設定されていません。");
        }

        this.roomScreen.setScreen(roomInfo);
    }

    /**
     * ゲーム開始をサーバに要求する。
     */
    startGame() {

        this.clientCommunication.sendMessage(
            JSON.stringify({
                type: "START_GAME_REQUEST"
            })
        );
    }

    /**
     * ルーム退出をサーバに要求する。
     */
    leaveRoom() {

        const confirmed = window.confirm(
            "ルームから退出しますか？"
        );

        if (!confirmed) {
            return;
        }

        this.clientCommunication.sendMessage(
            JSON.stringify({
                type: "LEAVE_ROOM_REQUEST"
            })
        );
    }

    /**
     * サーバから受信したメッセージを処理する。
     * @param {Object} message
     */
    handleServerMessage(message) {

        switch (message.type) {

            // ルーム情報の更新
            case "ROOM_INFO":
                this.setScreen(message.roomInfo);
                break;

            // ゲーム開始成功
            case "GAME_STARTED":
                this.screenControl.showGameScreen(
                    message.gameInfo
                );
                break;

            // ルーム退出成功
            case "ROOM_LEFT":
                this.screenControl.showMenuScreen();
                break;

            // ホスト退出によるルーム解散
            case "ROOM_DISSOLVED":
                this.roomScreen.showMessage(
                    "ホストが退出したため、ルームが解散されました。"
                );

                this.screenControl.showMenuScreen();
                break;

            // エラー発生
            case "ERROR":
                this.roomScreen.showMessage(
                    message.message
                );
                break;

            default:
                console.warn(
                    "未対応のメッセージです。",
                    message
                );
                break;
        }
    }
}
