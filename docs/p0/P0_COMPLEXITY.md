# P0_COMPLEXITY.md — Phân tích Độ phức tạp Thời gian & Không gian (P0)

Tài liệu này phân tích độ phức tạp của phần lõi P0 dựa trên **cài đặt thực tế** trong `kvdb.core`, tách bạch rõ giữa **chi phí thao tác trên Index trong RAM** và **chi phí I/O trên Đĩa**.

Ký hiệu:
- $n$: số khóa còn sống (live keys) hiện có trong `Index`.
- $N$: tổng số bản ghi (record) trong file `data.log` (bao gồm cả phiên bản cũ và tombstone, luôn có $n \le N$).
- $k$: số khóa khớp trong khoảng truy vấn `RANGE(low, high)`.
- $m$: bậc tối đa của `BPlusTreeIndex` (`order = 64` mặc định, $m \ge 3$).
- $L$: kích thước byte của một record (`13 + |key| + |value|` bytes), và $S_{log}$ là tổng dung lượng file `data.log` trên đĩa.

---

## 1. Bảng so sánh 3 cấu trúc Index trong RAM

| Cấu trúc | Search (`get`) | Insert / Update (`put`) | Delete (`remove`) | Range (`[low, high]`, $k$ kết quả) | Không gian (RAM) |
|---|---|---|---|---|---|
| **TreeMapIndex** (`java.util.TreeMap`, Red-Black Tree) | **Best:** $O(1)$ (ở gốc)<br>**Avg:** $O(\log_2 n)$<br>**Worst:** $O(\log_2 n)$ | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n)$<br>**Worst:** $O(\log_2 n)$ (tối đa 2 lần xoay) | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n)$<br>**Worst:** $O(\log_2 n)$ (tối đa 3 lần xoay) | **Best / Avg / Worst:**<br>$O(\log_2 n + k)$ | $O(n)$ — mỗi node giữ `key`, `Entry`, 3 con trỏ (`left, right, parent`) và 1 cờ màu |
| **SkipListIndex** (tự cài, $p = 0.5$, `MAX_LEVEL = 32`) | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n)$ kỳ vọng<br>**Worst:** $O(n)$ (suy biến toàn bộ node level 0) | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n)$ kỳ vọng<br>**Worst:** $O(n)$ | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n)$ kỳ vọng<br>**Worst:** $O(n)$ | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n + k)$ kỳ vọng<br>**Worst:** $O(n + k)$ | **Avg:** $O(n)$ với trung bình $\frac{1}{1-p} = 2$ con trỏ `forward[]`/node<br>**Worst:** $O(n \cdot \text{MAX\_LEVEL})$ |
| **BPlusTreeIndex** (tự cài, `order = m = 64`, đầy đủ split + borrow + merge) | **Best:** $O(\log_m n)$<br>**Avg:** $O(\log_m n \cdot \log_2 m) = O(\log_2 n)$<br>**Worst:** $O(\log_2 n)$ (cây cân bằng tuyệt đối) | **Best:** $O(\log_2 n)$ (không split)<br>**Avg:** $O(\log_2 n + m)$<br>**Worst:** $O(m \log_m n)$ (split lan truyền từ lá lên gốc) | **Best:** $O(\log_2 n)$ (không underfull)<br>**Avg:** $O(\log_2 n + m)$<br>**Worst:** $O(m \log_m n)$ (merge lan truyền từ lá lên gốc, có thể giảm chiều cao) | **Best / Avg / Worst:**<br>$O(\log_2 n + k)$<br>(nhảy 1 lần tới lá trái nhất rồi duyệt tuần tự qua `LeafNode.next`) | $O(n)$ — mỗi lá chứa tối đa $m$ khóa liên tiếp trong mảng (ít overhead con trỏ trên mỗi key hơn Red-Black Tree và Skip List) |

### Giải thích chuyên sâu về hiệu năng thực tế (RAM & Cache Locality)

1. **Chiều cao cây:** Với $n = 1{,}000{,}000$ khóa:
   - `TreeMap` / `SkipList`: chiều cao trung bình $\approx \log_2(10^6) \approx 20$ bước nhảy con trỏ phân tán trên heap.
   - `BPlusTreeIndex` ($m = 64$): với độ lấp đầy tối thiểu $m/2 = 32$, chiều cao tối đa $\le \lceil \log_{32}(10^6) \rceil = 4$ tầng. Trong mỗi nút, tìm nhị phân chạy trên mảng `String[] keys` liên tiếp nên thân thiện với CPU cache hơn đáng kể.
2. **Đánh đổi khi xóa ở B+ Tree (`borrow` & `merge`):**
   - Mỗi lần `insertAt` / `removeAt` hoặc `split` / `merge` dịch mảng kích thước $\le m$ (`System.arraycopy`). Với $m = 64$, chi phí sao chép nội bộ nút là hằng số nhỏ ($m \ll n$), đổi lại giữ bất biến độ lấp đầy $\ge 50\%$ ở mọi nút khác gốc và chiều cao cây luôn $\le \lceil \log_{m/2} n \rceil$.

---

## 2. Phân tách chi phí Thao tác RAM vs. Chi phí Disk I/O trên `LogStore`

Không đánh đồng độ phức tạp RAM với I/O đĩa: mỗi thao tác trên `LogStore` gồm **pha tra cứu/cập nhật Index trong RAM** và **pha đọc/ghi file trên Đĩa**.

| Thao tác | Độ phức tạp Index (RAM) | Chi phí Disk I/O | Giải thích theo cài đặt thực tế |
|---|---|---|---|
| **PUT(k, v)** | $O(\log n)$ (SkipList kỳ vọng, TreeMap/B+ worst-case) | **1 lần ghi tuần tự** (`append`) tại `end` ($O(L)$ bytes); cộng **1 `fsync`** nếu mode `EVERY_WRITE`, hoặc $1/B$ `fsync` nếu `BATCH(B)` | Encode `RecordCodec` tốn $O(L)$ thời gian & bộ nhớ tạm. Không đọc file, không `raf.length()` nhờ biến `end`. Ghi đĩa xong mới cập nhật index. |
| **GET(k)** | $O(\log n)$ | **0 lần đọc** (nếu miss trong index) hoặc **1 lần seek + read** đúng `entry.length()` bytes (`O(L)`) | Không bao giờ quét toàn file $N$. Đọc đúng đoạn `[offset, offset + length)` rồi verify `CRC32`. |
| **DELETE(k)** | $O(\log n)$ | **0 lần ghi** (nếu không tồn tại) hoặc **1 lần ghi tuần tự** tombstone (`13 + |key|` bytes) | Kiểm tra `index.get(key)` trước: không có thì trả `false` ngay, không xả rác vào log. |
| **RANGE(lo, hi)** | $O(\log n + k)$ | **$k$ lần random seek + read** đọc giá trị từng bản ghi khớp | Index gom $k$ `Entry(offset, length)` có thứ tự tăng dần, sau đó `LogStore` seek đến từng vị trí để đọc & verify CRC32. **Lưu ý:** trước compaction, bản ghi trên đĩa nằm theo thứ tự ghi (seek ngẫu nhiên); sau compaction, bản ghi nằm đúng thứ tự khóa (gần như đọc tuần tự). |
| **REOPEN** | $O(N \log n)$ (xây mới index khi replay $N$ record) | **Đọc tuần tự toàn bộ log** $O(S_{log})$ qua `BufferedInputStream` 64 KB; nếu đuôi hỏng, gọi **1 lần `setLength`** + `fsync` | Tỉ lệ thuận với tổng số record lịch sử $N$ (kể cả rác/tombstone), không phụ thuộc kích thước tập live $n$ nếu $N \gg n$. |
| **COMPACT** | $O(n)$ duyệt `index.forEach` + $O(n \log n)$ dựng index mới sau khi mở lại | **Đọc ngẫu nhiên** $n$ bản ghi sống từ log cũ + **ghi tuần tự** $n$ bản ghi ra `.compact` + `force(true)` + ghi `.compact.ready` + `ATOMIC_MOVE` | Thời gian: $O(n \log n + \sum_{live} L_i)$ (hoặc $O(N)$ theo tổng dữ liệu từng ghi). Dung lượng ghi mới chỉ bằng $O(n)$ bản ghi còn sống (loại bỏ toàn bộ bản ghi đè và tombstone). |

---

## 3. Phân tích Không gian Tổng thể & Giới hạn Thiết kế

1. **Bộ nhớ RAM của hệ thống:**
   - Index chỉ lưu `String key` và `Entry(long offset, int length)` — **không lưu `value` trong RAM**. Do đó RAM tăng theo $O(n \cdot \overline{|key|})$, độc lập với tổng dung lượng `value` trên đĩa.
   - Ngoại lệ cục bộ:
     - `RANGE(lo, hi)` tạo danh sách `List<KeyValue>` chứa $k$ kết quả nên cần $O(\sum_{i=1}^k (|key_i| + |val_i|))$ RAM tạm thời (có thể giới hạn bằng `range(lo, hi, limit)`).
     - `COMPACT` thu thập danh sách `liveEntries` trước khi đóng file gốc nên cần $O(\sum_{live} (|key| + |val|))$ RAM tạm trong lúc nén.
2. **Dung lượng đĩa:**
   - Trước compaction: $S_{log} = 8 + \sum_{r=1}^{N} (13 + |key_r| + |val_r|)$ bytes — tăng đơn điệu theo lịch sử ghi/xóa (*write amplification* nếu cập nhật nhiều nhưng không compact).
   - Sau compaction: giảm xuống tối ưu $8 + \sum_{live} (13 + |key| + |val|)$ bytes, không còn tombstone hay giá trị cũ.
3. **Giới hạn hiện tại (điểm mở rộng cho tương lai):**
   - Toàn bộ tập khóa đang sống ($n$ keys) phải vừa trong RAM; nếu $n$ vượt RAM cần chuyển sang sparse index + SSTable / LSM-tree.
   - Compaction đang nạp danh sách `liveEntries` vào RAM trước khi đóng `raf`; nếu dữ liệu sống rất lớn có thể nâng cấp sang đọc luồng qua `FileChannel` nguồn riêng để giảm RAM đỉnh xuống $O(1)$.
