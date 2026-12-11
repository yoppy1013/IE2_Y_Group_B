package jp.ac.shibaura_it.clientmanagement.entity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class LoginUserListTest {

    private LoginUserList list;

    @BeforeEach
    void setUp() {
        list = new LoginUserList();
    }

    @Test
    @DisplayName("add_追加してユーザ名とセッションIDで検索できる")
    void addThenFindByUserNameAndSessionId() {
        LoginUser alice = new LoginUser("alice", "s1");
        assertTrue(list.add(alice));
        assertSame(alice, list.findBySessionId("s1"));
        assertSame(alice, list.findByUserName("alice"));
        assertTrue(list.isLoggedIn("alice"));
        assertEquals(1, list.size());
    }

    @Test
    @DisplayName("add_同じユーザ名の二重ログインは追加しない")
    void addRejectsDuplicateUserName() {
        assertTrue(list.add(new LoginUser("alice", "s1")));
        assertFalse(list.add(new LoginUser("alice", "s2")));
        assertEquals(1, list.size());
        assertNull(list.findBySessionId("s2"));
    }

    @Test
    @DisplayName("add_同じセッションで別ユーザは追加しない")
    void addRejectsDuplicateSessionId() {
        assertTrue(list.add(new LoginUser("alice", "s1")));
        assertFalse(list.add(new LoginUser("bob", "s1")));
        assertFalse(list.isLoggedIn("bob"));
        assertEquals("alice", list.findBySessionId("s1").getUserName());
    }

    @Test
    @DisplayName("add_同じインスタンスを2回追加しない")
    void addRejectsSameInstanceTwice() {
        LoginUser alice = new LoginUser("alice", "s1");
        assertTrue(list.add(alice));
        assertFalse(list.add(alice));
        assertEquals(1, list.size());
    }

    @Test
    @DisplayName("add_nullは例外")
    void addNullThrows() {
        assertThrows(IllegalArgumentException.class, () -> list.add(null));
    }

    @Test
    @DisplayName("remove_削除すると同じユーザ名で再ログインできる")
    void removeAllowsReloginWithSameUserName() {
        LoginUser alice = new LoginUser("alice", "s1");
        list.add(alice);
        assertTrue(list.remove(alice));
        assertNull(list.findBySessionId("s1"));
        assertNull(list.findByUserName("alice"));
        assertFalse(list.isLoggedIn("alice"));
        assertEquals(0, list.size());
        assertTrue(list.add(new LoginUser("alice", "s2")));
    }

    @Test
    @DisplayName("remove_一覧にいないユーザやnullはfalse")
    void removeReturnsFalseForUnknownUserOrNull() {
        LoginUser alice = new LoginUser("alice", "s1");
        list.add(alice);
        // 同じ名前・同じセッションでも別のインスタンスは消さない
        assertFalse(list.remove(new LoginUser("alice", "s1")));
        assertFalse(list.remove(new LoginUser("bob", "s9")));
        assertFalse(list.remove(null));
        assertEquals(1, list.size());
        assertTrue(list.remove(alice));
        assertFalse(list.remove(alice));
    }

    @Test
    @DisplayName("findBy_存在しなければnullやfalse")
    void findReturnsNullOrFalseWhenAbsent() {
        assertNull(list.findBySessionId("none"));
        assertNull(list.findByUserName("none"));
        assertNull(list.findBySessionId(null));
        assertNull(list.findByUserName(null));
        assertFalse(list.isLoggedIn("none"));
        assertFalse(list.isLoggedIn(null));
    }

    @Test
    @DisplayName("getAll_コピーを返す")
    void getAllReturnsCopy() {
        list.add(new LoginUser("alice", "s1"));
        List<LoginUser> all = list.getAll();
        assertEquals(1, all.size());
        assertThrows(UnsupportedOperationException.class, () -> all.add(new LoginUser("bob", "s2")));
        assertEquals(1, list.size());
    }

    @Test
    @DisplayName("add_同じユーザ名で同時にログインしても1人だけ追加される")
    @Timeout(10)
    void addConcurrentSameUserNameAddsOnlyOne() {
        int threads = 50;
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                String session_id = "s" + i;
                pool.submit(() -> {
                    start.await();
                    if (list.add(new LoginUser("alice", session_id))) {
                        success.incrementAndGet();
                    }
                    return null;
                });
            }
            start.countDown();
        } // close() はすべてのタスクが終わるまで待つ（止まったら @Timeout で失敗させる）
        assertEquals(1, success.get());
        assertEquals(1, list.size());
    }

    @Test
    @DisplayName("別々のユーザが同時にログインとログアウトをしても一覧が壊れない")
    @Timeout(10)
    void concurrentLoginAndLogoutKeepsListConsistent() throws Exception {
        int threads = 40;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < threads; i++) {
                LoginUser user = new LoginUser("u" + i, "s" + i);
                boolean logout = i % 2 == 0;
                results.add(pool.submit(() -> {
                    start.await();
                    boolean ok = list.add(user);
                    if (logout) {
                        ok &= list.remove(user);
                    }
                    return ok;
                }));
            }
            start.countDown();
            for (Future<Boolean> r : results) {
                assertTrue(r.get(5, TimeUnit.SECONDS));
            }
        }
        assertEquals(threads / 2, list.size());
        for (int i = 0; i < threads; i++) {
            assertEquals(i % 2 != 0, list.isLoggedIn("u" + i));
            assertEquals(i % 2 != 0, list.findBySessionId("s" + i) != null);
        }
    }
}
