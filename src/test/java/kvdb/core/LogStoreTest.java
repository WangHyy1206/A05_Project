package kvdb.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit test cho LogStore: ca mẫu bắt buộc, kịch bản catalog, stats,
 * delete không tồn tại, invalid range, và crash recovery (cắt đuôi hỏng).
 */
class LogStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void mandatorySampleCase() throws IOException {
        Path log = tempDir.resolve("sample.log");
        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            store.put("a", "7");
            store.put("b", "3");
            store.put("a", "9");
            assertTrue(store.delete("b"));

            LogStore.ReopenResult reopen = store.reopen();
            assertEquals(4, reopen.replayedRecords());
            assertEquals(1, reopen.liveKeys());
            assertEquals(0, reopen.truncatedBytes());

            LogStore.RangeResult range = store.range("a", "z");
            assertFalse(range.invalidRange());
            assertEquals(List.of(new LogStore.KeyValue("a", "9")), range.items());

            LogStore.GetResult getB = store.get("b");
            assertFalse(getB.found());
            assertNull(getB.value());
        }
    }

    @Test
    void catalogDemoScenario() throws IOException {
        Path log = tempDir.resolve("catalog.log");
        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            store.put("item:01", "Laptop:10");
            store.put("item:02", "Mouse:50");
            store.put("item:10", "Keyboard:20");

            store.put("item:02", "Mouse:45"); // sửa
            assertTrue(store.delete("item:01")); // xóa

            LogStore.RangeResult before = store.range("item:02", "item:10");
            assertEquals(List.of(
                    new LogStore.KeyValue("item:02", "Mouse:45"),
                    new LogStore.KeyValue("item:10", "Keyboard:20")
            ), before.items());

            store.reopen();

            LogStore.GetResult g1 = store.get("item:01");
            assertFalse(g1.found());
            assertEquals("Mouse:45", store.get("item:02").value());
            assertEquals(before.items(), store.range("item:02", "item:10").items());
        }
    }

    @Test
    void repeatedUpdateAndDeleteNeverResurrectsOldValue() throws IOException {
        Path log = tempDir.resolve("resurrect.log");
        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            store.put("k", "v1");
            store.put("k", "v2");
            assertTrue(store.delete("k"));
            assertFalse(store.delete("k")); // xóa lần 2 không ghi tombstone

            long sizeAfterDelete = store.fileSizeBytes();
            assertFalse(store.delete("nonexistent"));
            assertEquals(sizeAfterDelete, store.fileSizeBytes(), "DELETE non-existent must not append");

            store.reopen();
            assertFalse(store.get("k").found());

            store.put("k", "v3");
            store.reopen();
            assertEquals("v3", store.get("k").value());
        }
    }

    @Test
    void invalidRangeAndStatsTracking() throws IOException {
        Path log = tempDir.resolve("stats.log");
        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            store.put("k1", "v1");
            store.put("k1", "v1_updated");
            store.put("k2", "v2");
            store.put("k3", "v3");

            // Invalid range: low > high
            LogStore.RangeResult invalid = store.range("z", "a");
            assertTrue(invalid.invalidRange());
            assertTrue(invalid.items().isEmpty());

            // GET chỉ 1 diskRead trong khi totalLogRecords = 4
            LogStore.GetResult getRes = store.get("k2");
            assertTrue(getRes.found());
            assertEquals(1, getRes.stats().diskReads());
            assertEquals(4, getRes.stats().totalLogRecords());

            // RANGE [k1, k2] chỉ 2 diskReads
            LogStore.RangeResult rangeRes = store.range("k1", "k2");
            assertFalse(rangeRes.invalidRange());
            assertEquals(2, rangeRes.stats().diskReads());
            assertEquals(4, rangeRes.stats().totalLogRecords());
        }
    }

    @Test
    void crashRecoveryTruncatesPartialRecordAndCorruptedTail() throws IOException {
        Path log = tempDir.resolve("crash.log");
        long validSize;
        try (LogStore store = new LogStore(log, TreeMapIndex::new, LogStore.FsyncMode.EVERY_WRITE, 1)) {
            store.put("k1", "committed-1");
            store.put("k2", "committed-2");
            validSize = store.fileSizeBytes();
            store.put("k3", "will-be-corrupted");
        }

        // Case 1: Cắt cụt record cuối (mô phỏng mất điện khi đang ghi dở)
        long fullSize = Files.size(log);
        long cutSize = validSize + (fullSize - validSize) / 2;
        try (RandomAccessFile raf = new RandomAccessFile(log.toFile(), "rw")) {
            raf.setLength(cutSize);
        }

        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            assertEquals(2, store.size());
            assertEquals(cutSize - validSize, store.lastTruncatedBytes());
            assertEquals(validSize, store.fileSizeBytes());
            assertEquals("committed-1", store.get("k1").value());
            assertEquals("committed-2", store.get("k2").value());
            assertFalse(store.get("k3").found());

            // Ghi tiếp sau khi cắt đuôi phải hoạt động bình thường
            store.put("k4", "after-recovery");
            store.reopen();
            assertEquals("after-recovery", store.get("k4").value());
        }

        // Case 2: Ghi rác vào cuối file và lật bit
        long beforeGarbage = Files.size(log);
        try (RandomAccessFile raf = new RandomAccessFile(log.toFile(), "rw")) {
            raf.seek(beforeGarbage);
            raf.write(new byte[]{0x12, 0x34, 0x56, 0x78, (byte) 0xFF});
        }
        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            assertEquals(5, store.lastTruncatedBytes());
            assertEquals(beforeGarbage, store.fileSizeBytes());
            assertEquals("after-recovery", store.get("k4").value());
        }
    }

    @Test
    void crashRecoveryBitFlipInLastRecord() throws IOException {
        Path log = tempDir.resolve("bitflip.log");
        long validSize;
        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            store.put("a", "1");
            validSize = store.fileSizeBytes();
            store.put("b", "2");
        }

        // Lật 1 bit ở byte cuối cùng của record "b"
        long fileSize = Files.size(log);
        try (RandomAccessFile raf = new RandomAccessFile(log.toFile(), "rw")) {
            raf.seek(fileSize - 1);
            int b = raf.read();
            raf.seek(fileSize - 1);
            raf.write(b ^ 0x01);
        }

        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            assertEquals(1, store.size());
            assertEquals(fileSize - validSize, store.lastTruncatedBytes());
            assertEquals("1", store.get("a").value());
            assertFalse(store.get("b").found());
        }
    }

    @Test
    void compactionPreservesLiveValuesAndRebuildsLog() throws IOException {
        Path log = tempDir.resolve("compact.log");
        long sizeBeforeCompaction;
        try (LogStore store = new LogStore(log, TreeMapIndex::new, LogStore.FsyncMode.EVERY_WRITE, 1)) {
            store.put("b", "old");
            store.put("a", "first");
            store.put("b", "latest");
            assertTrue(store.delete("a"));
            store.put("a", "restored");
            sizeBeforeCompaction = store.fileSizeBytes();

            store.compact();

            assertEquals(2, store.size());
            assertEquals(2, store.totalLogRecords());
            assertTrue(store.fileSizeBytes() < sizeBeforeCompaction);
            assertEquals("restored", store.get("a").value());
            assertEquals("latest", store.get("b").value());
            assertEquals(List.of(
                    new LogStore.KeyValue("a", "restored"),
                    new LogStore.KeyValue("b", "latest")
            ), store.range("a", "z").items());
            assertEquals(0, store.reopen().truncatedBytes());
            assertEquals("latest", store.get("b").value());
        }
        assertFalse(Files.exists(Path.of(log + ".compact")));
    }

    @Test
    void openingStoreRemovesStaleCompactionFile() throws IOException {
        Path log = tempDir.resolve("stale-compact.log");
        Path staleCompact = Path.of(log + ".compact");
        Files.writeString(staleCompact, "incomplete compaction");

        try (LogStore ignored = new LogStore(log, TreeMapIndex::new)) {
            assertFalse(Files.exists(staleCompact));
        }
    }

    @Test
    void compactionOfEmptyStoreKeepsValidHeader() throws IOException {
        Path log = tempDir.resolve("empty-compact.log");
        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            store.compact();
            assertEquals(RecordCodec.FILE_HEADER_SIZE, store.fileSizeBytes());
            assertEquals(0, store.totalLogRecords());
            assertEquals(0, store.reopen().liveKeys());
        }
    }

    @Test
    void p0FunctionalScenarioAndOrderedKeys() throws IOException {
        Path log = tempDir.resolve("p0-functional.log");
        try (LogStore store = new LogStore(log, BPlusTreeIndex::new)) {
            store.put("a", "7");
            store.put("b", "8");
            assertEquals("7", store.get("a").value());
            store.put("a", "9");
            assertEquals("9", store.get("a").value());
            assertTrue(store.delete("a"));
            assertFalse(store.get("a").found());
            assertFalse(store.delete("a"));
            assertFalse(store.get("nonexistent").found());

            // Range rỗng và range có giới hạn
            assertTrue(store.range("m", "z").items().isEmpty());
            assertEquals(List.of(new LogStore.KeyValue("b", "8")), store.range("b", "b").items());

            store.put("item:10", "10");
            store.put("item:01", "1");
            store.put("item:02", "2");
            assertEquals(List.of(
                    new LogStore.KeyValue("item:01", "1"),
                    new LogStore.KeyValue("item:02", "2"),
                    new LogStore.KeyValue("item:10", "10")
            ), store.range("item:01", "item:99").items());

            assertEquals(2, store.range("item:01", "item:99", 2).items().size());
            assertTrue(store.range("item:01", "item:99", 0).items().isEmpty());
            assertThrows(IllegalArgumentException.class, () -> store.range("a", "z", -1));

            store.compact();
            store.reopen();
            assertFalse(store.get("a").found());
            assertEquals("8", store.get("b").value());
            assertEquals(3, store.range("item:01", "item:99").items().size());
        }
    }

    @Test
    void compactionExampleFromP0Spec() throws IOException {
        Path log = tempDir.resolve("compact-example.log");
        try (LogStore store = new LogStore(log, SkipListIndex::new)) {
            store.put("A", "10");
            store.put("B", "20");
            store.put("A", "30");
            assertTrue(store.delete("B"));
            store.put("C", "40");

            store.compact();
            assertEquals(2, store.size());
            assertEquals(2, store.totalLogRecords());
            assertEquals("30", store.get("A").value());
            assertFalse(store.get("B").found());
            assertEquals("40", store.get("C").value());
        }
    }

    @Test
    void compactionPreservesHighUnicodeKeysRegressionAud01() throws IOException {
        Path log = tempDir.resolve("unicode-compact.log");
        try (LogStore store = new LogStore(log, BPlusTreeIndex::new)) {
            store.put("normal", "v1");
            store.put("\uFFFFx", "high-bmp-suffix");
            store.put("\uFFFF\uFFFF", "max-bmp");
            store.put("\uD83D\uDE00", "emoji-surrogate");

            store.compact();
            store.reopen();

            assertEquals(4, store.size());
            assertEquals("v1", store.get("normal").value());
            assertEquals("high-bmp-suffix", store.get("\uFFFFx").value());
            assertEquals("max-bmp", store.get("\uFFFF\uFFFF").value());
            assertEquals("emoji-surrogate", store.get("\uD83D\uDE00").value());
        }
    }

    @Test
    void indexSwitchingAndValidationConsistency() throws IOException {
        Path log = tempDir.resolve("switch-index.log");
        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            assertThrows(IllegalArgumentException.class, () -> store.get(null));
            assertThrows(IllegalArgumentException.class, () -> store.get(""));
            assertThrows(IllegalArgumentException.class, () -> store.delete(""));

            store.put("k1", "v1");
            store.put("k2", "v2");
            store.put("k3", "v3");
            long fileSize = store.fileSizeBytes();

            // Chuyển TreeMap -> SkipList -> B+ Tree trên cùng file log
            store.reopenWithIndex(SkipListIndex::new);
            assertEquals(fileSize, store.fileSizeBytes());
            assertEquals("v2", store.get("k2").value());
            assertTrue(store.get("k2").stats().indexEntriesVisited() >= 1);

            store.reopenWithIndex(BPlusTreeIndex::new);
            assertEquals(fileSize, store.fileSizeBytes());
            assertEquals(3, store.size());
            assertEquals("v3", store.get("k3").value());
            assertTrue(store.range("k1", "k3").stats().indexEntriesVisited() >= 3);
        }
    }

    @Test
    void corruptHeaderOnReopenClosesCleanlyWithoutHalfOpenState() throws IOException {
        Path log = tempDir.resolve("bad-header.log");
        try (LogStore store = new LogStore(log, TreeMapIndex::new)) {
            store.put("k1", "v1");
        }

        // Ghi đè header thành magic rác
        try (RandomAccessFile raf = new RandomAccessFile(log.toFile(), "rw")) {
            raf.seek(0);
            raf.write(new byte[]{'B', 'A', 'D', '!'});
        }

        assertThrows(IOException.class, () -> new LogStore(log, TreeMapIndex::new));

        // Cũng kiểm tra file ngắn < 8 bytes
        Path shortLog = tempDir.resolve("short-header.log");
        Files.write(shortLog, new byte[]{'K', 'V', 'D'});
        assertThrows(IOException.class, () -> new LogStore(shortLog, TreeMapIndex::new));
    }
}
