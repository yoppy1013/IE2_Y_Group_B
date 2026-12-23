const { test } = require("node:test");
const assert = require("node:assert/strict");
const { Boundary, ScreenName } = require("../../main/resources/client/static/js/boundary.js");

function makeBoundary() {
    const calls = { screens: [], updates: [], notices: [] };
    const screenView = {
        showScreen: (...args) => calls.screens.push(args),
        updateScreen: (...args) => calls.updates.push(args),
        showNotice: (...args) => calls.notices.push(args),
    };
    const boundary = new Boundary(screenView, () => {
        throw new Error("No connection should be created in this test");
    }, "ws://lobby");
    return { boundary, calls };
}

test("GAME_STARTED connects to a loopback game URL through the configured lobby host", () => {
    const { boundary } = makeBoundary();
    const connections = [];
    const messages = [];
    boundary.lobby_url = "ws://192.168.1.10:8083/lobby/ws";
    boundary.communication_factory = (url) => {
        connections.push(url);
        return { sendMessage: message => messages.push(message) };
    };
    boundary.user_name = "alice";
    boundary.connectLobby();

    boundary.receiveFromLobby({
        type: "GAME_STARTED",
        data: { wsUrl: "ws://localhost:8081/app/game?room=1", roomPassword: "1234", gameToken: "token" },
    });

    assert.deepEqual(connections, [
        "ws://192.168.1.10:8083/lobby/ws",
        "ws://192.168.1.10:8081/app/game?room=1",
    ]);
    assert.deepEqual(messages, [{ type: "JOIN", roomCode: "1234", userName: "alice", gameToken: "token" }]);
});

test("game URL rewriting preserves explicit hosts and handles loopback and invalid URLs", () => {
    const cases = [
        ["ws://127.0.0.1:8081/app/game", "ws://example.com:8083/lobby/ws", "ws://example.com:8081/app/game"],
        ["ws://[::1]:8081/app/game", "ws://[2001:db8::1]:8083/lobby/ws", "ws://[2001:db8::1]:8081/app/game"],
        ["ws://localhost:8081/app/game", "ws://127.0.0.1:8083/lobby/ws", "ws://localhost:8081/app/game"],
        ["ws://app.example:8081/app/game", "ws://lobby.example:8083/lobby/ws", "ws://app.example:8081/app/game"],
        ["not a url", "ws://lobby.example:8083/lobby/ws", "not a url"],
        ["ws://localhost:8081/app/game", "not a url", "ws://localhost:8081/app/game"],
    ];
    for (const [gameUrl, lobbyUrl, expected] of cases) {
        assert.equal(Boundary.reachableUrl(gameUrl, lobbyUrl), expected);
    }
});

test("LOGOUT_SUCCESS clears the session and returns to the start screen", () => {
    const { boundary, calls } = makeBoundary();
    let appClosed = false;
    boundary.user_name = "alice";
    boundary.room_info = { roomPassword: "1234" };
    boundary.last_state = { state: "PLAYING" };
    boundary.app_communication = { close: () => { appClosed = true; } };

    boundary.receiveFromLobby({ type: "LOGOUT_SUCCESS", data: { result: "success" } });

    assert.equal(appClosed, true);
    assert.equal(boundary.user_name, null);
    assert.equal(boundary.room_info, null);
    assert.equal(boundary.last_state, null);
    assert.equal(boundary.app_communication, null);
    assert.deepEqual(calls.screens.at(-1), [ScreenName.START, {}]);
    boundary.receiveFromLobby({ type: "LOGIN_SUCCESS", data: { userName: "bob" } });
    assert.equal(boundary.user_name, "bob");
    assert.equal(boundary.current_screen, ScreenName.MAIN);
});

test("LEFT_ROOM clears the room and returns to the main menu", () => {
    const { boundary, calls } = makeBoundary();
    boundary.user_name = "alice";
    boundary.room_info = { roomPassword: "1234" };
    boundary.current_screen = ScreenName.ROOM;
    boundary.receiveFromLobby({ type: "LEFT_ROOM", data: {} });
    assert.equal(boundary.room_info, null);
    assert.deepEqual(calls.screens.at(-1), [ScreenName.MAIN, { userName: "alice" }]);
});

test("JOIN_FAILED displays a message for each server result code", () => {
    const { boundary, calls } = makeBoundary();
    const expected = {
        EMPTY_INPUT: "ルームIDを入力してください。",
        NOT_FOUND: "指定されたルームが見つかりません。",
        FULL: "ルームが満員です。",
        IN_GAME: "ゲーム中のルームには参加できません。",
        ALREADY_IN_ROOM: "すでにルームに参加しています。",
    };

    for (const [result, message] of Object.entries(expected)) {
        boundary.receiveFromLobby({ type: "JOIN_FAILED", data: { result } });
        assert.deepEqual(calls.notices.at(-1), [message, "error"]);
    }
    boundary.receiveFromLobby({ type: "JOIN_FAILED", data: { result: "UNKNOWN" } });
    assert.deepEqual(calls.notices.at(-1), ["ルームに参加できませんでした。", "error"]);
});

test("GAME_START_FAILED displays the client-facing start failure message", () => {
    const { boundary, calls } = makeBoundary();

    boundary.receiveFromLobby({ type: "GAME_START_FAILED", data: { roomPassword: "1234" } });

    assert.deepEqual(calls.notices, [["ゲームを開始できませんでした。", "error"]]);
});

test("a game ERROR is shown at the top and kept in the battle log as a private line", () => {
    const { boundary, calls } = makeBoundary();
    boundary.current_screen = ScreenName.BATTLE;

    for (const message of ["bob はすでに上がっています", "場のカードより強いカードを出してください"]) {
        boundary.receiveFromApp({ type: "ERROR", message });
        assert.deepEqual(calls.notices.at(-1), [message, "error"]);
        assert.deepEqual(calls.updates.at(-1),
            [ScreenName.BATTLE, { kind: "notice", text: message, is_private: true, is_error: true }]);
    }
    assert.equal(calls.notices.length, 2);
    assert.equal(calls.updates.length, 2);
});

test("a game ERROR outside the battle screen is only shown at the top", () => {
    const { boundary, calls } = makeBoundary();
    boundary.current_screen = ScreenName.RESULT;

    boundary.receiveFromApp({ type: "ERROR", message: "現在は選択できません" });

    assert.deepEqual(calls.notices, [["現在は選択できません", "error"]]);
    assert.deepEqual(calls.updates, []);
});

test("GET_RESULTS_RESULT aggregates persisted user rows and displays saved roles", () => {
    const { boundary, calls } = makeBoundary();
    const results = [
        { roomCode: "1234", gameCount: 1, finishedAt: "2026-12-20 10:00:00", rank: "FUGO", order: 2 },
        { roomCode: "1234", gameCount: 2, finishedAt: "2026-12-21 10:00:00", rank: "DAIHUGO", order: 1, role: "B" },
    ];

    boundary.receiveFromLobby({ type: "GET_RESULTS_RESULT", data: { results } });

    assert.equal(calls.screens.at(-1)[0], ScreenName.STATS);
    assert.deepEqual(calls.screens.at(-1)[1], {
        totalGames: 2,
        winRate: 50,
        averageRank: 1.5,
        hasHistory: true,
        message: "",
        rankCounts: [1, 1, 0, 0],
        recent: [
            { playedAt: "2026-12-21 10:00:00", title: "大富豪", role: "役職B" },
            { playedAt: "2026-12-20 10:00:00", title: "富豪", role: undefined },
        ],
    });
});

test("GET_RESULTS_RESULT reports retrieval errors instead of showing empty stats", () => {
    const { boundary, calls } = makeBoundary();

    boundary.receiveFromLobby({
        type: "GET_RESULTS_RESULT",
        data: { error: "戦績を読み込めませんでした" },
    });

    assert.equal(calls.screens.length, 0);
    assert.deepEqual(calls.notices, [["戦績を読み込めませんでした", "error"]]);
});

test("GET_RESULTS_RESULT with no history displays zero totals", () => {
    const { boundary, calls } = makeBoundary();
    boundary.receiveFromLobby({ type: "GET_RESULTS_RESULT", data: { results: [] } });
    const data = calls.screens.at(-1)[1];
    assert.equal(data.totalGames, 0);
    assert.equal(data.winRate, 0);
    assert.equal(data.hasHistory, false);
    assert.deepEqual(data.rankCounts, [0, 0, 0, 0]);
    assert.deepEqual(data.recent, []);
});
