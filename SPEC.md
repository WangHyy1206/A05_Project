# SPEC.md — Đặc tả kỹ thuật Mini Key-Value Database (P0)

## 1. Tổng quan

Hệ thống lưu trữ key-value bền vững trên đĩa, sử dụng **append-only log** làm nguồn sự thật duy nhất (source of truth) và **in-memory ordered index** (`key -> Entry(offset, length)`) làm dữ liệu suy ra (derived data) trong RAM để tra cứu nhanh.

- **Mô hình đồng thời (Concurrency Contract):** Đơn luồng (single-threaded), mọi thao tác public trên `LogStore` đều được đánh dấu `synchronized` để bảo đảm tuần tự hóa và nhất quán giữa đĩa và RAM; không hỗ trợ truy cập đa tiến trình đồng thời lên cùng một file log.
- **Thao tác hỗ trợ:** `PUT`, `GET`, `DELETE`, `RANGE`, `REOPEN`, `COMPACT`.

---

## 2. Quy ước Key và Value (P0.1.A)

| Thuộc tính | Quy định | Lý do thiết kế |
|---|---|---|
| Kiểu biểu diễn & Encoding | `String` trong Java, mã hóa **UTF-8** khi ghi xuống đĩa | Hỗ trợ đầy đủ ký tự Unicode (kể cả tiếng Việt có dấu) với kích thước gọn |
| Quy tắc so sánh & sắp xếp | `String.compareTo(other)` (lexicographic theo UTF-16 code unit, **phân biệt hoa/thường**) | Nhất quán giữa `TreeMap`, `SkipListIndex` và `BPlusTreeIndex`. Lưu ý `"item:10" < "item:2"`, `"A" < "a"` |
| Key hợp lệ | Không `null`, không rỗng (`!key.isEmpty()`), tối đa **64 KB** (`65.536` bytes UTF-8) | Tránh cấp phát nhầm vùng nhớ lớn khi đọc dữ liệu hỏng |
| Value hợp lệ | Không `null`, **cho phép rỗng `""`**, tối đa **16 MB** (`16.777.216` bytes UTF-8) | Hỗ trợ giá trị rỗng (flag-style) và chặn OOM từ `valLen` rác |
| Xử lý dữ liệu không hợp lệ | `PUT`, `GET`, `DELETE` với `key == null`, `key.isEmpty()`, hoặc vượt giới hạn kích thước đều ném `IllegalArgumentException` | Phát hiện sớm lỗi đầu vào thống nhất thay vì biến lỗi nhập liệu thành `NOT_FOUND` |
| Ghi đè (Upsert) | `PUT` trên key đã có sẽ append bản ghi mới vào cuối log và cập nhật index trỏ tới offset mới | Bảo toàn tính append-only, không ghi đè tại chỗ gây hỏng dữ liệu nếu crash |

---

## 3. Định dạng nhị phân — Binary Record Format (P0.1.B)

Dữ liệu trên đĩa lưu ở dạng **nhị phân hoàn toàn** (big-endian theo chuẩn `java.nio.ByteBuffer`).

### 3.1 File Header (8 bytes)

```
+-------------------+---------------------------+
| magic (4 bytes)   | version (4 bytes, int32)  |
| "KVDB"            | 1                         |
+-------------------+---------------------------+
```

- `magic`: 4 byte ASCII `'K','V','D','B'` — nhận diện đúng định dạng file của hệ thống, từ chối mở nhầm file lạ.
- `version`: số nguyên 32-bit big-endian = `1` — cho phép nâng cấp schema về sau.

### 3.2 Cấu trúc mỗi Record (tối thiểu 13 bytes)

```
+-------------+-----------+--------------+--------------+----------------+------------------+
| CRC32 (4B)  | type (1B) | keyLen (4B)  | valLen (4B)  | key (keyLen B) | value (valLen B) |
+-------------+-----------+--------------+--------------+----------------+------------------+
|<-- không phủ ->|<----------------------- vùng được CRC32 bảo vệ ---------------------------->|
```

- **`CRC32` (4 bytes, int32):** Checksum CRC-32 tính trên toàn bộ byte từ `type` đến hết `value`. Chỉ cần 1 lần tính để bảo vệ cả metadata độ dài lẫn payload.
- **`type` (1 byte):** `1` = `TYPE_PUT`, `2` = `TYPE_DELETE` (tombstone). Các giá trị khác bị coi là hỏng.
- **`keyLen` (4 bytes, int32):** Độ dài UTF-8 của key. Hợp lệ khi `1 <= keyLen <= 65_536`.
- **`valLen` (4 bytes, int32):** Độ dài UTF-8 của value. Hợp lệ khi `0 <= valLen <= 16_777_216`; riêng `TYPE_DELETE` bắt buộc `valLen == 0`.
- **`key` & `value`:** Payload UTF-8 thô (không lưu null-terminator).

### 3.3 Cách phân biệt Record hợp lệ và Record bị ghi dở

Một record tại offset `pos` (với file có độ dài `fileLen`) chỉ hợp lệ khi thỏa mãn lần lượt:
1. `pos + 13 <= fileLen` (đọc đủ 13 byte header record).
2. `type ∈ {1, 2}`, `1 <= keyLen <= 64 KB`, `0 <= valLen <= 16 MB`, và nếu `type == 2` thì `valLen == 0`.
3. `pos + 13 + keyLen + valLen <= fileLen` (**kiểm tra trước khi cấp phát mảng `byte[]` để chống `OutOfMemoryError`**).
4. Đọc đủ `13 + keyLen + valLen` byte và `CRC32` tính lại khớp với trường `CRC32` đầu record.

---

## 4. Cơ chế Tombstone (P0.1.C)

- `DELETE(key)` **không xóa vật lý** bản ghi cũ ở giữa file (vì file chỉ ghi nối tiếp).
- Nếu `key` không có trong index: trả `false` (`NOT_FOUND`) và **không ghi tombstone** để tránh phình log vô ích.
- Nếu `key` có trong index: ghi 1 record `TYPE_DELETE` (`valLen = 0`) vào cuối log, thực hiện `fsync` theo chế độ, rồi xóa `key` khỏi index trong RAM.
- Khi `REOPEN` replay tuần tự từ đầu tới cuối log, gặp `TYPE_DELETE` sẽ xóa `key` khỏi index để giá trị cũ không bao giờ "sống lại".
- Khi `COMPACT`, toàn bộ tombstone và các phiên bản cũ bị che khuất đều bị loại bỏ hoàn toàn khỏi file mới.

---

## 5. Range Query (P0.1.D)

- **Thứ tự:** Tăng dần theo `String.compareTo`.
- **Biên:** Đóng hai đầu **`[low, high]`** (inclusive cả `low` và `high`).
- **`low == high`:** Trả danh sách 1 phần tử nếu key tồn tại, rỗng nếu không tồn tại.
- **`low > high` (`low.compareTo(high) > 0`) hoặc `low == null` / `high == null`:** Trả danh sách rỗng và đặt cờ `invalidRange = true` (thay vì để `TreeMap.subMap` ném ngoại lệ), để GUI/caller cảnh báo người dùng.
- **Không tìm thấy key trong khoảng:** Trả danh sách rỗng, `invalidRange = false`.
- **Giới hạn kết quả:** Hỗ trợ bản mặc định trả toàn bộ `[low, high]` và bản có `limit` (`limit <= 0` trả rỗng hoặc `IllegalArgumentException` nếu âm).

---

## 6. Crash Recovery (P0.1.E)

Khi mở file log (`openInternal` / `reopen`):
1. **Kiểm tra header (8 bytes):** Nếu file rỗng (`0` bytes), ghi mới File Header 8 bytes và `fsync`. Nếu `0 < fileLen < 8` hoặc magic/version sai, đóng `RandomAccessFile` an toàn (không rò rỉ handle, không để store ở trạng thái mở nửa vời) và ném `IOException`.
2. **Replay tuần tự:** Đọc qua `BufferedInputStream` 64 KB từ offset `8`. Tại mỗi vị trí `pos`, kiểm tra điều kiện hợp lệ ở mục 3.3:
   - Nếu gặp record ghi dở (EOF giữa header/payload), độ dài bất hợp lệ, hoặc sai `CRC32` → **dừng ngay tại `pos`**, gọi `raf.setLength(pos)` để **cắt bỏ phần đuôi hỏng**, `fsync` (nếu mode != `NONE`), cập nhật `end = pos` và ghi nhận `lastTruncatedBytes = originalLen - pos`.
3. **Phục hồi index:** Mọi record hợp lệ trước điểm cắt được replay đúng thứ tự (`TYPE_PUT -> index.put(key, Entry(pos, totalLen))`, `TYPE_DELETE -> index.remove(key)`).
4. **Dọn tệp/phục hồi compaction dở dang:** Xem mục 7.

---

## 7. Compaction & An toàn khi Crash (P0.1.F)

Mục tiêu: loại bỏ toàn bộ phiên bản cũ và tombstone, chỉ giữ lại bản ghi mới nhất của các key đang sống, ghi theo thứ tự tăng dần để tối ưu đọc tuần tự khi `RANGE`.

### Giao thức Compaction 2 pha (Crash-Safe)

Sử dụng file tạm `<logPath>.compact` và file metadata xác nhận `<logPath>.compact.ready`:
1. **Thu thập dữ liệu sống:** Duyệt toàn bộ index hiện tại qua `index.forEach(...)` (không dùng khoảng hữu hạn như `"\uFFFF"` để tránh mất key Unicode biên).
2. **Ghi file tạm:** Tạo `<logPath>.compact` mới, ghi Header 8 bytes + các record `TYPE_PUT` của từng key còn sống theo thứ tự tăng dần, gọi `channel.force(true)` (`fsync`).
3. **Ghi metadata sẵn sàng (Commit point):** Tạo `<logPath>.compact.ready` (chứa header xác nhận số bản ghi sống) và `force(true)`.
4. **Thay thế nguyên tử (Atomic Replace):** `Files.move(compactPath, logPath, ATOMIC_MOVE, REPLACE_EXISTING)`.
5. **Dọn dẹp:** Xóa `<logPath>.compact.ready`, mở lại `LogStore` để cập nhật `raf`, `end`, `totalLogRecords`, và index mới trỏ tới offset trên file mới.

### Phục hồi nếu crash ở từng giai đoạn compaction

| Thời điểm crash | Trạng thái đĩa lúc mở lại | Hành động phục hồi | Kết quả logic |
|---|---|---|---|
| Trước khi tạo `.compact` | Chỉ có `data.log` cũ | Replay `data.log` bình thường | Bảo toàn 100% trạng thái trước compact |
| Đang ghi dở `.compact` | `data.log` cũ + `.compact` dở (chưa có `.compact.ready`) | Xóa `.compact`, replay `data.log` cũ | Bảo toàn 100% trạng thái trước compact |
| Sau khi ghi xong `.compact`, trước `.compact.ready` | `data.log` cũ + `.compact` đủ nhưng chưa có `.compact.ready` | Xóa `.compact`, replay `data.log` cũ | Bảo toàn 100% trạng thái trước compact |
| Sau khi ghi `.compact.ready`, trước `ATOMIC_MOVE` | `data.log` cũ + `.compact` hợp lệ + `.compact.ready` | Hoàn tất `Files.move(.compact -> data.log)`, xóa `.compact.ready`, replay `data.log` mới | Bảo toàn 100% trạng thái đã compact |
| Sau `ATOMIC_MOVE`, trước khi xóa `.compact.ready` | `data.log` mới + `.compact.ready` (`.compact` không còn) | Xóa `.compact.ready`, replay `data.log` mới | Bảo toàn 100% trạng thái đã compact |

---

## 8. Kiến trúc, Interface & Chế độ fsync

### 8.1 Interface `Index`

```java
public record Entry(long offset, int length) {}

public interface Index {
    Entry get(String key);
    void put(String key, Entry e);
    boolean remove(String key);
    void range(String low, String high, BiConsumer<String, Entry> out);
    void forEach(BiConsumer<String, Entry> out);
    void clear();
    int size();
}
```

Ba cài đặt thay thế được cho nhau mà không làm thay đổi file log trên đĩa:
- `TreeMapIndex`: baseline/oracle dùng `java.util.TreeMap` (Red-Black Tree).
- `SkipListIndex`: Skip List tự cài (`p = 0.5`, `MAX_LEVEL = 32`).
- `BPlusTreeIndex`: B+ Tree tự cài (`order = 64` mặc định), đầy đủ split, **borrow (redistribution) & merge** khi delete, và danh sách liên kết lá.

### 8.2 Chế độ `fsync`

- `EVERY_WRITE`: `force(true)` sau mỗi `PUT`/`DELETE` (độ bền cao nhất, chậm nhất).
- `BATCH(n)`: mặc định `n = 100`, `force(true)` sau mỗi `n` lần ghi và khi `close()`.
- `NONE`: giao cho OS page cache (nhanh nhất, dùng cho benchmark/test không cần fsync từng bước).

### 8.3 Thống kê (`Stats`)

- `indexEntriesVisited`: số node/entry trong cấu trúc index mà thao tác tìm kiếm/range thực sự đi qua.
- `diskReads`: số lần seek + read trên đĩa (`0` hoặc `1` cho `GET`, `k` cho `RANGE`).
- `bytesRead`: tổng số byte đã đọc từ đĩa.
- `totalLogRecords`: tổng số record `N` trong log (đối chiếu để chứng minh không quét toàn file).
