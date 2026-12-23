// =====================================================================
// Boundary：画面の制御
//
// ・ボタンの操作を受け取り、入力を確認してからサーバに送る。
// ・サーバから届いたメッセージを見て、どの画面を表示するかを決める。
// ・画面の表示そのものは ScreenView（screen-view.js）に任せる。
//
// メッセージの形（班で決めたもの）
//   クライアント管理サーバ（ClientManagementCommunication）：{"type":"LOGIN","data":{...}}
//   アプリケーションサーバ（AppCommunication・GameControl）： {"type":"PLAY","cards":[...]}
// =====================================================================

// ---- 画面の名前（index.html の各画面の id は「（名前）-screen」） ----
const ScreenName = Object.freeze({
    START: "start",          // スタート画面
    REGISTER: "register",    // 新規登録画面（UC001）
    LOGIN: "login",          // ログイン画面（UC002）
    MAIN: "main",            // メインメニュー画面
    ROOM_JOIN: "roomJoin",   // ルーム参加画面（UC005）
    ROOM: "room",            // ルーム待機画面（UC004〜UC007）
    STATS: "stats",          // 戦績画面（UC008）
    BATTLE: "battle",        // ゲーム画面（UC101〜UC106）
    RESULT: "result",        // 結果画面（UC107, UC108）
});

// ---- クライアント管理サーバとのメッセージの種類（ClientManagementCommunication の定数と揃える） ----
const LobbyType = Object.freeze({
    // クライアント → サーバ
    SIGN_UP: "SIGN_UP",
    LOGIN: "LOGIN",
    LOGOUT: "LOGOUT",
    CREATE_ROOM: "CREATE_ROOM",
    JOIN_ROOM: "JOIN_ROOM",
    LEAVE_ROOM: "LEAVE_ROOM",
    START_GAME: "START_GAME",
    GET_RESULTS: "GET_RESULTS",
    // サーバ → クライアント
    SIGN_UP_SUCCESS: "SIGN_UP_SUCCESS",
    SIGN_UP_FAILED: "SIGN_UP_FAILED",
    LOGIN_SUCCESS: "LOGIN_SUCCESS",
    LOGIN_FAILED: "LOGIN_FAILED",
    SIGN_UP_RESULT: "SIGN_UP_RESULT",
    LOGIN_RESULT: "LOGIN_RESULT",
    LOGOUT_RESULT: "LOGOUT_RESULT",
    ROOM_UPDATED: "ROOM_UPDATED",
    JOIN_FAILED: "JOIN_FAILED",
    LEFT_ROOM: "LEFT_ROOM",
    ROOM_DISSOLVED: "ROOM_DISSOLVED",
    GAME_STARTED: "GAME_STARTED",
    START_FAILED: "START_FAILED",
    RESULTS: "RESULTS",
    ERROR: "ERROR",
    LOGOUT_SUCCESS: "LOGOUT_SUCCESS",
    GAME_START_FAILED: "GAME_START_FAILED",
    GET_RESULTS_RESULT: "GET_RESULTS_RESULT",
});

// ---- アプリケーションサーバとのメッセージの種類（AppCommunication・GameControl と揃える） ----
const GameType = Object.freeze({
    // クライアント → サーバ
    JOIN: "JOIN",
    PLAY: "PLAY",
    PASS: "PASS",
    SELECT: "SELECT",
    ABILITY: "ABILITY",
    CONTINUE: "CONTINUE",
    // サーバ → クライアント
    JOINED: "JOINED",
    STATE: "STATE",
    NOTICE: "NOTICE",
    RESULT: "RESULT",
    CLOSED: "CLOSED",
    ERROR: "ERROR",
});

/** 結果コードの成功（サーバの "result"） */
const SUCCESS = "SUCCESS";

/** App の身分の名前（順位 1〜4） */
const RANK_NAMES = ["DAIHUGO", "FUGO", "HINMIN", "DAIHINMIN"];

// ---- 画面に出す文言（要求仕様書の文言。サーバ側の ClientManagementText と揃える） ----
const ClientText = Object.freeze({
    EMPTY_INPUT: "ユーザ名とパスワードを入力してください。",
    INVALID_FORMAT: "ユーザ名とパスワードは半角英数字20文字以内で入力してください。",
    EMPTY_ROOM_ID: "ルームIDを入力してください。",
    LOBBY_UNAVAILABLE: "クライアント管理サーバに接続できません。",
    LOBBY_LOST: "クライアント管理サーバとの接続が切れました。",
    APP_UNAVAILABLE: "アプリケーションサーバに接続できませんでした。",
    APP_LOST: "アプリケーションサーバとの接続が切れました。",
    NO_CARDS: "カードを選んでください。",
});

/** ユーザ名・パスワードの形式（半角英数字20文字以内）。UC001・UC002 の代替フロー。 */
const INPUT_PATTERN = /^[A-Za-z0-9]{1,20}$/;

/**
 * 「戻る」などのボタンで開いてよい画面と、その画面を開ける元の画面。
 * ここにない切り替えは、サーバの応答を受けて Boundary が決める（ログイン成功→メインメニュー、など）。
 */
const OPEN_FROM = Object.freeze({
    [ScreenName.START]: [ScreenName.REGISTER, ScreenName.LOGIN],
    [ScreenName.REGISTER]: [ScreenName.START, ScreenName.LOGIN],
    [ScreenName.LOGIN]: [ScreenName.START, ScreenName.REGISTER],
    [ScreenName.MAIN]: [ScreenName.ROOM_JOIN, ScreenName.STATS],
    [ScreenName.ROOM_JOIN]: [ScreenName.MAIN],
});

class Boundary {

    /**
     * @param screen_view           画面の表示を受け持つもの（showScreen, updateScreen, showNotice を持つ）
     * @param communication_factory (url, listener) => 通信 を返す関数
     * @param lobby_url             クライアント管理サーバの URL
     */
    constructor(screen_view, communication_factory, lobby_url) {
        this.screen_view = screen_view;
        this.communication_factory = communication_factory;
        this.lobby_url = lobby_url;

        this.lobby_communication = null;
        this.app_communication = null;
        this.current_screen = ScreenName.START;
        this.user_name = null;   // ログイン中のユーザ名
        this.room_info = null;   // 最後に届いたルームの状態（ROOM_UPDATED の data）
        this.last_state = null;  // 最後に届いたゲームの状態（STATE）
    }

    // =================================================================
    // 開始
    // =================================================================

    /** 画面を開いたときに呼ぶ。クライアント管理サーバに接続し、スタート画面を表示する。 */
    start() {
        this.showScreen(ScreenName.START);
        this.connectLobby();
    }

    // =================================================================
    // ボタンの操作（ロビー）
    // =================================================================

    /** 「戻る」などのボタンで画面を切り替える。 */
    openScreen(screen_name) {
        if (screen_name === ScreenName.STATS && this.current_screen === ScreenName.MAIN) {
            this.getResults();      // 戦績は届いてから表示する（UC008）
            return;
        }
        const from = OPEN_FROM[screen_name];
        if (!from || !from.includes(this.current_screen)) {
            console.warn(`${this.current_screen} から ${screen_name} には移動できません`);
            return;
        }
        if (screen_name === ScreenName.MAIN) {
            this.showScreen(ScreenName.MAIN, this.mainData());
        } else {
            this.showScreen(screen_name);
        }
    }

    /** 新規登録（UC001） */
    signUp(input_user_name, input_password) {
        this.sendAccount(LobbyType.SIGN_UP, input_user_name, input_password);
    }

    /** ログイン（UC002） */
    login(input_user_name, input_password) {
        this.sendAccount(LobbyType.LOGIN, input_user_name, input_password);
    }

    /** ログアウト（UC003） */
    logout() {
        this.sendToLobby(LobbyType.LOGOUT);
    }

    /** ルームを作成する（UC004） */
    createRoom() {
        this.sendToLobby(LobbyType.CREATE_ROOM);
    }

    /** ルームに参加する（UC005） */
    joinRoom(input_room_id) {
        const room_id = (input_room_id || "").trim();
        if (!room_id) {
            this.showNotice(ClientText.EMPTY_ROOM_ID, true);
            return;
        }
        this.sendToLobby(LobbyType.JOIN_ROOM, { roomPassword: room_id });
    }

    /** ルームから退出する（UC006） */
    leaveRoom() {
        this.sendToLobby(LobbyType.LEAVE_ROOM);
    }

    /** ホストがゲームを開始する（UC007） */
    startGame() {
        this.sendToLobby(LobbyType.START_GAME);
    }

    /** 戦績を取得する（UC008） */
    getResults() {
        this.sendToLobby(LobbyType.GET_RESULTS);
    }

    /** ユーザ名・パスワードの入力を確認する。問題がなければ null、あれば画面に出す文言を返す。 */
    static validateInput(input_user_name, input_password) {
        if (!input_user_name || !input_password) {
            return ClientText.EMPTY_INPUT;
        }
        if (!INPUT_PATTERN.test(input_user_name) || !INPUT_PATTERN.test(input_password)) {
            return ClientText.INVALID_FORMAT;
        }
        return null;
    }

    sendAccount(type, input_user_name, input_password) {
        const user_name = (input_user_name || "").trim();
        const error = Boundary.validateInput(user_name, input_password);
        if (error) {
            this.showNotice(error, true);
            return;
        }
        this.sendToLobby(type, { userName: user_name, password: input_password });
    }

    // =================================================================
    // ボタンの操作（ゲーム）
    // =================================================================

    /** カードを出す（UC101）。選択待ち（7渡し・10捨て・カード交換）のときは、選んだカードを渡す（UC103） */
    playCards(card_codes) {
        if (!card_codes.length) {
            this.showNotice(ClientText.NO_CARDS, true);
            return;
        }
        const is_selecting = this.last_state && this.last_state.select;
        this.sendToApp({ type: is_selecting ? GameType.SELECT : GameType.PLAY, cards: card_codes });
    }

    /** パス（UC102） */
    pass() {
        this.sendToApp({ type: GameType.PASS });
    }

    /** 役職の能力を使う（UC106）。target・cards は役職によっては使わない */
    useAbility(target_name, card_codes) {
        const message = { type: GameType.ABILITY, cards: card_codes };
        if (target_name) {
            message.target = target_name;
        }
        this.sendToApp(message);
    }

    /** ホストが続行（true）・終了（false）を選ぶ（UC108） */
    continueGame(is_continue) {
        this.sendToApp({ type: GameType.CONTINUE, continue: is_continue });
    }

    // =================================================================
    // クライアント管理サーバから届いたもの
    // =================================================================

    receiveFromLobby(message) {
        const data = message.data || {};
        switch (message.type) {
            case LobbyType.SIGN_UP_SUCCESS:
                this.showScreen(ScreenName.LOGIN);
                this.showNotice("新規登録が完了しました。", false);
                break;

            case LobbyType.SIGN_UP_FAILED:
                this.showNotice(data.message, true);
                break;

            case LobbyType.LOGIN_SUCCESS:
                this.user_name = data.userName;
                this.showScreen(ScreenName.MAIN, this.mainData());
                break;

            case LobbyType.LOGIN_FAILED:
                this.showNotice(data.message, true);
                break;
            case LobbyType.LOGOUT_SUCCESS:
                this.closeApp();
                this.user_name = null;
                this.room_info = null;
                this.last_state = null;
                this.showScreen(ScreenName.START);
                break;

            case LobbyType.ROOM_UPDATED:
                this.receiveRoomUpdated(data);
                break;
            case LobbyType.JOIN_FAILED:
                this.showNotice(data.message || this.joinFailureMessage(data.result), true);
                break;
            case LobbyType.START_FAILED:
                this.showNotice(data.message || "ゲームを開始できませんでした。", true);
                break;
            case LobbyType.GAME_START_FAILED:
                this.showNotice("ゲームを開始できませんでした。", true);
                break;
            case LobbyType.LEFT_ROOM:
                this.room_info = null;
                this.showScreen(ScreenName.MAIN, this.mainData());
                break;
            case LobbyType.ROOM_DISSOLVED:
                this.room_info = null;
                this.closeApp();
                this.showScreen(ScreenName.MAIN, this.mainData());
                this.showNotice(data.message, true);
                break;
            case LobbyType.GAME_STARTED:
                this.joinGame(data.wsUrl, data.roomPassword, data.gameToken);
                break;
            case LobbyType.GET_RESULTS_RESULT:
                if (data.error) {
                    this.showNotice(data.error, true);
                } else {
                    this.showScreen(ScreenName.STATS, this.statsData(data.results || []));
                }
                break;
            case LobbyType.ERROR:
                this.showNotice(data.message, true);
                break;
            default:
                console.warn("知らない種類のメッセージです", message);
        }
    }

    /** JOIN_FAILED の result コードを、ルーム参加画面で表示する文言にする。 */
    joinFailureMessage(result) {
        const messages = {
            EMPTY_INPUT: ClientText.EMPTY_ROOM_ID,
            NOT_FOUND: "指定されたルームが見つかりません。",
            FULL: "ルームが満員です。",
            IN_GAME: "ゲーム中のルームには参加できません。",
            ALREADY_IN_ROOM: "すでにルームに参加しています。",
        };
        return messages[result] || "ルームに参加できませんでした。";
    }

    /** 戦績 API のユーザ別・ゲーム別行を、戦績画面が表示する集計にする。 */
    statsData(results) {
        const records = [...results];
        const rankCounts = [0, 0, 0, 0];
        let rankTotal = 0;
        let rankedGames = 0;
        for (const record of records) {
            const order = Number(record.order);
            if (Number.isInteger(order) && order >= 1 && order <= rankCounts.length) {
                rankCounts[order - 1]++;
                rankTotal += order;
                rankedGames++;
            }
        }

        records.sort((a, b) => String(b.finishedAt || "").localeCompare(String(a.finishedAt || "")));
        const rankTitles = {
            DAIHUGO: "大富豪",
            FUGO: "富豪",
            HINMIN: "貧民",
            DAIHINMIN: "大貧民",
        };
        return {
            totalGames: records.length,
            winRate: records.length
                ? Math.round((records.filter(record => Number(record.order) === 1).length / records.length) * 100)
                : 0,
            averageRank: rankedGames ? rankTotal / rankedGames : 0,
            hasHistory: records.length > 0,
            message: records.length ? "" : "戦績がありません。",
            rankCounts,
            recent: records.map(record => ({
                playedAt: record.finishedAt,
                title: rankTitles[record.rank] || "-",
                role: record.role ? `役職${record.role}` : undefined,
            })),
        };
    }

    /** ルームの状態が届いた。ルームの画面にいれば表示する。ゲーム中・結果表示中は覚えておくだけ。 */
    receiveRoomUpdated(data) {
        this.room_info = data;
        const is_lobby_screen = [ScreenName.MAIN, ScreenName.ROOM_JOIN, ScreenName.ROOM].includes(this.current_screen);
        if (is_lobby_screen) {
            this.showScreen(ScreenName.ROOM, this.roomData());
        }
        if (data.message && this.current_screen === ScreenName.ROOM) {
            this.showNotice(data.message, false);
        }
    }

    // =================================================================
    // アプリケーションサーバ
    // =================================================================

    /** ゲームが用意できたので、アプリケーションサーバに接続して参加する（UC007 の続き） */
    joinGame(ws_url, room_code, game_token) {
        this.closeApp();
        this.last_state = null;

        this.app_communication = this.connectTo(Boundary.reachableUrl(ws_url, this.lobby_url));

        this.app_communication.sendMessage({
            type: GameType.JOIN,
            roomCode: room_code,
            userName: this.user_name,
            gameToken: game_token,
        });

        this.showScreen(ScreenName.BATTLE, {
            userName: this.user_name
        });
    }

    /**
     * サーバから届いた接続先を、このパソコンからつながる URL にする。
     * アプリケーションサーバの wsUrl は、クライアント管理サーバが App を呼んだときのホスト名で作られるため、
     * 同じパソコンで動かすと ws://localhost:8081/... になる。別のパソコンから見ると localhost は自分自身なので、
     * そのままではつながらない。そこで、接続先が localhost で、ロビーのホストが localhost 以外なら、
     * ホスト名をロビーのホストに置き換える。ポートとパスはそのまま使う。
     *
     * @param url       サーバから届いた URL（例：ws://localhost:8081/app/game）
     * @param lobby_url 接続済みのクライアント管理サーバの URL
     * @returns {string} 接続に使う URL
     */
    static reachableUrl(url, lobby_url) {
        const LOOPBACK = ["localhost", "127.0.0.1", "[::1]", "::1"];
        let parsed;
        let lobby_host;
        try {
            parsed = new URL(url);
            lobby_host = new URL(lobby_url).hostname;
        } catch (error) {
            return url;
        }
        if (!lobby_host || LOOPBACK.includes(lobby_host) || !LOOPBACK.includes(parsed.hostname)) {
            return url;
        }
        parsed.hostname = lobby_host;
        return parsed.toString();
    }

    receiveFromApp(message) {
        switch (message.type) {
            case GameType.JOINED:
                break;
            case GameType.STATE:
                this.last_state = message;
                if (this.current_screen === ScreenName.RESULT && message.state === "PLAYING") {
                    this.showScreen(ScreenName.BATTLE, { userName: this.user_name });   // 続行して次のゲームが始まった
                }
                this.updateScreen(ScreenName.BATTLE, { kind: "state", state: message });
                this.updateScreen(ScreenName.RESULT, { kind: "state", state: message });
                break;
            case GameType.NOTICE:
                this.updateScreen(ScreenName.BATTLE, { kind: "notice", text: message.message, is_private: message.private });
                break;
            case GameType.RESULT:
                this.showScreen(ScreenName.RESULT, this.resultData(message));
                break;
            case GameType.CLOSED:
                this.closeApp();
                this.openRoomOrMain();
                this.showNotice(message.message, message.reason !== "END");
                break;
            case GameType.ERROR:
                // 上部のお知らせはすぐ消えるので、断られた理由をゲームの記録にも本人だけの行として残す
                this.showNotice(message.message, true);
                this.updateScreen(ScreenName.BATTLE, { kind: "notice", text: message.message, is_private: true, is_error: true });
                break;
            default:
                console.warn("知らない種類のメッセージです", message);
        }
    }

    // =================================================================
    // 接続と送信
    // =================================================================

    connectLobby() {
        this.lobby_communication = this.connectTo(this.lobby_url);
    }

    /**
     * サーバに接続する。届いたメッセージが今の接続からのものかを確かめてから処理する
     * （閉じた古い接続から遅れて届いたものは無視する）。
     */
    connectTo(url) {
        let communication = null;
        communication = this.communication_factory(url, {
            onMessage: (message) => {
                if (communication === this.lobby_communication) {
                    this.receiveFromLobby(message);
                } else if (communication === this.app_communication) {
                    this.receiveFromApp(message);
                }
            },
            onClose: (was_opened) => {
                if (communication === this.lobby_communication) {
                    this.closedLobby(was_opened);
                } else if (communication === this.app_communication) {
                    this.closedApp(was_opened);
                }
            },
        });
        return communication;
    }

    closedLobby(was_opened) {
        this.lobby_communication = null;
        if (!was_opened) {
            this.showNotice(ClientText.LOBBY_UNAVAILABLE, true);
            return;
        }
        this.closeApp();
        this.user_name = null;
        this.room_info = null;
        this.showScreen(ScreenName.START);
        this.showNotice(ClientText.LOBBY_LOST, true);
    }

    closedApp(was_opened) {
        this.app_communication = null;
        if (this.current_screen === ScreenName.BATTLE || this.current_screen === ScreenName.RESULT) {
            this.openRoomOrMain();
            this.showNotice(was_opened ? ClientText.APP_LOST : ClientText.APP_UNAVAILABLE, true);
        }
    }

    /** クライアント管理サーバへ {"type":..., "data":{...}} を送る */
    sendToLobby(type, data = {}) {
        if (!this.lobby_communication || !this.lobby_communication.isOpen()) {
            this.connectLobby();     // 切れていたらつなぎ直す（つながらなければ onClose でお知らせが出る）
        }
        this.lobby_communication.sendMessage({ type, data });
    }

    /** アプリケーションサーバへ {"type":..., ...} を送る */
    sendToApp(message) {
        if (!this.app_communication || !this.app_communication.isOpen()) {
            this.showNotice(ClientText.APP_LOST, true);
            return;
        }
        this.app_communication.sendMessage(message);
    }

    closeApp() {
        if (this.app_communication) {
            const closing = this.app_communication;
            this.app_communication = null;   // 先に外しておくと、閉じたときの通知が無視される
            closing.close();
        }
    }

    // =================================================================
    // 画面への指示
    // =================================================================

    showScreen(screen_name, data = {}) {
        this.current_screen = screen_name;
        this.screen_view.showScreen(screen_name, data);
    }

    updateScreen(screen_name, data) {
        if (screen_name === this.current_screen) {
            this.screen_view.updateScreen(screen_name, data);
        }
    }

    showNotice(text, is_error) {
        this.screen_view.showNotice(text, is_error ? "error" : "info");
    }

    openRoomOrMain() {
        if (this.room_info) {
            this.showScreen(ScreenName.ROOM, this.roomData());
        } else {
            this.showScreen(ScreenName.MAIN, this.mainData());
        }
    }

    mainData() {
        return { userName: this.user_name };
    }

    /** ルーム待機画面に表示する内容（ROOM_UPDATED の data を画面の名前に合わせる） */
    roomData() {
        const room = this.room_info;
        return {
            roomId: room.roomPassword,
            hostName: room.host,
            members: room.members || [],
            capacity: room.maxMembers || 4,
            state: room.state,
            userName: this.user_name,
            isHost: room.host === this.user_name,
        };
    }

    /** 結果画面に表示する内容（RESULT を画面の名前に合わせる） */
    resultData(message) {
        const roles = {};
        for (const player of (this.last_state && this.last_state.players) || []) {
            roles[player.userName] = player.role;
        }
        const ranking = (message.results || []).map((row, index) => ({
            userName: row.userName,
            rank: RANK_NAMES.indexOf(row.rank) + 1 || index + 1,
            role: roles[row.userName] || null,
        }));
        return {
            userName: this.user_name,
            ranking,
            isHost: message.host === this.user_name,
            gameCount: message.gameCount,
            saved: message.saved,
        };
    }
}

// node でテストするとき用（ブラウザでは何もしない）
if (typeof module !== "undefined") {
    module.exports = { Boundary, ScreenName, LobbyType, GameType, ClientText };
}
