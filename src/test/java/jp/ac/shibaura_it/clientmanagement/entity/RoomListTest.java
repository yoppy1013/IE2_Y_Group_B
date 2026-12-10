package jp.ac.shibaura_it.clientmanagement.entity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RoomListTest {

    private RoomList list;

    @BeforeEach
    void setUp() {
        list = new RoomList();
    }

    @Test
    void add_追加して合言葉で検索できる() {
        Room room = new Room("1234", new LoginUser("host", "s0"));
        assertTrue(list.add(room));
        assertSame(room, list.findByPassword("1234"));
        assertTrue(list.isPasswordUsed("1234"));
        assertEquals(1, list.size());
    }

    @Test
    void add_同じ合言葉は追加しない() {
        Room first = new Room("1234", new LoginUser("a", "s1"));
        assertTrue(list.add(first));
        assertFalse(list.add(new Room("1234", new LoginUser("b", "s2"))));
        assertEquals(1, list.size());
        assertSame(first, list.findByPassword("1234"));
    }

    @Test
    void add_nullは例外() {
        assertThrows(IllegalArgumentException.class, () -> list.add(null));
    }

    @Test
    void remove_同じインスタンスだけ削除する() {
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
    void remove_解散した合言葉は再び使える() {
        Room room = new Room("1234", new LoginUser("a", "s1"));
        list.add(room);
        list.remove(room);
        assertTrue(list.add(new Room("1234", new LoginUser("b", "s2"))));
    }

    @Test
    void find_存在しなければnullやfalse() {
        assertNull(list.findByPassword("none"));
        assertNull(list.findByPassword(null));
        assertFalse(list.isPasswordUsed("none"));
        assertFalse(list.isPasswordUsed(null));
    }

    @Test
    void getAll_コピーを返す() {
        list.add(new Room("1234", new LoginUser("a", "s1")));
        assertEquals(1, list.getAll().size());
        assertThrows(UnsupportedOperationException.class, () -> list.getAll().clear());
        assertEquals(1, list.size());
    }

    @Test
    void add_同じ合言葉で同時に作成しても1つだけ登録される() throws Exception {
        int threads = 30;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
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
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        assertEquals(1, success.get());
        assertEquals(1, list.size());
    }
}
