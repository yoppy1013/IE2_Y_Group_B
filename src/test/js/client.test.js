const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const client = path.resolve(__dirname, "../../main/java/jp/ac/shibaura_it/client");

function loadClass(file, name, globals) {
    const source = fs.readFileSync(path.join(client, file), "utf8");
    return vm.runInNewContext(`${source}\n${name}`, globals);
}

test("failed screen loads allow later messages to retry in order", async () => {
    const errors = [];
    const received = [];
    let attempts = 0;
    const mainFrame = { textContent: "", replaceChildren() {} };
    const noticeArea = { textContent: "" };
    const ScreenControl = loadClass("control/ScreenControl.js", "ScreenControl", {
        console: { error: (...args) => errors.push(args) },
        fetch: async () => ++attempts === 1
            ? { ok: false, status: 503 }
            : { ok: true, text: async () => "<main></main>" },
        DOMParser: class {
            parseFromString() {
                return { querySelectorAll: () => [], querySelector: () => ({}) };
            }
        }
    });
    const control = new ScreenControl(mainFrame, noticeArea);
    control.setCurrentScreen("old", { handleServerMessage: () => assert.fail("old screen received message") });
    control.registerScreen("room", "/room.html", () => ({
        handleServerMessage: message => received.push(message)
    }));

    control.sendToScreen("room", "first");
    await control.queue;
    assert.equal(control.currentScreenName, null);
    assert.match(mainFrame.textContent, /表示できませんでした/);
    assert.equal(errors.length, 1);

    control.sendToScreen("room", "second");
    control.sendToScreen("room", "third");
    await control.queue;
    assert.equal(attempts, 2);
    assert.deepEqual(received, ["second", "third"]);
});

test("unregistered screen failures are reported and can be retried", async () => {
    const errors = [];
    const mainFrame = { textContent: "", replaceChildren() {} };
    const ScreenControl = loadClass("control/ScreenControl.js", "ScreenControl", {
        console: { error: (...args) => errors.push(args) },
        fetch: async () => ({ ok: true, text: async () => "" }),
        DOMParser: class {
            parseFromString() {
                return { querySelectorAll: () => [], querySelector: () => ({}) };
            }
        }
    });
    const control = new ScreenControl(mainFrame, { textContent: "" });
    control.sendToScreen("room", "first");
    await control.queue;
    assert.equal(errors.length, 1);
    assert.match(mainFrame.textContent, /登録されていません/);

    const received = [];
    control.registerScreen("room", "/room.html", () => ({
        handleServerMessage: message => received.push(message)
    }));
    control.sendToScreen("room", "second");
    await control.queue;
    assert.deepEqual(received, ["second"]);
});

test("JOIN uses the user name captured before lobby disconnection", () => {
    class Socket {
        static OPEN = 1;
        constructor(url) {
            this.url = url;
            this.listeners = {};
            this.sent = [];
        }
        addEventListener(type, handler) { this.listeners[type] = handler; }
        send(message) { this.sent.push(JSON.parse(message)); }
        close() {}
        emit(type) { this.listeners[type]?.(); }
    }
    const ClientCommunication = loadClass("communication/ClientCommunication.js", "ClientCommunication", {
        WebSocket: Socket,
        console
    });
    const communication = new ClientCommunication("ws://lobby", {});
    communication.userName = "alice";
    communication.connect();
    const lobby = communication.webSocket;
    communication.connectApp({ wsUrl: "ws://app", roomPassword: "123", gameToken: "token" });
    const app = communication.appWebSocket;
    lobby.emit("close");
    assert.equal(communication.userName, null);
    app.emit("open");
    assert.deepEqual(app.sent, [{
        type: "JOIN", roomCode: "123", userName: "alice", gameToken: "token"
    }]);

    communication.connectApp({ wsUrl: "ws://app2", roomPassword: "456", gameToken: "token2" });
    app.emit("open");
    assert.equal(app.sent.length, 1);
});
