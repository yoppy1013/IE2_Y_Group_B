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
    selection_pickable_discard: [],
    countdown_timer: null,
    countdown_deadline: null,
    target_name: null,           // 能力の相手（役職A）。相手の席を押して選ぶ

    reset(my_name) {
        this.my_name = my_name;
        this.state = null;
        this.stopCountdown();
        this.selected_indices.clear();
        this.selection_hand = [];
        this.discard_index = null;
        this.selection_discard = [];
        this.selection_pickable_discard = [];
        this.target_name = null;
        ["seat-left", "seat-top", "seat-right"].forEach((seat_id) => renderSeat(seat_id, null, this));
        document.getElementById("field-cards").replaceChildren();
        document.getElementById("my-hand").replaceChildren();
        document.getElementById("discard-cards").replaceChildren();
        document.getElementById("discard-area").hidden = true;
        document.getElementById("discard-pickup-hint").hidden = true;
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
        const hand_box = document.getElementById("my-hand");
        const focused_hand_index = [...hand_box.children].indexOf(document.activeElement);
        hand_box.replaceChildren(...hand.map((code, index) => {
            const card = makeCard(code, true);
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

        // 捨て札（全員に表示し、役職Bはこのフェーズに捨てられたカードだけ選べる）
        const can_pick_discard = state.myRole === "B" && !!me && !me.abilityUsed && !me.finished;
        const discard = sortCodes(field.discard || []);
        const pickable_discard = sortCodes(field.pickableDiscard || []);
        const pickable_counts = new Map();
        pickable_discard.forEach((code) => pickable_counts.set(code, (pickable_counts.get(code) || 0) + 1));
        if (discard.length !== this.selection_discard.length
            || discard.some((code, index) => code !== this.selection_discard[index])
            || pickable_discard.length !== this.selection_pickable_discard.length
            || pickable_discard.some((code, index) => code !== this.selection_pickable_discard[index])) {
            this.discard_index = null;
        }
        this.selection_discard = [...discard];
        this.selection_pickable_discard = [...pickable_discard];
        document.getElementById("discard-area").hidden = false;
        document.getElementById("discard-pickup-hint").hidden = !can_pick_discard;
        const discard_box = document.getElementById("discard-cards");
        const focused_discard_code = [...discard_box.children]
            .find((card) => card === document.activeElement)?.dataset.code;
        discard_box.replaceChildren(...discard.map((code, index) => {
            const available_count = pickable_counts.get(code) || 0;
            const selectable = can_pick_discard && available_count > 0;
            if (selectable) pickable_counts.set(code, available_count - 1);
            const card = makeCard(code, selectable);
            if (selectable) {
                setCardSelected(card, this.discard_index === index);
                card.addEventListener("click", () => {
                    this.discard_index = this.discard_index === index ? null : index;
                    [...discard_box.children].forEach((item, position) => setCardSelected(item, position === this.discard_index));
                });
            }
            return card;
        }));
        if (focused_discard_code && can_pick_discard) {
            [...discard_box.children].find((card) => card.dataset.code === focused_discard_code)?.focus();
        }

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
        play_button.disabled = !(is_my_turn || (state && state.select));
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
