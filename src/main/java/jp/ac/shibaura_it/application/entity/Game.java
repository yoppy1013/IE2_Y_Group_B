package jp.ac.shibaura_it.application.entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * 1つのルームで行うゲーム（クラス図 Game）。
 *
 * クラス図のコンポジションに従い、参加者（Player）・場（Field）・フェーズ（Phase）を持つ。
 * players は手番の順（turn_order の昇順）に並べておく。
 * revolution（革命中か）はクラス図にない属性で、強さの判定に使うため追加した。
 */
public class Game {

    /** 1ゲームの人数 */
    public static final int PLAYER_COUNT = 4;

    private final String room_code;
    /** 何戦目か（開始前は 0） */
    private int game_count;
    private GameState state = GameState.WAITING;
    private final Player host;

    private final List<Player> players;
    private final Field field = new Field();
    private final Phase phase;
    private boolean revolution;
    private final Random random;

    /**
     * @param room_code 合言葉（ルームID）
     * @param host     ホスト（players に含まれていること）
     * @param players  参加者（4人）
     * @param random   シャッフル用の乱数（テストではシードを固定したものを渡す）
     */
    public Game(String room_code, Player host, List<Player> players, Random random) {
        if (players == null || players.size() != PLAYER_COUNT) {
            throw new IllegalArgumentException("参加者は" + PLAYER_COUNT + "人必要です");
        }
        if (!players.contains(host)) {
            throw new IllegalArgumentException("ホストが参加者に含まれていません");
        }
        this.room_code = room_code;
        this.host = host;
        this.players = new ArrayList<>(players);
        this.phase = new Phase(this.players);
        this.random = random;
    }

    /** 1戦目を始める（手番は事前に RoleControl.assignTurnOrder で決めておく） */
    public void start() {
        game_count = 1;
        prepareDeal();
        changeState(GameState.PLAYING);
    }

    /** 次のゲームを始める（手番は事前に決め直しておく） */
    public void nextGame() {
        game_count++;
        for (Player p : players) {
            p.resetForNewGame();
        }
        prepareDeal();
        changeState(GameState.PLAYING);
    }

    /** ゲームを終了する */
    public void end() {
        changeState(GameState.FINISHED);
    }

    public void changeState(GameState state) {
        this.state = state;
    }

    /** 場・フェーズ・革命を初期化し、53枚を手番順に配り切る */
    private void prepareDeal() {
        field.resetAll();
        phase.reset();
        revolution = false;
        sortByTurnOrder();

        List<Card> deck = createDeck();
        Collections.shuffle(deck, random);
        for (int i = 0; i < deck.size(); i++) {
            players.get(i % players.size()).addCard(deck.get(i));
        }
    }

    /** ジョーカー1枚を含む53枚の山札を作る */
    public static List<Card> createDeck() {
        List<Card> deck = new ArrayList<>();
        for (Suit suit : Suit.values()) {
            for (int number = 1; number <= 13; number++) {
                deck.add(new Card(suit, number));
            }
        }
        deck.add(Card.joker());
        return deck;
    }

    /** players を turn_order の昇順に並べ直す */
    public void sortByTurnOrder() {
        players.sort(Comparator.comparingInt(Player::getTurnOrder));
    }

    /** ユーザ名からプレイヤーを探す（いなければ null） */
    public Player findPlayer(String user_name) {
        for (Player p : players) {
            if (p.getUserName().equals(user_name)) {
                return p;
            }
        }
        return null;
    }

    /** まだ上がっていないプレイヤー（手番順） */
    public List<Player> getActivePlayers() {
        List<Player> list = new ArrayList<>();
        for (Player p : players) {
            if (!p.isFinished()) {
                list.add(p);
            }
        }
        return list;
    }

    /** 上がった人数 */
    public int getFinishedCount() {
        int count = 0;
        for (Player p : players) {
            if (p.isFinished()) {
                count++;
            }
        }
        return count;
    }

    /** 革命の状態を反転する */
    public void toggleRevolution() {
        revolution = !revolution;
    }

    public String getRoomCode() {
        return room_code;
    }

    public int getGameCount() {
        return game_count;
    }

    public GameState getState() {
        return state;
    }

    public Player getHost() {
        return host;
    }

    /** 参加者（手番順・読み取り専用） */
    public List<Player> getPlayers() {
        return Collections.unmodifiableList(players);
    }

    public Field getField() {
        return field;
    }

    public Phase getPhase() {
        return phase;
    }

    public boolean isRevolution() {
        return revolution;
    }

    public Random getRandom() {
        return random;
    }
}
