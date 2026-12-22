const { test } = require("node:test");
const assert = require("node:assert/strict");
const { Boundary, ScreenName } = require("../../main/resources/client/static/js/boundary.js");

function makeBoundary() {
    const calls = { screens: [], notices: [] };
    const screenView = {
        showScreen: (...args) => calls.screens.push(args),
        updateScreen() {},
        showNotice: (...args) => calls.notices.push(args),
    };
    const boundary = new Boundary(screenView, () => {
        throw new Error("No connection should be created in this test");
    }, "ws://lobby");
    return { boundary, calls };
}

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
