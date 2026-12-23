const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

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
    click() { this.listeners.click?.(); this.onclick?.(); }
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
        field: { cards: [], discard: ["H5", "D7"] },
        ...overrides
    };
}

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

test("role B chooses exactly one discard independently of hand and sends it through the ability button", () => {
    const fixture = loadView();
    const { battle_view: view, document, context } = fixture;
    view.renderState(state({ myRole: "B" }));
    assert.equal(document.getElementById("discard-area").hidden, false);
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
    assert.deepEqual(sent, [{ target: null, cards: ["D7"] }]);
    view.renderState(state({ myRole: "B", field: { discard: ["H5"] } }));
    assert.deepEqual(Array.from(view.abilityCards()), []);
    view.renderState(state({ myRole: "C" }));
    assert.equal(document.getElementById("discard-area").hidden, true);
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
