# P1_PROGRESS.md — Theo dõi Tiến độ & Bằng chứng Nghiệm thu P1 (GUI & Benchmark)

**Ngày cập nhật:** 2026-12-02  
**Lệnh build & test tổng thể (P0 + P1):** `$env:JAVA_HOME = "C:\Program Files\Java\jdk-25.0.3"; .\mvnw.cmd -o clean package "-Dkvdb.captureScreenshots=evidence\p1\screenshots"`  
**Kết quả xác minh:** **BUILD SUCCESS** — `Tests run: 52, Failures: 0, Errors: 0, Skipped: 0`, đóng gói thành công `target\mini-kvdb-1.0-SNAPSHOT.jar` (biên dịch `--release 17`).

---

## 1. Bảng theo dõi các hạng mục P1

| Hạng mục | Trạng thái | File đã tạo / chỉnh sửa | Kết quả kiểm thử & Bằng chứng thực tế | Vấn đề tồn tại |
|---|---|---|---|---|
| **P1.1 Swing GUI & Tách tầng Logic** | `VERIFIED` | `KvdbController.java`, `MainWindow.java`, `LogStore.java` | Tách logic nghiệp vụ vào `KvdbController`, dùng `SwingWorker` chạy I/O nền không treo EDT. Đủ Inventory Table (click dòng nạp sửa/xóa), PUT/GET/DELETE/RANGE, Index Switcher (TreeMap / Skip List / B+ Tree), REOPEN, COMPACT, Load Demo, Statistics Dashboard (8 chỉ số live), Operation History, validation đầu vào + cảnh báo `INVALID_RANGE`. `MainWindowTest` **2/2 PASS** + JAR launch chạy ổn định. | Không. |
| **P1.2 Benchmark đa quy mô (10k, 100k, 1M)** | `VERIFIED` | `BenchmarkSuite.java` | Warm-up JVM 5.000 keys/index; tách chuẩn bị dữ liệu khỏi vùng đo `System.nanoTime()`; chạy cùng workload & seed (`20261202`) ở 3 quy mô **10.000** (3 trials), **100.000** (3 trials), **1.000.000** (1 trial) cho cả **TreeMap**, **SkipList**, **B+Tree**. Đo PUT/GET/DELETE/RANGE (kèm p50/p95/p99), REOPEN, COMPACTION, Index RAM, Log size trước/sau compact. | Lưu ý: `BenchmarkSuite` dùng `FsyncMode.NONE` để đo thuần thuật toán/chỉ mục không bị thắt cổ chai bởi phần cứng `fsync`. |
| **P1.3 Xuất CSV & Sinh 7 biểu đồ PNG** | `VERIFIED` | `ChartGenerator.java`, `evidence/p1/benchmark/`, `evidence/p1/charts/` | Xuất `benchmark_results.csv`, `environment.txt`, `benchmark_console.log`; sinh **7 biểu đồ PNG** (1200×720) trực tiếp từ CSV thực nghiệm (`get_latency_by_scale.png`, `put_latency_by_scale.png`, `range_latency_by_scale.png`, `p50_p95_comparison.png`, `index_memory_usage.png`, `log_size_compaction.png`, `reopen_compaction_time.png`). | Không. |
| **P1.4 Kiểm thử tích hợp GUI & Regression P0** | `VERIFIED` | `MainWindowTest.java`, `BenchmarkSuiteTest.java`, `evidence/p1/screenshots/` | Toàn bộ 11 lớp test P0 + P1 chạy sau chỉnh sửa cuối cùng: **52/52 PASS**, 0 failures, 0 errors. Lưu 3 ảnh chụp màn hình GUI thật (`01_gui_bplustree_demo.png`, `02_gui_skiplist_range.png`, `03_gui_reopen_compact.png`). | Không. |

---

## 2. Tóm tắt số liệu Benchmark thực nghiệm (trích `benchmark_results.csv`)

Môi trường chạy: Windows 11 (amd64), 16 logical CPU cores, Java `25.0.3` (`-Xms512m -Xmx2g`), Seed `20261202`, Fsync `NONE`, Range window = `50` keys.

| Scale ($N$) | Index | PUT p50 / p95 (µs) | GET p50 / p95 (µs) | RANGE p50 / p95 (µs) | REOPEN (ms) | COMPACT (ms) | Index RAM | Log Before → After Compact |
|---|---|---|---|---|---|---|---|---|
| **10,000** | TreeMap | 7.50 / 10.40 | 6.20 / 8.00 | 291.10 / 392.00 | 25.4 | 62.9 | 0.61 MB (64.0 B/key) | 535,798 → 320,260 B |
| **10,000** | SkipList | 5.00 / 9.70 | 4.30 / 7.90 | 262.00 / 295.90 | 26.3 | 60.5 | 0.71 MB (74.7 B/key) | 535,798 → 320,260 B |
| **10,000** | **B+Tree** | **4.80 / 8.80** | **3.90 / 7.00** | **197.80 / 300.40** | **21.8** | **56.0** | **0.36 MB (37.7 B/key)** | 535,798 → 320,260 B |
| **100,000** | TreeMap | 5.90 / 11.40 | 7.00 / 13.60 | 253.10 / 442.90 | 166.1 | 677.1 | 6.11 MB (64.1 B/key) | 5,377,898 → 3,222,170 B |
| **100,000** | SkipList | 6.30 / 12.00 | 7.30 / 15.60 | 246.30 / 447.20 | 279.5 | 545.8 | 7.12 MB (74.7 B/key) | 5,377,898 → 3,222,170 B |
| **100,000** | **B+Tree** | **5.30 / 9.90** | **5.80 / 13.20** | **245.30 / 450.10** | **183.9** | **558.4** | **3.64 MB (38.2 B/key)** | 5,377,898 → 3,222,170 B |
| **1,000,000** | TreeMap | 6.80 / 12.90 | 8.10 / 20.20 | 333.60 / 629.30 | 2,078.9 | 9,372.4 | 61.10 MB (64.1 B/key) | 44,128,898 → 38,739,833 B |
| **1,000,000** | SkipList | 7.70 / 14.60 | 8.70 / 20.00 | 331.80 / 578.60 | 2,949.1 | 7,852.3 | 71.21 MB (74.7 B/key) | 44,128,898 → 38,739,833 B |
| **1,000,000** | **B+Tree** | **6.10 / 11.40** | **7.40 / 18.40** | **325.40 / 560.70** | **2,199.2** | **7,716.7** | **36.40 MB (38.2 B/key)** | 44,128,898 → 38,739,833 B |

---

## 3. Checklist Điều kiện Nghiệm thu P1 (Mục 7)

- [x] GUI chạy được thực tế (`MainWindow` via `java -jar` & `MainWindowTest`).
- [x] PUT, GET, DELETE, RANGE hoạt động trên GUI.
- [x] Chuyển đổi được giữa ba loại index (`TreeMap`, `Skip List`, `B+ Tree`).
- [x] REOPEN hoạt động chính xác.
- [x] COMPACTION hoạt động chính xác.
- [x] Dashboard hiển thị số liệu thực tế.
- [x] Operation History hoạt động.
- [x] Benchmark được thực hiện trên các quy mô dữ liệu yêu cầu (`10k`, `100k`, `1M`).
- [x] Có kết quả p50/p95 (và p99) cho GET và RANGE.
- [x] Có số liệu memory usage và disk usage.
- [x] Có CSV và 7 biểu đồ PNG benchmark.
- [x] Có 3 screenshot GUI thực tế.
- [x] Tất cả test P0 vẫn PASS (52/52 tests tổng P0+P1 PASS, 0 failures/errors).
