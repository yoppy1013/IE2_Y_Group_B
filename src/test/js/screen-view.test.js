const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const { Boundary } = require("../../main/resources/client/static/js/boundary.js");

class Element {
    constructor(tagName = "div") {
        this.tagName = tagName.toUpperCase();
        this.children = [];
        this.dataset = {};
        this.attributes = {};
        this.listeners = {};
        this.textContent = "";
        this.classList = {
            values: new Set(),
            add: (...names) => names.forEach(name => this.classList.values.add(name)),
            remove: (...names) => names.forEach(name => this.classList.values.delete(name)),
            toggle: (name, force) => {
                const selected = force ?? !this.classList.values.has(name);
                if (selected) this.classList.values.add(name);
                else this.classList.values.delete(name);
            }
        };
    }
    append(...children) { this.children.push(...children); }
    replaceChildren(...children) { this.children = children; }
    setAttribute(name, value) { this.attributes[name] = value; }
    removeAttribute(name) { delete this.attributes[name]; }
    addEventListener(name, handler) { this.listeners[name] = handler; }
    querySelector() { return new Element("span"); }
    /** detail は、続けて押した回数（ダブルクリックの2回目は 2、キーボードは 0） */
    click(detail = 1) { this.listeners.click?.({ detail }); this.onclick?.({ detail }); }
}

function loadView() {
    const elements = new Map();
    const intervals = new Map();
    let next_timer = 0;
    let now = 1000;
    const document = {
        createElement: tag => {
            const element = new Element(tag);
            element.focus = () => { document.activeElement = element; };
            return element;
        },
        getElementById: id => {
            if (!elements.has(id)) elements.set(id, new Element());
            return elements.get(id);
        },
        querySelectorAll: () => []
    };
    const context = vm.createContext({
        document,
        performance: { now: () => now },
        setInterval: handler => { intervals.set(++next_timer, handler); return next_timer; },
        clearInterval: id => intervals.delete(id),
        setTimeout() {},
        clearTimeout() {}
    });
    const source = fs.readFileSync(path.resolve(__dirname, "../../main/resources/client/static/js/screen-view.js"), "utf8");
    const view = vm.runInContext(`${source}\n({ battle_view, ScreenView })`, context);
    return {
        ...view, document, intervals, context,
        tick(milliseconds) {
            now += milliseconds;
            [...intervals.values()].forEach(handler => handler());
        }
    };
}

function state(overrides = {}) {
    return {
        state: "PLAYING", myName: "alice", myRole: "A", myHand: ["JK", "JK", "S3"],
        currentPlayer: "alice", remainingTime: 30, timeLimit: 30,
        players: [
            { userName: "alice", turnOrder: 1, handCount: 3 },
            { userName: "bob", turnOrder: 2, handCount: 2 }
        ],
        field: { cards: ["H4"], discard: ["H5", "D7"], pickableDiscard: ["H5", "D7"] },
        ...overrides
    };
}

test("pass is enabled only on the player's turn when the field has cards", () => {
    const { battle_view: view, document } = loadView();
    const pass = document.getElementById("pass-button");
    view.reset("alice");
    assert.equal(pass.disabled, true);
    view.renderState(state({ field: { cards: [], discard: [] } }));
    assert.equal(pass.disabled, true);
    view.renderState(state({ field: { cards: ["S3"] } }));
    assert.equal(pass.disabled, false);
    view.renderState(state({ field: { cards: ["S3"] }, currentPlayer: "bob" }));
    assert.equal(pass.disabled, true);
    view.renderState(state({ field: { cards: ["S3"] }, select: { message: "選択" } }));
    assert.equal(pass.disabled, true);
    view.renderState(state({ field: {} }));
    assert.equal(pass.disabled, true);
});

test("the discard selection is unique and contained in the role B area", () => {
    const html = fs.readFileSync(path.resolve(__dirname, "../../main/resources/client/static/index.html"), "utf8");
    assert.equal((html.match(/id="discard-cards"/g) || []).length, 1);
    assert.match(html, /id="discard-area" hidden>[\s\S]*?id="discard-cards"/);
});

test("selection button text follows the selection type rather than its message", () => {
    const { battle_view: view, document } = loadView();
    const button = document.getElementById("play-button");
    view.renderState(state({ select: { type: "TEN_DISCARD", message: "カードを選択" } }));
    assert.equal(button.textContent, "選んだカードを捨てる");
    assert.equal(button.disabled, false);
    view.renderState(state({ select: { type: "SEVEN_PASS", message: "捨て札ではなくカードを渡す" } }));
    assert.equal(button.textContent, "選んだカードを渡す");
    view.renderState(state({ select: { type: "EXCHANGE", message: "" } }));
    assert.equal(button.textContent, "選んだカードを渡す");
    view.renderState(state());
    assert.equal(button.textContent, "出す");
    assert.equal(button.disabled, false);
    view.renderState(state({ currentPlayer: "bob" }));
    assert.equal(button.disabled, true);
});

test("duplicate hand cards are independent accessible buttons and preserve multiplicity", () => {
    const { battle_view: view, document } = loadView();
    view.renderState(state());
    const cards = document.getElementById("my-hand").children;
    for (const card of cards.slice(0, 2)) {
        assert.equal(card.tagName, "BUTTON");
        assert.equal(card.type, "button");
        assert.equal(card.attributes["aria-label"], "JK");
        assert.equal(card.attributes["aria-pressed"], "false");
        card.click();
        assert.equal(card.attributes["aria-pressed"], "true");
    }
    assert.deepEqual(Array.from(view.selectedCodes()), ["JK", "JK"]);
    cards[0].click();
    assert.deepEqual(Array.from(view.selectedCodes()), ["JK"]);
    view.renderState(state({ myHand: ["JK", "S3"] }));
    assert.deepEqual(Array.from(view.selectedCodes()), []);
});

/** 画面で選ばれた見た目になっているカードのコード */
function pressedCodes(document, box_id) {
    return document.getElementById(box_id).children
        .filter(card => card.attributes["aria-pressed"] === "true")
        .map(card => card.dataset.code);
}

function players(alice = {}) {
    return [
        { userName: "alice", turnOrder: 1, handCount: 3, ...alice },
        { userName: "bob", turnOrder: 2, handCount: 2 }
    ];
}

/** main.js と本物の Boundary をつないだゲーム画面。sent に、サーバへ送ったメッセージが入る */
function loadBattle() {
    const fixture = loadView();
    const { document, context } = fixture;
    const sent = [];
    context.Boundary = class extends Boundary {
        start() {
            this.user_name = "alice";
            this.app_communication = {
                isOpen: () => true,
                sendMessage: message => sent.push(JSON.parse(JSON.stringify(message))),
                close() {}
            };
            this.showScreen("battle", { userName: "alice" });
        }
    };
    context.ClientCommunication = class {};
    context.LOBBY_URL = "ws://localhost";
    context.console = console;
    vm.runInContext(fs.readFileSync(path.resolve(__dirname, "../../main/resources/client/static/js/main.js"), "utf8"), context);
    const boundary = vm.runInContext("boundary", context);
    const element = id => document.getElementById(id);
    return {
        ...fixture, boundary, sent, element,
        receiveState: overrides => boundary.receiveFromApp({ type: "STATE", ...state(overrides) }),
        receiveError: message => boundary.receiveFromApp({ type: "ERROR", message }),
        receiveNotice: message => boundary.receiveFromApp({ type: "NOTICE", message, private: false }),
        /** ブラウザと同じように、押せないボタンは押しても何も起きない */
        press: id => { if (!element(id).disabled) element(id).click(); },
        clickHand: index => element("my-hand").children[index].click(),
        clickDiscard: index => element("discard-cards").children[index].click(),
        logs: () => element("battle-log").children.map(line => line.textContent),
        /** 「出す／決定」「パス」「能力」の順に、文字と押せるかどうか */
        buttons: () => ["play-button", "pass-button", "ability-button"]
            .map(id => [element(id).textContent, !element(id).disabled])
    };
}

const TIMED_OUT = "選んでいる途中で時間切れになったため、能力は発動していません";
const NORMAL_BUTTONS = [["出す", true], ["", true], ["能力を発動", true]];

function assertNothingSelected(battle) {
    assert.deepEqual(pressedCodes(battle.document, "my-hand"), []);
    assert.deepEqual(pressedCodes(battle.document, "discard-cards"), []);
    assert.deepEqual(Array.from(battle.battle_view.selectedCodes()), []);
    assert.equal(battle.battle_view.discard_index, null);
    assert.equal(battle.battle_view.target_name, null);
    assert.equal(battle.element("seat-left").attributes["aria-pressed"], "false");
}

test("the ability button is enabled only on my turn while the ability is still available", () => {
    const { battle_view: view, document } = loadView();
    const cases = [
        ["my turn, ability not used", {}, false],
        ["another player's turn", { currentPlayer: "bob" }, true],
        ["choosing cards to hand over", { select: { type: "SEVEN_PASS", count: 1, message: "1枚選んでください" } }, true],
        ["ability already used", { players: players({ abilityUsed: true }) }, true],
        ["already finished", { players: players({ finished: true }) }, true],
        ["my turn again", {}, false],
    ];
    for (const [name, overrides, disabled] of cases) {
        view.renderState(state(overrides));
        assert.equal(document.getElementById("ability-button").disabled, disabled, name);
    }
});

test("hand cards can still be selected during another player's turn", () => {
    const { battle_view: view, document } = loadView();
    view.renderState(state({ currentPlayer: "bob" }));
    document.getElementById("my-hand").children[2].click();
    assert.deepEqual(Array.from(view.selectedCodes()), ["S3"]);
    assert.deepEqual(pressedCodes(document, "my-hand"), ["S3"]);
});

test("a refused operation appears at the top and stays in the battle log as a private line", () => {
    const battle = loadBattle();
    battle.receiveState();
    battle.receiveError("bob はすでに上がっています");
    battle.receiveNotice("alice の持ち時間が切れました");
    battle.receiveNotice("alice がパスしました");

    assert.equal(battle.element("notice").textContent, "bob はすでに上がっています");
    assert.equal(battle.element("notice").hidden, false);
    assert.deepEqual(battle.element("battle-log").children.map(line => [line.textContent, line.className]), [
        ["bob はすでに上がっています", "log-line private"],
        ["alice の持ち時間が切れました", "log-line"],
        ["alice がパスしました", "log-line"],
    ]);
});

test("hand changes keep the selection of the cards that remain", () => {
    const cases = [
        // [説明, 変わる前の手札, 選ぶ位置, 変わったあとの手札, 残る選択（位置）]
        ["H8 arrives while H4 is selected", ["H4", "D9"], [0], ["H4", "H8", "D9"], [0]],
        ["S3 arrives and shifts H4", ["H4", "D9"], [0], ["S3", "H4", "D9"], [1]],
        ["H4 is handed over while H4 and D9 are selected", ["H4", "C6", "D9"], [0, 2], ["C6", "D9"], [1]],
        ["one JK becomes two", ["S3", "JK"], [1], ["S3", "JK", "JK"], [1]],
        ["two JK become one", ["S3", "JK", "JK"], [1, 2], ["S3", "JK"], [1]],
        ["one of two JK is played", ["S3", "JK", "JK"], [1], ["S3", "JK"], []],
        ["an unchanged hand keeps the exact JK", ["S3", "JK", "JK"], [2], ["S3", "JK", "JK"], [2]],
    ];
    for (const [name, before, selected, after, expected] of cases) {
        const { battle_view: view, document } = loadView();
        view.renderState(state({ currentPlayer: "bob", myHand: before }));
        selected.forEach(index => document.getElementById("my-hand").children[index].click());

        view.renderState(state({ currentPlayer: "bob", myHand: after }));

        const expected_codes = expected.map(index => after[index]);
        assert.deepEqual(Array.from(view.selected_indices), expected, name);
        assert.deepEqual(Array.from(view.selectedCodes()), expected_codes, name);
        assert.deepEqual(pressedCodes(document, "my-hand"), expected_codes, name);
    }
});

test("a carried over card can be deselected at its new position", () => {
    const { battle_view: view, document } = loadView();
    view.renderState(state({ myHand: ["H4", "D9"] }));
    document.getElementById("my-hand").children[0].click();
    view.renderState(state({ myHand: ["S3", "H4", "D9"] }));
    document.getElementById("my-hand").children[1].click();
    assert.deepEqual(Array.from(view.selectedCodes()), []);
    assert.deepEqual(pressedCodes(document, "my-hand"), []);
});

test("the discard selection follows its card and is cleared when the field is cleared", () => {
    const { battle_view: view, document } = loadView();
    const show = discard => view.renderState(state({ myRole: "B", field: { cards: [], discard, pickableDiscard: discard } }));
    show(["H5", "D7"]);
    document.getElementById("discard-cards").children[1].click();

    show(["H5", "D7", "S9"]);
    assert.deepEqual(Array.from(view.abilityCards()), ["D7"]);
    assert.deepEqual(pressedCodes(document, "discard-cards"), ["D7"]);

    show(["C3", "H5", "D7", "S9"]);
    assert.equal(view.discard_index, 2);
    assert.deepEqual(Array.from(view.abilityCards()), ["D7"]);

    show([]);
    assert.equal(view.discard_index, null);
    show(["D7"]);
    assert.deepEqual(Array.from(view.abilityCards()), []);
});

test("role A presses the ability, chooses a card and an opponent, and decides once", () => {
    const battle = loadBattle();
    const hand = ["H4", "D9"];
    battle.receiveState({ myHand: hand });
    battle.press("ability-button");
    assert.deepEqual(battle.sent, []);
    assert.deepEqual(battle.buttons(), [["決定", false], ["", false], ["能力をやめる", true]]);
    assert.equal(battle.element("battle-status").textContent, "能力の選択中です（まだ発動していません）");
    assert.equal(battle.element("battle-sub-status").textContent,
        "渡すカードを1枚と、交換する相手の席を選んで「決定」を押してください　残り 30 秒");

    battle.clickHand(0);
    assert.equal(battle.element("play-button").disabled, true);
    battle.element("seat-left").click();
    assert.equal(battle.element("play-button").disabled, false);
    battle.clickHand(1);
    assert.equal(battle.element("play-button").disabled, true, "2枚では決定できない");
    battle.clickHand(1);

    battle.press("play-button");
    assert.deepEqual(battle.sent, [{ type: "ABILITY", target: "bob", cards: ["H4"] }]);
    assert.deepEqual(battle.buttons(), [["決定", false], ["", false], ["能力をやめる", false]]);
    // 返事が届くまでは、押しても送らず、やめることもできない
    battle.element("play-button").click();
    battle.element("ability-button").click();
    assert.equal(battle.sent.length, 1);
    assert.equal(battle.battle_view.is_choosing_ability, true);

    battle.receiveState({ myHand: ["D9", "S2"], players: players({ abilityUsed: true }) });
    assert.deepEqual(battle.buttons(), [["出す", true], ["", true], ["能力を発動", false]]);
    assert.equal(battle.element("battle-status").textContent, "あなたの番です");
    assertNothingSelected(battle);
    assert.deepEqual(battle.logs(), []);
});

test("cards and an opponent chosen before pressing the ability are used as they are", () => {
    const battle = loadBattle();
    battle.receiveState({ currentPlayer: "bob", myHand: ["H4", "D9"] });
    battle.clickHand(0);
    battle.element("seat-left").click();
    battle.receiveState({ myHand: ["H4", "H8", "D9"] });
    battle.press("ability-button");
    battle.press("play-button");
    assert.deepEqual(battle.sent, [{ type: "ABILITY", target: "bob", cards: ["H4"] }]);
});

test("role B presses the ability, chooses one discard, and decides", () => {
    const battle = loadBattle();
    battle.receiveState({ myRole: "B" });
    battle.press("ability-button");
    assert.match(battle.element("battle-sub-status").textContent, /^手札に加える捨て札を1枚選んで「決定」/);
    battle.clickHand(0);
    assert.equal(battle.element("play-button").disabled, true, "手札を選んでも決定できない");
    battle.clickDiscard(1);
    battle.press("play-button");
    assert.deepEqual(battle.sent, [{ type: "ABILITY", cards: ["D7"] }]);
});

test("role B without any discard is told that the ability cannot be used", () => {
    const battle = loadBattle();
    battle.receiveState({ myRole: "B", field: { cards: ["S5"], discard: [] } });
    battle.press("ability-button");
    const text = "捨て札がないため、能力を使えません";
    assert.deepEqual(battle.sent, []);
    assert.deepEqual(battle.buttons(), NORMAL_BUTTONS);
    assert.equal(battle.element("notice").textContent, text);
    assert.deepEqual(battle.element("battle-log").children.map(line => [line.textContent, line.className]),
        [[text, "log-line private"]]);
});

test("role C, and role D without a count, send the ability at once", () => {
    for (const overrides of [{ myRole: "C" }, { myRole: "D" }, { myRole: "D", myRoleDCount: 0 }]) {
        const battle = loadBattle();
        battle.receiveState(overrides);
        battle.press("ability-button");
        assert.deepEqual(battle.sent, [{ type: "ABILITY", cards: [] }]);
        assert.equal(battle.battle_view.is_choosing_ability, false);
    }
});

test("role D decides only with the exact number of cards", () => {
    const battle = loadBattle();
    battle.receiveState({ myRole: "D", myRoleDCount: 2 });
    battle.press("ability-button");
    assert.match(battle.element("battle-sub-status").textContent, /^交換に出すカードを 2 枚選んで「決定」/);
    const enabled = [0, 1, 2].map(index => {
        battle.clickHand(index);
        return !battle.element("play-button").disabled;
    });
    assert.deepEqual(enabled, [false, true, false]);
    battle.clickHand(1);
    battle.press("play-button");
    assert.deepEqual(battle.sent, [{ type: "ABILITY", cards: ["JK", "S3"] }]);
});

test("quitting the ability sends nothing, clears the selection, and returns to the same turn", () => {
    const battle = loadBattle();
    battle.receiveState();
    battle.press("ability-button");
    battle.clickHand(2);
    battle.element("seat-left").click();
    battle.press("ability-button");
    assert.deepEqual(battle.sent, []);
    assert.deepEqual(battle.buttons(), NORMAL_BUTTONS);
    assert.equal(battle.element("battle-status").textContent, "あなたの番です");
    assert.equal(battle.element("battle-sub-status").textContent, "残り 30 秒");
    assertNothingSelected(battle);
    assert.deepEqual(battle.logs(), []);
});

test("after an ERROR the player can choose again, but a private NOTICE does not allow resending", () => {
    const battle = loadBattle();
    battle.receiveState();
    battle.press("ability-button");
    battle.clickHand(2);
    battle.element("seat-left").click();
    battle.press("play-button");
    battle.boundary.receiveFromApp({ type: "NOTICE", message: "お知らせ", private: true });
    assert.equal(battle.element("play-button").disabled, true);

    battle.receiveError("bob はすでに上がっています");
    assert.deepEqual(battle.buttons(), [["決定", true], ["", false], ["能力をやめる", true]]);
    assert.deepEqual(pressedCodes(battle.document, "my-hand"), ["S3"]);
    battle.clickHand(2);
    battle.clickHand(0);
    battle.press("play-button");
    assert.deepEqual(battle.sent.map(message => message.cards), [["S3"], ["JK"]]);
});

test("a timeout while choosing ends the choice and leaves a private line in the battle log", () => {
    const eight = { myHand: ["D8", "S9", "HK"], field: { cards: [], discard: [] } };
    const cases = [
        // [説明, 選択中の STATE, 時間切れのあとの STATE, 「能力を発動」が押せるか]
        ["pass", {}, { currentPlayer: "bob" }, false],
        ["the weakest 8 is played and my turn continues", eight, { ...eight, myHand: ["S9", "HK"] }, true],
        ["the weakest 7 is played and a card must be chosen", { myHand: ["D7", "S9"] },
            { myHand: ["S9"], select: { type: "SEVEN_PASS", count: 1, message: "1枚選んでください" } }, false],
        ["the pass clears the field and I become the parent", { field: { cards: ["S5"], discard: [] } },
            { field: { cards: [], discard: [] } }, true],
    ];
    for (const [name, before, after, can_use] of cases) {
        const battle = loadBattle();
        battle.receiveState(before);
        battle.press("ability-button");
        battle.clickHand(1);
        battle.element("seat-left").click();
        battle.receiveNotice("alice の持ち時間が切れました");
        battle.receiveState(after);

        assert.deepEqual(battle.logs(), ["alice の持ち時間が切れました", TIMED_OUT], name);
        assert.equal(battle.element("battle-log").children[1].className, "log-line private", name);
        assert.equal(battle.battle_view.is_choosing_ability, false, name);
        assert.equal(battle.element("ability-button").textContent, "能力を発動", name);
        assert.equal(battle.element("ability-button").disabled, !can_use, name);
        assertNothingSelected(battle);
        assert.deepEqual(battle.sent, [], name);
    }
});

test("leaving the battle screen or starting the next game ends the choice without a log line", () => {
    const battle = loadBattle();
    battle.receiveState();
    battle.press("ability-button");
    battle.clickHand(0);
    battle.boundary.showScreen("result", {});
    assert.equal(battle.battle_view.is_choosing_ability, false);
    assert.deepEqual(battle.logs(), []);

    battle.receiveState();
    assert.deepEqual(battle.buttons(), NORMAL_BUTTONS);
    assertNothingSelected(battle);
    assert.deepEqual(battle.logs(), []);
});

test("starting or quitting the ability choice does not extend the remaining time", () => {
    const battle = loadBattle();
    const remaining = () => Number(battle.element("battle-sub-status").textContent.match(/残り (\d+) 秒$/)[1]);
    battle.receiveState();
    battle.tick(12000);
    assert.equal(remaining(), 18);
    battle.press("ability-button");
    assert.equal(remaining(), 18);
    battle.tick(3000);
    assert.equal(remaining(), 15);
    battle.press("ability-button");
    assert.equal(remaining(), 15);
    assert.equal(battle.intervals.size, 1);
    battle.tick(20000);
    battle.press("ability-button");
    assert.equal(remaining(), 0);
    assert.equal(battle.intervals.size, 0);
});

test("the second click of a double click on a battle button is ignored", () => {
    const cases = [
        // [説明, STATE, ボタン, 送るメッセージ, 能力の選択中か]
        ["role A ability", { myRole: "A" }, "ability-button", [], true],
        ["role C ability", { myRole: "C" }, "ability-button", [{ type: "ABILITY", cards: [] }], false],
        ["play", {}, "play-button", [{ type: "PLAY", cards: ["S3"] }], false],
        ["pass", {}, "pass-button", [{ type: "PASS" }], false],
    ];
    for (const [name, overrides, button_id, expected, is_choosing] of cases) {
        const battle = loadBattle();
        battle.receiveState(overrides);
        if (button_id === "play-button") {
            battle.clickHand(2);
        }
        battle.element(button_id).click(1);
        battle.element(button_id).click(2);
        assert.deepEqual(battle.sent, expected, name);
        assert.equal(battle.battle_view.is_choosing_ability, is_choosing, name);
    }
});

test("playing cards and handing over selected cards work as before", () => {
    const battle = loadBattle();
    battle.receiveState();
    battle.clickHand(2);
    battle.press("play-button");
    battle.receiveState({ myHand: ["JK", "JK"], select: { type: "SEVEN_PASS", count: 1, message: "1枚選んでください" } });
    assert.deepEqual(battle.buttons(), [["選んだカードを渡す", true], ["", false], ["能力を発動", false]]);
    battle.clickHand(0);
    battle.press("play-button");
    battle.receiveState({ myHand: ["JK"] });
    battle.press("pass-button");
    assert.deepEqual(battle.sent, [
        { type: "PLAY", cards: ["S3"] },
        { type: "SELECT", cards: ["JK"] },
        { type: "PASS" },
    ]);
});

test("role B chooses exactly one discard independently of hand and sends it when decided", () => {
    const fixture = loadView();
    const { battle_view: view, document, context } = fixture;
    view.renderState(state({ myRole: "B" }));
    assert.equal(document.getElementById("discard-area").hidden, false);
    assert.equal(document.getElementById("discard-pickup-hint").hidden, false);
    document.getElementById("my-hand").children[0].click();
    const discard = document.getElementById("discard-cards").children;
    discard[0].click();
    discard[1].click();
    assert.equal(discard[0].attributes["aria-pressed"], "false");
    assert.equal(discard[1].attributes["aria-pressed"], "true");
    assert.deepEqual(Array.from(view.abilityCards()), ["D7"]);
    const sent = [];
    context.Boundary = class {
        start() {}
        useAbility(target, cards) { sent.push({ target, cards: Array.from(cards) }); }
    };
    context.ClientCommunication = class {};
    context.LOBBY_URL = "ws://localhost";
    vm.runInContext(fs.readFileSync(path.resolve(__dirname, "../../main/resources/client/static/js/main.js"), "utf8"), context);
    document.getElementById("ability-button").click();
    assert.deepEqual(sent, []);
    document.getElementById("play-button").click();
    assert.deepEqual(sent, [{ target: null, cards: ["D7"] }]);
    view.renderState(state({ myRole: "B", field: { discard: ["H5", "D7"], pickableDiscard: [] } }));
    assert.deepEqual(Array.from(view.abilityCards()), []);
    view.renderState(state({ myRole: "B", field: { discard: ["H5"], pickableDiscard: [] } }));
    assert.deepEqual(Array.from(view.abilityCards()), []);
    assert.equal(document.getElementById("discard-cards").children[0].tagName, "DIV");
    view.renderState(state({ myRole: "C" }));
    assert.equal(document.getElementById("discard-area").hidden, false);
    assert.equal(document.getElementById("discard-pickup-hint").hidden, true);
    assert.equal(document.getElementById("discard-cards").children.length, 2);
    assert.ok([...document.getElementById("discard-cards").children].every(card => card.tagName === "DIV"));
    assert.deepEqual(Array.from(view.abilityCards()), []);
});

test("role B can select a Joker only when it was discarded in the current phase", () => {
    const { battle_view: view, document } = loadView();
    view.renderState(state({
        myRole: "B",
        field: { discard: ["JK", "H5"], pickableDiscard: ["JK"] }
    }));
    const discard = document.getElementById("discard-cards").children;
    assert.equal(discard[0].tagName, "DIV");
    assert.equal(discard[1].tagName, "BUTTON");
    discard[1].click();
    assert.deepEqual(Array.from(view.abilityCards()), ["JK"]);
});

test("discard eligibility respects duplicate counts and clears unavailable selections", () => {
    const { battle_view: view, document } = loadView();
    const withDiscards = pickableDiscard => state({
        myRole: "B", field: { discard: ["JK", "JK"], pickableDiscard }
    });
    view.renderState(withDiscards(["JK", "JK"]));
    document.getElementById("discard-cards").children[1].click();
    view.renderState(withDiscards(["JK"]));
    const cards = document.getElementById("discard-cards").children;
    assert.equal(cards[0].tagName, "BUTTON");
    assert.equal(cards[1].tagName, "DIV");
    assert.deepEqual(Array.from(view.abilityCards()), []);
    cards[0].click();
    view.renderState(state({
        myRole: "B", field: { discard: ["JK", "JK"], pickableDiscard: ["JK"] },
        players: [{ userName: "alice", turnOrder: 1, abilityUsed: true }]
    }));
    assert.equal(document.getElementById("discard-pickup-hint").hidden, true);
    assert.deepEqual(Array.from(view.abilityCards()), []);
});

test("role D displays the exchange count and submits selected hand cards", () => {
    const { battle_view: view, document, context } = loadView();
    view.renderState(state({ myRole: "D", myRoleDescription: "交換", myRoleDCount: 2 }));
    assert.equal(document.getElementById("my-role-description").textContent, "交換 交換するカードを 2 枚選んでください");
    const hand = document.getElementById("my-hand").children;
    hand[0].click();
    hand[2].click();
    const sent = [];
    context.Boundary = class {
        start() {}
        useAbility(target, cards) { sent.push({ target, cards: Array.from(cards) }); }
    };
    context.ClientCommunication = class {};
    context.LOBBY_URL = "ws://localhost";
    vm.runInContext(fs.readFileSync(path.resolve(__dirname, "../../main/resources/client/static/js/main.js"), "utf8"), context);
    document.getElementById("ability-button").click();
    assert.deepEqual(sent, []);
    document.getElementById("play-button").click();
    assert.deepEqual(sent, [{ target: null, cards: ["JK", "S3"] }]);
    view.renderState(state({ myRole: "D", myRoleDCount: 0 }));
    assert.match(document.getElementById("my-role-description").textContent, /0 枚/);
});

test("opponent seats support Enter and Space and expose toggled selection", () => {
    const { battle_view: view, document, intervals } = loadView();
    view.renderState(state());
    const seat = document.getElementById("seat-left");
    assert.equal(seat.tabIndex, 0);
    assert.equal(seat.attributes.role, "button");
    let prevented = 0;
    seat.onkeydown({ key: "Enter", preventDefault: () => prevented++ });
    assert.equal(view.target_name, "bob");
    assert.equal(seat.attributes["aria-pressed"], "true");
    seat.onkeydown({ key: " ", preventDefault: () => prevented++ });
    assert.equal(view.target_name, null);
    assert.equal(seat.attributes["aria-pressed"], "false");
    assert.equal(prevented, 2);
    assert.equal(intervals.size, 1);
    view.renderState(state({ players: [] }));
    assert.equal(seat.tabIndex, -1);
    assert.equal(seat.attributes["aria-disabled"], "true");
    assert.equal(seat.attributes["aria-pressed"], undefined);
});

test("STATE updates preserve focus on hand and discard controls", () => {
    const { battle_view: view, document } = loadView();
    view.renderState(state({ myRole: "B" }));
    document.getElementById("my-hand").children[1].focus();
    view.renderState(state({ myRole: "B" }));
    assert.equal(document.activeElement, document.getElementById("my-hand").children[1]);
    document.getElementById("discard-cards").children[1].focus();
    view.renderState(state({ myRole: "B" }));
    assert.equal(document.activeElement, document.getElementById("discard-cards").children[1]);
    document.getElementById("discard-cards").children[1].focus();
    view.renderState(state({
        myRole: "B",
        field: {
            discard: ["H5", "D7"],
            pickableDiscard: ["H5", "D7"]
        }
    }));
    const focused_card = [...document.getElementById("discard-cards").children].find(card => card.dataset.code === "D7");
    assert.equal(document.activeElement, focused_card);
    view.renderState(state({
        myRole: "B",
        field: {
            discard: ["S3", "H5", "D7"],
            pickableDiscard: ["S3", "H5", "D7"]
        }
    }));
    const restored_card = [...document.getElementById("discard-cards").children].find(card => card.dataset.code === "D7");
    assert.equal(document.activeElement, restored_card);
    restored_card.click();
    assert.deepEqual(Array.from(view.abilityCards()), ["D7"]);
    view.renderState(state({
        myRole: "B",
        field: { discard: ["S3", "H5", "D7"], pickableDiscard: ["S3", "H5"] }
    }));
    const unavailable_card = [...document.getElementById("discard-cards").children].find(card => card.dataset.code === "D7");
    assert.equal(unavailable_card.tagName, "DIV");
    assert.notEqual(document.activeElement, unavailable_card);
    assert.deepEqual(Array.from(view.abilityCards()), []);
});

test("my turn highlights my area for three flashes, shows a badge and updates the tab title", () => {
    const { battle_view: view, ScreenView, document } = loadView();
    ScreenView.showScreen("battle", { userName: "alice" });
    const area = document.getElementById("my-area");
    const badge = document.getElementById("my-turn-badge");
    const status = document.getElementById("battle-status");
    const announcement = document.getElementById("turn-announcement");
    assert.equal(announcement.textContent, "");

    view.renderState(state({ currentPlayer: "bob" }));
    assert.equal(area.classList.values.has("turn"), false);
    assert.equal(badge.hidden, true);
    assert.equal(document.title, "大富豪");
    assert.equal(document.getElementById("seat-left").classList.values.has("turn"), true);

    view.renderState(state({ currentPlayer: "alice" }));
    assert.equal(area.classList.values.has("turn"), true);   // 金色の枠と3回の点滅
    assert.equal(badge.hidden, false);
    assert.equal(badge.textContent, "あなたの番です");
    assert.equal(announcement.textContent, "あなたの番です");
    assert.equal(status.classList.values.has("my-turn"), true);
    assert.equal(document.title, "▶ あなたの番です｜大富豪");

    // 自分の番のまま STATE が届いても、表示は続く
    view.renderState(state({ currentPlayer: "alice" }));
    assert.equal(area.classList.values.has("turn"), true);
    assert.equal(announcement.textContent, "あなたの番です");

    view.renderState(state({ currentPlayer: "bob" }));
    assert.equal(area.classList.values.has("turn"), false);
    assert.equal(badge.hidden, true);
    assert.equal(announcement.textContent, "");
    assert.equal(status.classList.values.has("my-turn"), false);
    assert.equal(document.title, "大富豪");
});

test("my turn display covers card selection, ignores others' selection, and clears when leaving the battle screen", () => {
    const { battle_view: view, ScreenView, document } = loadView();
    ScreenView.showScreen("battle", { userName: "alice" });
    const area = document.getElementById("my-area");
    const badge = document.getElementById("my-turn-badge");
    const announcement = document.getElementById("turn-announcement");

    view.renderState(state({ currentPlayer: "alice" }));
    assert.equal(area.classList.values.has("turn"), true);
    assert.equal(announcement.textContent, "あなたの番です");

    view.renderState(state({ currentPlayer: "bob", select: { message: "2枚選んでください" } }));
    assert.equal(area.classList.values.has("turn"), true);
    assert.equal(badge.textContent, "カードを選んでください");
    assert.equal(announcement.textContent, "カードを選んでください");

    // 自分の手番でも、ほかの人のカード選択を待っている間は操作できないので出さない
    view.renderState(state({ currentPlayer: "alice", waitingSelect: ["bob"] }));
    assert.equal(area.classList.values.has("turn"), false);

    view.renderState(state({ currentPlayer: "alice", state: "WAITING", waitingContinue: true }));
    assert.equal(area.classList.values.has("turn"), false);

    view.renderState(state({ currentPlayer: "alice" }));
    ScreenView.showScreen("result", {});
    assert.equal(area.classList.values.has("turn"), false);
    assert.equal(badge.hidden, true);
    assert.equal(document.title, "大富豪");
});

test("countdown prefers remainingMillis so a mid-turn STATE does not show extra time", () => {
    const { battle_view: view, ScreenView, document, tick } = loadView();
    ScreenView.showScreen("battle", { userName: "alice" });
    // サーバは 10.7 秒経った時点で送った：remainingTime は 20 のままだが、実際の残りは 19.3 秒
    view.renderState(state({ remainingTime: 20, remainingMillis: 19300 }));
    assert.equal(document.getElementById("battle-sub-status").textContent, "残り 20 秒");
    tick(300);
    assert.equal(document.getElementById("battle-sub-status").textContent, "残り 19 秒");
    tick(19000);
    // サーバが時間切れにするのと同時に 0 秒になる（remainingTime だけだと、まだ「残り 1 秒」と出ていた）
    assert.equal(document.getElementById("battle-sub-status").textContent, "残り 0 秒");
});

test("countdown uses elapsed time, resynchronizes on STATE, clamps to zero, and stops on screen exit", () => {
    const { battle_view: view, ScreenView, document, intervals, tick } = loadView();
    ScreenView.showScreen("battle", { userName: "alice" });
    view.renderState(state());
    tick(5500);
    assert.equal(document.getElementById("battle-sub-status").textContent, "残り 25 秒");
    view.renderState(state({ remainingTime: 10, select: { message: "2枚選んでください" } }));
    assert.equal(intervals.size, 1);
    tick(2500);
    assert.equal(document.getElementById("battle-sub-status").textContent, "2枚選んでください　残り 8 秒");
    tick(10000);
    assert.match(document.getElementById("battle-sub-status").textContent, /残り 0 秒$/);
    assert.equal(intervals.size, 0);
    view.renderState(state());
    ScreenView.showScreen("start");
    assert.equal(intervals.size, 0);
    view.renderState(state({ state: "WAITING", waitingContinue: true }));
    assert.equal(intervals.size, 0);
    view.renderState(state({ timeLimit: 0 }));
    assert.equal(intervals.size, 0);
});
