package jp.ac.shibaura_it.application.control;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jp.ac.shibaura_it.application.communication.AppCommunication;
import jp.ac.shibaura_it.application.communication.GameRegistry;
import jp.ac.shibaura_it.application.communication.LobbyApiClient;
import jp.ac.shibaura_it.application.entity.Card;
import jp.ac.shibaura_it.application.entity.Field;
import jp.ac.shibaura_it.application.entity.Game;
import jp.ac.shibaura_it.application.entity.GameResult;
import jp.ac.shibaura_it.application.entity.GameState;
import jp.ac.shibaura_it.application.entity.Player;
import jp.ac.shibaura_it.application.entity.Rank;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.StringJoiner;

/**
 * ゲーム全体の進行を管理する（クラス図 GameControl / ステートマシン図「アプリケーション」）。
 *
 * 流れ：
 *   4人が JOIN → startGame()：手番・役職を決めて配る（UC104）→ 最初のフェーズ
 *   手番：カードを出す（UC101）／パス（UC102）／能力（UC106）→ 場が流れたら新しいフェーズ（UC105）
 *   7渡し・10捨て・カード交換は、本人がカードを選ぶまで待つ（UC103）
 *   3人上がったら結果（UC107）→ ホストが続行／終了を選ぶ（UC108）→ 続行なら nextGame()、終了なら endGame()
 *   誰かの接続が切れたら、その時点でゲームを解散する（戦績は保存しない）
 *
 * WebSocket の受信スレッドとタイマーのスレッドの両方から呼ばれるため、状態を変えるメソッドはすべて synchronized。
 *
 * 送信するメッセージ（JSON）:
 *   STATE  … 画面の表示に必要な情報すべて（本人の手札などを含むため、1人ずつ内容が違う）。状態が変わるたびに送る
 *   NOTICE … お知らせ文 {"type":"NOTICE","message":"...","private":false}（private が true なら本人だけに届いた文）
 *   ERROR  … 操作できなかった理由 {"type":"ERROR","message":"..."}
 *   RESULT … ゲームの結果 {"type":"RESULT","gameCount":1,"saved":true,"host":"taro","results":[{"userName","rank","rankName"}]}
 *   CLOSED … ゲームの終了・解散 {"type":"CLOSED","reason":"END" または "DISCONNECT","message":"..."}（受け取ったらルーム画面へ）
 */
public final class GameControl {

    /** 手番・カード選択の持ち時間（秒）の既定値 */
    public static final int DEFAULT_TIME_LIMIT = 30;

    /** UC103 で本人に求めているカード選択の種類 */
    public enum SelectType {
        SEVEN_PASS("7渡し：次の人に渡すカードを%d枚選んでください"),
        TEN_DISCARD("10捨て：捨てるカードを%d枚選んでください"),
        EXCHANGE("カード交換：%sに渡すカードを%d枚選んでください");

        private final String format;

        SelectType(String format) {
            this.format = format;
        }
    }

    /**
     * 選択待ち。
     *
     * @param player 選ぶ人
     * @param type   種類
     * @param count  選ぶ枚数
     * @param target 受け取る人（10捨てでは null）
     */
    public record Pending(Player player, SelectType type, int count, Player target) {
        String message() {
            if (type == SelectType.EXCHANGE) {
                return String.format(type.format, target.getUserName(), count);
            }
            return String.format(type.format, count);
        }
    }

    private final Game game;
    private Player current_player;

    private final RoleControl role_control;
    private final JudgeControl judge_control;
    private final EffectControl effect_control;
    private final PhaseControl phase_control;
    private final TimeControl time_control;
    private final ResultControl result_control;
    private final LobbyApiClient lobby_api_client;

    /** クライアント管理サーバから知らされたゲーム接続トークン（ユーザ名 → token） */
    private final Map<String, String> expected_game_tokens = new HashMap<>();
    /** 接続済みのクライアント（ユーザ名 → 通信） */
    private final Map<String, AppCommunication> connections = new LinkedHashMap<>();

    private final List<Pending> pendings = new ArrayList<>();
    /** 結果表示後、ホストの選択を待っているか */
    private boolean waiting_continue;
    /** 前のゲームの身分（ユーザ名 → 身分。表示用） */
    private final Map<String, Rank> previous_ranks = new HashMap<>();
    private boolean last_result_saved;

    /**
     * @param room_code       合言葉
     * @param host_name       ホストのユーザ名
     * @param member_names    参加者4人のユーザ名
     * @param game_tokens     ユーザ名 → ゲーム接続トークン
     * @param lobby_api_client クライアント管理サーバへの通信（null なら送らない）
     * @param random         乱数（テストではシードを固定する）
     * @param time_limit      持ち時間（秒）。0 以下ならタイマーなし
     */
    public GameControl(String room_code, String host_name, List<String> member_names, Map<String, String> game_tokens,
                       LobbyApiClient lobby_api_client, Random random, int time_limit) {
        List<Player> players = new ArrayList<>();
        Player host = null;
        for (String name : member_names) {
            Player p = new Player(name);
            players.add(p);
            if (name.equals(host_name)) {
                host = p;
            }
        }
        this.game = new Game(room_code, host, players, random);
        this.role_control = new RoleControl(random);
        this.judge_control = new JudgeControl(game);
        this.effect_control = new EffectControl(game);
        this.phase_control = new PhaseControl(game.getPhase(), game.getField());
        this.time_control = new TimeControl(time_limit);
        this.result_control = new ResultControl(game, lobby_api_client);
        this.lobby_api_client = lobby_api_client;
        if (game_tokens != null) {
            expected_game_tokens.putAll(game_tokens);
        }
        time_control.setTimeoutHandler(this::onTimeout);
    }

    // ==================== 接続 ====================

    /**
     * クライアントの参加を受け付ける。4人そろったらゲームを始める。
     *
     * @return 参加できなければその理由。参加できたら null
     */
    public synchronized String join(String user_name, String game_token, AppCommunication communication) {
        if (game.getState() == GameState.FINISHED) {
            return "このゲームはすでに終了しています";
        }
        Player player = game.findPlayer(user_name);
        if (player == null) {
            return "このゲームの参加者ではありません";
        }
        String expected = expected_game_tokens.get(user_name);
        if (expected == null || !expected.equals(game_token)) {
            return "認証に失敗しました";
        }
        if (connections.containsKey(user_name)) {
            return "すでに接続しています";
        }
        connections.put(user_name, communication);

        JsonObject joined = new JsonObject();
        joined.addProperty("type", "JOINED");
        joined.addProperty("roomCode", game.getRoomCode());
        joined.addProperty("userName", user_name);
        communication.sendMessage(joined.toString());
        noticeAll(user_name + " が接続しました（" + connections.size() + "/" + Game.PLAYER_COUNT + "）");

        if (connections.size() == Game.PLAYER_COUNT && game.getGameCount() == 0) {
            startGame();
        } else {
            sendStateAll();
        }
        return null;
    }

    /**
     * クライアント管理サーバから開始要求の取り消しを受け付ける。
     * ホスト本人のゲーム接続トークンを持つ要求だけが、このゲームを破棄できる。
     */
    public synchronized boolean cancelStart(String user_name, String game_token) {
        String expected = expected_game_tokens.get(user_name);
        if (game.getHost() == null || !game.getHost().getUserName().equals(user_name)
                || expected == null || !expected.equals(game_token)
                || game.getGameCount() != 0 || !connections.isEmpty()
                || !GameRegistry.remove(game.getRoomCode(), this)) {
            return false;
        }
        time_control.shutdown();
        closeAll();
        return true;
    }

    // ==================== ゲームの開始・続行・終了 ====================

    /** 1戦目を始める（UC104）：手番と役職を決めて配り、最初のフェーズを始める */
    public synchronized void startGame() {
        if (game.getGameCount() != 0) {
            return;
        }
        role_control.assignTurnOrder(game.getPlayers(), 1);
        game.start();
        role_control.assignRoles(game.getPlayers());
        resetAbilityUsage(game.getPlayers());
        noticeAll("ゲームを開始します（1戦目）");
        noticeRoles();
        beginFirstPhase();
    }

    /**
     * 2戦目以降を始める（UC108 で続行を選んだとき）。
     * 手番は前のゲームの身分順。大貧民→大富豪に最強2枚、貧民→富豪に最強1枚を自動で渡し、
     * 大富豪・富豪が返すカードを選ぶ（UC103）のを待つ。
     */
    public synchronized void nextGame() {
        Map<Rank, Player> by_rank = new EnumMap<>(Rank.class);
        for (Player p : game.getPlayers()) {
            if (p.getRank() != null) {
                by_rank.put(p.getRank(), p);
            }
        }
        role_control.assignTurnOrder(game.getPlayers(), game.getGameCount() + 1);
        game.nextGame();
        role_control.assignRoles(game.getPlayers());
        resetAbilityUsage(game.getPlayers());
        current_player = null;
        noticeAll("ゲームを開始します（" + game.getGameCount() + "戦目）");
        noticeRoles();

        Player daihugo = by_rank.get(Rank.DAIHUGO);
        Player fugo = by_rank.get(Rank.FUGO);
        Player hinmin = by_rank.get(Rank.HINMIN);
        Player daihinmin = by_rank.get(Rank.DAIHINMIN);
        if (daihugo == null || fugo == null || hinmin == null || daihinmin == null) {
            beginFirstPhase(); // 身分がそろっていない（通常は起きない）ときは交換しない
            return;
        }
        giveStrongest(daihinmin, daihugo, 2);
        giveStrongest(hinmin, fugo, 1);
        pendings.add(new Pending(daihugo, SelectType.EXCHANGE, 2, daihinmin));
        pendings.add(new Pending(fugo, SelectType.EXCHANGE, 1, hinmin));
        noticeAll("カード交換：大富豪と富豪が渡すカードを選んでいます");
        time_control.startTimer();
        sendStateAll();
    }

    /** ゲームを終える（UC108 で終了を選んだとき）。全員にルーム画面へ戻るよう知らせる */
    public synchronized void endGame() {
        if (game.getState() == GameState.FINISHED) {
            return;
        }
        game.end();
        time_control.shutdown();
        sendClosedAll("END", "ゲームを終了しました。ルーム画面に戻ります");
        if (lobby_api_client != null) {
            lobby_api_client.notifyGameFinished(game.getRoomCode(), "END");
        }
        closeAll();
    }

    /** カード交換が終わったとき・ゲーム開始時に、手番1番の人を親にして最初のフェーズを始める */
    private void beginFirstPhase() {
        Player parent = game.getPlayers().get(0);
        noticeAll("最初の親は " + parent.getUserName() + " です");
        startNewPhase(parent);
    }

    // ==================== 手番の操作 ====================

    /**
     * カードを出す（UC101）。
     *
     * @return 出せたら true（出せなければ本人に ERROR を送って false）
     */
    public synchronized boolean handlePlay(Player player, List<Card> cards) {
        String error = checkTurn(player);
        if (error == null) {
            error = judge_control.checkPlay(player, cards);
        }
        if (error != null) {
            sendError(player, error);
            return false;
        }
        List<Card> played = new ArrayList<>(cards);
        player.playCards(played);
        game.getField().place(played, player);
        effect_control.applyCardEffect(player, played);
        noticeAll(player.getUserName() + " が " + codes(played) + " を出しました");
        if (effect_control.isRevolutionHappened()) {
            noticeAll(game.isRevolution() ? "革命！ カードの強さが逆になりました" : "革命返し！ カードの強さが元に戻りました");
        }

        EffectControl.CardEffect effect = effect_control.getLastEffect();
        if ((effect == EffectControl.CardEffect.SEVEN_PASS || effect == EffectControl.CardEffect.TEN_DISCARD)
                && player.getHandCount() > 0) {
            int count = Math.min(effect_control.getLastEffectCount(), player.getHandCount());
            if (effect == EffectControl.CardEffect.SEVEN_PASS) {
                Player target = nextActiveAfter(player, false);
                if (target != null && target != player) {
                    pendings.add(new Pending(player, SelectType.SEVEN_PASS, count, target));
                    noticeAll("7渡し：" + player.getUserName() + " が " + target.getUserName() + " に渡すカードを選んでいます");
                    time_control.startTimer();
                    sendStateAll();
                    return true;
                }
            } else {
                pendings.add(new Pending(player, SelectType.TEN_DISCARD, count, null));
                noticeAll("10捨て：" + player.getUserName() + " が捨てるカードを選んでいます");
                time_control.startTimer();
                sendStateAll();
                return true;
            }
        }
        afterPlay(player, effect == EffectControl.CardEffect.EIGHT_CUT);
        return true;
    }

    /** パスする（UC102） */
    public synchronized void handlePass(Player player) {
        String error = checkTurn(player);
        if (error == null && !judge_control.canPass(player)) {
            error = "パスできません";
        }
        if (error != null) {
            sendError(player, error);
            return;
        }
        game.getPhase().addPass(player);
        player.pass();
        noticeAll(player.getUserName() + " がパスしました");
        if (phase_control.isPhaseFinished()) {
            endPhaseByPass();
        } else {
            nextTurn();
        }
    }

    /**
     * 「能力を発動」を押したが、選択が足りずに発動できていない要求。手番が変わるか、発動したら消す。
     *
     * @param target 押したときに選んでいた相手（いなければ null）
     * @param cards  押したときに選んでいたカード
     */
    private record AbilityRequest(Player player, Player target, List<Card> cards) { }

    private AbilityRequest ability_request;

    /**
     * 能力を使う（UC106）。手番は終わらず、続けてカードを出すかパスをする。
     * 選択が足りなければエラーを返し、要求を覚えておく。そのまま時間切れになったら、足りない分を自動で選んで発動する。
     *
     * @param action 受信した JSON（"target"：役職Aの相手のユーザ名、"cards"：選んだカード）
     */
    public synchronized void handleAbilityAction(Player player, String action) {
        String error = checkTurn(player);
        if (error == null && !judge_control.canUseAbility(player)) {
            error = "能力を使用済みです！！！！！";
        }
        if (error != null) {
            sendError(player, error);
            return;
        }
        Player target = null;
        List<Card> cards = new ArrayList<>();
        try {
            JsonObject json = JsonParser.parseString(action).getAsJsonObject();
            if (json.has("target") && !json.get("target").isJsonNull()) {
                target = game.findPlayer(json.get("target").getAsString());
            }
            if (json.has("cards") && json.get("cards").isJsonArray()) {
                for (JsonElement e : json.getAsJsonArray("cards")) {
                    cards.add(Card.fromCode(e.getAsString()));
                }
            }
            applyAbility(player, target, cards);
        } catch (IllegalArgumentException | IllegalStateException e) {
            if (autoSelections(player, cards).isEmpty()) {
                sendError(player, e.getMessage()); // 自動で選んでも発動できない
                return;
            }
            ability_request = new AbilityRequest(player, target, cards);
            sendError(player, e.getMessage() + "（時間切れになると自動で選んで発動します）");
            return;
        }
        sendStateAll(); // タイマーは止めない（能力を使っても持ち時間は延びない）
    }

    /** 能力を適用し、使用済みにして知らせる。使えなければ、何も変えずに IllegalArgumentException */
    private void applyAbility(Player player, Player target, List<Card> cards) {
        effect_control.applyRoleAbility(player, target, cards);
        player.useAbility(null);
        ability_request = null;
        EffectControl.AbilityResult result = effect_control.getLastAbilityResult();
        noticeAll(result.notice());
        result.privates().forEach(this::noticeTo);
    }

    /** 時間切れのとき、発動できていない能力の要求があれば、足りない選択を自動で補って発動する */
    private void applyRequestedAbility(Player player) {
        AbilityRequest request = ability_request;
        ability_request = null;
        if (request == null || request.player() != player || !judge_control.canUseAbility(player)) {
            return;
        }
        List<Player> targets = new ArrayList<>();
        for (Player p : game.getPlayers()) {
            if (p != player && !p.isFinished() && p.getHandCount() > 0) {
                targets.add(p);
            }
        }
        Player target = request.target();
        if (!targets.contains(target) && !targets.isEmpty()) {
            target = targets.get(game.getRandom().nextInt(targets.size()));
        }
        for (List<Card> cards : autoSelections(player, request.cards())) {
            try {
                applyAbility(player, target, cards);
                noticeTo(player, "時間切れのため、足りない選択を自動で補って能力を発動しました");
                return;
            } catch (IllegalArgumentException e) {
                // この選び方では使えないので、次の候補を試す
            }
        }
    }

    /**
     * 能力で選ぶカードの候補を、優先する順に作る。選んであったカードを優先し、足りない分は、
     * 渡すカード（役職A・D）なら弱い順、もらうカード（役職B）なら強い順に補う。
     *
     * @return 候補（1つが1回分の選択）。自動で選べない役職・状況なら空
     */
    private List<List<Card>> autoSelections(Player player, List<Card> chosen) {
        String role = player.getRole();
        boolean takes = "B".equals(role);
        int others = 0; // 上がっていない他プレイヤーの手札の合計（役職D で交換できる上限）
        for (Player p : game.getPlayers()) {
            if (p != player && !p.isFinished()) {
                others += p.getHandCount();
            }
        }
        int count = switch (role == null ? "" : role) {
            case "A", "B" -> 1;
            case "D" -> Math.min(player.getHandCount() / 2, others);
            default -> 0;
        };
        List<Card> rest = new ArrayList<>(takes ? game.getField().getDiscardCard() : player.getHand());
        // 補うのは「足りない」ときだけ。選び過ぎや、手札・捨て札にないカードは、自動で直さずに空を返す
        if (count == 0 || chosen.size() > count || rest.size() < count) {
            return List.of();
        }
        List<Card> ordered = new ArrayList<>();
        for (Card c : chosen) {
            if (!rest.remove(c)) {
                return List.of();
            }
            ordered.add(c);
        }

        boolean revolution = game.isRevolution();
        rest.sort((x, y) -> (takes ? -1 : 1) * Integer.compare(
                JudgeControl.effectiveStrength(x, revolution), JudgeControl.effectiveStrength(y, revolution)));
        ordered.addAll(rest);
        if (!takes) {
            return List.of(List.copyOf(ordered.subList(0, count)));
        }
        List<List<Card>> selections = new ArrayList<>();
        for (Card c : ordered) {
            selections.add(List.of(c));
        }
        return selections;
    }


    /**
     * 7渡し・10捨て・カード交換で選んだカードを受け取る（UC103。クラス図にないメソッド）。
     */
    public synchronized void handleSelect(Player player, List<Card> cards) {
        Pending pending = findPending(player);
        if (pending == null) {
            sendError(player, "カードの選択は求められていません");
            return;
        }
        if (cards == null || cards.size() != pending.count()) {
            sendError(player, pending.count() + "枚選んでください");
            return;
        }
        if (!player.hasAll(cards)) {
            sendError(player, "手札にないカードが含まれています");
            return;
        }
        applySelection(pending, new ArrayList<>(cards));
    }

    /**
     * ホストが続行／終了を選ぶ（UC108。クラス図にないメソッド）。
     *
     * @param continue_game true なら続行、false なら終了
     */
    public synchronized void handleContinue(Player player, boolean continue_game) {
        if (!waiting_continue) {
            sendError(player, "現在は選択できません");
            return;
        }
        if (player != game.getHost()) {
            sendError(player, "続行・終了を選べるのはホストだけです");
            return;
        }
        waiting_continue = false;
        if (continue_game) {
            nextGame();
        } else {
            endGame();
        }
    }

    /** 次の人の手番にする（パスした人・上がった人は飛ばす） */
    public synchronized void nextTurn() {
        Player next = nextActiveAfter(current_player, true);
        if (next == null) {
            endPhaseByPass();
            return;
        }
        current_player = next;
        startTurn();
    }

    /** 切断したときの処理：ゲームを解散し、残りの人をルーム画面へ戻す（戦績は保存しない） */
    public synchronized void onDisconnect(Player player) {
        if (game.getState() == GameState.FINISHED) {
            return;
        }
        connections.remove(player.getUserName());
        game.end();
        time_control.shutdown();
        sendClosedAll("DISCONNECT", player.getUserName() + " の接続が切れたため、ゲームを解散しました");
        if (lobby_api_client != null) {
            lobby_api_client.notifyGameFinished(game.getRoomCode(), "DISCONNECT");
        }
        closeAll();
    }

    /** 全員の能力使用状態をリセットする（フェーズ開始時） */
    public synchronized void resetAbilityUsage(List<Player> players) {
        for (Player p : players) {
            p.setAbilityUsed(false);
        }
    }

    // ==================== 内部の進行処理 ====================

    /** カードを出した後（7渡し・10捨ての選択後も含む）の処理 */
    private void afterPlay(Player player, boolean eight_cut) {
        if (player.getHandCount() == 0 && !player.isFinished()) {
            finish(player);
        }
        if (judge_control.isGameFinished()) {
            finishGame();
            return;
        }
        if (eight_cut) {
            noticeAll("8切り！ 場が流れました");
            Player parent = player.isFinished() ? nextActiveAfter(player, false) : player;
            startNewPhase(parent);
            return;
        }
        if (phase_control.isPhaseFinished()) {
            endPhaseByPass();
            return;
        }
        nextTurn();
    }

    /** 全員パスで場が流れたとき。最後に出した人（上がっていれば次の人）を親にして新しいフェーズを始める */
    private void endPhaseByPass() {
        Player last = game.getField().getLastPlayer();
        Player parent;
        if (last == null) {
            Player old_parent = game.getPhase().getParent();
            parent = nextActiveAfter(old_parent != null ? old_parent : current_player, false);
        } else if (last.isFinished()) {
            parent = nextActiveAfter(last, false);
        } else {
            parent = last;
        }
        noticeAll("全員がパスしたため場が流れました");
        startNewPhase(parent);
    }

    /** 場を流して新しいフェーズを始め、親の手番にする */
    private void startNewPhase(Player parent) {
        phase_control.endPhase();
        phase_control.startPhase(parent);
        resetAbilityUsage(game.getPlayers());
        current_player = parent;
        startTurn();
    }

    private void startTurn() {
        ability_request = null;
        time_control.startTimer();
        sendStateAll();
    }

    /** 上がり処理：上がった順に身分を決める */
    private void finish(Player player) {
        player.setFinished(true);
        player.setRank(Rank.ofOrder(game.getFinishedCount() - 1));
        noticeAll(player.getUserName() + " が上がりました（" + player.getRank().getDisplayName() + "）");
    }

    /** 3人上がったとき：順位を確定して結果を送り、ホストの選択を待つ（UC107） */
    private void finishGame() {
        time_control.resetTimer();
        result_control.determineRanks();
        GameResult result = result_control.createResult();
        last_result_saved = result_control.saveResult();
        previous_ranks.clear();
        previous_ranks.putAll(result.getResults());
        current_player = null;
        game.changeState(GameState.WAITING);
        waiting_continue = true;

        JsonObject json = new JsonObject();
        json.addProperty("type", "RESULT");
        json.addProperty("gameCount", game.getGameCount());
        json.addProperty("saved", last_result_saved);
        json.addProperty("host", game.getHost().getUserName());
        JsonArray array = new JsonArray();
        for (Map.Entry<String, Rank> e : result.getResults().entrySet()) {
            JsonObject row = new JsonObject();
            row.addProperty("userName", e.getKey());
            row.addProperty("rank", e.getValue().name());
            row.addProperty("rankName", e.getValue().getDisplayName());
            array.add(row);
        }
        json.add("results", array);
        broadcastAll(json.toString());
        sendStateAll();
    }

    /** 選んだカードを渡す・捨てる */
    private void applySelection(Pending pending, List<Card> cards) {
        pendings.remove(pending);
        Player player = pending.player();
        for (Card c : cards) {
            player.removeCard(c);
        }
        switch (pending.type()) {
            case SEVEN_PASS -> {
                for (Card c : cards) {
                    pending.target().addCard(c);
                }
                noticeAll(player.getUserName() + " が " + pending.target().getUserName() + " に " + cards.size() + "枚渡しました");
                noticeTo(player, pending.target().getUserName() + " に " + codes(cards) + " を渡しました");
                noticeTo(pending.target(), player.getUserName() + " から " + codes(cards) + " を受け取りました");
            }
            case TEN_DISCARD -> {
                game.getField().discard(cards);
                noticeAll(player.getUserName() + " が " + codes(cards) + " を捨てました");
            }
            case EXCHANGE -> {
                for (Card c : cards) {
                    pending.target().addCard(c);
                }
                noticeTo(player, pending.target().getUserName() + " に " + codes(cards) + " を渡しました");
                noticeTo(pending.target(), player.getUserName() + " から " + codes(cards) + " を受け取りました");
            }
        }
        if (pending.type() == SelectType.EXCHANGE) {
            if (pendings.isEmpty()) {
                noticeAll("カード交換が終わりました");
                beginFirstPhase();
            } else {
                sendStateAll();
            }
        } else {
            afterPlay(player, false);
        }
    }

    /** 自動で最強カードを渡す（カード交換で大貧民・貧民が渡す分） */
    private void giveStrongest(Player from, Player to, int count) {
        List<Card> given = new ArrayList<>();
        for (int i = 0; i < count && from.getHandCount() > 0; i++) {
            Card c = from.getStrongestCard();
            from.removeCard(c);
            to.addCard(c);
            given.add(c);
        }
        noticeTo(from, to.getUserName() + " に最強カード " + codes(given) + " を渡しました");
        noticeTo(to, from.getUserName() + " から " + codes(given) + " を受け取りました");
    }

    /**
     * 時間切れの処理（タイマーのスレッドから呼ばれる）。
     * 選択待ちなら弱いカードから自動で選ぶ。手番なら、場が空のときは最弱カードを1枚出し、場にカードがあればパスする。
     */
    private synchronized void onTimeout(long generation) {
        if (!time_control.isCurrent(generation) || game.getState() != GameState.PLAYING || waiting_continue) {
            return;
        }
        if (!pendings.isEmpty()) {
            for (Pending p : new ArrayList<>(pendings)) {
                List<Card> auto = new ArrayList<>(p.player().getHand().subList(0, p.count()));
                noticeTo(p.player(), "時間切れのため自動でカードを選びました");
                applySelection(p, auto);
            }
            return;
        }
        Player p = current_player;
        if (p == null) {
            return;
        }
        noticeAll(p.getUserName() + " の持ち時間が切れました");
        applyRequestedAbility(p);
        if (game.getField().isEmpty()) {
            Card weakest = null;
            for (Card c : p.getHand()) {
                if (weakest == null || JudgeControl.effectiveStrength(c, game.isRevolution())
                        < JudgeControl.effectiveStrength(weakest, game.isRevolution())) {
                    weakest = c;
                }
            }
            handlePlay(p, List.of(weakest));
        } else {
            handlePass(p);
        }
    }

    // ==================== 判定・探索 ====================

    /** 手番の操作ができるか（できなければ理由を返す） */
    private String checkTurn(Player player) {
        if (game.getState() != GameState.PLAYING || waiting_continue) {
            return "現在は操作できません";
        }
        if (!pendings.isEmpty()) {
            return "カードの選択を待っています";
        }
        if (player != current_player) {
            return "あなたの手番ではありません";
        }
        return null;
    }

    /**
     * from の次から手番順に、上がっていない人を探す。
     *
     * @param skip_passed true ならこのフェーズでパスした人も飛ばす
     * @return 見つからなければ null（一周して from 自身に戻った場合は from を返す）
     */
    private Player nextActiveAfter(Player from, boolean skip_passed) {
        List<Player> players = game.getPlayers();
        int start = Math.max(players.indexOf(from), 0);
        for (int i = 1; i <= players.size(); i++) {
            Player p = players.get((start + i) % players.size());
            if (p.isFinished()) {
                continue;
            }
            if (skip_passed && game.getPhase().hasPassed(p)) {
                continue;
            }
            return p;
        }
        return null;
    }

    private Pending findPending(Player player) {
        for (Pending p : pendings) {
            if (p.player() == player) {
                return p;
            }
        }
        return null;
    }

    // ==================== 送信 ====================

    /** 全員にそれぞれの STATE を送る */
    private void sendStateAll() {
        for (Player p : game.getPlayers()) {
            AppCommunication c = connections.get(p.getUserName());
            if (c != null) {
                c.sendMessage(buildState(p));
            }
        }
    }

    /**
     * 本人向けの STATE を作る。
     * 例: {"type":"STATE","roomCode":"123456","gameCount":1,"state":"PLAYING","host":"taro",
     *      "currentPlayer":"hanako","parent":"taro","revolution":false,"timeLimit":30,"remainingTime":30,
     *      "myName":"taro","myRole":"A","myHand":["S3","H5",...],
     *      "players":[{"userName":"taro","turnOrder":1,"role":"A","handCount":13,"passed":false,
     *                  "abilityUsed":false,"finished":false,"rank":null,"previousRank":null,"connected":true}, ...],
     *      "field":{"cards":["D7"],"lastPlayer":"taro","discard":["S4"]},
     *      "select":{"type":"SEVEN_PASS","count":1,"target":"hanako","message":"..."} または null,
     *      "waitingSelect":["taro"], "waitingContinue":false}
     */
    public synchronized String buildState(Player me) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "STATE");
        json.addProperty("roomCode", game.getRoomCode());
        json.addProperty("gameCount", game.getGameCount());
        json.addProperty("state", game.getState().name());
        json.addProperty("host", game.getHost().getUserName());
        json.addProperty("currentPlayer", current_player == null ? null : current_player.getUserName());
        Player parent = game.getPhase().getParent();
        json.addProperty("parent", parent == null ? null : parent.getUserName());
        json.addProperty("revolution", game.isRevolution());
        json.addProperty("timeLimit", time_control.getTimeLimit());
        json.addProperty("remainingTime", time_control.getRemainingTime());
        json.addProperty("myName", me.getUserName());
        json.addProperty("myRole", me.getRole());
        json.addProperty("myRoleDescription", RoleControl.describe(me.getRole()));
        json.addProperty("myRoleDCount", "D".equals(me.getRole()) ? effect_control.getRoleDExchangeCount(me) : 0);
        json.add("myHand", toJson(me.getHand()));

        JsonArray players = new JsonArray();
        for (Player p : game.getPlayers()) {
            JsonObject o = new JsonObject();
            o.addProperty("userName", p.getUserName());
            o.addProperty("turnOrder", p.getTurnOrder());
            o.addProperty("role", p.getRole()); // 役職は全員に公開する（2026/11/05 決定）
            o.addProperty("handCount", p.getHandCount());
            o.addProperty("passed", game.getPhase().hasPassed(p));
            o.addProperty("abilityUsed", p.isAbilityUsed());
            o.addProperty("finished", p.isFinished());
            o.addProperty("rank", p.getRank() == null ? null : p.getRank().name());
            Rank prev = previous_ranks.get(p.getUserName());
            o.addProperty("previousRank", prev == null ? null : prev.name());
            o.addProperty("connected", connections.containsKey(p.getUserName()));
            players.add(o);
        }
        json.add("players", players);

        Field field = game.getField();
        JsonObject f = new JsonObject();
        f.add("cards", toJson(field.getLatest()));
        f.addProperty("lastPlayer", field.getLastPlayer() == null ? null : field.getLastPlayer().getUserName());
        f.add("discard", toJson(field.getDiscardCard()));
        json.add("field", f);

        Pending mine = findPending(me);
        if (mine != null) {
            JsonObject s = new JsonObject();
            s.addProperty("type", mine.type().name());
            s.addProperty("count", mine.count());
            s.addProperty("target", mine.target() == null ? null : mine.target().getUserName());
            s.addProperty("message", mine.message());
            json.add("select", s);
        } else {
            json.add("select", null);
        }
        JsonArray waiting = new JsonArray();
        for (Pending p : pendings) {
            waiting.add(p.player().getUserName());
        }
        json.add("waitingSelect", waiting);
        json.addProperty("waitingContinue", waiting_continue);
        return json.toString();
    }

    /** 役職の割り振りを全員に知らせる（役職は公開） */
    private void noticeRoles() {
        StringJoiner sj = new StringJoiner("、");
        for (Player p : game.getPlayers()) {
            sj.add(p.getTurnOrder() + "番 " + p.getUserName() + "（役職" + p.getRole() + "）");
        }
        noticeAll("手番と役職: " + sj);
    }

    private void noticeAll(String message) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "NOTICE");
        json.addProperty("message", message);
        json.addProperty("private", false);
        broadcastAll(json.toString());
    }

    private void noticeTo(Player player, String message) {
        AppCommunication c = connections.get(player.getUserName());
        if (c == null) {
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty("type", "NOTICE");
        json.addProperty("message", message);
        json.addProperty("private", true);
        c.sendMessage(json.toString());
    }

    private void sendError(Player player, String message) {
        AppCommunication c = connections.get(player.getUserName());
        if (c != null) {
            c.sendError(message);
        }
    }

    private void sendClosedAll(String reason, String message) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "CLOSED");
        json.addProperty("reason", reason);
        json.addProperty("message", message);
        broadcastAll(json.toString());
    }

    private void broadcastAll(String msg) {
        for (AppCommunication c : connections.values()) {
            c.sendMessage(msg);
        }
    }

    /** すべての接続を閉じ、ゲームの一覧から取り除く */
    private void closeAll() {
        GameRegistry.remove(game.getRoomCode(), this);
        for (AppCommunication c : new ArrayList<>(connections.values())) {
            c.close();
        }
    }

    private static JsonArray toJson(List<Card> cards) {
        JsonArray array = new JsonArray();
        for (Card c : cards) {
            array.add(c.toCode());
        }
        return array;
    }

    private static String codes(List<Card> cards) {
        StringJoiner sj = new StringJoiner(" ");
        for (Card c : cards) {
            sj.add(c.toCode());
        }
        return sj.toString();
    }

    // ==================== 参照用 ====================

    public synchronized Player findPlayer(String user_name) {
        return user_name == null ? null : game.findPlayer(user_name);
    }

    /** 接続中の通信の一覧（コピー） */
    public synchronized Collection<AppCommunication> getConnections() {
        return new ArrayList<>(connections.values());
    }

    public Game getGame() {
        return game;
    }

    public synchronized Player getCurrentPlayer() {
        return current_player;
    }

    public synchronized List<Pending> getPendings() {
        return new ArrayList<>(pendings);
    }

    public synchronized boolean isWaitingContinue() {
        return waiting_continue;
    }

    public TimeControl getTimeControl() {
        return time_control;
    }
}
