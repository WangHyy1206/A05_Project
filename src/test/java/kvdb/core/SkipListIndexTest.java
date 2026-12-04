package kvdb.core;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit test cho SkipListIndex:
 * - Thao tác cơ bản (put, get, remove, range, size)
 * - Upsert (ghi đè key)
 * - Remove trả false nếu key không tồn tại
 * - Range đóng hai đầu
 * - So sánh ngẫu nhiên với TreeMapIndex (oracle) dùng seed cố định
 */
class SkipListIndexTest {

    private static final long SEED = 20261128L;

    @Test
    void basicPutGetRemove() {
        Index idx = new SkipListIndex(new Random(42));

        assertNull(idx.get("x"));
        assertEquals(0, idx.size());

        idx.put("b", new Entry(0, 10));
        idx.put("a", new Entry(10, 20));
        idx.put("c", new Entry(30, 15));

        assertEquals(3, idx.size());
        assertEquals(new Entry(0, 10), idx.get("b"));
        assertEquals(new Entry(10, 20), idx.get("a"));
        assertEquals(new Entry(30, 15), idx.get("c"));

        // Upsert
        idx.put("b", new Entry(100, 50));
        assertEquals(new Entry(100, 50), idx.get("b"));
        assertEquals(3, idx.size());

        // Remove
        assertTrue(idx.remove("b"));
        assertNull(idx.get("b"));
        assertEquals(2, idx.size());

        assertFalse(idx.remove("b"));      // already removed
        assertFalse(idx.remove("zzz"));    // never existed
        assertEquals(2, idx.size());
    }

    @Test
    void rangeClosedBothEnds() {
        Index idx = new SkipListIndex(new Random(42));
        idx.put("a", new Entry(0, 1));
        idx.put("b", new Entry(1, 1));
        idx.put("c", new Entry(2, 1));
        idx.put("d", new Entry(3, 1));
        idx.put("e", new Entry(4, 1));

        // [b, d] → b, c, d
        List<String> result = new ArrayList<>();
        idx.range("b", "d", (k, e) -> result.add(k));
        assertEquals(List.of("b", "c", "d"), result);

        // [a, e] → tất cả
        result.clear();
        idx.range("a", "e", (k, e) -> result.add(k));
        assertEquals(List.of("a", "b", "c", "d", "e"), result);

        // [c, c] → chỉ c
        result.clear();
        idx.range("c", "c", (k, e) -> result.add(k));
        assertEquals(List.of("c"), result);

        // Key ngoài phạm vi
        result.clear();
        idx.range("f", "z", (k, e) -> result.add(k));
        assertTrue(result.isEmpty());
    }

    @Test
    void rangeOrderMatchesStringCompareTo() {
        // Kiểm tra lexicographic: "item:10" < "item:2" theo String.compareTo
        Index idx = new SkipListIndex(new Random(42));
        idx.put("item:10", new Entry(0, 1));
        idx.put("item:01", new Entry(1, 1));
        idx.put("item:2", new Entry(2, 1));
        idx.put("item:02", new Entry(3, 1));

        List<String> all = new ArrayList<>();
        idx.range("item:01", "item:99", (k, e) -> all.add(k));
        // Lexicographic: "item:01" < "item:02" < "item:10" < "item:2"
        assertEquals(List.of("item:01", "item:02", "item:10", "item:2"), all);
    }

    @Test
    void forEachClearAndVisitedCountWork() {
        SkipListIndex idx = new SkipListIndex(new Random(42));
        int[] visited = {0};
        assertNull(idx.get("missing", visited));
        assertEquals(0, visited[0]);

        idx.put("c", new Entry(30, 3));
        idx.put("a", new Entry(10, 1));
        idx.put("b", new Entry(20, 2));
        idx.checkInvariants();

        assertEquals(new Entry(20, 2), idx.get("b", visited));
        assertTrue(visited[0] >= 1);

        List<String> keys = new ArrayList<>();
        idx.forEach((k, e) -> keys.add(k));
        assertEquals(List.of("a", "b", "c"), keys);

        idx.clear();
        assertEquals(0, idx.size());
        assertNull(idx.get("a"));
        idx.checkInvariants();
    }

    @Test
    void randomOpsMatchTreeMapOracle() {
        Random rnd = new Random(SEED);
        SkipListIndex skipList = new SkipListIndex(new Random(SEED + 1));
        Index oracle = new TreeMapIndex();

        int ops = 50_000;
        int keySpace = 500;

        for (int step = 0; step < ops; step++) {
            final int s = step;
            int op = rnd.nextInt(100);
            String key = "k:" + String.format("%04d", rnd.nextInt(keySpace));

            if (op < 50) {
                Entry e = new Entry(rnd.nextLong(1_000_000), rnd.nextInt(1000));
                skipList.put(key, e);
                oracle.put(key, e);
            } else if (op < 70) {
                boolean expected = oracle.remove(key);
                boolean actual = skipList.remove(key);
                assertEquals(expected, actual,
                        () -> "remove(" + key + ") step=" + s + " seed=" + SEED);
            } else if (op < 90) {
                Entry expected = oracle.get(key);
                Entry actual = skipList.get(key);
                assertEquals(expected, actual,
                        () -> "get(" + key + ") step=" + s + " seed=" + SEED);
            } else {
                String low = "k:" + String.format("%04d", rnd.nextInt(keySpace));
                String high = "k:" + String.format("%04d", rnd.nextInt(keySpace));
                if (low.compareTo(high) > 0) {
                    String tmp = low; low = high; high = tmp;
                }

                List<String> expectedKeys = new ArrayList<>();
                List<Entry> expectedVals = new ArrayList<>();
                oracle.range(low, high, (k, e) -> { expectedKeys.add(k); expectedVals.add(e); });

                List<String> actualKeys = new ArrayList<>();
                List<Entry> actualVals = new ArrayList<>();
                skipList.range(low, high, (k, e) -> { actualKeys.add(k); actualVals.add(e); });

                final String lo = low, hi = high;
                assertEquals(expectedKeys, actualKeys,
                        () -> "range keys(" + lo + ", " + hi + ") step=" + s + " seed=" + SEED);
                assertEquals(expectedVals, actualVals,
                        () -> "range vals(" + lo + ", " + hi + ") step=" + s + " seed=" + SEED);
            }

            if (s % 500 == 0) {
                assertEquals(oracle.size(), skipList.size(),
                        () -> "size step=" + s + " seed=" + SEED);
                skipList.checkInvariants();
            }
        }

        assertEquals(oracle.size(), skipList.size());
        skipList.checkInvariants();
    }
}
