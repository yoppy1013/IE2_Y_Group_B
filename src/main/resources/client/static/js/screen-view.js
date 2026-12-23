// =====================================================================
// ScreenView：画面の表示
//
// Boundary から「この画面を、この内容で表示して」と言われたら、そのとおりに表示する。
// どの画面を表示するかは決めない（それは Boundary の役目）。
// =====================================================================

const ROLE_NAMES = { A: "役職A", B: "役職B", C: "役職C", D: "役職D" };
const RANK_TITLES = ["大富豪", "富豪", "貧民", "大貧民"];

let notice_timer = null;
let shown_screen = "start";

const ScreenView = {
    /** 画面を切り替えて、data の内容を表示する */
    showScreen(screen_name, data) {
        battle_view.stopCountdown();
        document.querySelectorAll(".screen").forEach((section) => {
            section.hidden = section.id !== `${screen_name}-screen`;
        });
        shown_screen = screen_name;
        hideNotice();
        if (screen_renderers[screen_name]) {
            screen_renderers[screen_name](data || {});
        }
    },

    /** 今の画面の一部を更新する */
    updateScreen(screen_name, data) {
        if (screen_name === shown_screen && screen_updaters[screen_name]) {
            screen_updaters[screen_name](data || {});
        }
    },

    /** お知らせを出す（level は info / error） */
    showNotice(text, level = "info", is_sticky = false) {
        if (!text) {
            return;
        }
        const notice = document.getElementById("notice");
        notice.textContent = text;
        notice.className = `notice ${level === "error" ? "error" : "info"}`;
        notice.hidden = false;
        clearTimeout(notice_timer);
        if (!is_sticky) {
            notice_timer = setTimeout(hideNotice, 4000);
        }
    },
};

function hideNotice() {
    document.getElementById("notice").hidden = true;
}

// ---------------------------------------------------------------------
// 各画面の表示（showScreen のときに呼ばれる）
// ---------------------------------------------------------------------

const screen_renderers = {
    register(data) {
        clearInputs("register-user-name", "register-password");
        focus("register-user-name");
    },

    login(data) {
        clearInputs("login-password");
        focus("login-user-name");
    },

    main(data) {
        setText("main-user-name", data.userName);
    },

    roomJoin(data) {
        clearInputs("room-id-input");
        focus("room-id-input");
    },

    room(data) {
        const members = data.members || [];
        const capacity = data.capacity || 4;
        setText("room-id", data.roomId);
        setText("room-member-count", members.length);
        setText("room-capacity", capacity);

        const list = document.getElementById("room-members");
        list.replaceChildren();
        for (let i = 0; i < capacity; i++) {
            const member_name = members[i];
            const seat = document.createElement("li");
            seat.className = member_name ? "seat-item" : "seat-item empty";
            seat.textContent = member_name || "空き";
            if (member_name && member_name === data.hostName) {
                seat.append(makeBadge("ホスト", "host-badge"));
            }
            if (member_name && member_name === data.userName) {
                seat.append(makeBadge("あなた", "you-badge"));
            }
            list.append(seat);
        }

        // ゲーム開始ボタンはホストだけに表示する（人数が足りないときはサーバがメッセージを返す）
        document.getElementById("start-game-button").hidden = !data.isHost;
        setText("room-wait-text", data.isHost
            ? "4人そろったら「ゲーム開始」を押してください。"
            : "ホストがゲームを開始するのを待っています。");
    },

    stats(data) {
        setText("stats-total-games", data.totalGames ?? 0);
        setText("stats-win-rate", `${data.winRate ?? 0}%`);
        setText("stats-average-rank", data.hasHistory ? Number(data.averageRank).toFixed(1) : "-");

        const no_history = document.getElementById("stats-no-history");
        no_history.hidden = !!data.hasHistory;
        no_history.textContent = data.message || "";

        const counts = data.rankCounts || [0, 0, 0, 0];
        const max_count = Math.max(1, ...counts);
        const count_box = document.getElementById("stats-rank-counts");
        count_box.replaceChildren();
        counts.forEach((count, index) => {
            const row = document.createElement("div");
            row.className = `rank-row rank-${index + 1}`;
            row.innerHTML = `<span class="rank-name"></span><span class="rank-bar"><span></span></span><span class="rank-count"></span>`;
            row.querySelector(".rank-name").textContent = RANK_TITLES[index];
            row.querySelector(".rank-bar span").style.width = `${(count / max_count) * 100}%`;
            row.querySelector(".rank-count").textContent = `${count}回`;
            count_box.append(row);
        });

        const recent_body = document.getElementById("stats-recent");
        recent_body.replaceChildren();
        for (const record of data.recent || []) {
            const row = document.createElement("tr");
            for (const value of [record.playedAt, record.title, record.role, record.opponents]) {
                const cell = document.createElement("td");
                cell.textContent = value ?? "-";
                row.append(cell);
            }
            recent_body.append(row);
        }
        if (!(data.recent || []).length) {
            recent_body.innerHTML = `<tr><td colspan="4" class="empty-cell">対戦履歴がありません。</td></tr>`;
        }
    },

    battle(data) {
        battle_view.reset(data.userName);
    },

    result(data) {
        const list = document.getElementById("result-list");
        list.replaceChildren();
        for (const entry of data.ranking || []) {
            list.append(makeResultRow(entry.rank, entry.userName, entry.role, entry.userName === data.userName));
        }
        document.getElementById("result-host-buttons").hidden = !data.isHost;
        setText("result-note", (data.saved === false ? "戦績を保存できませんでした。" : "")
            + (data.isHost ? "続けて遊ぶか、終了するかを選んでください。" : "ホストが続行するか終了するかを選んでいます…"));
    },
};

// ---------------------------------------------------------------------
// 画面の一部の更新（updateScreen のときに呼ばれる）
// ---------------------------------------------------------------------

const screen_updaters = {
    battle(data) {
        if (data.kind === "state") {
            battle_view.renderState(data.state);
        } else if (data.kind === "notice") {
            addLogLine(data.text, data.is_private);
        }
    },
    result(data) {
        // 結果画面では、ホストの選択待ちの間に届く STATE は表示しない
    },
};

// ---------------------------------------------------------------------
// ゲーム画面（アプリケーションサーバの STATE を表示する）
// ---------------------------------------------------------------------

const SUIT_MARKS = { S: "♠", H: "♥", D: "♦", C: "♣" };
const NUMBER_NAMES = { 1: "A", 11: "J", 12: "Q", 13: "K" };

const battle_view = {
    my_name: null,
    state: null,
    selected_indices: new Set(), // 選んでいる手札の位置（同じコードも別々に選ぶ）
    selection_hand: [],
    discard_index: null,
    selection_discard: [],
    countdown_timer: null,
    countdown_deadline: null,
    target_name: null,           // 能力の相手（役職A）。相手の席を押して選ぶ
    ability_mode: false,
    discard_open: false,         // 捨て札の一覧を開いているか（アイコンを押すと開く）         // 能力（役職A・D）で渡すカードを選んでいる間は、出せないカードも選べる

    reset(my_name) {
        this.my_name = my_name;
        this.state = null;
        this.stopCountdown();
        this.selected_indices.clear();
        this.selection_hand = [];
        this.discard_index = null;
        this.selection_discard = [];
        this.target_name = null;
        this.ability_mode = false;
        ["seat-left", "seat-top", "seat-right"].forEach((seat_id) => renderSeat(seat_id, null, this));
        document.getElementById("field-cards").replaceChildren();
        document.getElementById("my-hand").replaceChildren();
        document.getElementById("discard-cards").replaceChildren();
        this.discard_open = false;
        this.updateDiscardPanel(0);
        setText("my-name", my_name);
        setText("my-role", "役職 ?");
        setText("battle-status", "他のプレイヤーの接続を待っています…");
        setText("battle-sub-status", "");
        document.getElementById("battle-log").replaceChildren();
        this.updateButtons();
    },

    renderState(state) {
        this.state = state;
        this.my_name = state.myName;
        const players = state.players || [];
        const me = players.find((player) => player.userName === state.myName);

        // 自分の次の人から順に、左・上・右に座らせる
        const ordered = [...players].sort((x, y) => x.turnOrder - y.turnOrder);
        const my_index = Math.max(0, ordered.findIndex((player) => player.userName === state.myName));
        const others = [1, 2, 3].map((offset) => ordered[(my_index + offset) % ordered.length]).filter(Boolean);
        ["seat-left", "seat-top", "seat-right"].forEach((seat_id, index) => {
            renderSeat(seat_id, others.length > index && others[index] !== me ? others[index] : null, this);
        });

        // 場
        const field = state.field || {};
        const field_box = document.getElementById("field-cards");
        field_box.replaceChildren(...(field.cards || []).map((code) => makeCard(code)));
        setText("field-last-player", field.lastPlayer ? `${field.lastPlayer} さんが出したカード` : "場にカードはありません");
        document.getElementById("revolution-badge").hidden = !state.revolution;

        // 自分
        setText("my-name", state.myName);
        const role_badge = document.getElementById("my-role");
        role_badge.textContent = state.myRole ? `役職${state.myRole}` : "役職 ?";
        role_badge.title = state.myRoleDescription || "";
        const role_description = state.myRoleDescription || "";
        setText("my-role-description", state.myRole === "D"
            ? `${role_description} 交換するカードを ${state.myRoleDCount} 枚選んでください`
            : role_description);
        const hand = state.myHand || [];
        setText("my-name", `${state.myName}（手札 ${hand.length}枚）`);
        if (hand.length !== this.selection_hand.length || hand.some((code, index) => code !== this.selection_hand[index])) {
            this.selected_indices.clear();
        }
        this.selection_hand = [...hand];
        if (!this.canChooseAbilityCards()) {
            this.ability_mode = false;
        }
        // 出せないカードは灰色にして選べなくする（カードの選択待ち・能力のカード選択中は、すべて選べる）
        const playable = state.myPlayable || [];
        const choose_any = !!state.select || this.ability_mode;
        const hand_box = document.getElementById("my-hand");
        const focused_hand_index = [...hand_box.children].indexOf(document.activeElement);
        hand_box.replaceChildren(...hand.map((code, index) => {
            const card = makeCard(code, true);
            if (!choose_any && playable[index] === false) {
                card.disabled = true;
                card.classList.add("unplayable");
                card.title = "今は出せないカードです";
                this.selected_indices.delete(index);
            }
            setCardSelected(card, this.selected_indices.has(index));
            card.addEventListener("click", () => {
                if (this.selected_indices.has(index)) {
                    this.selected_indices.delete(index);
                } else {
                    this.selected_indices.add(index);
                }
                setCardSelected(card, this.selected_indices.has(index));
            });
            return card;
        }));
        if (focused_hand_index >= 0) {
            hand_box.children[Math.min(focused_hand_index, hand.length - 1)]?.focus();
        }

        // 捨て札（全員に表示する。選べるのは、能力を使っていない役職Bの人だけ。ジョーカーは選べない）
        const can_pick_discard = state.myRole === "B" && !!me && !me.abilityUsed && !me.finished;
        const discard = sortCodes(field.discard || []);
        if (discard.length !== this.selection_discard.length || discard.some((code, index) => code !== this.selection_discard[index])) {
            this.discard_index = null;
        }
        this.selection_discard = [...discard];
        const discard_box = document.getElementById("discard-cards");
        const focused_discard_index = [...discard_box.children].indexOf(document.activeElement);
        discard_box.replaceChildren(...discard.map((code, index) => {
            const selectable = can_pick_discard && code !== "JK";
            const card = makeCard(code, selectable);
            if (selectable) {
                setCardSelected(card, this.discard_index === index);
                card.addEventListener("click", () => {
                    this.discard_index = this.discard_index === index ? null : index;
                    [...discard_box.children].forEach((item, position) => setCardSelected(item, position === this.discard_index));
                    this.updateDiscardPanel(this.selection_discard.length);
                });
            }
            return card;
        }));
        if (focused_discard_index >= 0 && can_pick_discard) {
            discard_box.children[Math.min(focused_discard_index, discard.length - 1)]?.focus();
        }
        this.updateDiscardPanel(discard.length);

        // 手番・選択待ちの表示
        setText("battle-status", this.statusText(state));
        this.syncCountdown(state);
        this.updateButtons();
    },

    stopCountdown() {
        clearInterval(this.countdown_timer);
        this.countdown_timer = null;
        this.countdown_deadline = null;
    },

    syncCountdown(state) {
        this.stopCountdown();
        const active = state.state === "PLAYING" && !state.waitingContinue;
        const seconds = state.remainingTime;
        const timed = active && Number.isFinite(seconds) && state.timeLimit > 0;
        const message = state.select ? state.select.message : "";
        if (!timed) {
            setText("battle-sub-status", message);
            return;
        }
        this.countdown_deadline = performance.now() + Math.max(0, seconds) * 1000;
        const update = () => {
            const remaining = Math.max(0, Math.ceil((this.countdown_deadline - performance.now()) / 1000));
            setText("battle-sub-status", [message, `残り ${remaining} 秒`].filter(Boolean).join("　"));
            if (remaining === 0) {
                this.stopCountdown();
            }
        };
        this.countdown_timer = setInterval(update, 250);
        update();
    },

    statusText(state) {
        if (state.state === "WAITING") {
            return state.waitingContinue ? "ホストが続行するか終了するかを選んでいます…" : "他のプレイヤーの接続を待っています…";
        }
        if (state.select) {
            return "カードを選んでください";
        }
        if ((state.waitingSelect || []).length) {
            return `${state.waitingSelect.join("、")} さんがカードを選んでいます…`;
        }
        if (state.currentPlayer === state.myName) {
            return "あなたの番です";
        }
        return state.currentPlayer ? `${state.currentPlayer} さんの番です` : "";
    },

    updateButtons() {
        const state = this.state;
        const me = state ? (state.players || []).find((player) => player.userName === state.myName) : null;
        const is_playing = !!state && state.state === "PLAYING";
        const is_my_turn = is_playing && state.currentPlayer === state.myName && !state.select;
        const play_button = document.getElementById("play-button");
        const select_type = state && state.select ? state.select.type : null;
        play_button.textContent = select_type === "TEN_DISCARD" ? "選んだカードを捨てる"
            : select_type ? "選んだカードを渡す" : "出す";
        play_button.disabled = !((is_my_turn && !this.ability_mode) || (state && state.select));

        // 役職A・Dで、渡すカードを選ぶモードに切り替えるボタン
        const mode_button = ensureAbilityModeButton();
        mode_button.hidden = !this.canChooseAbilityCards();
        mode_button.textContent = this.ability_mode ? "能力のカード選びをやめる" : "能力で渡すカードを選ぶ";
        mode_button.setAttribute("aria-pressed", String(this.ability_mode));
        document.getElementById("pass-button").disabled = !is_my_turn;
        document.getElementById("ability-button").disabled = !(is_playing && me && !me.abilityUsed && !me.finished);
    },

    selectedCodes() {
        return [...this.selected_indices].map((index) => this.selection_hand[index]);
    },

    abilityCards() {
        if (this.state && this.state.myRole === "B") {
            return this.discard_index === null ? [] : [this.selection_discard[this.discard_index]];
        }
        return this.state && ["A", "D"].includes(this.state.myRole) ? this.selectedCodes() : [];
    },

    /** 捨て札の一覧を開く・閉じる（open を省略すると切り替え） */
    toggleDiscard(open) {
        this.discard_open = open === undefined ? !this.discard_open : open;
        this.updateDiscardPanel(this.selection_discard.length);
    },

    /** 捨て札のアイコン（枚数・選んだカード）と、一覧の開閉を表示に反映する */
    updateDiscardPanel(count) {
        const area = document.getElementById("discard-area");
        area.classList.add("discard-popup");
        ensureDiscardCloseButton(area);
        area.hidden = !this.discard_open;

        const button = ensureDiscardButton();
        const picked = this.discard_index === null ? ""
            : `（選択中：${cardLabel(this.selection_discard[this.discard_index])}）`;
        button.querySelector(".discard-label").textContent = `捨て札 ${count}枚${picked}`;
        button.setAttribute("aria-expanded", String(this.discard_open));
    },

    /** 役職A・Dの能力で渡すカードを選べる状況か（自分の手番・能力が未使用・選択待ちでない） */
    canChooseAbilityCards() {
        const state = this.state;
        if (!state || state.state !== "PLAYING" || state.select || state.currentPlayer !== state.myName
            || !["A", "D"].includes(state.myRole)) {
            return false;
        }
        const me = (state.players || []).find((player) => player.userName === state.myName);
        return !!me && !me.abilityUsed && !me.finished;
    },

    /** 能力のカード選びモードを切り替える（切り替えると選んでいたカードは外す） */
    toggleAbilityMode() {
        this.ability_mode = !this.ability_mode && this.canChooseAbilityCards();
        this.selected_indices.clear();
        if (this.state) {
            this.renderState(this.state);
        }
    },

    toggleTarget(player_name) {
        this.target_name = this.target_name === player_name ? null : player_name;
        ["seat-left", "seat-top", "seat-right"].forEach((seat_id) => {
            const seat = document.getElementById(seat_id);
            const selected = seat.dataset.player === this.target_name;
            seat.classList.toggle("target", selected);
            if (seat.dataset.player) {
                seat.setAttribute("aria-pressed", String(selected));
            }
        });
    },
};

// ---------------------------------------------------------------------
// 画面の部品
// ---------------------------------------------------------------------

/** 相手の席を表示する（player が null なら空席） */
function renderSeat(seat_id, player, view) {
    const seat = document.getElementById(seat_id);
    seat.replaceChildren();
    seat.onclick = null;
    seat.onkeydown = null;
    seat.setAttribute("role", "button");
    seat.setAttribute("aria-disabled", String(!player));
    seat.tabIndex = player ? 0 : -1;
    seat.dataset.player = player ? player.userName : "";
    if (!player) {
        seat.removeAttribute("aria-pressed");
        seat.removeAttribute("title");
        seat.setAttribute("aria-label", "空席");
        seat.classList.remove("target", "turn", "disconnected");
        seat.classList.add("empty");
        return;
    }
    seat.classList.remove("empty");
    const state = view.state || {};
    seat.classList.toggle("turn", state.currentPlayer === player.userName);
    seat.classList.toggle("target", view.target_name === player.userName);
    seat.classList.toggle("disconnected", player.connected === false);
    seat.setAttribute("aria-pressed", String(view.target_name === player.userName));
    seat.setAttribute("aria-label", `${player.userName} さんを能力の相手に選ぶ`);

    const name = document.createElement("div");
    name.className = "seat-name";
    name.textContent = player.userName;
    const detail = document.createElement("div");
    detail.className = "seat-detail";
    detail.append(makeBadge(player.role ? `役職${player.role}` : "役職 ?", "role-badge small"));
    const count = document.createElement("span");
    count.className = "card-count";
    count.textContent = `手札 ${player.handCount ?? "?"}枚`;
    detail.append(count);
    const condition = document.createElement("div");
    condition.className = "seat-condition";
    condition.textContent = player.finished ? `上がり（${rankTitle(player.rank)}）`
        : player.passed ? "パス" : player.connected === false ? "切断" : "";
    const backs = document.createElement("div");
    backs.className = "card-backs";
    for (let i = 0; i < Math.min(player.handCount || 0, 5); i++) {
        backs.append(document.createElement("span"));
    }
    seat.append(name, detail, condition, backs);
    seat.title = "押すと、能力の相手に選びます（役職Aなど）";
    seat.onclick = () => view.toggleTarget(player.userName);
    seat.onkeydown = (event) => {
        if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            if (!event.repeat) {
                seat.onclick();
            }
        }
    };
}

/** 捨て札のアイコン（なければ場のカードの右に作る）。押すと捨て札の一覧が開く */
function ensureDiscardButton() {
    let button = document.getElementById("discard-toggle");
    if (!button) {
        button = document.createElement("button");
        button.id = "discard-toggle";
        button.type = "button";
        button.className = "discard-toggle";
        button.setAttribute("aria-controls", "discard-area");
        button.innerHTML = '<span class="discard-icon" aria-hidden="true"></span><span class="discard-label"></span>';
        button.addEventListener("click", () => battle_view.toggleDiscard());

        // 場のカードとアイコンを横に並べる枠を作り、場のカードをその中に移す
        const field_cards = document.getElementById("field-cards");
        let row = document.getElementById("field-row");
        if (!row) {
            row = document.createElement("div");
            row.id = "field-row";
            row.className = "field-row";
            field_cards.before(row);
            row.append(field_cards);
        }
        row.append(button);
    }
    return button;
}

/** 捨て札の一覧の「閉じる」ボタン（なければ一覧の先頭に作る） */
function ensureDiscardCloseButton(area) {
    if (!area.querySelector(".discard-popup-close")) {
        const close = document.createElement("button");
        close.type = "button";
        close.className = "discard-popup-close";
        close.textContent = "閉じる";
        close.addEventListener("click", () => battle_view.toggleDiscard(false));
        area.prepend(close);
    }
}

/** Esc キーで捨て札の一覧を閉じる */
document.addEventListener("keydown", (event) => {
    if (event.key === "Escape" && battle_view.discard_open) {
        battle_view.toggleDiscard(false);
    }
});

/** カードのコードを「♥10」「JOKER」のような表示用の文字にする */
function cardLabel(code) {
    if (!code) {
        return "";
    }
    if (code === "JK") {
        return "JOKER";
    }
    const number = Number(code.slice(1));
    return (SUIT_MARKS[code.charAt(0)] || code.charAt(0)) + (NUMBER_NAMES[number] || String(number));
}

/** 能力のカード選びモードのボタン（なければ「能力」ボタンの横に作る） */
function ensureAbilityModeButton() {
    let button = document.getElementById("ability-mode-button");
    if (!button) {
        const ability_button = document.getElementById("ability-button");
        button = document.createElement("button");
        button.id = "ability-mode-button";
        button.type = "button";
        button.className = ability_button.className;
        button.hidden = true;
        button.addEventListener("click", () => battle_view.toggleAbilityMode());
        ability_button.after(button);
    }
    return button;
}

/** 出せないカードを灰色にする見た目（CSS ファイルを変えなくてよいように、ここで追加する） */
(function addUnplayableStyle() {
    const style = document.createElement("style");
    style.textContent = `
        .card.unplayable {
            filter: grayscale(1);
            opacity: 0.4;
            cursor: not-allowed;
        }
        .discard-toggle {
            display: inline-flex;
            align-items: center;
            gap: 8px;
            margin-top: 8px;
            padding: 6px 12px;
            border: 1px solid #c8c8c8;
            border-radius: 8px;
            background: #ffffff;
            color: #333333;
            font: inherit;
            cursor: pointer;
        }
        .field-row {
            display: flex;
            align-items: center;
            justify-content: center;
            gap: 16px;
        }
        .field-row .discard-toggle {
            flex-direction: column;
            flex-shrink: 0;
            gap: 4px;
            margin-top: 0;
            font-size: 0.85em;
        }
        .field-row .discard-icon {
            width: 28px;
            height: 40px;
        }
        .discard-toggle[aria-expanded="true"] {
            border-color: #4c6ef5;
        }
        .discard-icon {
            width: 20px;
            height: 28px;
            border: 2px solid #ffffff;
            border-radius: 3px;
            box-shadow: 0 0 0 1px #888888, 3px 3px 0 -1px #ffffff, 3px 3px 0 0 #888888;
            background: repeating-linear-gradient(45deg, #3b5bdb 0 4px, #5c7cfa 4px 8px);
        }
        .discard-popup {
            position: fixed;
            left: 50%;
            top: 50%;
            transform: translate(-50%, -50%);
            z-index: 1000;
            width: min(720px, 92vw);
            max-height: 70vh;
            overflow: auto;
            padding: 16px;
            border-radius: 12px;
            background: #ffffff;
            color: #222222;
            box-shadow: 0 10px 40px rgba(0, 0, 0, 0.4);
        }
        .discard-popup[hidden] {
            display: none;
        }
        .discard-popup #discard-cards {
            display: flex;
            flex-wrap: wrap;
            gap: 6px;
        }
        .discard-popup-close {
            float: right;
            margin: 0 0 8px 8px;
            font: inherit;
            cursor: pointer;
        }`;
    document.head.append(style);
})();

/** カード1枚（"S3"・"H10"・"JK" などのコードから作る） */
function makeCard(code, selectable = false) {
    const card = document.createElement(selectable ? "button" : "div");
    if (selectable) {
        card.type = "button";
        card.setAttribute("aria-label", code);
        card.setAttribute("aria-pressed", "false");
    }
    card.className = "card face";
    card.dataset.code = code;
    if (code === "JK") {
        card.classList.add("joker");
        card.innerHTML = '<span class="card-number">JOKER</span>';
        return card;
    }
    const suit = code.charAt(0);
    const number = Number(code.slice(1));
    card.classList.add(suit === "H" || suit === "D" ? "red" : "black");
    card.innerHTML = `<span class="card-number"></span><span class="card-suit"></span>`;
    card.querySelector(".card-number").textContent = NUMBER_NAMES[number] || String(number);
    card.querySelector(".card-suit").textContent = SUIT_MARKS[suit] || suit;
    return card;
}

/** カードの強さの順（3が最弱、2が最強、ジョーカーは最後） */
const STRENGTH_ORDER = [3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 1, 2];

function cardStrength(code) {
    return code === "JK" ? STRENGTH_ORDER.length : STRENGTH_ORDER.indexOf(Number(code.slice(1)));
}

/** カードのコードを弱い順に並べたコピーを返す */
function sortCodes(codes) {
    return [...codes].sort((x, y) => cardStrength(x) - cardStrength(y));
}

function setCardSelected(card, selected) {
    card.classList.toggle("selected", selected);
    card.setAttribute("aria-pressed", String(selected));
}

function rankTitle(rank_name) {
    const index = ["DAIHUGO", "FUGO", "HINMIN", "DAIHINMIN"].indexOf(rank_name);
    return index >= 0 ? RANK_TITLES[index] : "";
}

function makeResultRow(rank, player_name, role, is_me) {
    const row = document.createElement("li");
    row.className = `result-row${rank ? ` rank-${rank}` : ""}${is_me ? " me" : ""}`;
    const title = document.createElement("span");
    title.className = "result-title";
    title.textContent = rank ? RANK_TITLES[rank - 1] : "―";
    const name = document.createElement("span");
    name.className = "result-name";
    name.textContent = player_name;
    row.append(title, name);
    if (role) {
        row.append(makeBadge(ROLE_NAMES[role] || `役職${role}`, "role-badge small"));
    }
    return row;
}

/** ゲームのお知らせ（NOTICE）を記録欄に足す */
function addLogLine(text, is_private) {
    const log = document.getElementById("battle-log");
    const line = document.createElement("div");
    line.className = is_private ? "log-line private" : "log-line";
    line.textContent = text;
    log.append(line);
    log.scrollTop = log.scrollHeight;
}

function makeBadge(text, class_name) {
    const badge = document.createElement("span");
    badge.className = class_name;
    badge.textContent = text;
    return badge;
}

function setText(element_id, text) {
    document.getElementById(element_id).textContent = text ?? "";
}

function clearInputs(...element_ids) {
    element_ids.forEach((element_id) => { document.getElementById(element_id).value = ""; });
}

function focus(element_id) {
    setTimeout(() => document.getElementById(element_id).focus(), 0);
}

function valueOf(element_id) {
    return document.getElementById(element_id).value;
}