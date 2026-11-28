# SPEC.md — Đặc tả Mini Key-Value Database

## 1. Tổng quan

Hệ thống lưu trữ key-value bền vững trên đĩa, sử dụng **append-only log**
làm nguồn sự thật (source of truth) và **in-memory ordered index** (key → offset)
làm dữ liệu suy ra (derived data) để tra cứu nhanh.

Hỗ trợ 5 thao tác: `PUT`, `GET`, `DELETE`, `RANGE`, `REOPEN`.

## 2. Quyết định thiết kế

| Vấn đề | Quyết định | Lý do |
|---|---|---|
| Thứ tự khóa | `String.compareTo` (lexicographic). Lưu ý `"item:10" < "item:2"` | Đơn giản, đủ cho catalog. Demo dùng `item:01`, `item:02`, `item:10` để tránh nhầm lẫn |
| Khóa hợp lệ | Không rỗng, tối đa 64 KB | Chống đọc kích thước rác khi file hỏng |
| Giá trị hợp lệ | Tối đa 16 MB, **có thể rỗng** (chuỗi rỗng `""`) | Hỗ trợ flag-style key |
| Khóa trùng (PUT lên khóa đã có) | Ghi đè (upsert): append record mới, cập nhật index trỏ tới offset mới | Khớp ca mẫu `PUT(a,7)` rồi `PUT(a,9)` → GET(a) = 9 |
| DELETE khóa không tồn tại | Trả `NOT_FOUND`, **không ghi tombstone** vào log | Tránh rác trong log |
| Range sai (`low > high`) | Trả danh sách rỗng kèm cờ `INVALID_RANGE`, GUI hiển thị cảnh báo | Yêu cầu đề: thông báo cho người dùng |
| Record hỏng khi reopen | Dừng ở record hỏng đầu tiên (CRC sai hoặc đọc dở), cắt file tại đó, báo số byte bị bỏ | An toàn với ghi dở ở đuôi (crash recovery) |
| fsync | 3 chế độ: `EVERY_WRITE`, `BATCH(n)`, `NONE`. Mặc định `BATCH(100)` | Điểm bàn luận trade-off độ bền vs tốc độ |
| Đồng thời | Đơn luồng, tất cả hàm public `synchronized` | Đề không yêu cầu concurrent |

## 3. Định dạng file

### 3.1 File header (8 bytes)

```
[magic: 4 bytes "KVDB"] [version: 4 bytes, big-endian int = 1]
```

### 3.2 Record (variable length)

```
[CRC32: 4B] [type: 1B] [keyLen: 4B] [valLen: 4B] [key: keyLen bytes] [value: valLen bytes]
```

- **CRC32**: tính trên tất cả bytes sau trường CRC (type + keyLen + valLen + key + value).
- **type**: `1` = PUT, `2` = DELETE.
- **Tombstone** (DELETE): `type = 2`, `valLen = 0`, không có phần value.

### 3.3 Entry trong index

```java
public record Entry(long offset, int length) {}
```

- `offset`: vị trí byte đầu record trong file log.
- `length`: tổng chiều dài record (bao gồm CRC, header, key, value).

## 4. Kiến trúc

```
RAM (derived):  Index: key → Entry(offset, length)
                      ↓ 1 lần seek
Đĩa (source):  data.log  [HEADER 8B][rec][rec][rec: DEL]...
```

### 4.1 Package

```
kvdb.core     RecordCodec, Entry, Index (interface),
              TreeMapIndex, SkipListIndex, BPlusTreeIndex,
              LogStore, Compactor, Stats
kvdb.oracle   ReferenceStore (TreeMap-based oracle)
kvdb.bench    Workload, Benchmark
kvdb.gui      MainWindow (Swing)
```

**Ràng buộc:** `kvdb.core` không được import `kvdb.gui`.

### 4.2 Interface Index

```java
public interface Index {
    Entry get(String key);
    void put(String key, Entry e);
    boolean remove(String key);
    void range(String low, String high,
               java.util.function.BiConsumer<String, Entry> out);
    int size();
}
```

- `range`: duyệt đóng hai đầu `[low, high]`, theo thứ tự tăng dần.

## 5. Luồng thao tác

| Thao tác | Các bước | Chi phí I/O |
|---|---|---|
| **PUT(k, v)** | encode record → append vào log → cập nhật index (offset mới) | 1 write |
| **DELETE(k)** | Nếu key có: append tombstone → xóa khỏi index. Nếu không: trả NOT_FOUND, không ghi | 0 hoặc 1 write |
| **GET(k)** | Tra index → seek đến offset → đọc `length` bytes → verify CRC → trả value | 1 read |
| **RANGE(lo, hi)** | Duyệt index từ lo đến hi → đọc từng value từ đĩa | k reads |
| **REOPEN** | Đóng file → mở lại → quét tuần tự log → verify CRC từng record → replay vào index mới → cắt đuôi hỏng | O(N) sequential reads |
| **COMPACT** | Ghi record còn sống theo thứ tự khóa sang `data.log.compact` → fsync → atomic rename | O(N) time, O(live) write |

## 6. Thống kê (Stats)

Mỗi thao tác GET/RANGE trả kèm:

- `indexEntriesVisited`: số entry index đã duyệt.
- `diskReads`: số lần đọc đĩa (seek + read).
- `bytesRead`: tổng bytes đã đọc từ đĩa.

Đối chiếu: `N` = tổng số record trong log (nếu quét toàn file thì diskReads ≈ N).

## 7. Ca mẫu bắt buộc

```
PUT("a", "7")
PUT("b", "3")
PUT("a", "9")       // ghi đè
DELETE("b")          // tombstone
REOPEN               // đóng + mở lại, replay log
RANGE("a", "z")      → [("a", "9")]
GET("b")             → NOT_FOUND
```

## 8. Phục hồi crash

1. Mở file, đọc header (8 bytes), verify magic + version.
2. Đọc từng record tuần tự:
   - Kiểm tra `keyLen` + `valLen` không vượt kích thước còn lại của file.
   - Đọc toàn bộ record, tính CRC, so sánh.
   - Nếu CRC sai hoặc đọc dở → **dừng**, cắt file tại vị trí record hỏng.
3. Replay các record hợp lệ vào index (PUT → put, DEL → remove).
4. Báo số bytes bị cắt.

## 9. Compaction

1. Duyệt index lấy tất cả key còn sống.
2. Đọc value của từng key từ log cũ.
3. Ghi tuần tự theo thứ tự key vào `data.log.compact` (có header mới).
4. `fsync` file mới.
5. `Files.move(compact, original, ATOMIC_MOVE)` — atomic rename.
6. Xây lại index từ file mới.
7. Nếu crash trước rename: file cũ còn nguyên. Khi mở, nếu thấy `.compact` thừa thì xóa.
