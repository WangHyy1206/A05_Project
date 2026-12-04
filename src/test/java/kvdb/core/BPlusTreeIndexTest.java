package kvdb.core;

import org.junit.jupiter.api.Test;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit test cho BPlusTreeIndex:
 * - Thao tác cơ bản với order nhỏ (3-4) để bắt buộc nhiều lần split
 * - Kiểm tra bất biến cấu trúc B+ tree sau mỗi thao tác
 * - Range qua nhiều lá liên kết
 * - So sánh ngẫu nhiên 50k ops với TreeMapIndex (oracle), seed cố định
 */
class BPlusTreeIndexTest {

    private static final long SEED = 20261128L;

    // ---- Dùng order = 4 (rất nhỏ) để buộc split liên tục ----

    @Test
    void basicPutGetRemoveSmallOrder() {
        BPlusTreeIndex idx = new BPlusTreeIndex(4);

        assertNull(idx.get("x"));
        assertEquals(0, idx.size());

        idx.put("b", new Entry(0, 10));
        idx.put("a", new Entry(10, 20));
        idx.put("c", new Entry(30, 15));
        idx.checkInvariants();

        assertEquals(3, idx.size());
        assertEquals(new Entry(0, 10), idx.get("b"));
        assertEquals(new Entry(10, 20), idx.get("a"));
        assertEquals(new Entry(30, 15), idx.get("c"));

        // Upsert
        idx.put("b", new Entry(100, 50));
        assertEquals(new Entry(100, 50), idx.get("b"));
        assertEquals(3, idx.size());
        idx.checkInvariants();

        // Remove
        assertTrue(idx.remove("b"));
        assertNull(idx.get("b"));
        assertEquals(2, idx.size());
        idx.checkInvariants();

        assertFalse(idx.remove("b"));
        assertFalse(idx.remove("zzz"));
    }

    @Test
    void multipleSplitsSmallOrder() {
        BPlusTreeIndex idx = new BPlusTreeIndex(3); // order = 3 → split khi lá có 4 key

        // Chèn 20 khóa tuần tự → nhiều lần split ở cả lá và nút trong
        for (int i = 0; i < 20; i++) {
            idx.put(String.format("k:%02d", i), new Entry(i * 100, 10));
            idx.checkInvariants();
        }

        assertEquals(20, idx.size());

        // Kiểm tra tất cả key tồn tại
        for (int i = 0; i < 20; i++) {
            String key = String.format("k:%02d", i);
            assertEquals(new Entry(i * 100, 10), idx.get(key),
                    "Missing key: " + key);
        }
    }

    @Test
    void multipleSplitsReverseOrder() {
        BPlusTreeIndex idx = new BPlusTreeIndex(3);

        // Chèn ngược thứ tự → split khác hướng so với tuần tự
        for (int i = 19; i >= 0; i--) {
            idx.put(String.format("k:%02d", i), new Entry(i * 100, 10));
            idx.checkInvariants();
        }

        assertEquals(20, idx.size());
        for (int i = 0; i < 20; i++) {
            assertNotNull(idx.get(String.format("k:%02d", i)));
        }
    }

    @Test
    void rangeAcrossMultipleLeaves() {
        BPlusTreeIndex idx = new BPlusTreeIndex(4);

        // Chèn 50 khóa → nhiều lá
        for (int i = 0; i < 50; i++) {
            idx.put(String.format("k:%03d", i), new Entry(i, 1));
        }
        idx.checkInvariants();

        // Range [k:010, k:020] → 11 kết quả
        List<String> result = new ArrayList<>();
        idx.range("k:010", "k:020", (k, e) -> result.add(k));
        assertEquals(11, result.size());
        assertEquals("k:010", result.get(0));
        assertEquals("k:020", result.get(result.size() - 1));

        // Kiểm tra thứ tự tăng dần
        for (int i = 1; i < result.size(); i++) {
            assertTrue(result.get(i - 1).compareTo(result.get(i)) < 0,
                    "Range not sorted at index " + i);
        }
    }

    @Test
    void rangeClosedBothEnds() {
        BPlusTreeIndex idx = new BPlusTreeIndex(4);
        idx.put("a", new Entry(0, 1));
        idx.put("b", new Entry(1, 1));
        idx.put("c", new Entry(2, 1));
        idx.put("d", new Entry(3, 1));
        idx.put("e", new Entry(4, 1));

        // [b, d] → b, c, d
        List<String> result = new ArrayList<>();
        idx.range("b", "d", (k, e) -> result.add(k));
        assertEquals(List.of("b", "c", "d"), result);

        // [c, c] → chỉ c (single key)
        result.clear();
        idx.range("c", "c", (k, e) -> result.add(k));
        assertEquals(List.of("c"), result);

        // [f, z] → rỗng
        result.clear();
        idx.range("f", "z", (k, e) -> result.add(k));
        assertTrue(result.isEmpty());
    }

    @Test
    void lexicographicOrder() {
        // "item:10" < "item:2" theo String.compareTo
        BPlusTreeIndex idx = new BPlusTreeIndex(4);
        idx.put("item:10", new Entry(0, 1));
        idx.put("item:01", new Entry(1, 1));
        idx.put("item:2", new Entry(2, 1));
        idx.put("item:02", new Entry(3, 1));
        idx.checkInvariants();

        List<String> all = new ArrayList<>();
        idx.range("item:01", "item:99", (k, e) -> all.add(k));
        assertEquals(List.of("item:01", "item:02", "item:10", "item:2"), all);
    }

    @Test
    void deleteAndReinsertion() {
        BPlusTreeIndex idx = new BPlusTreeIndex(4);

        for (int i = 0; i < 30; i++) {
            idx.put("k:" + String.format("%03d", i), new Entry(i, 1));
        }
        idx.checkInvariants();

        // Xóa một nửa
        for (int i = 0; i < 30; i += 2) {
            assertTrue(idx.remove("k:" + String.format("%03d", i)));
        }
        assertEquals(15, idx.size());
        idx.checkInvariants();

        // Khóa đã xóa không tồn tại
        for (int i = 0; i < 30; i += 2) {
            assertNull(idx.get("k:" + String.format("%03d", i)));
        }

        // Khóa còn lại vẫn tồn tại
        for (int i = 1; i < 30; i += 2) {
            assertNotNull(idx.get("k:" + String.format("%03d", i)));
        }

        // Chèn lại khóa đã xóa
        for (int i = 0; i < 30; i += 2) {
            idx.put("k:" + String.format("%03d", i), new Entry(i + 100, 1));
        }
        assertEquals(30, idx.size());
        idx.checkInvariants();
    }

    @Test
    void deleteBorrowMergeAndRootCollapseOrder3And4() {
        for (int order : new int[]{3, 4}) {
            BPlusTreeIndex idx = new BPlusTreeIndex(order);
            int n = 60;
            for (int i = 0; i < n; i++) {
                idx.put(String.format("k:%03d", i), new Entry(i * 10L, i + 1));
                idx.checkInvariants();
            }
            // Xóa hết theo thứ tự tăng dần (ép borrow phải + merge + co gốc)
            for (int i = 0; i < n; i++) {
                assertTrue(idx.remove(String.format("k:%03d", i)));
                idx.checkInvariants();
            }
            assertEquals(0, idx.size());

            // Chèn lại và xóa hết theo thứ tự giảm dần (ép borrow trái + merge)
            for (int i = 0; i < n; i++) {
                idx.put(String.format("k:%03d", i), new Entry(i * 20L, i + 1));
            }
            idx.checkInvariants();
            for (int i = n - 1; i >= 0; i--) {
                assertTrue(idx.remove(String.format("k:%03d", i)));
                idx.checkInvariants();
            }
            assertEquals(0, idx.size());
        }
    }

    @Test
    void forEachClearAndVisitedCountWork() {
        BPlusTreeIndex idx = new BPlusTreeIndex(4);
        int[] visited = {0};
        assertNull(idx.get("missing", visited));
        assertEquals(0, visited[0]);

        for (int i = 0; i < 15; i++) {
            idx.put(String.format("k:%02d", i), new Entry(i, 1));
        }
        assertNotNull(idx.get("k:07", visited));
        assertTrue(visited[0] >= 2);

        List<String> all = new ArrayList<>();
        idx.forEach((k, e) -> all.add(k));
        assertEquals(15, all.size());
        assertEquals("k:00", all.get(0));
        assertEquals("k:14", all.get(14));

        idx.clear();
        assertEquals(0, idx.size());
        assertNull(idx.get("k:00"));
        idx.checkInvariants();
    }

    @Test
    void randomOpsMatchTreeMapOracle() {
        Random rnd = new Random(SEED);
        BPlusTreeIndex bpt = new BPlusTreeIndex(4); // small order → more splits/borrows/merges
        Index oracle = new TreeMapIndex();

        int ops = 50_000;
        int keySpace = 500;

        for (int step = 0; step < ops; step++) {
            final int s = step;
            int op = rnd.nextInt(100);
            String key = "k:" + String.format("%04d", rnd.nextInt(keySpace));

            if (op < 50) {
                Entry e = new Entry(rnd.nextLong(1_000_000), rnd.nextInt(1000));
                bpt.put(key, e);
                oracle.put(key, e);
            } else if (op < 70) {
                boolean expected = oracle.remove(key);
                boolean actual = bpt.remove(key);
                assertEquals(expected, actual,
                        () -> "remove(" + key + ") step=" + s + " seed=" + SEED);
            } else if (op < 90) {
                Entry expected = oracle.get(key);
                Entry actual = bpt.get(key);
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
                bpt.range(low, high, (k, e) -> { actualKeys.add(k); actualVals.add(e); });

                final String lo = low, hi = high;
                assertEquals(expectedKeys, actualKeys,
                        () -> "range keys(" + lo + ", " + hi + ") step=" + s + " seed=" + SEED);
                assertEquals(expectedVals, actualVals,
                        () -> "range vals(" + lo + ", " + hi + ") step=" + s + " seed=" + SEED);
            }

            // Kiểm tra bất biến mỗi 500 bước (bao gồm minKeys occupancy sau borrow/merge)
            if (s % 500 == 0) {
                assertEquals(oracle.size(), bpt.size(),
                        () -> "size step=" + s + " seed=" + SEED);
                bpt.checkInvariants();
            }
        }

        assertEquals(oracle.size(), bpt.size());
        bpt.checkInvariants();
    }
}
