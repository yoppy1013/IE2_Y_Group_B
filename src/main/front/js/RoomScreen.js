
/**
 * ルーム待機画面を管理するクラス
 * 画面表示とユーザー操作の受付を担当する。
 */
class RoomScreen {

    /**
     * @param {RoomBoundary} roomBoundary
     */
    constructor(roomBoundary) {
        this.roomBoundary = roomBoundary;

        // HTML要素
        this.roomPassword = document.getElementById("room-password");
        this.memberList = document.getElementById("member-list");
        this.startButton = document.getElementById("start-button");
        this.leaveButton = document.getElementById("leave-button");
        this.statusMessage = document.getElementById("status-message");

        // ボタンのイベントを登録
        this.startButton.addEventListener(
            "click",
            () => this.onStartButtonClick()
        );

        this.leaveButton.addEventListener(
            "click",
            () => this.onLeaveButtonClick()
        );
    }

    /**
     * ルーム待機画面を初期表示する。
     * @param {Object} roomInfo ルーム情報
     */
    setScreen(roomInfo) {
        this.updateRoomInfo(roomInfo);
    }

    /**
     * ルーム情報を画面に反映する。
     * @param {Object} roomInfo ルーム情報
     */
    updateRoomInfo(roomInfo) {

        // 合言葉を表示
        this.roomPassword.textContent = roomInfo.password;

        // メンバー一覧を更新
        this.memberList.replaceChildren();

        roomInfo.members.forEach(member => {
            const listItem = document.createElement("li");
            listItem.textContent = member;
            this.memberList.appendChild(listItem);
        });

        // ホスト以外はゲーム開始できない
        this.startButton.disabled = !roomInfo.isHost;
    }

    /**
     * ゲーム開始ボタンが押されたときの処理。
     */
    onStartButtonClick() {
        this.roomBoundary.startGame();
    }

    /**
     * ルーム退出ボタンが押されたときの処理。
     */
    onLeaveButtonClick() {
        this.roomBoundary.leaveRoom();
    }

    /**
     * メッセージを画面に表示する。
     * @param {string} message
     */
    showMessage(message) {
        this.statusMessage.textContent = message;
    }
}
