// =====================================================================
// 起動とボタンの操作
//
// 画面を開くと Boundary を作ってクライアント管理サーバに接続する。
// ボタンが押されたら、Boundary の対応するメソッドを呼ぶ。
// =====================================================================

const boundary = new Boundary(
    ScreenView,
    (url, listener) => new ClientCommunication(url, listener),
    LOBBY_URL);

// data-open="画面名" が付いたボタン・リンク：画面の切り替えを頼む
document.querySelectorAll("[data-open]").forEach((element) => {
    element.addEventListener("click", (event) => {
        event.preventDefault();

        console.log("ボタンがクリックされました");
        console.log("遷移先:", element.dataset.open);
        console.log("現在の画面:", boundary.current_screen);

        boundary.openScreen(element.dataset.open);

        console.log("遷移後の画面:", boundary.current_screen);
    });
});

function onClick(element_id, handler) {
    document.getElementById(element_id).addEventListener("click", handler);
}

/** 入力欄で Enter を押したら、指定したボタンを押したことにする */
function submitOnEnter(button_id, ...input_ids) {
    input_ids.forEach((input_id) => {
        document.getElementById(input_id).addEventListener("keydown", (event) => {
            if (event.key === "Enter" && !event.isComposing) {
                document.getElementById(button_id).click();
            }
        });
    });
}



onClick("register-button", () => boundary.signUp(valueOf("register-user-name"), valueOf("register-password")));
onClick("login-button", () => boundary.login(valueOf("login-user-name"), valueOf("login-password")));
onClick("logout-button", () => boundary.logout());
onClick("create-room-button", () => boundary.createRoom());
onClick("join-room-button", () => boundary.joinRoom(valueOf("room-id-input")));
onClick("leave-room-button", () => boundary.leaveRoom());
onClick("start-game-button", () => boundary.startGame());

/** ゲーム画面のボタン用。ダブルクリックの2回目は無視する（1回目でボタンの役目が変わったり、同じ操作を2回送ったりするため） */
function onSingleClick(element_id, handler) {
    onClick(element_id, (event) => {
        if (event.detail <= 1) {    // 続けて押した回数。キーボードで押したときは 0
            handler();
        }
    });
}

// ゲーム画面（能力の選択中は、「出す」が「決定」、「能力を発動」が「能力をやめる」になる）
function sendAbility() {
    boundary.useAbility(battle_view.target_name, battle_view.abilityCards());
}

onSingleClick("play-button", () => {
    if (!battle_view.is_choosing_ability) {
        boundary.playCards(battle_view.selectedCodes());
    } else if (battle_view.decideAbility()) {
        sendAbility();
    }
});
onSingleClick("pass-button", () => boundary.pass());
onSingleClick("ability-button", () => {
    if (battle_view.is_choosing_ability) {
        battle_view.cancelAbility();
    } else if (battle_view.startAbility()) {
        sendAbility();
    }
});

// 結果画面（ホストだけ）
onClick("continue-button", () => boundary.continueGame(true));
onClick("end-button", () => boundary.continueGame(false));

submitOnEnter("register-button", "register-user-name", "register-password");
submitOnEnter("login-button", "login-user-name", "login-password");
submitOnEnter("join-room-button", "room-id-input");

boundary.start();
