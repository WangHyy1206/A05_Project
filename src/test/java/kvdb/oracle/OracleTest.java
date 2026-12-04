package kvdb.oracle;

import kvdb.core.BPlusTreeIndex;
import kvdb.core.LogStore;
import kvdb.core.SkipListIndex;
import kvdb.core.TreeMapIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Random;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử ngẫu nhiên 100.000 thao tác hỗn hợp so sánh LogStore với ReferenceStore (oracle).
 * Dùng seed cố định và luôn in seed khi fail để tái hiện lỗi chính xác.
 */
class OracleTest {

    private static final long SEED = 20261128L;
    private static final int TOTAL_OPS = 100_000;
    private static final int KEY_SPACE = 1_000;

    @TempDir
    Path tempDir;

    @Test
    void hundredThousandMixedOpsMatchOracle_TreeMap() throws IOException {
        runOracleTest("oracle-treemap.log", TreeMapIndex::new, "TreeMap");
    }

    @Test
    void hundredThousandMixedOpsMatchOracle_SkipList() throws IOException {
        runOracleTest("oracle-skiplist.log", () -> new SkipListIndex(new Random(SEED * 37)),
                "SkipList");
    }

    @Test
    void hundredThousandMixedOpsMatchOracle_BPlusTree() throws IOException {
        runOracleTest("oracle-bptree.log", () -> new BPlusTreeIndex(64),
                "BPlusTree");
    }

    private void runOracleTest(String fileName, Supplier<kvdb.core.Index> indexFactory, String label)
            throws IOException {
        Random rnd = new Random(SEED);
        Path logPath = tempDir.resolve(fileName);

        ReferenceStore oracle = new ReferenceStore();
        try (LogStore store = new LogStore(logPath, indexFactory, LogStore.FsyncMode.NONE, 100)) {
            for (int step = 0; step < TOTAL_OPS; step++) {
                final int currentStep = step;
                int op = rnd.nextInt(100);

                if (op < 50) {
                    // 50% PUT (bao gồm cả giá trị rỗng)
                    String key = randomKey(rnd);
                    String val = (rnd.nextInt(20) == 0) ? "" : "val-" + currentStep + "-" + rnd.nextInt(10000);
                    oracle.put(key, val);
                    store.put(key, val);
                } else if (op < 65) {
                    // 15% DELETE
                    String key = randomKey(rnd);
                    boolean expected = oracle.delete(key);
                    boolean actual = store.delete(key);
                    assertEquals(expected, actual,
                            () -> failMsg(currentStep, label, "DELETE(" + key + ")"));
                } else if (op < 85) {
                    // 20% GET
                    String key = randomKey(rnd);
                    String expected = oracle.get(key);
                    LogStore.GetResult actual = store.get(key);
                    assertEquals(expected != null, actual.found(),
                            () -> failMsg(currentStep, label, "GET found(" + key + ")"));
                    assertEquals(expected, actual.value(),
                            () -> failMsg(currentStep, label, "GET value(" + key + ")"));
                } else if (op < 98) {
                    // 13% RANGE (có cả trường hợp low > high)
                    String low = randomKey(rnd);
                    String high = randomKey(rnd);
                    ReferenceStore.RangeResult expected = oracle.range(low, high);
                    LogStore.RangeResult actual = store.range(low, high);
                    assertEquals(expected.invalidRange(), actual.invalidRange(),
                            () -> failMsg(currentStep, label, "RANGE invalid flag(" + low + ", " + high + ")"));
                    assertEquals(expected.items(), actual.items(),
                            () -> failMsg(currentStep, label, "RANGE items(" + low + ", " + high + ")"));
                } else {
                    // 2% REOPEN
                    LogStore.ReopenResult reopen = store.reopen();
                    assertEquals(oracle.size(), reopen.liveKeys(),
                            () -> failMsg(currentStep, label, "REOPEN liveKeys"));
                    assertEquals(0L, reopen.truncatedBytes(),
                            () -> failMsg(currentStep, label, "REOPEN unexpected truncatedBytes"));
                }

                if (currentStep == TOTAL_OPS / 2) {
                    store.compact();
                    assertEquals(oracle.size(), store.size(),
                            () -> failMsg(currentStep, label, "COMPACT size"));
                }

                if (currentStep % 5000 == 0) {
                    assertEquals(oracle.size(), store.size(),
                            () -> failMsg(currentStep, label, "size check"));
                }
            }

            // Kiểm tra tổng thể cuối cùng sau một lần REOPEN
            store.reopen();
            assertEquals(oracle.size(), store.size(), () -> failMsg(TOTAL_OPS, label, "final size"));
            assertEquals(
                    oracle.range("k:0000", "k:9999").items(),
                    store.range("k:0000", "k:9999").items(),
                    () -> failMsg(TOTAL_OPS, label, "final full range")
            );
        }
    }

    private static String randomKey(Random rnd) {
        int id = rnd.nextInt(KEY_SPACE);
        return String.format("k:%04d", id);
    }

    private static String failMsg(int step, String label, String detail) {
        return "Oracle mismatch [" + label + "] at step=" + step + " [seed=" + SEED + "]: " + detail;
    }
}
