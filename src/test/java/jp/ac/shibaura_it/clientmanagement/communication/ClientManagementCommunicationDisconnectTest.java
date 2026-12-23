package jp.ac.shibaura_it.clientmanagement.communication;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jp.ac.shibaura_it.clientmanagement.control.AccountControl;
import jp.ac.shibaura_it.clientmanagement.control.DisconnectControl;
import jp.ac.shibaura_it.clientmanagement.control.RoomControl;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUser;
import jp.ac.shibaura_it.clientmanagement.entity.LoginUserList;
import jp.ac.shibaura_it.clientmanagement.entity.Room;
import jp.ac.shibaura_it.clientmanagement.entity.RoomList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 応答がなくなった接続の扱いと、受信処理と切断処理の順番のテスト。
 * 時刻を自由に進め、処理を決まった所で止めるために、偽のセッションと偽の時計を使う。Control は本物をつなぐ。
 * 実際の接続での ping と pong は {@link ClientManagementCommunicationWebSocketTest} で確かめる。
 */
class ClientManagementCommunicationDisconnectTest {

    /** 時刻を進められ、ログインやルームの処理を始める直前で止められる子クラス */
    private static class TestCommunication extends ClientManagementCommunication {
        volatile long now_nanos = 1_000;
        final BlockingQueue<String> disconnected = new LinkedBlockingQueue<>();
        /** 切断処理で例外を起こすセッションID */
        volatile String throw_on_disconnect;
        /** null でなければ、処理に入ったことを entered で知らせ、release が開くまで止まる */
        volatile CountDownLatch entered;
        volatile CountDownLatch release;
        volatile boolean async_keep_alive;
        volatile Thread clock_thread;
        volatile CountDownLatch clock_entered;
        volatile CountDownLatch clock_release;

        TestCommunication(LoginUserList login_user_list) {
            super(null, login_user_list);
        }

        @Override
        long now() {
            if (Thread.currentThread() == clock_thread) {
                clock_entered.countDown();
                try {
                    if (!clock_release.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("時計の待機が時間切れになりました");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
            return now_nanos;
        }

        @Override
        void executeKeepAliveTask(Runnable task) {
            if (async_keep_alive) {
                super.executeKeepAliveTask(task);
            } else {
                task.run();
            }
        }

        void setSeconds(double seconds) {
            now_nanos = 1_000 + (long) (seconds * 1_000_000_000L);
        }

        /** 時刻を進めて、応答がなくなった接続を探す */
        void checkAt(double seconds) {
            setSeconds(seconds);
            closeTimedOutConnections(now_nanos);
        }

        void stopNextHandler() {
            release = new CountDownLatch(1);
            entered = new CountDownLatch(1);
        }

        private void pauseIfRequested() {
            if (entered == null) {
                return;
            }
            entered.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        protected void onLogin(String session_id, JsonObject data) {
            pauseIfRequested();
            super.onLogin(session_id, data);
        }

        @Override
        protected void onCreateRoom(LoginUser login_user, JsonObject data) {
            pauseIfRequested();
            super.onCreateRoom(login_user, data);
        }

        @Override
        protected void onJoinRoom(LoginUser login_user, JsonObject data) {
            pauseIfRequested();
            super.onJoinRoom(login_user, data);
        }

        @Override
        protected void onLeaveRoom(LoginUser login_user, JsonObject data) {
            pauseIfRequested();
            super.onLeaveRoom(login_user, data);
        }

        @Override
        protected void onDisconnect(String session_id) {
            disconnected.add(session_id);
            if (session_id.equals(throw_on_disconnect)) {
                throw new IllegalStateException("テスト用の例外");
            }
            super.onDisconnect(session_id);
        }
    }

    /** 偽の接続。届いたメッセージを記録する */
    private static class Peer {
        final String id;
        final WebSocketSession session = mock(WebSocketSession.class);
        final BlockingQueue<JsonObject> received = new LinkedBlockingQueue<>();
        final BlockingQueue<PingMessage> pings = new LinkedBlockingQueue<>();

        Peer(String id) throws IOException {
            this.id = id;
            when(session.getId()).thenReturn(id);
            when(session.isOpen()).thenReturn(true);
            doAnswer(invocation -> {
                WebSocketMessage<?> message = invocation.getArgument(0);
                if (message instanceof PingMessage ping) {
                    pings.add(ping);
                } else {
                    received.add(JsonParser.parseString(((TextMessage) message).getPayload()).getAsJsonObject());
                }
                return null;
            }).when(session).sendMessage(any());
        }

        /** 次に届いていたメッセージ。型を確かめて返す */
        JsonObject next(String type) {
            JsonObject message = received.poll();
            assertNotNull(message, type + " が届いていません");
            assertEquals(type, message.get("type").getAsString());
            return message.getAsJsonObject("data");
        }
    }

    private LoginUserList login_user_list;
    private RoomList room_list;
    private TestCommunication comm;
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        login_user_list = new LoginUserList();
        room_list = new RoomList();
        comm = new TestCommunication(login_user_list);
        AccountControl account_control = new AccountControl(login_user_list, comm);
        RoomControl room_control = new RoomControl(room_list, comm);
        comm.setAccountControl(account_control);
        comm.setRoomControl(room_control);
        comm.setDisconnectControl(new DisconnectControl(login_user_list, account_control, room_control));
        pool = Executors.newCachedThreadPool();
    }

    @AfterEach
    void tearDown() {
        if (comm.release != null) {
            comm.release.countDown();
        }
        if (comm.clock_release != null) {
            comm.clock_release.countDown();
        }
        comm.destroy();
        pool.shutdownNow();
    }

    // ------------------------------------------------------------------
    // 時間切れ
    // ------------------------------------------------------------------

    @Test
    @DisplayName("時間切れ_40秒未満では切断されず40秒で1回だけ切断処理をして閉じる")
    void silentConnectionIsDisconnectedOnceAt40Seconds() throws Exception {
        Peer a = connect("a");
        comm.checkAt(39.999);
        assertTrue(comm.disconnected.isEmpty());
        assertTrue(comm.isConnected("a"));

        comm.checkAt(40);
        comm.checkAt(41);
        assertEquals(List.of("a"), List.copyOf(comm.disconnected));
        assertFalse(comm.isConnected("a"));
        verify(a.session).close(CloseStatus.SESSION_NOT_RELIABLE);

        // 閉じたことで Spring から切断の通知が来ても、2回目は行わない
        comm.afterConnectionClosed(a.session, CloseStatus.SESSION_NOT_RELIABLE);
        assertEquals(List.of("a"), List.copyOf(comm.disconnected));
    }

    @Test
    @DisplayName("時間切れ_pongやメッセージを受けていれば40秒を過ぎても切断されない")
    void respondingConnectionsAreKept() throws Exception {
        Peer pong = connect("pong");
        connect("text");
        comm.setSeconds(30);
        comm.handleMessage(pong.session, new PongMessage());
        comm.receiveMessage("text", "{\"type\":\"NO_SUCH\"}");

        comm.checkAt(69.999);
        assertTrue(comm.disconnected.isEmpty());
        comm.checkAt(70);
        assertEquals(2, comm.disconnected.size());
    }

    @Test
    @DisplayName("pong の時刻更新中は時間切れを確定しない")
    void pongUpdateAndTimeoutAreSerialized() throws Exception {
        Peer peer = connect("pong");
        comm.setSeconds(39);
        comm.clock_entered = new CountDownLatch(1);
        comm.clock_release = new CountDownLatch(1);
        Future<?> pong = pool.submit(() -> {
            comm.clock_thread = Thread.currentThread();
            try {
                comm.handleMessage(peer.session, new PongMessage());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertTrue(comm.clock_entered.await(5, TimeUnit.SECONDS));
        comm.checkAt(40);
        assertTrue(comm.disconnected.isEmpty());
        comm.clock_release.countDown();
        pong.get(5, TimeUnit.SECONDS);
        comm.checkAt(79.999);
        assertTrue(comm.disconnected.isEmpty());
        comm.checkAt(80);
        assertEquals(List.of("pong"), List.copyOf(comm.disconnected));
    }

    @Test
    @DisplayName("ping が止まっても他の接続の ping と時間切れ確認が進む")
    void blockedPingDoesNotBlockOtherConnections() throws Exception {
        comm.async_keep_alive = true;
        Peer blocked = connect("blocked");
        Peer other = connect("other");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            release.await(10, TimeUnit.SECONDS);
            return null;
        }).when(blocked.session).sendMessage(any());
        try {
            comm.sendPings();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertNotNull(other.pings.poll(5, TimeUnit.SECONDS));
            comm.sendPings();
            verify(blocked.session, times(1)).sendMessage(any());
            comm.setSeconds(40);
            comm.afterPropertiesSet();
            assertNotNull(comm.disconnected.poll(5, TimeUnit.SECONDS));
            assertNotNull(comm.disconnected.poll(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    @Test
    @DisplayName("ルームロック待ちの切断処理があっても他の接続の時間切れ確認が進む")
    void blockedDisconnectDoesNotBlockOtherTimeouts() throws Exception {
        comm.async_keep_alive = true;
        Peer host = login("host", "host");
        Peer member = login("member", "member");
        String password = createRoom(host);
        joinRoom(password, member, host);
        Room room = room_list.findByPassword(password);
        Peer other = connect("other");
        synchronized (room) {
            comm.setSeconds(40);
            comm.afterPropertiesSet();
            List<String> disconnected = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                disconnected.add(comm.disconnected.poll(5, TimeUnit.SECONDS));
            }
            assertTrue(disconnected.containsAll(List.of("host", "member", "other")));
            verify(other.session, org.mockito.Mockito.timeout(5000)).close(any());
        }
    }

    @Test
    @DisplayName("接続を閉じる処理が止まっても他の接続の時間切れ確認が進む")
    void blockedCloseDoesNotBlockOtherTimeouts() throws Exception {
        comm.async_keep_alive = true;
        Peer blocked = connect("blocked");
        Peer other = connect("other");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            release.await(10, TimeUnit.SECONDS);
            return null;
        }).when(blocked.session).close(any());
        try {
            comm.checkAt(40);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            verify(other.session, org.mockito.Mockito.timeout(5000)).close(any());
        } finally {
            release.countDown();
        }
    }

    @Test
    @DisplayName("時間切れ_メンバーなら退出して残りにROOM_UPDATEDが届き同じ名前でログインし直せる")
    void timedOutMemberLeavesRoomAndCanLoginAgain() throws Exception {
        Peer host = login("host", "host");
        Peer member = login("member", "member");
        String password = createRoom(host);
        joinRoom(password, member, host);
        keepAliveAt(30, host);

        comm.checkAt(40);

        assertEquals("[\"host\"]", host.next("ROOM_UPDATED").get("members").toString());
        assertEquals(List.of("host"), room_list.findByPassword(password).getMemberNames());
        assertFalse(login_user_list.isLoggedIn("member"));
        sendLogin(connect("member2"), "member").next("LOGIN_SUCCESS");
    }

    @Test
    @DisplayName("時間切れ_ホストなら解散してほかの人にROOM_DISSOLVEDが届き同じ名前でログインし直せる")
    void timedOutHostDissolvesRoomAndCanLoginAgain() throws Exception {
        Peer host = login("host", "host");
        Peer member = login("member", "member");
        String password = createRoom(host);
        joinRoom(password, member, host);
        keepAliveAt(30, member);

        comm.checkAt(40);

        assertEquals(password, member.next("ROOM_DISSOLVED").get("roomPassword").getAsString());
        assertEquals(0, room_list.size());
        assertNull(login_user_list.findByUserName("member").getCurrentRoom());
        sendLogin(connect("host2"), "host").next("LOGIN_SUCCESS");
    }

    @Test
    @DisplayName("時間切れ_切断処理を接続を閉じるより先に行う")
    void disconnectIsHandledBeforeClosing() throws Exception {
        Peer a = login("a", "alice");
        List<Boolean> logged_in_when_closing = new ArrayList<>();
        doAnswer(invocation -> logged_in_when_closing.add(login_user_list.isLoggedIn("alice")))
                .when(a.session).close(any());
        comm.checkAt(40);
        assertEquals(List.of(false), logged_in_when_closing);
    }

    @Test
    @DisplayName("時間切れ_メッセージの処理中は切断されず終わった時刻から数え直す")
    void connectionIsNotTimedOutWhileHandlingMessage() throws Exception {
        login("a", "alice");
        Future<?> handling = startAndPause("a", "{\"type\":\"CREATE_ROOM\"}");
        comm.checkAt(100);
        assertTrue(comm.disconnected.isEmpty());

        comm.release.countDown();
        handling.get(5, TimeUnit.SECONDS);
        comm.checkAt(139.999);
        assertTrue(comm.disconnected.isEmpty());
        comm.checkAt(140);
        assertEquals(List.of("a"), List.copyOf(comm.disconnected));
    }

    @Test
    @DisplayName("応答の確認_1つの接続でpingや切断処理に失敗してもほかの接続の確認が続く")
    void failureOfOneConnectionDoesNotStopOthers() throws Exception {
        List<Peer> others = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            others.add(connect("before" + i));
        }
        Peer bad = connect("bad");
        for (int i = 0; i < 5; i++) {
            others.add(connect("after" + i));
        }
        doAnswer(invocation -> {
            throw new IllegalArgumentException("テスト用の例外");
        }).when(bad.session).sendMessage(any());
        doAnswer(invocation -> {
            throw new IllegalArgumentException("テスト用の例外");
        }).when(bad.session).close(any());
        comm.throw_on_disconnect = "bad";

        comm.sendPings();
        for (Peer other : others) {
            assertEquals(1, other.pings.size(), other.id);
        }
        comm.checkAt(40);
        assertEquals(11, comm.disconnected.size());
        for (Peer other : others) {
            verify(other.session).close(any());
        }
    }

    @Test
    @DisplayName("応答の確認_始めると動き続け例外のあとも次の確認が行われ止めるとスレッドが終わる")
    void keepAliveContinuesAfterExceptionAndStops() throws Exception {
        List<Thread> before = keepAliveThreads();
        CountDownLatch failed = new CountDownLatch(1);
        TestCommunication failing = new TestCommunication(login_user_list) {
            @Override
            void closeTimedOutConnections(long now_nanos) {
                if (failed.getCount() > 0) {
                    failed.countDown();
                    throw new IllegalStateException("テスト用の例外");
                }
                super.closeTimedOutConnections(now_nanos);
            }
        };
        failing.afterConnectionEstablished(new Peer("a").session);
        failing.setSeconds(40);
        assertEquals(before, keepAliveThreads(), "new しただけでは始まらない");
        failing.afterPropertiesSet();
        List<Thread> threads = new ArrayList<>(keepAliveThreads());
        threads.removeAll(before);
        try {
            assertEquals(1, threads.size());
            assertTrue(failed.await(5, TimeUnit.SECONDS));
            assertEquals("a", failing.disconnected.poll(5, TimeUnit.SECONDS));
        } finally {
            failing.destroy();
        }
        for (Thread thread : threads) {
            thread.join(5000);
            assertFalse(thread.isAlive());
        }
    }

    // ------------------------------------------------------------------
    // 受信処理と切断処理の順番
    // ------------------------------------------------------------------

    @Test
    @DisplayName("ログイン処理の途中で切断_処理のあとに切断処理をしログイン状態が残らない")
    void disconnectDuringLoginLeavesNoLoginUser() throws Exception {
        assertTrue(comm.saveAccount("alice", "pass1"));
        Peer a = connect("a");
        disconnectWhileHandling(a, loginMessage("alice"));
        assertEquals(0, login_user_list.size());
    }

    @Test
    @DisplayName("ルーム作成の途中で切断_ルームもログイン状態も残らない")
    void disconnectDuringCreateRoomLeavesNoRoom() throws Exception {
        Peer a = login("a", "alice");
        disconnectWhileHandling(a, "{\"type\":\"CREATE_ROOM\"}");
        assertEquals(0, room_list.size());
        assertEquals(0, login_user_list.size());
    }

    @Test
    @DisplayName("ルーム参加の途中で切断_ルームにもログイン状態にも残らない")
    void disconnectDuringJoinRoomLeavesNoMember() throws Exception {
        Peer host = login("host", "host");
        Peer member = login("member", "member");
        String password = createRoom(host);
        disconnectWhileHandling(member, joinMessage(password));
        assertEquals(List.of("host"), room_list.findByPassword(password).getMemberNames());
        assertFalse(login_user_list.isLoggedIn("member"));
    }

    @Test
    @DisplayName("処理の途中で自分の接続が閉じたとき_その場ではなく処理のあとに切断処理をする")
    void disconnectOnSameThreadIsHandledAfterMessage() throws Exception {
        Peer a = login("a", "alice");
        List<Integer> disconnected_when_closed = new ArrayList<>();
        // ROOM_UPDATED の送信に失敗し、同じスレッドで切断の通知が来る
        doAnswer(invocation -> {
            comm.afterConnectionClosed(a.session, CloseStatus.SERVER_ERROR);
            disconnected_when_closed.add(comm.disconnected.size());
            throw new IOException("テスト用の送信失敗");
        }).when(a.session).sendMessage(any());

        comm.receiveMessage("a", "{\"type\":\"CREATE_ROOM\"}");

        assertEquals(List.of(0), disconnected_when_closed);
        assertEquals(List.of("a"), List.copyOf(comm.disconnected));
        assertEquals(0, room_list.size());
        assertEquals(0, login_user_list.size());
    }

    @Test
    @DisplayName("切断のあとに来たメッセージは処理されない")
    void messageAfterDisconnectIsIgnored() throws Exception {
        assertTrue(comm.saveAccount("alice", "pass1"));
        Peer closed = connect("closed");
        comm.afterConnectionClosed(closed.session, CloseStatus.NORMAL);
        comm.receiveMessage("closed", loginMessage("alice"));

        connect("timeout");
        comm.checkAt(40);
        comm.receiveMessage("timeout", loginMessage("alice"));

        assertEquals(0, login_user_list.size());
        assertEquals(List.of("closed", "timeout"), List.copyOf(comm.disconnected));
    }

    @Test
    @DisplayName("前のメッセージの処理を待っている間に切断_待っていたメッセージは処理されない")
    void messageWaitingForPreviousOneIsIgnoredAfterDisconnect() throws Exception {
        assertTrue(comm.saveAccount("alice", "pass1"));
        Peer a = connect("a");
        Future<?> first = startAndPause("a", "{\"type\":\"LOGIN\"}"); // 必ず失敗する LOGIN
        CountDownLatch started = new CountDownLatch(1);
        Future<?> second = pool.submit(() -> {
            started.countDown();
            comm.receiveMessage("a", loginMessage("alice"));
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        comm.afterConnectionClosed(a.session, CloseStatus.NORMAL);
        comm.release.countDown();
        first.get(5, TimeUnit.SECONDS);
        second.get(5, TimeUnit.SECONDS);
        assertEquals(0, login_user_list.size());
        assertEquals(List.of("a"), List.copyOf(comm.disconnected));
    }

    @Test
    @DisplayName("ルームのロックを持ったまま処理中の相手の接続が閉じても止まらない")
    void closingBusyPeerWhileHoldingRoomLockDoesNotDeadlock() throws Exception {
        Peer host = login("host", "host");
        Peer member = login("member", "member");
        String password = createRoom(host);
        joinRoom(password, member, host);
        Room room = room_list.findByPassword(password);
        LoginUser member_user = login_user_list.findByUserName("member");
        // member への送信は失敗し、同じスレッドで切断の通知が来る
        doAnswer(invocation -> {
            comm.afterConnectionClosed(member.session, CloseStatus.SERVER_ERROR);
            throw new IOException("テスト用の送信失敗");
        }).when(member.session).sendMessage(any());

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            Future<?> leaving;
            synchronized (room) {
                // member の退出は、処理に入ったあとルームのロックを待つ
                leaving = startAndPause("member", "{\"type\":\"LEAVE_ROOM\"}");
                comm.release.countDown();
                assertFalse(comm.sendMessage(member_user, "{\"type\":\"X\",\"data\":{}}"));
                assertTrue(comm.disconnected.isEmpty(), "相手の処理が終わるまで切断処理をしない");
            }
            leaving.get(5, TimeUnit.SECONDS);
        });
        assertEquals(List.of("member"), List.copyOf(comm.disconnected));
        assertEquals(List.of("host"), room.getMemberNames());
        assertFalse(login_user_list.isLoggedIn("member"));
        verify(host.session, never()).close(any());
    }

    // ------------------------------------------------------------------
    // 補助
    // ------------------------------------------------------------------

    /** 応答の確認のスレッド（同じ JVM で動いているほかのテストのものも含む） */
    private static List<Thread> keepAliveThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().equals(ClientManagementCommunication.KEEP_ALIVE_THREAD_NAME))
                .sorted(java.util.Comparator.comparingLong(Thread::threadId)).toList();
    }

    private Peer connect(String id) throws IOException {
        Peer peer = new Peer(id);
        comm.afterConnectionEstablished(peer.session);
        return peer;
    }

    private Peer login(String id, String user_name) throws IOException {
        assertTrue(comm.saveAccount(user_name, "pass1"));
        Peer peer = connect(id);
        sendLogin(peer, user_name).next("LOGIN_SUCCESS");
        return peer;
    }

    private Peer sendLogin(Peer peer, String user_name) {
        comm.receiveMessage(peer.id, loginMessage(user_name));
        return peer;
    }

    private static String loginMessage(String user_name) {
        return "{\"type\":\"LOGIN\",\"data\":{\"userName\":\"" + user_name + "\",\"password\":\"pass1\"}}";
    }

    private static String joinMessage(String password) {
        return "{\"type\":\"JOIN_ROOM\",\"data\":{\"roomPassword\":\"" + password + "\"}}";
    }

    private String createRoom(Peer host) {
        comm.receiveMessage(host.id, "{\"type\":\"CREATE_ROOM\"}");
        return host.next("ROOM_UPDATED").get("roomPassword").getAsString();
    }

    private void joinRoom(String password, Peer joiner, Peer host) {
        comm.receiveMessage(joiner.id, joinMessage(password));
        joiner.next("ROOM_UPDATED");
        host.next("ROOM_UPDATED");
    }

    /** その時刻に peer だけが応答したことにする */
    private void keepAliveAt(double seconds, Peer peer) throws Exception {
        comm.setSeconds(seconds);
        comm.handleMessage(peer.session, new PongMessage());
    }

    /** 別のスレッドでメッセージを処理させ、処理に入った所で止める。続けるには comm.release を開く */
    private Future<?> startAndPause(String session_id, String message) throws InterruptedException {
        comm.stopNextHandler();
        Future<?> handling = pool.submit(() -> comm.receiveMessage(session_id, message));
        assertTrue(comm.entered.await(5, TimeUnit.SECONDS));
        return handling;
    }

    /** 処理の途中で切断し、切断処理が、待たされずに、処理のあとに1回だけ行われることを確かめる */
    private void disconnectWhileHandling(Peer peer, String message) throws Exception {
        Future<?> handling = startAndPause(peer.id, message);
        // 切断の通知は、処理が終わるのを待たずに戻る
        pool.submit(() -> comm.afterConnectionClosed(peer.session, CloseStatus.NO_CLOSE_FRAME)).get(5, TimeUnit.SECONDS);
        assertTrue(comm.disconnected.isEmpty(), "処理中に切断処理をしました");
        comm.release.countDown();
        handling.get(5, TimeUnit.SECONDS);
        assertEquals(List.of(peer.id), List.copyOf(comm.disconnected));
    }
}
