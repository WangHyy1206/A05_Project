# P0_AUDIT.md — Kiểm toán hiện trạng phần lõi P0

**Ngày kiểm toán:** 2026-12-02  
**Phạm vi:** Toàn bộ workspace `A05_Project` (`pom.xml`, `SPEC.md`, `Require.md`, `PROJECT_AUDIT_REPORT.md`, `RUNNABILITY_REPORT.md`, 13 tệp nguồn chính trong `src/main/java` và 8 tệp kiểm thử trong `src/test/java`).

---

## 1. Kiến trúc hiện tại

Hệ thống là **Persistent Mini Key-Value Database** đơn luồng (`synchronized`) bằng Java, gồm hai tầng tách biệt:
- **Đĩa (Source of Truth):** File nhật ký nhị phân chỉ ghi nối tiếp (`data.log`) gồm Header 8 byte + chuỗi Record có `CRC32`, `type` (`PUT`/`DELETE`), `keyLen`, `valLen`, `key` (UTF-8), `value` (UTF-8).
- **RAM (Derived Data):** In-memory ordered `Index` ánh xạ `key -> Entry(offset, length)` qua 3 cài đặt thay thế được: `TreeMapIndex` (baseline/oracle), `SkipListIndex` (tự cài), `BPlusTreeIndex` (tự cài).

Quy tắc gói: `kvdb.core` hoàn toàn độc lập với `kvdb.gui`.

---

## 2. Các module hiện có

| Package | Tệp | Vai trò |
|---|---|---|
| `kvdb.core` | `Entry.java` | Record `(long offset, int length)` |
| `kvdb.core` | `Index.java` | Interface ordered index (`get`, `put`, `remove`, `range`, `size`) |
| `kvdb.core` | `TreeMapIndex.java` | Baseline dùng `java.util.TreeMap` |
| `kvdb.core` | `SkipListIndex.java` | Skip List tự cài (level xác suất `p=0.5`, `MAX_LEVEL=32`) |
| `kvdb.core` | `BPlusTreeIndex.java` | B+ tree tự cài (`order=64`, split lá + nút trong, lá liên kết, **đang dùng lazy delete**) |
| `kvdb.core` | `RecordCodec.java` | Encode/decode header 8B + record CRC32 + kiểm tra giới hạn 64KB/16MB |
| `kvdb.core` | `Stats.java` | Thống kê `indexEntriesVisited`, `diskReads`, `bytesRead`, `totalLogRecords` |
| `kvdb.core` | `LogStore.java` | `PUT`, `GET`, `DELETE`, `RANGE`, `REOPEN` (buffered replay + cắt đuôi), `compact()`, `fsync` 3 chế độ |
| `kvdb.core` | `Compactor.java` | Viết file `.compact`, `force(true)`, `ATOMIC_MOVE` |
| `kvdb.oracle` | `ReferenceStore.java` | Oracle `TreeMap<String, String>` độc lập |
| `kvdb.bench` | `Workload.java`, `Benchmark.java` | Sinh workload & benchmark cơ bản (thuộc P1/thực nghiệm) |
| `kvdb.gui` | `MainWindow.java` | Swing GUI cơ bản (thuộc P1) |

---

## 3. Những chức năng ĐÃ hoàn thành (Baseline kiểm thử pass 36/36 trước nâng cấp P0)

- **Codec nhị phân (`RecordCodec`):** Header `"KVDB"` + version `1`, record có `CRC32`, `TYPE_PUT`/`TYPE_DELETE`, tombstone `valLen = 0`, UTF-8, chặn OOM với `MAX_KEY_BYTES = 64KB` & `MAX_VAL_BYTES = 16MB`.
- **Append-only Log (`LogStore`):** `PUT` (ghi log trước, cập nhật index sau), `DELETE` (tombstone nếu tồn tại, không ghi nếu không có), `GET` (1 seek + verify CRC), `RANGE` đóng hai đầu + cờ `invalidRange`, `REOPEN` (buffered replay + cắt đuôi hỏng), 3 chế độ `fsync`.
- **Baseline & Skip List:** `TreeMapIndex` và `SkipListIndex` hoạt động đúng qua test đơn vị và test 100.000 thao tác với `ReferenceStore`.
- **Oracle Testing bước đầu:** `OracleTest` chạy 100.000 thao tác cho cả 3 index với seed cố định.

---

## 4. Những chức năng CHƯA hoàn thành / Lỗi phát hiện cần xử lý trong P0

| Mã | Vấn đề phát hiện | Mức độ | Ảnh hưởng tới tiêu chí P0 |
|---|---|---|---|
| **P0-GAP-01** | `BPlusTreeIndex.remove()` đang dùng **lazy delete** (chỉ xóa ở lá, **chưa có borrow từ sibling và merge node** khi underfull, chưa co chiều cao gốc khi root internal chỉ còn 1 con). | **Cao** | Chưa đạt P0.2.E (yêu cầu mượn key từ sibling, gộp node, cập nhật separator, kiểm tra bất biến sau delete). |
| **P0-GAP-02** | `LogStore.compact()` thu thập toàn bộ key bằng `index.range("", "\uFFFF", ...)`. Khóa hợp lệ như `"\uFFFFx"` hoặc ký tự vượt `U+FFFF` bị bỏ sót và **mất dữ liệu sau compaction**. | **Nghiêm trọng** | Vi phạm P0.3 (compaction phải giữ toàn bộ phiên bản mới nhất của mọi key còn sống). |
| **P0-GAP-03** | `Index` thiếu `clear()` và `forEach(...)` theo yêu cầu P0.2.F (`put`, `get`, `delete/remove`, `range`, `clear`, `size`). | **Trung bình** | Chưa đủ contract tối thiểu của Index abstraction và là nguyên nhân gây P0-GAP-02. |
| **P0-GAP-04** | `Compactor` chưa có cơ chế manifest/metadata hai pha (`.compact.ready`) và chưa có test mô phỏng **5 thời điểm crash trong quá trình compaction** (P0.4 Test 4). | **Cao** | Chưa đạt P0.3 & P0.4 Test 4 (chỉ mới test xóa `.compact` thừa, chưa test crash sau khi ghi xong/cập nhật metadata/sau replace). |
| **P0-GAP-05** | `LogStore.openInternal()` gán `this.raf` trước khi verify header; nếu header hỏng và ném `IOException`, `raf` không được đóng an toàn, khiến `reopen()` lỗi để lại store ở trạng thái nửa vời. | **Trung bình** | Ảnh hưởng độ tin cậy crash recovery khi header hỏng. |
| **P0-GAP-06** | `Stats.indexEntriesVisited` chưa phản ánh số phần tử/nút thực sự duyệt qua trong index (`GET` luôn gán 1, `RANGE` gán bằng `entries.size()`). | **Trung bình** | Chưa chính xác khi phân tích thuật toán. |
| **P0-GAP-07** | `LogStore.get(null)` / `get("")` trả `NOT_FOUND` thay vì validate nhất quán như `put`/`delete`. | **Thấp** | Sai lệch quy tắc key hợp lệ trong `SPEC.md`. |
| **P0-GAP-08** | `SkipListIndex` chưa có hàm `checkInvariants()` kiểm tra thứ tự các level, tính bao hàm từ level cao xuống level 0, và không trùng key. | **Trung bình** | Chưa đạt P0.5.E (Invariant tests cho Skip List). |
| **P0-GAP-09** | `pom.xml` đặt `<maven.compiler.release>25</maven.compiler.release>` trong khi yêu cầu dự án là **JDK 17** (dù runtime máy chạy JDK 25). | **Trung bình** | Có thể lỗi `UnsupportedClassVersionError` nếu chạy trên JDK 17. |
| **P0-GAP-10** | Thiếu `P0_COMPLEXITY.md`, `P0_PROGRESS.md`, `CrashRecoveryTest` tách biệt đủ 4 kịch bản, các mục A–F đầy đủ trong `SPEC.md`, và thư mục lưu bằng chứng `docs/p0/`, `tests/p0/`, `evidence/p0/`. | **Cao** | Thiếu tài liệu và bằng chứng nghiệm thu P0. |

---

## 5. Kế hoạch triển khai P0 theo thứ tự phụ thuộc

1. **Giai đoạn 1 (`SPEC.md` & `pom.xml`):** Cập nhật `SPEC.md` đầy đủ mục A–F khớp tuyệt đối với implementation (kể cả compaction 2 pha với `.compact.ready` và `Index.clear/forEach`); chỉnh `pom.xml` về `--release 17`.
2. **Giai đoạn 2 (`Index`, `TreeMapIndex`, `SkipListIndex`):** Bổ sung `clear()`, `forEach(...)`, đếm `visited` thực tế trong `Index`; thêm `checkInvariants()` cho `SkipListIndex`.
3. **Giai đoạn 3 (`BPlusTreeIndex` hoàn chỉnh):** Cài đặt **borrow (redistribution) & merge** cho cả `LeafNode` và `InternalNode`, cập nhật separator, thu gọn root, và bổ sung kiểm tra bất biến occupancy (`keyCount >= order / 2`) vào `checkInvariants()`.
4. **Giai đoạn 4 (`Compactor` & `LogStore`):** Sửa lỗi `compact()` mất khóa Unicode biên bằng `index.forEach`; triển khai compaction 2 pha (`data.log.compact` + `data.log.compact.ready` + `ATOMIC_MOVE` + recovery khi mở lại); sửa đóng `raf` khi `openInternal()` lỗi và đồng nhất validation cho `get()`.
5. **Giai đoạn 5 (Kiểm thử P0 đầy đủ):** Bổ sung `CrashRecoveryTest` (đủ 4 test gồm 5 điểm crash khi compaction), mở rộng `SkipListIndexTest` & `BPlusTreeIndexTest` (stress insert/delete + invariants), kiểm tra `OracleTest` (100k ops mỗi index + in log kết quả).
6. **Giai đoạn 6 (Tổng hợp hồ sơ P0):** Chạy toàn bộ test suite, lưu log vào `evidence/p0/`, viết `P0_COMPLEXITY.md` và `P0_PROGRESS.md`, đối chiếu checklist nghiệm thu Mục 10.
