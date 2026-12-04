# tests/p0/P0_TEST_SUITE.md — Danh mục Bộ Kiểm thử Tự động P0 (JUnit 5)

Toàn bộ source test chạy trên Maven Surefire 3.2.5 / JUnit Jupiter 5.10.2 nằm tại `src/test/java/`:

| Nhóm kiểm thử | Class | Số test | Nội dung kiểm chứng |
|---|---|---|---|
| **Codec & Binary Format** | `src/test/java/kvdb/core/RecordCodecTest.java` | 7 | Header 8B, PUT/DELETE encoding, value rỗng, UTF-8 tiếng Việt, lật 1 bit ở mọi vị trí byte, buffer cắt cụt, giới hạn 64KB/16MB |
| **Skip List & Invariants** | `src/test/java/kvdb/core/SkipListIndexTest.java` | 5 | CRUD, upsert, range đóng hai đầu, thứ tự lexicographic, `forEach`/`clear`/`visitedOut`, `checkInvariants()`, 50.000 ops ngẫu nhiên vs `TreeMapIndex` (`seed=20261128`) |
| **B+ Tree (Split, Borrow, Merge) & Invariants** | `src/test/java/kvdb/core/BPlusTreeIndexTest.java` | 10 | CRUD `order=3,4`, split xuôi/ngược, range qua nhiều lá, xóa + borrow trái/phải + merge lá/nút trong + co chiều cao gốc, `forEach`/`clear`/`visitedOut`, `checkInvariants()` (gồm `keyCount >= order/2`), 50.000 ops ngẫu nhiên vs `TreeMapIndex` (`seed=20261128`) |
| **Append-Only Log, Functional & Compaction** | `src/test/java/kvdb/core/LogStoreTest.java` | 14 | Ca mẫu `PUT(a,7)..RANGE(a,z)`, kịch bản `item:01,02,10`, chống sống lại giá trị cũ, `Stats`, crash tail recovery, functional P0 `PUT(a,7)->8->9->DEL(a)`, compaction `A=30, C=40`, Unicode biên `"\uFFFFx"`, chuyển đổi 3 index `reopenWithIndex`, đóng sạch khi header lỗi |
| **Crash Recovery (4 kịch bản P0.4)** | `src/test/java/kvdb/core/CrashRecoveryTest.java` | 5 | Test 1 Normal Restart; Test 2 Truncated Record (cắt giữa header & payload); Test 3 Corrupted Checksum; Test 4 Crash tại cả 5 giai đoạn compaction + giả lập raw kill-9 |
| **Oracle 100.000 thao tác hỗn hợp** | `src/test/java/kvdb/oracle/OracleTest.java` | 3 | 100.000 thao tác hỗn hợp (PUT/DELETE/GET/RANGE/REOPEN + COMPACT giữa chừng) so sánh từng bước với `ReferenceStore` (`seed=20261128`) cho cả **TreeMap**, **SkipList**, **BPlusTree** |
| **Smoke & Bench Sanity** | `SmokeTest.java`, `WorkloadTest.java`, `BenchmarkTest.java` | 5 | Entry, TreeMapIndex, Workload determinism, Benchmark runner |
| **Tổng cộng** | **9 test classes** | **49** | **49/49 PASS (`0 failures, 0 errors, 0 skipped`)** |

Xem log chạy thực tế và báo cáo Surefire tại `evidence/p0/`.
