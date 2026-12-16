package jp.ac.shibaura_it.clientmanagement.entity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RoomListTest {

    private RoomList list;

    @BeforeEach
    void setUp() {
        list = new RoomList();
    }

    @Test
    @DisplayName("add_追加して合言葉で検索できる")
    void addThenFindByPassword() {
        Room room = new Room("1234", new LoginUser("host", "s0"));
        assertTrue(list.add(room));
        assertSame(room, list.findByPassword("1234"));
        assertTrue(list.isPasswordUsed("1234"));
        assertEquals(1, list.size());
    }

    @Test
    @DisplayName("add_同じ合言葉は追加しない")
    void addRejectsDuplicatePassword() {
        Room first = new Room("1234", new LoginUser("a", "s1"));
        assertTrue(list.add(first));
        assertFalse(list.add(new Room("1234", new LoginUser("b", "s2"))));
        assertEquals(1, list.size());
        assertSame(first, list.findByPassword("1234"));
    }

    @Test
    @DisplayName("add_nullは例外")
    void addNullThrows() {
        assertThrows(IllegalArgumentException.class, () -> list.add(null));
    }

    @Test
    @DisplayName("remove_同じインスタンスだけ削除する")
    void removeOnlySameInstance() {
        Room room = new Room("1234", new LoginUser("a", "s1"));
        Room same_key = new Room("1234", new LoginUser("b", "s2"));
        list.add(room);
        assertFalse(list.remove(same_key));
        assertTrue(list.isPasswordUsed("1234"));
        assertTrue(list.remove(room));
        assertFalse(list.isPasswordUsed("1234"));
        assertNull(list.findByPassword("1234"));
        assertFalse(list.remove(room));
        assertFalse(list.remove(null));
    }

    @Test
    @DisplayName("remove_解散した合言葉は再び使える")
    void removedPasswordCanBeReused() {
        Room room = new Room("1234", new LoginUser("a", "s1"));
        list.add(room);
        list.remove(room);
        assertTrue(list.add(new Room("1234", new LoginUser("b", "s2"))));
    }

    @Test
    @DisplayName("find_存在しなければnullやfalse")
    void findReturnsNullOrFalseWhenAbsent() {
        assertNull(list.findByPassword("none"));
        assertNull(list.findByPassword(null));
        assertFalse(list.isPasswordUsed("none"));
        assertFalse(list.isPasswordUsed(null));
    }

    @Test
    @DisplayName("getAll_コピーを返す")
    void getAllReturnsCopy() {
        list.add(new Room("1234", new LoginUser("a", "s1")));
        assertEquals(1, list.getAll().size());
        assertThrows(UnsupportedOperationException.class, () -> list.getAll().clear());
        assertEquals(1, list.size());
    }

    @Test
    @DisplayName("add_同じ合言葉で同時に作成しても1つだけ登録される")
    @Timeout(10)
    void addConcurrentSamePasswordRegistersOnlyOne() {
        int threads = 30;
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                Room room = new Room("1234", new LoginUser("u" + i, "s" + i));
                pool.submit(() -> {
                    start.await();
                    if (list.add(room)) {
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
}
