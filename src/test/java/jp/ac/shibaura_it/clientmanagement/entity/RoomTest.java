package jp.ac.shibaura_it.clientmanagement.entity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RoomTest {

    private LoginUser host;
    private Room room;

    @BeforeEach
    void setUp() {
        host = new LoginUser("host", "s0");
        room = new Room("1234", host);
    }

    @Test
    @DisplayName("constructor_ホストが最初のメンバーで待機中")
    void constructorMakesHostFirstMemberAndWaiting() {
        assertEquals("1234", room.getPassword());
        assertSame(host, room.getHost());
        assertEquals(List.of(host), room.getMembers());
        assertEquals(RoomState.WAITING, room.getState());
        assertFalse(room.isInGame());
        assertFalse(room.isFull());
    }

    @Test
    @DisplayName("constructor_ホストのcurrentRoomは変更しない")
    void constructorDoesNotChangeHostCurrentRoom() {
        // current_room の設定は RoomControl が行う（UC004 の 3.3）
        assertNull(host.getCurrentRoom());
    }

    @Test
    @DisplayName("constructor_不正な引数は例外")
    void constructorRejectsInvalidArguments() {
        assertThrows(IllegalArgumentException.class, () -> new Room("", host));
        assertThrows(IllegalArgumentException.class, () -> new Room(null, host));
        assertThrows(IllegalArgumentException.class, () -> new Room("9999", null));
    }

    @Test
    @DisplayName("addMember_4人まで追加でき5人目は追加しない")
    void addMemberAcceptsUpToFourAndRejectsFifth() {
        for (int i = 1; i <= 3; i++) {
            assertFalse(room.isFull());
            assertTrue(room.addMember(new LoginUser("u" + i, "s" + i)));
        }
        assertTrue(room.isFull());
        assertFalse(room.addMember(new LoginUser("u5", "s5")));
        assertEquals(List.of("host", "u1", "u2", "u3"), room.getMemberNames());
    }

    @Test
    @DisplayName("addMember_currentRoomは変更しない")
    void addMemberDoesNotChangeCurrentRoom() {
        LoginUser u = new LoginUser("u1", "s1");
        room.addMember(u);
        assertNull(u.getCurrentRoom());
    }

    @Test
    @DisplayName("addMember_ゲーム中は追加しない")
    void addMemberRejectsWhileInGame() {
        room.setState(RoomState.IN_GAME);
        assertFalse(room.addMember(new LoginUser("late", "s9")));
        assertEquals(1, room.getMembers().size());
    }

    @Test
    @DisplayName("addMember_すでにメンバーなら追加しない")
    void addMemberRejectsExistingMember() {
        LoginUser u = new LoginUser("u1", "s1");
        assertTrue(room.addMember(u));
        assertFalse(room.addMember(u));
        assertFalse(room.addMember(host));
        assertEquals(2, room.getMembers().size());
    }

    @Test
    @DisplayName("addMember_nullは例外")
    void addMemberNullThrows() {
        assertThrows(IllegalArgumentException.class, () -> room.addMember(null));
    }

    @Test
    @DisplayName("removeMember_削除できメンバーでなければfalse")
    void removeMemberRemovesAndReturnsFalseForNonMember() {
        LoginUser u = new LoginUser("u1", "s1");
        room.addMember(u);
        assertTrue(room.removeMember(u));
        assertFalse(room.getMembers().contains(u));
        assertFalse(room.removeMember(u));
        assertFalse(room.removeMember(null));
    }

    @Test
    @DisplayName("removeMember_満員から1人抜けると再び追加できる")
    void removeMemberFromFullRoomAllowsJoinAgain() {
        LoginUser u1 = new LoginUser("u1", "s1");
        room.addMember(u1);
        room.addMember(new LoginUser("u2", "s2"));
        room.addMember(new LoginUser("u3", "s3"));
        assertTrue(room.isFull());
        assertTrue(room.removeMember(u1));
        assertFalse(room.isFull());
        assertTrue(room.addMember(new LoginUser("u4", "s4")));
        assertEquals(List.of("host", "u2", "u3", "u4"), room.getMemberNames());
    }

    @Test
    @DisplayName("removeMember_ホストを削除しても解散やホストの変更はしない")
    void removeMemberOfHostDoesNotDissolveOrChangeHost() {
        // 解散は RoomControl.dissolveRoom が行う。entity は状態を持つだけ
        assertTrue(room.removeMember(host));
        assertSame(host, room.getHost());
        assertTrue(room.isHost(host));
        assertTrue(room.getMembers().isEmpty());
    }

    @Test
    @DisplayName("isHost_ホストだけtrue")
    void isHostTrueOnlyForHost() {
        LoginUser u = new LoginUser("u1", "s1");
        room.addMember(u);
        assertTrue(room.isHost(host));
        assertFalse(room.isHost(u));
        assertFalse(room.isHost(null));
        // 同じ名前でも別のインスタンスはホストではない
        assertFalse(room.isHost(new LoginUser("host", "s0")));
    }

    @Test
    @DisplayName("setState_ゲーム中と待機中を切り替えられる")
    void setStateSwitchesBetweenInGameAndWaiting() {
        room.setState(RoomState.IN_GAME);
        assertTrue(room.isInGame());
        assertEquals(RoomState.IN_GAME, room.getState());
        room.setState(RoomState.WAITING);
        assertFalse(room.isInGame());
        assertThrows(IllegalArgumentException.class, () -> room.setState(null));
    }

    @Test
    @DisplayName("getMembers_コピーを返す")
    void getMembersReturnsCopy() {
        List<LoginUser> members = room.getMembers();
        assertThrows(UnsupportedOperationException.class, () -> members.add(new LoginUser("x", "sx")));
        room.addMember(new LoginUser("u1", "s1"));
        // 先に取り出したものは変わらない
        assertEquals(1, members.size());
        assertEquals(2, room.getMembers().size());
    }

    @Test
    @DisplayName("addMember_同時に参加しても4人を超えない")
    @Timeout(10)
    void addMemberConcurrentJoinsNeverExceedFour() {
        int threads = 20;
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                LoginUser u = new LoginUser("u" + i, "s" + (i + 1));
                pool.submit(() -> {
                    start.await();
                    if (room.addMember(u)) {
                        success.incrementAndGet();
                    }
                    return null;
                });
            }
            start.countDown();
        } // close() はすべてのタスクが終わるまで待つ（止まったら @Timeout で失敗させる）
        assertEquals(Room.MAX_MEMBERS - 1, success.get());
        assertEquals(Room.MAX_MEMBERS, room.getMembers().size());
    }

    @Test
    @DisplayName("addMember_ゲーム開始と同時に参加しても開始後には入らない")
    void addMemberRacingGameStartNeverJoinsAfterStart() throws Exception {
        // setState(IN_GAME) と addMember が同時に呼ばれても、IN_GAME になった後に人が増えることはない
        for (int round = 0; round < 200; round++) {
            Room r = new Room("r" + round, host);
            LoginUser late = new LoginUser("late", "s9");
            CountDownLatch start = new CountDownLatch(1);
            Thread joiner = new Thread(() -> {
                awaitQuietly(start);
                r.addMember(late);
            });
            joiner.start();
            start.countDown();
            r.setState(RoomState.IN_GAME);
            int members_at_start = r.getMembers().size();
            joiner.join(5000);
            assertEquals(members_at_start, r.getMembers().size());
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
