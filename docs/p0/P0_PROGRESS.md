# P0_PROGRESS.md — Theo dõi Tiến độ & Bằng chứng Nghiệm thu P0

**Ngày cập nhật:** 2026-12-02  
**Lệnh xác minh tổng thể:** `$env:JAVA_HOME = "C:\Program Files\Java\jdk-25.0.3"; .\mvnw.cmd -o clean package`  
**Kết quả xác minh:** **BUILD SUCCESS** — `Tests run: 49, Failures: 0, Errors: 0, Skipped: 0`, đóng gói thành công `target\mini-kvdb-1.0-SNAPSHOT.jar` (biên dịch `--release 17`).

---

## 1. Bảng theo dõi từng nhiệm vụ P0

| Hạng mục | Trạng thái | File / Module liên quan | Nội dung đã triển khai | Test đã chạy & Kết quả thực tế | Vấn đề còn tồn tại |
|---|---|---|---|---|---|
| **P0.0 Audit workspace** | `VERIFIED` | `P0_AUDIT.md`, `docs/p0/P0_AUDIT.md` | Quét toàn bộ repo, chạy baseline (36 tests), xác định 10 gap P0 (`AUD-01..03`, `AUD-07`, B+ tree merge/borrow, manifest compaction 2 pha, invariants, complexity). | Đọc toàn bộ mã nguồn + chạy `.\mvnw.cmd -o test` (36/36 pass trước nâng cấp). | Không. |
| **P0.1 Đặc tả kỹ thuật (`SPEC.md`)** | `VERIFIED` | `SPEC.md`, `docs/p0/SPEC.md`, `pom.xml` | Hoàn thiện đủ mục A–F (Key/Value UTF-8, Binary Format, Tombstone, Range inclusive/limit/invalid, Crash Recovery, Compaction 2 pha); đồng bộ `pom.xml` về `--release 17`. | `.\mvnw.cmd -o clean package` biên dịch `--release 17` thành công không cảnh báo. | Không. |
| **P0.2.A Codec** | `VERIFIED` | `src/main/java/kvdb/core/RecordCodec.java` | Header 8B `"KVDB"`+v1, record nhị phân CRC32 + type + keyLen + valLen + payload UTF-8, chặn OOM (`64KB`/`16MB`), xử lý EOF/buffer cụt an toàn. | `RecordCodecTest`: **7/7 PASS** (0.038s). | Không. |
| **P0.2.B Append-only LogStore** | `VERIFIED` | `src/main/java/kvdb/core/LogStore.java`, `Stats.java` | `PUT`, `GET`, `DELETE`, `RANGE` (cả `limit`), `REOPEN` buffered replay 64KB + cắt đuôi, `fsync` 3 chế độ, đóng sạch `raf` khi header lỗi, thống kê `indexEntriesVisited` thực. | `LogStoreTest`: **14/14 PASS** (0.351s). | Không. |
| **P0.2.C Baseline TreeMap** | `VERIFIED` | `src/main/java/kvdb/core/TreeMapIndex.java` | Bọc `java.util.TreeMap` qua `Index`, hỗ trợ `get(k, visited)`, `range(..., visited)`, `forEach`, `clear`, `size`. | `SmokeTest` (**2/2 PASS**) + `OracleTest` TreeMap (**1/1 PASS** 100k ops). | Không. |
| **P0.2.D Skip List tự cài** | `VERIFIED` | `src/main/java/kvdb/core/SkipListIndex.java` | Tự cài hoàn chỉnh đa tầng (`p=0.5`, `MAX_LEVEL=32`), search/insert/upsert/delete/range/forEach/clear, đếm `visited`, thêm `checkInvariants()`. | `SkipListIndexTest`: **5/5 PASS** (0.264s, gồm 50k ops + invariants) + `OracleTest` SkipList (**1/1 PASS** 100k ops). | Không. |
| **P0.2.E B+ Tree tự cài (Split + Borrow + Merge)** | `VERIFIED` | `src/main/java/kvdb/core/BPlusTreeIndex.java` | Nâng cấp từ lazy delete sang **delete đầy đủ với borrow trái/phải và merge** ở cả `LeafNode` và `InternalNode`, cập nhật separator, co chiều cao root, lá liên kết `next`, `checkInvariants()` kiểm tra occupancy `>= order/2`. | `BPlusTreeIndexTest`: **10/10 PASS** (0.323s, gồm xóa cạn `order=3,4` xuôi/ngược + 50k ops + invariants mỗi 500 bước) + `OracleTest` BPlusTree (**1/1 PASS** 100k ops). | Không. |
| **P0.2.F Index Abstraction & Switching** | `VERIFIED` | `Index.java`, `LogStore.reopenWithIndex(...)` | Giao diện chung `get/put/remove/delete/range/forEach/clear/size`, chuyển đổi runtime TreeMap <-> SkipList <-> B+ Tree không làm sai lệch log đĩa. | `LogStoreTest.indexSwitchingAndValidationConsistency` **PASS**. | Không. |
| **P0.3 Compaction (2 pha + sửa mất Unicode)** | `VERIFIED` | `Compactor.java`, `LogStore.compact(...)` | Sửa `AUD-01` (dùng `index.forEach`), ghi `.compact` + `fsync` + `.compact.ready` + `ATOMIC_MOVE` + xóa `.compact.ready`, phục hồi tự động khi mở lại. | `LogStoreTest` (compact sample, empty, `"\uFFFFx"` Unicode) + `CrashRecoveryTest` Test 4 **PASS**. | Không. |
| **P0.4 Crash Recovery** | `VERIFIED` | `CrashRecoveryTest.java`, `LogStore.java`, `Compactor.java` | Đủ 4 bài kiểm thử: Normal Restart, Truncated Record (header & payload), Corrupted Checksum, và Crash During Compaction tại đủ 5 giai đoạn + giả lập kill-9. | `CrashRecoveryTest`: **5/5 PASS** (0.408s), log tại `evidence/p0/crash-recovery.log`. | Không. |
| **P0.5 Automated & 100k Oracle Testing** | `VERIFIED` | `OracleTest.java` + toàn bộ `src/test/java/` | 3 × 100.000 thao tác hỗn hợp (`SEED=20261128`, kiểm từng thao tác + compact giữa chừng + final range) so với `ReferenceStore` cho cả TreeMap, SkipList, B+ Tree. | `OracleTest`: **3/3 PASS** (83.94s); toàn suite **49/49 PASS** (0 failures, 0 errors, 0 skipped). | Không. |
| **P0.6 Độ phức tạp & Hồ sơ bằng chứng** | `VERIFIED` | `P0_COMPLEXITY.md`, `docs/p0/`, `tests/p0/`, `evidence/p0/` | Phân tích đầy đủ Best/Avg/Worst Time & Space tách bạch Index RAM vs Disk I/O, kèm báo cáo Surefire & log chạy thực tế. | Đã lưu toàn bộ log và báo cáo XML/TXT Surefire trong `evidence/p0/`. | Không. |

---

## 2. Checklist Điều kiện Nghiệm thu P0 (Mục 10)

- [x] `SPEC.md` đầy đủ và khớp implementation.
- [x] Codec hoạt động chính xác (`RecordCodecTest`: 7/7 PASS).
- [x] Append-only Log hoạt động chính xác (`LogStoreTest`: 14/14 PASS).
- [x] TreeMap baseline index hoạt động.
- [x] Skip List tự triển khai hoạt động (`SkipListIndexTest`: 5/5 PASS).
- [x] B+ Tree tự triển khai hoạt động với split + borrow + merge (`BPlusTreeIndexTest`: 10/10 PASS).
- [x] Có thể chuyển đổi giữa ba loại index (`reopenWithIndex` + factory).
- [x] PUT, GET, DELETE, RANGE hoạt động chính xác.
- [x] Tombstone hoạt động chính xác (không làm giá trị cũ sống lại, bị loại khi compact).
- [x] Compaction giữ đúng trạng thái logic (kể cả Unicode biên `"\uFFFFx"`).
- [x] Compaction thực hiện an toàn theo crash recovery contract 2 pha.
- [x] Normal restart khôi phục đúng dữ liệu (`CrashRecoveryTest` Test 1 PASS).
- [x] Truncated record được phát hiện và xử lý đúng (`CrashRecoveryTest` Test 2 PASS).
- [x] Corrupted checksum được phát hiện và xử lý đúng (`CrashRecoveryTest` Test 3 PASS).
- [x] Crash trong quá trình compaction được kiểm thử đủ 5 giai đoạn + kill-9 (`CrashRecoveryTest` Test 4 PASS).
- [x] Unit tests đạt yêu cầu.
- [x] Functional tests đạt yêu cầu.
- [x] Randomized testing tối thiểu 100.000 thao tác đạt yêu cầu cho cả 3 index (`OracleTest`: 3/3 PASS).
- [x] Oracle comparison không có sai lệch.
- [x] Invariant tests cho Skip List và B+ Tree đạt yêu cầu.
- [x] `P0_COMPLEXITY.md` hoàn chỉnh.
- [x] Có bằng chứng kiểm thử thực tế tại `evidence/p0/`.
