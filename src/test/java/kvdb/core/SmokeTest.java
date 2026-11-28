package kvdb.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Smoke test: đảm bảo project build, JUnit 5 chạy được,
 * và Entry + TreeMapIndex hoạt động cơ bản.
 */
class SmokeTest {

    @Test
    void entryRecordWorks() {
        Entry e = new Entry(100L, 42);
        assertEquals(100L, e.offset());
        assertEquals(42, e.length());
    }

    @Test
    void treeMapIndexBasicOps() {
        Index idx = new TreeMapIndex();
        assertEquals(0, idx.size());

        idx.put("b", new Entry(0, 10));
        idx.put("a", new Entry(10, 20));
        idx.put("c", new Entry(30, 15));

        assertEquals(3, idx.size());
        assertEquals(new Entry(0, 10), idx.get("b"));

        // range [a, b] → a, b
        var result = new java.util.ArrayList<String>();
        idx.range("a", "b", (k, e) -> result.add(k));
        assertEquals(java.util.List.of("a", "b"), result);

        // remove
        assertTrue(idx.remove("b"));
        assertFalse(idx.remove("x"));
        assertNull(idx.get("b"));
        assertEquals(2, idx.size());
    }
}
