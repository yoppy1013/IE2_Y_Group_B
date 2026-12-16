/**
 * 画面の切り替えを管理するクラス（クラス図 ScreenControl）
 *
 * ページ（index.html）は1枚のまま、中身だけを入れ替える。
 * location.href などで別のページに移動すると、WebSocket が切れてログアウトになるため、
 * 画面を変えるときは必ず showScreen を使う。
 *
 * 各画面は「room.html のような HTML」と「Boundary」の組で登録する（main.js）。
 * Boundary には次のメソッドを用意する（必要なものだけでよい）。
 *   setScreen(data)              … showScreen に渡されたデータを表示する
 *   handleServerMessage(message) … サーバからのメッセージを処理する
 */
class ScreenControl {

    /**
     * @param {HTMLElement} mainFrame 画面を入れる場所
     * @param {HTMLElement} noticeArea 画面が変わっても見せたいお知らせを出す場所
     */
    constructor(mainFrame, noticeArea) {
        this.mainFrame = mainFrame;
        this.noticeArea = noticeArea;

        // 登録された画面（画面の名前 → { html, create }）
        this.screens = new Map();

        // 現在の画面
        this.currentScreenName = null;
        this.currentScreen = null;

        // HTMLの読み込み中に次のメッセージが届いても順番が変わらないように、1つずつ処理する
        this.queue = Promise.resolve();
    }

    /**
     * 画面を登録する。
     * @param {string} name 画面の名前（シーケンス図の screenTransition の引数。例："room"）
     * @param {string} html HTMLの場所（例："/room.html"）。この中の main 要素を表示する
     * @param {function(): Object} create Boundaryを作る関数。HTMLを表示した後に呼ばれる
     */
    registerScreen(name, html, create) {
        this.screens.set(name, { html, create });
    }

    /**
     * 画面を切り替える。
     * @param {string} name 画面の名前
     * @param {Object} [data] Boundaryの setScreen に渡すデータ
     */
    showScreen(name, data) {
        this.enqueue(async () => {
                await this.openScreen(name);

        if (data !== undefined) {
            this.currentScreen?.setScreen?.(data);
        }
        });
    }

    /**
     * サーバからのメッセージを画面に渡す。その画面が表示されていなければ、先に切り替える。
     * @param {string} name 画面の名前
     * @param {Object} message
     */
    sendToScreen(name, message) {
        this.enqueue(async () => {
        if (this.currentScreenName !== name) {
            await this.openScreen(name);
        }
        this.currentScreen?.handleServerMessage?.(message);
        });
    }

    /**
     * サーバからのメッセージを、今表示している画面に渡す。
     * @param {Object} message
     */
    sendToCurrentScreen(message) {
        this.enqueue(() => this.currentScreen?.handleServerMessage?.(message));
    }

    /**
     * お知らせを表示する。次に画面が切り替わるまで残る。
     * @param {string} text
     */
    showNotice(text) {
        this.enqueue(() => {
                this.noticeArea.textContent = text;
        });
    }

    /** メニュー画面を表示する（RoomBoundary から呼ばれる） */
    showMenuScreen() {
        this.showScreen("menu");
    }

    /** ゲーム画面を表示する（RoomBoundary から呼ばれる） */
    showGameScreen(gameInfo) {
        this.showScreen("battle", gameInfo);
    }

    /**
     * 現在の画面を設定する。
     * @param {string} name
     * @param {Object|null} boundary
     */
    setCurrentScreen(name, boundary) {
        this.currentScreenName = name;
        this.currentScreen = boundary;
    }

    /** @returns {Object|null} 現在の画面のBoundary */
    getCurrentScreen() {
        return this.currentScreen;
    }

    /** HTMLを読み込んで表示し、Boundaryを作る。 */
    async openScreen(name) {
        this.noticeArea.textContent = "";

        // 読み込みに失敗したときに、前の画面のBoundaryへメッセージが届かないようにする
        this.setCurrentScreen(null, null);

        const screen = this.screens.get(name);

        if (screen === undefined) {
            this.mainFrame.textContent = `「${name}」画面はまだ登録されていません（main.js）。`;
            throw new Error(`「${name}」画面は登録されていません。`);
        }

        try {
            const response = await fetch(screen.html, { cache: "no-cache" });

            if (!response.ok) {
                throw new Error(`${screen.html}：${response.status}`);
            }

            const page = new DOMParser().parseFromString(await response.text(), "text/html");
            const styles = page.querySelectorAll("head style, head link[rel='stylesheet']");

            this.mainFrame.replaceChildren(...styles, page.querySelector("main"));
            this.setCurrentScreen(name, screen.create());
        } catch (error) {
            this.mainFrame.textContent = `「${name}」画面を表示できませんでした。`;
            throw error;
        }
    }

    /** 前の処理が終わってから次を実行する。失敗しても、その後の処理は続ける。 */
    enqueue(action) {
        this.queue = this.queue.then(action).catch(error => {
                console.error("画面の処理に失敗しました。", error);
        });
    }
}
