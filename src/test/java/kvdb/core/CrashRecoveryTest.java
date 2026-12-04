package kvdb.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Bộ kiểm thử Crash Recovery (P0.4):
 * - Test 1: Normal Restart
 * - Test 2: Truncated Record
 * - Test 3: Corrupted Checksum
 * - Test 4: Crash During Compaction (đầy đủ 5 thời điểm)
 */
class CrashRecoveryTest {

    @TempDir
    Path tempDir;

    @Test
    void test1NormalRestartPreservesCommittedState() throws IOException {
        Path log = tempDir.resolve("normal-restart.log");
        try (LogStore store = new LogStore(log, BPlusTreeIndex::new, LogStore.FsyncMode.EVERY_WRITE, 1)) {
            for (int i = 0; i < 50; i++) {
                store.put(String.format("k:%02d", i), "val-" + i);
            }
            store.put("k:10", "updated-10");
            assertTrue(store.delete("k:05"));
        }

        // Khởi động lại bằng một instance LogStore mới (với SkipListIndex để kiểm tra độc lập)
        try (LogStore reopened = new LogStore(log, SkipListIndex::new)) {
            assertEquals(49, reopened.size());
            assertEquals(0, reopened.lastTruncatedBytes());
            assertEquals("updated-10", reopened.get("k:10").value());
            assertFalse(reopened.get("k:05").found());
            assertEquals("val-49", reopened.get("k:49").value());
        }
    }

    @Test
    void test2TruncatedRecordDiscardsPartialTail() throws IOException {
        Path log = tempDir.resolve("truncated-record.log");
        long committedEnd;
        try (LogStore store = new LogStore(log, TreeMapIndex::new, LogStore.FsyncMode.EVERY_WRITE, 1)) {
            store.put("k1", "alpha");
            store.put("k2", "beta");
            committedEnd = store.fileSizeBytes();
            store.put("k3", "gamma-uncommitted-crash");
        }

        long fullLen = Files.size(log);
        long cutAtHeader = committedEnd + 5; // Cắt ngay giữa 13-byte record header
        try (RandomAccessFile raf = new RandomAccessFile(log.toFile(), "rw")) {
            raf.setLength(cutAtHeader);
        }

        try (LogStore recovered = new LogStore(log, BPlusTreeIndex::new)) {
            assertEquals(2, recovered.size());
            assertEquals(5, recovered.lastTruncatedBytes());
            assertEquals(committedEnd, recovered.fileSizeBytes());
            assertEquals("alpha", recovered.get("k1").value());
            assertEquals("beta", recovered.get("k2").value());
            assertFalse(recovered.get("k3").found());
        }

        // Cũng kiểm tra cắt giữa phần payload
        try (LogStore store = new LogStore(log, TreeMapIndex::new, LogStore.FsyncMode.EVERY_WRITE, 1)) {
            store.put("k4", "delta-payload-cut");
        }
        long afterK4 = Files.size(log);
        long cutAtPayload = afterK4 - 4;
        try (RandomAccessFile raf = new RandomAccessFile(log.toFile(), "rw")) {
            raf.setLength(cutAtPayload);
        }

        try (LogStore recovered = new LogStore(log, BPlusTreeIndex::new)) {
            assertEquals(2, recovered.size());
            assertFalse(recovered.get("k4").found());
            assertTrue(recovered.lastTruncatedBytes() > 0);
            assertEquals(committedEnd, recovered.fileSizeBytes());
        }
        assertTrue(fullLen > committedEnd);
    }

    @Test
    void test3CorruptedChecksumTruncatesAtFirstBadRecord() throws IOException {
        Path log = tempDir.resolve("corrupt-checksum.log");
        long validEnd;
        try (LogStore store = new LogStore(log, TreeMapIndex::new, LogStore.FsyncMode.EVERY_WRITE, 1)) {
            store.put("a", "100");
            store.put("b", "200");
            validEnd = store.fileSizeBytes();
            store.put("c", "300");
            store.put("d", "400");
        }

        // Làm hỏng 1 byte trong record thứ 3 ("c") -> mọi record từ "c" trở đi bị cắt theo SPEC
        long fileSize = Files.size(log);
        try (RandomAccessFile raf = new RandomAccessFile(log.toFile(), "rw")) {
            raf.seek(validEnd + 6);
            int orig = raf.read();
            raf.seek(validEnd + 6);
            raf.write(orig ^ 0xFF);
        }

        try (LogStore recovered = new LogStore(log, SkipListIndex::new)) {
            assertEquals(2, recovered.size());
            assertEquals(fileSize - validEnd, recovered.lastTruncatedBytes());
            assertEquals("100", recovered.get("a").value());
            assertEquals("200", recovered.get("b").value());
            assertFalse(recovered.get("c").found());
            assertFalse(recovered.get("d").found());
        }
    }

    @Test
    void test4CrashDuringCompactionAllFiveStages() throws IOException {
        // Mô phỏng crash qua StageListener ở cả 5 giai đoạn + mô phỏng raw residue khi JVM kill-9
        for (Compactor.Stage crashStage : Compactor.Stage.values()) {
            Path log = tempDir.resolve("compact-crash-" + crashStage.name() + ".log");
            try (LogStore store = new LogStore(log, BPlusTreeIndex::new, LogStore.FsyncMode.EVERY_WRITE, 1)) {
                store.put("a", "1");
                store.put("b", "2");
                store.put("a", "3");
                assertTrue(store.delete("b"));
                store.put("c", "4");

                IOException thrown = assertThrows(IOException.class, () ->
                        store.compact(stage -> {
                            if (stage == crashStage) {
                                throw new IOException("Simulated crash at " + stage);
                            }
                        }));
                assertTrue(thrown.getMessage().contains(crashStage.name()));
            }

            // Mở lại bằng LogStore mới để xác minh trạng thái logic luôn nhất quán
            try (LogStore recovered = new LogStore(log, BPlusTreeIndex::new)) {
                assertEquals(2, recovered.size(), "Stage " + crashStage);
                assertEquals("3", recovered.get("a").value());
                assertFalse(recovered.get("b").found());
                assertEquals("4", recovered.get("c").value());
                assertFalse(Files.exists(Compactor.compactTempPath(log)));
                assertFalse(Files.exists(Compactor.compactReadyPath(log)));
            }
        }
    }

    @Test
    void test4RawPostCrashResidueRecoveryWithoutFinallyCleanup() throws IOException {
        // Giả lập kill -9 để lại file rác trực tiếp trên đĩa (không qua khối finally của Java)
        // Case A: Crash giữa lúc ghi .compact (chưa có .compact.ready) -> giữ nguyên log cũ
        Path logA = tempDir.resolve("kill9-during-temp.log");
        try (LogStore store = new LogStore(logA, TreeMapIndex::new)) {
            store.put("k1", "old-1");
            store.put("k1", "new-1");
        }
        Files.write(Compactor.compactTempPath(logA), new byte[]{'K', 'V', 'D', 'B', 0, 0, 0, 1, 9, 9});
        try (LogStore recovered = new LogStore(logA, TreeMapIndex::new)) {
            assertEquals("new-1", recovered.get("k1").value());
            assertFalse(Files.exists(Compactor.compactTempPath(logA)));
        }

        // Case B: Crash sau khi ghi .compact.ready nhưng trước ATOMIC_MOVE -> hoàn tất chuyển sang log mới
        Path logB = tempDir.resolve("kill9-after-manifest.log");
        try (LogStore store = new LogStore(logB, TreeMapIndex::new)) {
            store.put("a", "v1");
            store.put("a", "v2");
            store.put("b", "v3");
        }
        Compactor.compact(logB, List.of(
                new LogStore.KeyValue("a", "v2"),
                new LogStore.KeyValue("b", "v3")
        ), stage -> {
            if (stage == Compactor.Stage.AFTER_MANIFEST_BEFORE_REPLACE) {
                // Giữ lại cả .compact và .compact.ready trên đĩa
                assertTrue(Files.exists(Compactor.compactTempPath(logB)));
                assertTrue(Files.exists(Compactor.compactReadyPath(logB)));
            }
        });
        // Tạo lại kịch bản .compact + .compact.ready đồng thời tồn tại
        Compactor.compact(logB, List.of(new LogStore.KeyValue("a", "v2"), new LogStore.KeyValue("b", "v3")));
        Files.copy(logB, Compactor.compactTempPath(logB), StandardCopyOption.REPLACE_EXISTING);
        Files.write(Compactor.compactReadyPath(logB), new byte[]{'K', 'V', 'D', 'R', 0, 0, 0, 2});
        try (LogStore recovered = new LogStore(logB, BPlusTreeIndex::new)) {
            assertEquals(2, recovered.size());
            assertEquals("v2", recovered.get("a").value());
            assertEquals("v3", recovered.get("b").value());
            assertFalse(Files.exists(Compactor.compactTempPath(logB)));
            assertFalse(Files.exists(Compactor.compactReadyPath(logB)));
        }

        // Case C: Crash sau ATOMIC_MOVE nhưng trước khi xóa .compact.ready -> giữ log mới, xóa .compact.ready
        Files.write(Compactor.compactReadyPath(logB), new byte[]{'K', 'V', 'D', 'R', 0, 0, 0, 2});
        try (LogStore recovered = new LogStore(logB, BPlusTreeIndex::new)) {
            assertEquals(2, recovered.size());
            assertEquals("v2", recovered.get("a").value());
            assertFalse(Files.exists(Compactor.compactReadyPath(logB)));
        }
    }
}
