package jp.ac.shibaura_it.application.control;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import jp.ac.shibaura_it.application.communication.AppCommunication;
import jp.ac.shibaura_it.application.communication.GameRegistry;
import jp.ac.shibaura_it.application.entity.Card;
import jp.ac.shibaura_it.application.entity.Game;
import jp.ac.shibaura_it.application.entity.GameState;
import jp.ac.shibaura_it.application.entity.Player;
import jp.ac.shibaura_it.application.entity.Rank;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GameControl の結合的なテスト（通信はセッションなしの AppCommunication で代用し、送信内容を確認する）。
 * タイマーは 0 秒（無効）にし、時間切れは TimeControl.onTimeout() を直接呼んで起こす。
 */
class GameControlTest {

    private static final List<String> NAMES = List.of("taro", "hanako", "jiro", "saburo");

    private GameControl gc;
    private final Map<String, AppCommunication> comms = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        GameRegistry.clear();
        gc = new GameControl("123456", "taro", NAMES, gameTokens(), null, new Random(42), 0);
        GameRegistry.register("123456", gc);
    }

    @AfterEach
    void tearDown() {
        gc.getTimeControl().shutdown();
        GameRegistry.clear();
    }

    private void joinAll() {
        for (String name : NAMES) {
            AppCommunication c = new AppCommunication();
            assertNull(gc.join(name, token(name), c));
            comms.put(name, c);
        }
    }

    private Player p(String name) {
        return gc.findPlayer(name);
    }

    private static String token(String name) {
        return "game-token-" + name;
    }

    private static Map<String, String> gameTokens() {
        return Map.of(
                "taro", token("taro"),
                "hanako", token("hanako"),
                "jiro", token("jiro"),
                "saburo", token("saburo"));
    }

    private static List<String> types(AppCommunication c) {
        List<String> list = new ArrayList<>();
        for (String m : c.getSentMessages()) {
            list.add(JsonParser.parseString(m).getAsJsonObject().get("type").getAsString());
        }
        return list;
    }

    private static JsonObject last(AppCommunication c, String type) {
        JsonObject found = null;
        for (String m : c.getSentMessages()) {
            JsonObject o = JsonParser.parseString(m).getAsJsonObject();
            if (o.get("type").getAsString().equals(type)) {
                found = o;
            }
        }
        return found;
    }

    /**
     * 1手進める：選択待ちがあれば弱いカードを選び、なければ手番の人が出せる組を探して出す（なければパス）。
     */
    private void step() {
        if (!gc.getPendings().isEmpty()) {
            GameControl.Pending pd = gc.getPendings().get(0);
            gc.handleSelect(pd.player(), new ArrayList<>(pd.player().getHand().subList(0, pd.count())));
            return;
        }
        Player cur = gc.getCurrentPlayer();
        JudgeControl judge = new JudgeControl(gc.getGame());
        int need = gc.getGame().getField().isEmpty() ? 1 : gc.getGame().getField().getLatest().size();
        for (Card base : cur.getHand()) {
            List<Card> set = new ArrayList<>();
            for (Card c : cur.getHand()) {
                if (set.size() < need && (c.isJoker() || (!base.isJoker() && c.getNumber() == base.getNumber()))) {
                    set.add(c);
                }
            }
            if (set.size() == need && judge.canPlay(cur, set)) {
                assertTrue(gc.handlePlay(cur, set));
                return;
            }
        }
        gc.handlePass(cur);
    }

    /** 結果が出るまで進める */
    private void playUntilResult() {
        for (int i = 0; i < 2000 && !gc.isWaitingContinue(); i++) {
            step();
        }
        assertTrue(gc.isWaitingContinue(), "ゲームが終わらなかった");
    }

    @Test
    void 四人そろうと開始し_手札は53枚配られる() {
        AppCommunication c = new AppCommunication();
        assertNull(gc.join("taro", token("taro"), c));
        assertEquals(0, gc.getGame().getGameCount());
        comms.put("taro", c);
        for (String name : NAMES.subList(1, 4)) {
            AppCommunication x = new AppCommunication();
            assertNull(gc.join(name, token(name), x));
            comms.put(name, x);
        }
        Game game = gc.getGame();
        assertEquals(1, game.getGameCount());
        assertEquals(GameState.PLAYING, game.getState());
        int total = 0;
        Set<String> roles = new HashSet<>();
        for (Player pl : game.getPlayers()) {
            total += pl.getHandCount();
            roles.add(pl.getRole());
        }
        assertEquals(53, total);
        assertEquals(4, roles.size()); // 役職は全員異なる
        assertSame(game.getPlayers().get(0), gc.getCurrentPlayer()); // 手番1番が最初の親
        JsonObject state = last(comms.get("hanako"), "STATE");
        assertNotNull(state);
        assertEquals("hanako", state.get("myName").getAsString());
        assertEquals(p("hanako").getHandCount(), state.getAsJsonArray("myHand").size());
    }

    @Test
    void 参加者以外_認証失敗_二重接続は拒否() {
        assertNotNull(gc.join("unknown", null, new AppCommunication()));
        assertNotNull(gc.join("taro", "wrong", new AppCommunication()));
        assertNotNull(gc.join("hanako", null, new AppCommunication()));
        assertNull(gc.join("taro", token("taro"), new AppCommunication()));
        assertNotNull(gc.join("taro", token("taro"), new AppCommunication()));
    }

    @Test
    void JOINメッセージはゲーム接続トークンを照合し_sessionIdは受け付けない() {
        AppCommunication authenticated = new AppCommunication();
        authenticated.receiveMessage("{\"type\":\"JOIN\",\"roomCode\":\"123456\","
                + "\"userName\":\"taro\",\"gameToken\":\"" + token("taro") + "\"}");
        assertTrue(types(authenticated).contains("JOINED"));

        AppCommunication unauthenticated = new AppCommunication();
        unauthenticated.receiveMessage("{\"type\":\"JOIN\",\"roomCode\":\"123456\","
                + "\"userName\":\"hanako\",\"sessionId\":\"" + token("hanako") + "\"}");
        assertTrue(types(unauthenticated).contains("ERROR"));
    }

    @Test
    void 手番以外の操作はエラー() {
        joinAll();
        Player not_turn = gc.getGame().getPlayers().get(1);
        assertFalse(gc.handlePlay(not_turn, List.of(not_turn.getHand().get(0))));
        assertTrue(types(comms.get(not_turn.getUserName())).contains("ERROR"));
    }

    @Test
    void 全員パスで場が流れ_最後に出した人が親になる() {
        joinAll();
        Player first = gc.getCurrentPlayer();
        assertTrue(gc.handlePlay(first, List.of(first.getStrongestCard())));
        // 8切り・7渡し・10捨て・上がりにならない限り、残り3人がパスすると first が親になる
        if (gc.getPendings().isEmpty() && !gc.getGame().getField().isEmpty()) {
            for (int i = 0; i < 3; i++) {
                gc.handlePass(gc.getCurrentPlayer());
            }
            assertSame(first, gc.getCurrentPlayer());
            assertTrue(gc.getGame().getField().isEmpty());
            assertSame(first, gc.getGame().getPhase().getParent());
        }
    }

    @Test
    void 一ゲーム通して遊べて_結果が出る() {
        joinAll();
        playUntilResult();
        Set<Rank> ranks = new HashSet<>();
        for (Player pl : gc.getGame().getPlayers()) {
            assertNotNull(pl.getRank());
            ranks.add(pl.getRank());
        }
        assertEquals(4, ranks.size());
        JsonObject result = last(comms.get("jiro"), "RESULT");
        assertNotNull(result);
        assertEquals(4, result.getAsJsonArray("results").size());
        assertFalse(result.get("saved").getAsBoolean()); // クライアント管理サーバなし
    }

    @Test
    void ホスト以外は続行を選べない_続行するとカード交換から2戦目が始まる() {
        joinAll();
        playUntilResult();
        Map<Rank, Player> by_rank = new LinkedHashMap<>();
        for (Player pl : gc.getGame().getPlayers()) {
            by_rank.put(pl.getRank(), pl);
        }
        Player not_host = p("hanako");
        gc.handleContinue(not_host, true);
        assertTrue(gc.isWaitingContinue());

        gc.handleContinue(p("taro"), true);
        assertEquals(2, gc.getGame().getGameCount());
        assertEquals(2, gc.getPendings().size());
        // 手番は前回の身分順
        assertSame(by_rank.get(Rank.DAIHUGO), gc.getGame().getPlayers().get(0));
        Player daihugo = by_rank.get(Rank.DAIHUGO);
        Player daihinmin = by_rank.get(Rank.DAIHINMIN);
        int before = daihugo.getHandCount();
        // 大富豪は大貧民から最強2枚を受け取っている（ジョーカーは誰かが持っているはずなので、最強カードを確認）
        for (GameControl.Pending pd : gc.getPendings()) {
            gc.handleSelect(pd.player(), new ArrayList<>(pd.player().getHand().subList(0, pd.count())));
        }
        assertTrue(gc.getPendings().isEmpty());
        assertEquals(before - 2, daihugo.getHandCount());
        assertNotNull(gc.getCurrentPlayer());
        assertSame(daihugo, gc.getCurrentPlayer());
        int total = 0;
        for (Player pl : gc.getGame().getPlayers()) {
            total += pl.getHandCount();
        }
        assertEquals(53, total);
        assertTrue(daihinmin.getHandCount() > 0);
        playUntilResult();
    }

    @Test
    void 終了を選ぶと全員にCLOSEDが届き_一覧から消える() {
        joinAll();
        playUntilResult();
        gc.handleContinue(p("taro"), false);
        assertEquals(GameState.FINISHED, gc.getGame().getState());
        for (AppCommunication c : comms.values()) {
            assertEquals("END", last(c, "CLOSED").get("reason").getAsString());
        }
        assertFalse(GameRegistry.find("123456").isPresent());
    }

    @Test
    void 切断するとゲームを解散する() {
        joinAll();
        gc.onDisconnect(p("jiro"));
        assertEquals(GameState.FINISHED, gc.getGame().getState());
        assertEquals("DISCONNECT", last(comms.get("taro"), "CLOSED").get("reason").getAsString());
        assertFalse(GameRegistry.find("123456").isPresent());
    }

    @Test
    void 能力はフェーズに1度_場が流れると再び使える() {
        joinAll();
        Player cur = gc.getCurrentPlayer();
        cur.setRole("D"); // 対象の選択がいらない役職で確認
        JsonObject action = new JsonObject();
        action.addProperty("type", "ABILITY");
        JsonArray cards = new JsonArray();
        cur.getHand().subList(0, cur.getHandCount() / 2).forEach(card -> cards.add(card.toCode()));
        action.add("cards", cards);
        gc.handleAbilityAction(cur, action.toString());
        assertTrue(cur.isAbilityUsed());
        assertSame(cur, gc.getCurrentPlayer()); // 能力を使っても手番は続く
        gc.handleAbilityAction(cur, action.toString());
        assertTrue(types(comms.get(cur.getUserName())).contains("ERROR"));
        // 親がパス → 全員パスして場が流れると能力の使用状態がリセットされる
        for (int i = 0; i < 4 && cur.isAbilityUsed(); i++) {
            gc.handlePass(gc.getCurrentPlayer());
        }
        assertFalse(cur.isAbilityUsed());
        while (gc.getCurrentPlayer() != cur) {
            gc.handlePass(gc.getCurrentPlayer());
        }
        JsonArray newCards = new JsonArray();
        cur.getHand().subList(0, cur.getHandCount() / 2).forEach(card -> newCards.add(card.toCode()));
        action.add("cards", newCards);
        gc.handleAbilityAction(cur, action.toString());
        assertTrue(cur.isAbilityUsed());
    }

    @Test
    void 時間切れ_場が空なら最弱カードを出し_場があればパス() {
        joinAll();
        Player first = gc.getCurrentPlayer();
        int before = first.getHandCount();
        gc.getTimeControl().onTimeout();
        assertEquals(before - 1, first.getHandCount());
        if (gc.getPendings().isEmpty() && !gc.getGame().getField().isEmpty()) {
            Player second = gc.getCurrentPlayer();
            int count = second.getHandCount();
            gc.getTimeControl().onTimeout();
            assertEquals(count, second.getHandCount());
            assertTrue(gc.getGame().getPhase().hasPassed(second));
        }
    }

    @Test
    void 七渡しで次の人にカードが渡る() {
        joinAll();
        Game game = gc.getGame();
        Player cur = gc.getCurrentPlayer();
        Player next = game.getPlayers().get(1);
        // 手番の人に7を持たせて出させる
        Card seven = null;
        for (Card c : Game.createDeck()) {
            if (!c.isJoker() && c.getNumber() == 7) {
                seven = c;
                break;
            }
        }
        for (Player pl : game.getPlayers()) {
            if (pl.getHand().contains(seven)) {
                pl.removeCard(seven);
            }
        }
        cur.addCard(seven);
        int cur_count = cur.getHandCount();
        int next_count = next.getHandCount();
        assertTrue(gc.handlePlay(cur, List.of(seven)));
        assertEquals(1, gc.getPendings().size());
        assertEquals(GameControl.SelectType.SEVEN_PASS, gc.getPendings().get(0).type());
        // 他の人は操作できない
        assertFalse(gc.handlePlay(next, List.of(next.getHand().get(0))));
        gc.handleSelect(cur, List.of(cur.getHand().get(0)));
        assertEquals(cur_count - 2, cur.getHandCount());
        assertEquals(next_count + 1, next.getHandCount());
        assertSame(next, gc.getCurrentPlayer());
    }

    // ---- 能力の選択が足りないまま時間切れになったとき ----

    /** 1人目にカードを1枚出させ、場にカードがある状態で role の人の手番にする */
    private Player turnOfRole(String role) {
        joinAll();
        Player first = gc.getCurrentPlayer();
        Card plain = first.getHand().stream()
                .filter(c -> !c.isJoker() && !List.of(7, 8, 10).contains(c.getNumber())).findFirst().orElseThrow();
        assertTrue(gc.handlePlay(first, List.of(plain)));
        Player cur = gc.getCurrentPlayer();
        cur.setRole(role);
        return cur;
    }

    private static String ability(String target, List<Card> cards) {
        JsonObject action = new JsonObject();
        action.addProperty("type", "ABILITY");
        action.addProperty("target", target);
        JsonArray array = new JsonArray();
        cards.forEach(c -> array.add(c.toCode()));
        action.add("cards", array);
        return action.toString();
    }

    @Test
    void 役職D_枚数が足りないまま時間切れになると_残りを弱い順に補って発動しパスする() {
        Player cur = turnOfRole("D");
        int count = cur.getHandCount() / 2;
        int hand_count = cur.getHandCount();
        Card chosen = cur.getStrongestCard();
        List<Card> given = new ArrayList<>(cur.getHand().subList(0, count - 1));
        given.add(chosen);
        gc.handleAbilityAction(cur, ability(null, List.of(chosen)));
        assertFalse(cur.isAbilityUsed()); // 時間切れまでは発動しない
        assertTrue(last(comms.get(cur.getUserName()), "ERROR").get("message").getAsString().contains("自動で選んで発動"));

        gc.getTimeControl().onTimeout();

        assertTrue(cur.isAbilityUsed());
        assertEquals(hand_count, cur.getHandCount());
        for (Card c : given) {
            assertFalse(cur.getHand().contains(c), c + " が手札に残っている");
        }
        assertTrue(gc.getGame().getPhase().hasPassed(cur));
    }

    @Test
    void 役職A_相手を選ばずに時間切れになると_相手を自動で選んで発動する() {
        Player cur = turnOfRole("A");
        Card chosen = cur.getStrongestCard();
        gc.handleAbilityAction(cur, ability(null, List.of(chosen)));
        gc.getTimeControl().onTimeout();
        assertTrue(cur.isAbilityUsed());
        assertFalse(cur.getHand().contains(chosen));
    }

    @Test
    void 役職A_選んだ相手は時間切れでも変わらない() {
        Player cur = turnOfRole("A");
        Player target = gc.getGame().getPlayers().get(3);
        Card weakest = cur.getWeakestCard();
        gc.handleAbilityAction(cur, ability(target.getUserName(), List.of()));
        gc.getTimeControl().onTimeout();
        assertTrue(cur.isAbilityUsed());
        assertTrue(target.getHand().contains(weakest));
    }

    @Test
    void 役職B_捨て札を選ばずに時間切れになると_一番強い捨て札をもらう() {
        Player cur = turnOfRole("B");
        Card weak = new Card(jp.ac.shibaura_it.application.entity.Suit.values()[0], 3);
        Card strong = Card.joker();
        gc.getGame().getField().discard(List.of(weak, strong));
        long jokers = cur.getHand().stream().filter(Card::isJoker).count();
        gc.handleAbilityAction(cur, ability(null, List.of()));
        gc.getTimeControl().onTimeout();
        assertTrue(cur.isAbilityUsed());
        assertEquals(jokers + 1, cur.getHand().stream().filter(Card::isJoker).count());
    }

    @Test
    void 能力を押していなければ_時間切れでも発動しない() {
        Player cur = turnOfRole("D");
        List<Card> before = List.copyOf(cur.getHand());
        gc.getTimeControl().onTimeout();
        assertFalse(cur.isAbilityUsed());
        assertEquals(before, cur.getHand());
    }

    @Test
    void 能力の要求は_手番が変わると消える() {
        Player cur = turnOfRole("A");
        gc.handleAbilityAction(cur, ability(null, List.of()));
        while (!gc.getGame().getField().isEmpty()) {
            gc.handlePass(gc.getCurrentPlayer()); // cur も含めて全員パスし、場を流す
        }
        Player first = gc.getCurrentPlayer();
        Card plain = first.getHand().stream()
                .filter(c -> !c.isJoker() && !List.of(7, 8, 10).contains(c.getNumber())).findFirst().orElseThrow();
        assertTrue(gc.handlePlay(first, List.of(plain)));
        assertSame(cur, gc.getCurrentPlayer()); // もう一度 cur の手番
        gc.getTimeControl().onTimeout();
        assertFalse(cur.isAbilityUsed());
    }

    @Test
    void 自動で選べない能力のエラーには_自動発動の案内を付けない() {
        Player cur = turnOfRole("B"); // 捨て札が1枚もない
        gc.handleAbilityAction(cur, ability(null, List.of()));
        assertFalse(last(comms.get(cur.getUserName()), "ERROR").get("message").getAsString().contains("自動で選んで"));
        gc.getTimeControl().onTimeout();
        assertFalse(cur.isAbilityUsed());
    }
    // ---- 発動した能力は、そのあと時間切れになっても取り消されない ----

    /** cur が能力を発動したあと時間切れになっても、手札が発動直後のままで、使用済みのままであることを確かめる */
    private void assertAbilityKeptAfterTimeout(Player cur, String target, List<Card> cards) {
        gc.handleAbilityAction(cur, ability(target, cards));
        assertTrue(cur.isAbilityUsed());
        List<Card> after_ability = List.copyOf(cur.getHand());

        gc.getTimeControl().onTimeout();

        assertTrue(gc.getGame().getPhase().hasPassed(cur)); // 場にカードがあるのでパスになる
        assertTrue(cur.isAbilityUsed());
        assertEquals(after_ability, cur.getHand());
        List<String> shown = new ArrayList<>();
        last(comms.get(cur.getUserName()), "STATE").getAsJsonArray("myHand").forEach(e -> shown.add(e.getAsString()));
        assertEquals(after_ability.stream().map(Card::toCode).toList(), shown); // 画面に送る手札も同じ
    }

    @Test
    void 役職A_交換したあと時間切れになっても_交換は取り消されない() {
        Player cur = turnOfRole("A");
        Player target = gc.getGame().getPlayers().get(3);
        Card given = cur.getWeakestCard();
        assertAbilityKeptAfterTimeout(cur, target.getUserName(), List.of(given));
        assertFalse(cur.getHand().contains(given));
        assertTrue(target.getHand().contains(given));
    }

    @Test
    void 役職B_捨て札をもらったあと時間切れになっても_手札に残る() {
        Player cur = turnOfRole("B");
        int before = cur.getHandCount();
        gc.getGame().getField().discard(List.of(Card.joker()));
        assertAbilityKeptAfterTimeout(cur, null, List.of(Card.joker()));
        assertEquals(before + 1, cur.getHandCount());
    }

    @Test
    void 役職C_カードを強くしたあと時間切れになっても_元に戻らない() {
        Player cur = turnOfRole("C");
        List<Card> before = List.copyOf(cur.getHand());
        assertAbilityKeptAfterTimeout(cur, null, List.of());
        assertFalse(before.equals(cur.getHand()));
    }

    @Test
    void 役職D_発動したあと時間切れになっても_手札は発動直後のまま() {
        Player cur = turnOfRole("D");
        assertAbilityKeptAfterTimeout(cur, null, List.copyOf(cur.getHand().subList(0, cur.getHandCount() / 2)));
    }

    // ---- 選び過ぎ・手札にないカードのときは、時間切れでも自動で発動しない ----

    @Test
    void 役職A_カードを選び過ぎたら_時間切れになっても自動で発動しない() {
        Player cur = turnOfRole("A");
        List<Card> before = List.copyOf(cur.getHand());
        String target = gc.getGame().getPlayers().get(3).getUserName();
        gc.handleAbilityAction(cur, ability(target, before.subList(0, 2)));
        assertFalse(last(comms.get(cur.getUserName()), "ERROR").get("message").getAsString().contains("自動で選んで"));
        gc.getTimeControl().onTimeout();
        assertFalse(cur.isAbilityUsed());
        assertEquals(before, cur.getHand());
    }

    @Test
    void 役職A_手札にないカードを選んだら_時間切れになっても自動で発動しない() {
        Player cur = turnOfRole("A");
        Player target = gc.getGame().getPlayers().get(3);
        List<Card> before = List.copyOf(cur.getHand());
        gc.handleAbilityAction(cur, ability(target.getUserName(), List.of(target.getWeakestCard())));
        assertFalse(last(comms.get(cur.getUserName()), "ERROR").get("message").getAsString().contains("自動で選んで"));
        gc.getTimeControl().onTimeout();
        assertFalse(cur.isAbilityUsed());
        assertEquals(before, cur.getHand());
    }

}

