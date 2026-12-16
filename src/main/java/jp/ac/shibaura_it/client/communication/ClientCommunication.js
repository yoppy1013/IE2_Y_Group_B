class ClientCommunication {

    /** Appに送る type。これ以外はCMに送る */
    static APP_TYPES = ["PLAY", "PASS", "SELECT", "ABILITY", "CONTINUE"];

    /** RoomBoundary.js の type → サーバの type。名前をそろえたら消してよい */
    static TYPE_ALIASES = {
        START_GAME_REQUEST: "START_GAME",
                LEAVE_ROOM_REQUEST: "LEAVE_ROOM"
    };

    /**
     * @param {string} serverUrl CMの接続先（例："ws://localhost:8083/lobby/ws"）
     * @param {ScreenControl} screenControl
     */
    constructor(serverUrl, screenControl) {
        this.serverUrl = serverUrl;
        this.screenControl = screenControl;

        // 接続していないときは null
        this.webSocket = null;
        this.appWebSocket = null;

        // AppへのJOINが成功したか
        this.isJoined = false;

        // ログイン中のユーザ名
        this.userName = null;

        // 参加中のルーム。ゲームが終わって待機画面に戻るときにも使う
        this.roomInfo = null;
    }

    /** @returns {boolean} CMとつながっていれば true */
    isConnected() {
        return this.webSocket !== null && this.webSocket.readyState === WebSocket.OPEN;
    }

    // ==================== 接続・切断 ====================

    /** CMに接続する。すでに接続していれば何もしない。 */
    connect() {
        if (this.webSocket !== null) {
            return;
        }

        const socket = new WebSocket(this.serverUrl);
        this.webSocket = socket;

        socket.addEventListener("message", event => this.receiveMessage(event.data));
        socket.addEventListener("close", () => this.onLobbyClosed(socket));
    }

    /** CMとAppの両方から切断する。 */
    disconnect() {
        const sockets = [this.appWebSocket, this.webSocket];

        // 先に null にしておくと、この後の close イベントが「想定外の切断」として扱われない
        this.appWebSocket = null;
        this.webSocket = null;
        this.isJoined = false;
        this.userName = null;
        this.roomInfo = null;

        sockets.forEach(socket => socket?.close());
    }

    /**
     * Appに接続し、最初に必ず必要な JOIN を送る（UC007）。
     * @param {Object} data GAME_STARTED の data（roomPassword・wsUrl・gameToken）
     */
    connectApp(data) {
        const socket = new WebSocket(data.wsUrl);
        const userName = this.userName;
        this.appWebSocket = socket;
        this.isJoined = false;

        socket.addEventListener("open", () => {
            if (socket !== this.appWebSocket) {
                return;
            }
                socket.send(JSON.stringify({
                        type: "JOIN",
                roomCode: data.roomPassword,
                userName: userName,
                gameToken: data.gameToken
            }));
        });

        // 閉じることにした接続から遅れて届いたメッセージは無視する
        socket.addEventListener("message", event => {
        if (socket === this.appWebSocket) {
            this.receiveMessage(event.data);
        }
        });

        socket.addEventListener("close", () => {
        if (socket === this.appWebSocket) {
            this.leaveGame("ゲームとの接続が切れました。");
        }
        });
    }

    /** CMとの接続が切れた（または最初から接続できなかった）ときの処理。 */
    onLobbyClosed(socket) {
        if (socket !== this.webSocket) {
            return;
        }

        this.webSocket = null;
        this.userName = null;
        this.roomInfo = null;

        // ゲーム中はAppとつながっていれば続けられるので、終わるまで画面は変えない
        if (this.appWebSocket === null) {
            this.showDisconnected();
        }
    }

    showDisconnected() {
        this.screenControl.showScreen("start");
        this.screenControl.showNotice("サーバに接続できません。ページを再読み込みしてください。");
    }

    /**
     * Appとの接続を閉じ、ゲームの前の画面に戻る。
     * @param {string} reason 画面に出す理由
     */
    leaveGame(reason) {
        const socket = this.appWebSocket;
        this.appWebSocket = null;
        this.isJoined = false;
        socket?.close();

        if (this.webSocket === null) {
            this.showDisconnected();
            return;
        }

        if (this.roomInfo === null) {
            // ゲーム中にルームが解散されていた
            this.screenControl.showScreen("menu");
        } else {
            this.showRoom();
        }
        this.screenControl.showNotice(reason);
    }

    // ==================== 送信 ====================

    /**
     * サーバにメッセージを送る。
     * @param {Object|string} msg type のあるオブジェクト、またはそのJSON文字列
     * @returns {boolean} 送信できたら true
     */
    sendMessage(msg) {
        const message = typeof msg === "string" ? JSON.parse(msg) : { ...msg };
        message.type = ClientCommunication.TYPE_ALIASES[message.type] ?? message.type;

        const socket = ClientCommunication.APP_TYPES.includes(message.type)
                ? this.appWebSocket
                : this.webSocket;

        if (socket === null || socket.readyState !== WebSocket.OPEN) {
            this.screenControl.showNotice("サーバに接続していないため、送信できませんでした。");
            return false;
        }

        socket.send(JSON.stringify(message));
        return true;
    }

    // ==================== 受信 ====================

    /**
     * 受信したメッセージを type ごとに振り分ける。
     * CMとAppの type は重ならないので、まとめて扱う。
     * @param {string} text 受信したJSON文字列
     */
    receiveMessage(text) {
        let message;

        try {
            message = JSON.parse(text);
        } catch {
            console.warn("JSONではないメッセージを無視しました。");
            return;
        }

        const data = message?.data ?? {};

        switch (message?.type) {

            // ---------- CM：アカウント（UC001〜003） ----------

            case "SIGN_UP_SUCCESS":
                this.screenControl.showScreen("login");
                this.screenControl.showNotice("新規登録が完了しました。");
                break;

            case "LOGIN_SUCCESS":
                this.userName = data.userName;
                this.screenControl.showScreen("menu");
                break;

            case "LOGOUT_SUCCESS":
                this.userName = null;
                this.roomInfo = null;
                this.screenControl.showScreen("start");
                break;

            // 入力した画面のまま、その画面にエラーを表示してもらう
            case "SIGN_UP_FAILED":
            case "LOGIN_FAILED":
            case "JOIN_FAILED":
                this.screenControl.sendToCurrentScreen(message);
                break;

            // ---------- CM：ルーム（UC004〜007） ----------

            case "ROOM_UPDATED":
                this.roomInfo = {
                        password: data.roomPassword,
                    members: data.members,
                    isHost: data.host === this.userName
                };
                // ゲーム中は覚えておくだけにする（待機画面に切り替わってしまうため）
                if (this.appWebSocket === null) {
                    this.showRoom();
                }
                break;

            case "LEFT_ROOM":
                this.roomInfo = null;
                this.screenControl.showScreen("menu");
                break;

            case "ROOM_DISSOLVED":
                this.roomInfo = null;
                if (this.appWebSocket === null) {
                    this.screenControl.showScreen("menu");
                    this.screenControl.showNotice("ホストが退出したため、ルームが解散されました。");
                }
                break;

            case "GAME_STARTED":
                this.connectApp(data);
                break;

            case "GAME_START_FAILED":
                this.screenControl.sendToScreen("room", {
                        type: "ERROR",
                    message: "ゲームを開始できませんでした。"
                });
                break;

            // ---------- CM：戦績（UC008） ----------

            case "GET_RESULTS_RESULT":
                this.screenControl.sendToScreen("result", message);
                break;

            // ---------- App：ゲーム中（UC101〜108） ----------

            case "JOINED":
                this.isJoined = true;
                this.screenControl.showScreen("battle");
                break;

            case "STATE":
                // RESULT の直後にも STATE が届く。表示すると結果画面が消えるので、続行の選択待ちの間は無視する
                if (!message.waitingContinue) {
                    this.screenControl.sendToScreen("battle", message);
                }
                break;

            case "NOTICE":
                this.screenControl.sendToScreen("battle", message);
                break;

            case "RESULT":
                this.screenControl.sendToScreen("result", message);
                break;

            case "ERROR":
                if (this.isJoined) {
                    this.screenControl.sendToCurrentScreen(message);
                } else {
                    // JOIN を断られた
                    this.leaveGame(message.message);
                }
                break;

            case "CLOSED":
                this.leaveGame(message.message);
                break;

            default:
                console.warn("未対応のメッセージです。", message);
                break;
        }
    }

    /** ルーム待機画面に、覚えているルームの情報を表示する（形は RoomBoundary.js に合わせている）。 */
    showRoom() {
        this.screenControl.sendToScreen("room", {
                type: "ROOM_INFO",
                roomInfo: this.roomInfo
        });
    }
}