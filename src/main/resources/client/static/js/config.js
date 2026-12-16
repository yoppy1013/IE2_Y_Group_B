// =====================================================================
// 設定
// =====================================================================

/**
 * クライアント管理サーバの WebSocket の URL。
 * 画面を開いたパソコンと同じパソコンのサーバに接続する（localhost で開けば localhost）。
 * 別のパソコンのサーバに接続するときは、ここを ws://（IPアドレス）:8080/lobby/ws に変える。
 */
const LOBBY_URL = `ws://${location.hostname || "localhost"}:8080/lobby/ws`;





 client\communication
// =====================================================================
// ClientCommunication：サーバ1つとの WebSocket の通信
// （クライアント管理サーバ用とアプリケーションサーバ用に1つずつ作る）
//
// 送るもの・届くものは JSON のオブジェクト。形はサーバごとに違うので、組み立てと読み取りは Boundary が行う。
//   クライアント管理サーバ：    {"type":"LOGIN","data":{...}}
//   アプリケーションサーバ：    {"type":"PLAY","cards":[...]}（type と中身が同じ階層）
// =====================================================================

class ClientCommunication {

    /**
     * @param url      接続先（例：ws://localhost:8080/lobby/ws）
     * @param listener { onMessage(message), onClose(was_opened) } を持つオブジェクト
     */
    constructor(url, listener) {
        this.url = url;
        this.listener = listener;
        this.waiting_messages = [];   // 接続が完了する前に送ろうとしたメッセージ
        this.was_opened = false;
        this.is_closed = false;

        this.socket = new WebSocket(url);
        this.socket.addEventListener("open", () => {
            this.was_opened = true;
            for (const message of this.waiting_messages) {
                this.socket.send(JSON.stringify(message));
            }
            this.waiting_messages = [];
        });
        this.socket.addEventListener("message", (event) => {
            let message;
            try {
                message = JSON.parse(event.data);
            } catch (error) {
                console.warn("読めないメッセージを受信しました", event.data);
                return;
            }
            if (message && typeof message.type === "string") {
                this.listener.onMessage(message);
            }
        });
        this.socket.addEventListener("close", () => {
            this.is_closed = true;
            this.listener.onClose(this.was_opened);
        });
    }

    /** メッセージ（JSON のオブジェクト）を送る。接続の途中なら、つながってから送る。 */
    sendMessage(message) {
        if (this.socket.readyState === WebSocket.OPEN) {
            this.socket.send(JSON.stringify(message));
        } else if (this.socket.readyState === WebSocket.CONNECTING) {
            this.waiting_messages.push(message);
        } else {
            console.warn("接続していないため送信できません", this.url, message);
        }
    }

    /** 接続中（または接続の途中）かどうか */
    isOpen() {
        return !this.is_closed && this.socket.readyState <= WebSocket.OPEN;
    }

    close() {
        this.is_closed = true;
        this.socket.close();
    }
}
