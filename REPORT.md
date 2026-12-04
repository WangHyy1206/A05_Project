# BÁO CÁO KỸ THUẬT ĐỒ ÁN CẤU TRÚC DỮ LIỆU & GIẢI THUẬT (A05)
# PERSISTENT MINI KEY-VALUE DATABASE

- **Mã đề tài:** A05 — Persistent Mini Key-Value Database  
- **Nhóm / Sinh viên thực hiện:** Cá nhân  
- **Ngôn ngữ & Nền tảng:** Java 17 (tương thích JDK 25 LTS), Maven, JUnit 5, Java Swing  
- **Kho lưu trữ:** `A05_Project`

---

## MỤC LỤC TÓM TẮT

1. Chương 1: Giới thiệu và Định nghĩa Bài toán
2. Chương 2: Nền tảng Lý thuyết
3. Chương 3: Thiết kế Thuật toán và Phương pháp Đề xuất
4. Chương 4: Phân tích Độ phức tạp Thời gian và Không gian
5. Chương 5: Cài đặt Hệ thống, Sơ đồ UML/ER và Giao diện GUI
6. Chương 6: Thực nghiệm, Kiểm thử và Đánh giá Kết quả
7. Chương 7: Thảo luận và Kết luận
8. Chương 8: Tài liệu Tham khảo

---

## CHƯƠNG 1. GIỚI THIỆU VÀ ĐỊNH NGHĨA BÀI TOÁN

### 1.1 Bối cảnh và Động lực
Trong hầu hết các hệ thống phần mềm hiện đại — từ bộ nhớ đệm phân tán, hệ quản trị cấu hình, hàng đợi thông điệp đến các cơ sở dữ liệu NoSQL quy mô lớn — mô hình lưu trữ **khóa–giá trị (Key-Value Store)** đóng vai trò nền tảng nhờ giao diện đơn giản (`PUT`, `GET`, `DELETE`) và hiệu năng truy xuất cao. Khi dữ liệu cần được **lưu trữ bền vững (persistent)** trên thiết bị lưu trữ thứ cấp (HDD/SSD) thay vì chỉ tồn tại trong bộ nhớ RAM bay hơi, hệ thống đối mặt với bài toán cốt lõi của kỹ thuật dữ liệu: *làm thế nào để vừa ghi nhanh, vừa đọc chính xác theo khóa đơn lẻ và theo khoảng có thứ tự, đồng thời không mất dữ liệu đã ghi nhận khi tắt máy hoặc gặp sự cố mất điện?*

Các hệ lưu trữ công nghiệp như **Bitcask** (Riak) hay **LevelDB / RocksDB** giải quyết bài toán này bằng kiến trúc **Append-Only Log** (nhật ký chỉ ghi nối tiếp) kết hợp với **chỉ mục trong RAM (In-Memory Index)** hoặc cây đa tầng LSM-Tree. Đề tài **A05 — Persistent Mini Key-Value Database** mô phỏng và hiện thực hóa kiến trúc này ở quy mô học thuật nhằm nghiên cứu sâu sự phối hợp giữa cấu trúc dữ liệu trong RAM và bố cục tệp nhị phân trên đĩa.

### 1.2 Phát biểu bài toán và Mục tiêu
Xây dựng một cơ sở dữ liệu khóa–giá trị cục bộ lưu trữ dữ liệu cho một ứng dụng quản lý danh mục nhỏ (mini inventory), đáp ứng đầy đủ năm thao tác lõi:
1. **`PUT(key, value)`**: Thêm mới hoặc cập nhật (upsert) cặp khóa–giá trị xuống đĩa bền vững.
2. **`GET(key)`**: Truy vấn chính xác giá trị mới nhất của `key` (hoặc trả về `NOT_FOUND`), thực hiện trực tiếp qua chỉ mục thay vì quét toàn bộ tệp dữ liệu.
3. **`DELETE(key)`**: Xóa logic `key` bằng bản ghi bia mộ (*tombstone*) nếu khóa tồn tại; đảm bảo giá trị cũ không bao giờ "sống lại" sau khi khởi động lại.
4. **`RANGE(low, high)`**: Duyệt và trả về danh sách các cặp `(key, value)` nằm trong đoạn đóng hai đầu `[low, high]` theo thứ tự từ điển tăng dần; phát hiện và thông báo khi `low > high`.
5. **`REOPEN()`**: Đóng kết nối tệp, xóa sạch chỉ mục trong RAM, đọc lại tệp nhật ký từ đĩa để dựng lại hoàn toàn trạng thái mới nhất (kèm cắt đuôi hỏng nếu ghi dở).

### 1.3 Mở rộng chiều sâu Thuật toán (DSA Extensions)
Theo yêu cầu nâng cao của môn học, đồ án không dừng ở một cài đặt đơn lẻ mà mở rộng theo bốn bài toán tính toán thực chất:
- **So sánh 3 cấu trúc Index có thứ tự trong RAM:** dùng `TreeMap` (Red-Black Tree của JDK) làm baseline/oracle, đối chiếu với hai cấu trúc tự cài đặt hoàn toàn từ đầu là **Skip List** và **B+ Tree** (hỗ trợ đầy đủ *split*, *borrow/redistribution*, và *merge* khi xóa).
- **Thu hồi dung lượng & Tối ưu bố cục đĩa (`Compaction`):** thiết kế giao thức nén log hai pha an toàn trước sự cố (`.compact` + `.compact.ready` + `ATOMIC_MOVE`), loại bỏ bản ghi cũ và tombstone, sắp xếp lại dữ liệu theo thứ tự khóa.
- **Phục hồi sau sự cố (`Crash Recovery`):** bảo vệ từng bản ghi bằng mã kiểm lỗi **CRC32**, kiểm tra biên độ dài chống `OutOfMemoryError`, cắt bỏ phần đuôi ghi dở khi khởi động lại.
- **Kiểm chứng bằng Oracle & Đo lường đa quy mô:** chạy kiểm thử vi phân (*differential testing*) `100.000` thao tác hỗn hợp với seed cố định và đo hiệu năng ở ba quy mô `10.000`, `100.000`, `1.000.000` bản ghi.

### 1.4 Phạm vi, Ràng buộc và Ứng dụng thực tế
- **Ràng buộc kỹ thuật:** Java 17 (tương thích chạy trên JDK 25), Maven, JUnit 5, giao diện Swing đơn giản; **không sử dụng** thư viện lưu trữ ngoài (SQLite, RocksDB, MapDB); package lõi `kvdb.core` tách biệt hoàn toàn với `kvdb.gui`. Mô hình đồng thời là **đơn luồng (`synchronized`)** để tập trung vào tính đúng đắn thuật toán và I/O đĩa.
- **Ứng dụng thực tế:** Kiến trúc tương đồng trực tiếp với mô hình *Log-Structured Hash/Ordered Table* của Bitcask (dùng trong Riak), Write-Ahead Log (WAL) của PostgreSQL/SQLite, và tầng MemTable trong LSM-Tree của RocksDB/Cassandra.

---

## CHƯƠNG 2. NỀN TẢNG LÝ THUYẾT

### 2.1 Nhật ký chỉ ghi nối tiếp (Append-Only Log) và Tombstone
Trong lưu trữ truyền thống cập nhật tại chỗ (*in-place update*, như B-Tree trên đĩa), một thao tác sửa đổi bản ghi có thể kéo theo cấp phát lại trang đĩa, di dời con trỏ và nguy cơ hỏng cấu trúc trang nếu mất điện giữa chừng (*torn write*). Ngược lại, **Append-Only Log** chỉ cho phép ghi nối tiếp vào cuối tệp:
- Mọi thao tác `PUT` đều trở thành một phép ghi tuần tự $O(1)$ I/O ở cuối tệp, tận dụng tốc độ ghi tuần tự vượt trội của ổ đĩa so với tìm kiếm ngẫu nhiên (*random seek*).
- Khi `DELETE(key)` xảy ra, hệ thống không thể đục lỗ giữa tệp để xóa vật lý bản ghi cũ (vì sẽ phải dịch chuyển $O(N)$ byte phía sau). Thay vào đó, một bản ghi đánh dấu xóa gọi là **Tombstone** được ghi nối vào cuối nhật ký. Khi phát lại (*replay*) nhật ký từ đầu đến cuối, tombstone ghi đè lên các phiên bản trước đó và xóa khóa khỏi chỉ mục RAM.

### 2.2 Chỉ mục Bảng băm (Hash Index) so với Chỉ mục Có thứ tự (Ordered Index)
Kiến trúc Bitcask kinh điển sử dụng **HashMap** (`key -> (offset, length)`) cho phép tra cứu điểm $O(1)$ kỳ vọng. Tuy nhiên, HashMap **không lưu thứ tự khóa**, dẫn đến không thể trả lời truy vấn `RANGE(low, high)` nếu không quét toàn bộ $n$ khóa rồi sắp xếp lại trong $O(n \log n)$. Do đề bài A05 bắt buộc cả point lookup (`GET`) và ordered range browsing (`RANGE`), hệ thống bắt buộc phải sử dụng **Ordered Index** trong RAM.

### 2.3 Skip List (Danh sách nhảy — Pugh, 1990)
**Skip List** là cấu trúc dữ liệu xác suất có thứ tự gồm nhiều tầng danh sách liên kết đơn xếp chồng lên nhau:
- Tầng đáy (level 0) chứa toàn bộ $n$ phần tử theo thứ tự khóa tăng dần.
- Mỗi phần tử được gán một chiều cao ngẫu nhiên theo phân phối hình học với xác suất tung đồng xu $p$ (thường chọn $p = 0.5$): xác suất một nút đạt ít nhất tầng $i$ là $p^i$.
- Các tầng cao đóng vai trò "đường cao tốc" giúp bỏ qua nhiều nút liên tiếp trong một bước nhảy.
- Chiều cao kỳ vọng của Skip List có $n$ phần tử là $O(\log_{1/p} n) = O(\log_2 n)$, chi phí tìm kiếm/chèn/xóa kỳ vọng đạt $O(\log n)$, và truy vấn khoảng đạt $O(\log n + k)$ nhờ duyệt tuyến tính ở tầng 0.
- **Ưu điểm:** Cài đặt đơn giản, không cần phép xoay cây hay tách/gộp nút như cây cân bằng. **Hạn chế:** Các nút phân bổ rải rác trên heap và mỗi nút giữ mảng `forward[]`, dẫn tới tỷ lệ *CPU cache miss* cao hơn cấu trúc mảng đóng gói.

### 2.4 B+ Tree (Comer, 1979)
**B+ Tree** là cây tìm kiếm cân bằng đa nhánh (*m-way balanced search tree*) với các đặc trưng:
- Toàn bộ giá trị/entry dữ liệu (`Entry(offset, length)`) chỉ nằm ở **nút lá (`LeafNode`)**.
- **Nút trong (`InternalNode`)** chỉ lưu các khóa phân tách (*separator keys*) và con trỏ tới các nút con, giúp tăng hệ số phân nhánh (*fanout* $m$) và giảm mạnh chiều cao cây xuống $\lceil \log_{\lceil m/2 \rceil} n \rceil$.
- Tất cả các nút lá được nối với nhau qua con trỏ `next` thành một danh sách liên kết đơn có thứ tự. Khi thực hiện `RANGE(low, high)`, cây chỉ đi từ gốc xuống lá chứa `low` một lần duy nhất ($O(\log n)$), sau đó đi ngang qua các con trỏ `next` trong $O(k)$ mà không cần quay lui lên các nút cha.
- Khi chèn vượt sức chứa `order`, nút được **tách đôi (`split`)**: nút lá *sao chép* khóa đầu nửa phải lên cha (vì lá phải giữ dữ liệu); nút trong *di chuyển* khóa giữa lên cha (vì khóa nội bộ chỉ làm vách ngăn).
- Khi xóa khiến số khóa ở nút khác gốc giảm dưới ngưỡng tối thiểu $\lfloor m/2 \rfloor$ (*underflow*), cây phục hồi bất biến bằng cách **mượn khóa từ nút anh em liền kề (`borrow/redistribution`)** hoặc **gộp nút (`merge`)** kèm điều chỉnh khóa phân tách ở cha.

### 2.5 Compaction và Write Amplification
Do mọi `PUT` đè và `DELETE` đều ghi nối tiếp, kích thước tệp nhật ký $S_{log}$ tăng đơn điệu theo số thao tác lịch sử $N$ ngay cả khi số khóa đang sống $n$ rất nhỏ ($N \gg n$). Hiện tượng dữ liệu vật lý ghi xuống đĩa nhiều hơn dung lượng dữ liệu logic gọi là **khuếch đại ghi (Write Amplification)**. **Compaction** giải quyết vấn đề này bằng cách viết lại một tệp mới chỉ chứa $n$ bản ghi mới nhất của các khóa còn sống (loại bỏ toàn bộ lịch sử ghi đè và tombstone), sắp xếp theo thứ tự khóa và thay thế tệp cũ một cách nguyên tử (*atomic rename*).

### 2.6 Mã kiểm lỗi CRC32 và Phục hồi sau sự cố (Crash Recovery)
Khi tiến trình bị ngắt đột ngột lúc đang `write()`, bản ghi cuối cùng trong tệp nhật ký có thể bị thiếu byte (*partial write*) hoặc chứa dữ liệu rác (*bit corruption*). **CRC32 (Cyclic Redundancy Check 32-bit)** là hàm kiểm tổng đa thức cho phép phát hiện sai lệch bit trên phần tiêu đề độ dài lẫn nội dung khóa/giá trị. Nếu CRC32 tính lại không khớp với CRC32 lưu đầu bản ghi (hoặc độ dài vượt quá kích thước tệp), hệ thống dừng việc đọc tiếp và **cắt cụt đuôi hỏng (`truncate`)** để đưa nhật ký về tiền tố nhất quán gần nhất.

---

## CHƯƠNG 3. THIẾT KẾ THUẬT TOÁN VÀ PHƯƠNG PHÁP ĐỀ XUẤT

### 3.1 Kiến trúc tổng thể: Source of Truth vs Derived Data
Hệ thống chia dữ liệu thành hai vai trò rõ ràng:
- **Đĩa (`data.log` — Source of Truth):** Tệp nhị phân chỉ ghi nối tiếp lưu toàn bộ lịch sử các thao tác `PUT` và `DELETE` đã chấp nhận.
- **RAM (`Index` — Derived Data):** Cấu trúc ánh xạ `String key -> Entry(long offset, int length)` cho phép biết chính xác vị trí byte và độ dài bản ghi mới nhất trên đĩa. Khi khởi động lại, chỉ mục trong RAM mất đi và được tái tạo hoàn toàn bằng cách phát lại (*replay*) tệp `data.log`.

### 3.2 Thiết kế Định dạng Nhị phân (Binary Record Format)

#### File Header (8 bytes cố định ở đầu tệp)
```text
+--------------------+----------------------------+
| magic (4 bytes)    | version (4 bytes, int32)   |
| 'K' 'V' 'D' 'B'    | 0x00000001 (Big-Endian)    |
+--------------------+----------------------------+
```

#### Cấu trúc từng Record (tối thiểu 13 bytes)
```text
+-------------+-----------+--------------+--------------+----------------+------------------+
| CRC32 (4B)  | type (1B) | keyLen (4B)  | valLen (4B)  | key (keyLen B) | value (valLen B) |
+-------------+-----------+--------------+--------------+----------------+------------------+
|<-- header CRC --------->|<------------------- Vùng được CRC32 bảo vệ -------------------->|
```

- **`CRC32` (4 bytes):** Giá trị CRC-32 phủ toàn bộ bytes từ `type` đến hết `value`. Việc đặt CRC ở đầu và phủ cả `keyLen`/`valLen` bảo đảm mọi sai lệch kích thước đều bị phát hiện.
- **`type` (1 byte):** `1` (`TYPE_PUT`) hoặc `2` (`TYPE_DELETE`).
- **`keyLen` (4 bytes) & `valLen` (4 bytes):** Độ dài mảng byte UTF-8. Ràng buộc cứng: $1 \le \text{keyLen} \le 65{,}536$ (64 KB) và $0 \le \text{valLen} \le 16{,}777{,}216$ (16 MB); riêng `TYPE_DELETE` bắt buộc $\text{valLen} = 0$.
- **Lý do chống OOM:** Nếu đuôi tệp bị hỏng biến `keyLen` thành số rác hàng tỷ byte, bước giải mã kiểm tra ngưỡng hợp lệ và đối chiếu $\text{pos} + 13 + \text{keyLen} + \text{valLen} \le \text{fileLen}$ **trước** khi cấp phát `new byte[...]`.

### 3.3 Thuật toán các thao tác chính (Pseudocode)

#### A. Thao tác `PUT(key, value)` và `DELETE(key)`
```text
FUNCTION Put(key, value):
    Validate(key not null/empty, value not null, sizes within limits)
    raw <- RecordCodec.Encode(TYPE_PUT, key, value)   // 13 + |key| + |val| bytes + CRC32
    offset <- end
    Seek(raf, offset)
    Write(raf, raw)                                    // Ghi đĩa TRƯỚC (Write-Ahead)
    end <- end + len(raw)
    totalLogRecords <- totalLogRecords + 1
    MaybeFsync(fsyncMode)
    index.Put(key, Entry(offset, len(raw)))            // Cập nhật Index RAM SAU

FUNCTION Delete(key):
    Validate(key not null/empty)
    IF index.Get(key) == NULL THEN
        RETURN false                                   // Không ghi tombstone rác nếu key không tồn tại
    raw <- RecordCodec.Encode(TYPE_DELETE, key, "")    // valLen = 0
    Seek(raf, end)
    Write(raf, raw)
    end <- end + len(raw)
    totalLogRecords <- totalLogRecords + 1
    MaybeFsync(fsyncMode)
    index.Remove(key)
    RETURN true
```

#### B. Thao tác `GET(key)` và `RANGE(low, high)`
```text
FUNCTION Get(key):
    Validate(key not null/empty)
    (entry, visited) <- index.GetWithVisited(key)
    IF entry == NULL THEN
        RETURN GetResult(found=false, null, Stats(visited, diskReads=0, 0, totalLogRecords))
    buf <- ReadBytesFromDisk(raf, entry.offset, entry.length)
    rec <- RecordCodec.Decode(buf)
    IF NOT rec.crcOk OR rec.type != TYPE_PUT THEN THROW IOException("Corrupted record")
    RETURN GetResult(found=true, rec.value, Stats(visited, diskReads=1, entry.length, totalLogRecords))

FUNCTION Range(low, high, limit):
    IF low == NULL OR high == NULL OR low.compareTo(high) > 0 THEN
        RETURN RangeResult([], invalidRange=true, Stats(0, 0, 0, totalLogRecords))
    entries <- []
    visited <- index.Range(low, high, collectUpToLimit(entries, limit))
    items <- []
    bytesRead <- 0
    FOR EACH (k, entry) IN entries:
        val <- ReadAndVerifyRecord(raf, entry)
        items.Append(KeyValue(k, val))
        bytesRead <- bytesRead + entry.length
    RETURN RangeResult(items, invalidRange=false, Stats(visited, len(entries), bytesRead, totalLogRecords))
```

#### C. Thuật toán Phục hồi và Cắt đuôi hỏng khi `REOPEN`
```text
FUNCTION OpenAndReplay(logPath):
    Compactor.RecoverPendingCompaction(logPath)
    IF fileLen == 0 THEN
        WriteFileHeader("KVDB", version=1); Fsync(); end <- 8; RETURN
    VerifyFileHeader8Bytes()                           // Sai -> đóng raf sạch, ném IOException
    pos <- 8
    OPEN BufferedInputStream(logPath, 64KB) skipping 8 bytes
    WHILE pos < fileLen:
        IF pos + 13 > fileLen THEN TruncateTail(pos, fileLen); RETURN
        Read 13 bytes header -> (type, keyLen, valLen)
        IF invalidTypeOrBounds(type, keyLen, valLen) OR pos + 13 + keyLen + valLen > fileLen THEN
            TruncateTail(pos, fileLen); RETURN
        Read full record (13 + keyLen + valLen)
        rec <- RecordCodec.Decode(fullRec)
        IF NOT rec.crcOk THEN TruncateTail(pos, fileLen); RETURN
        IF rec.type == TYPE_PUT THEN index.Put(rec.key, Entry(pos, len))
        ELSE index.Remove(rec.key)
        pos <- pos + len
        totalLogRecords <- totalLogRecords + 1
    end <- pos
```

#### D. Thuật toán Xóa trên B+ Tree (Borrow & Merge)
```text
FUNCTION BPlusDelete(node, key):
    IF node.isLeaf THEN
        idx <- BinarySearch(node.keys, key)
        IF idx < 0 THEN RETURN false
        RemoveAt(node, idx); size <- size - 1; RETURN true
    childIdx <- FindChildIndex(node, key)
    IF NOT BPlusDelete(node.children[childIdx], key) THEN RETURN false
    IF node.children[childIdx].keyCount < minKeys THEN   // minKeys = floor(order / 2)
        IF node.children[childIdx].isLeaf THEN RebalanceLeaf(node, childIdx)
        ELSE RebalanceInternal(node, childIdx)
    RETURN true

PROCEDURE RebalanceLeaf(parent, idx):
    IF idx > 0 AND leftSibling.keyCount > minKeys:
        Move last entry of leftSibling to front of leaf
        parent.keys[idx - 1] <- leaf.keys[0]
    ELSE IF idx < parent.keyCount AND rightSibling.keyCount > minKeys:
        Move first entry of rightSibling to end of leaf
        parent.keys[idx] <- rightSibling.keys[0]
    ELSE:
        Merge leaf with leftSibling (or rightSibling into leaf if idx == 0)
        Update linked-list pointer (.next) and remove separator+child in parent
```
*(Tương tự với `RebalanceInternal`: khi mượn từ sibling trái/phải thì kéo khóa phân tách ở `parent` xuống node thiếu và đẩy khóa biên của sibling lên `parent`; khi gộp hai internal node thì kéo theo 1 separator key từ `parent` xuống giữa hai nửa).*

#### E. Thuật toán Compaction 2 pha an toàn sự cố (`Compactor`)
```text
FUNCTION Compact():
    liveEntries <- CollectAllViaIndexForEach()         // Duyệt index.forEach() tránh lỗi biên "\uFFFF"
    Close(raf)
    Write FileHeader + sorted TYPE_PUT records -> data.log.compact
    Fsync(data.log.compact)
    Write Commit Manifest ("KVDR" + liveCount) -> data.log.compact.ready   // COMMIT POINT
    Fsync(data.log.compact.ready)
    AtomicMove(data.log.compact -> data.log, REPLACE_EXISTING)
    Delete(data.log.compact.ready)
    ReopenInternal()
```
- **Nếu crash trước khi ghi `.compact.ready`:** tệp `data.log` cũ còn nguyên vẹn; khi mở lại, `RecoverPendingCompaction` xóa `.compact` dở và replay `data.log` cũ.
- **Nếu crash sau khi ghi `.compact.ready`:** tệp `.compact` đã được `fsync` hoàn chỉnh; khi mở lại, `RecoverPendingCompaction` hoàn tất `AtomicMove` (nếu `.compact` còn) rồi xóa `.compact.ready`, bảo toàn 100% dữ liệu sau nén.

### 3.4 Ví dụ từng bước (Ca mẫu bắt buộc & Compaction)
Xét chuỗi thao tác mẫu: `PUT(a,7) -> PUT(b,3) -> PUT(a,9) -> DELETE(b) -> REOPEN -> RANGE(a,z)`:
1. Sau 4 lệnh đầu, `data.log` gồm 4 bản ghi tuần tự: `[PUT a=7][PUT b=3][PUT a=9][DEL b]`; trong RAM chỉ mục chỉ còn `a -> offset(PUT a=9)`.
2. Khi `REOPEN`, chỉ mục bị xóa và replay lại 4 bản ghi: `a` nhận offset của `a=7`, rồi `b` nhận offset `b=3`, rồi `a` bị ghi đè offset của `a=9`, cuối cùng `DEL b` xóa `b` khỏi chỉ mục.
3. `RANGE(a, z)` trả về chính xác `[(a, 9)]` với `diskReads = 1` (thay vì 4), `GET(b)` trả `NOT_FOUND`.
4. Nếu chạy `COMPACT`, 4 bản ghi trên đĩa được nén thành duy nhất 1 bản ghi `[PUT a=9]`.

---

## CHƯƠNG 4. PHÂN TÍCH ĐỘ PHỨC TẠP THỜI GIAN VÀ KHÔNG GIAN

Ký hiệu: $n$ = số khóa đang sống trong RAM, $N$ = tổng số bản ghi trong tệp `data.log` ($n \le N$), $k$ = số khóa trong khoảng `RANGE`, $m$ = bậc B+ Tree (`order = 64`), $L$ = kích thước 1 bản ghi (`13 + |key| + |val|` bytes), $S_{\text{log}}$ = dung lượng `data.log`.

### 4.1 Độ phức tạp 3 cấu trúc Index trong RAM

| Cấu trúc Index | Search (`get`) | Insert / Update (`put`) | Delete (`remove`) | Range (`[low, high]`, $k$ kết quả) | Space (RAM) |
|---|---|---|---|---|---|
| **TreeMapIndex** (`TreeMap`, Red-Black Tree) | **Best:** $O(1)$<br>**Avg / Worst:** $O(\log_2 n)$ | **Best:** $O(1)$<br>**Avg / Worst:** $O(\log_2 n)$ | **Best:** $O(1)$<br>**Avg / Worst:** $O(\log_2 n)$ | **Best / Avg / Worst:** $O(\log_2 n + k)$ | $O(n)$ (node: key, Entry, 3 pointers, color) |
| **SkipListIndex** ($p = 0.5$, `MAX_LEVEL = 32`) | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n)$<br>**Worst:** $O(n)$ | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n)$<br>**Worst:** $O(n)$ | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n)$<br>**Worst:** $O(n)$ | **Best:** $O(1)$<br>**Avg:** $O(\log_2 n + k)$<br>**Worst:** $O(n + k)$ | **Avg:** $O(n)$ (TB $\frac{1}{1-p} = 2$ pointers/node)<br>**Worst:** $O(n \cdot \text{MAX\_LEVEL})$ |
| **BPlusTreeIndex** (`order = m = 64`, borrow+merge) | **Best:** $O(\log_m n)$<br>**Avg / Worst:** $O(\log_2 n)$ | **Best:** $O(\log_2 n)$<br>**Avg:** $O(\log_2 n + m)$<br>**Worst:** $O(m \log_m n)$ | **Best:** $O(\log_2 n)$<br>**Avg:** $O(\log_2 n + m)$<br>**Worst:** $O(m \log_m n)$ | **Best / Avg / Worst:** $O(\log_2 n + k)$ (duyệt lá liên kết `.next`) | $O(n)$ (mỗi lá gom $\le m$ khóa trong mảng liền nhau, giảm overhead con trỏ) |

### 4.2 Tách bạch Chi phí Thao tác RAM và Chi phí Disk I/O

| Thao tác `LogStore` | Độ phức tạp Index (RAM) | Chi phí Disk I/O | Ghi chú đánh đổi |
|---|---|---|---|
| **PUT(k, v)** | $O(\log n)$ | **1 lần ghi tuần tự** tại `end` ($O(L)$ bytes) + `fsync` theo mode | Không đọc file, không gọi syscall `raf.length()` nhờ biến `end`. |
| **GET(k)** | $O(\log n)$ | **0** (nếu miss) hoặc **1 lần seek + read** ($O(L)$ bytes) | Tuyệt đối không quét toàn tệp $O(N)$. |
| **DELETE(k)** | $O(\log n)$ | **0** (nếu không tồn tại) hoặc **1 lần ghi tuần tự** tombstone | Tránh tạo bản ghi rác nếu khóa chưa từng tồn tại. |
| **RANGE(lo, hi)** | $O(\log n + k)$ | **$k$ lần random seek + read** | Trước compaction: bản ghi rải rác theo thứ tự ghi. Sau compaction: nằm liền kề theo thứ tự khóa, gần như đọc tuần tự. |
| **REOPEN** | $O(N \log n)$ | **Đọc tuần tự toàn bộ tệp** $O(S_{\text{log}})$ qua `BufferedInputStream(64KB)` | Tỉ lệ với lịch sử $N$ (kể cả rác), compaction giúp giảm mạnh thời gian `REOPEN`. |
| **COMPACT** | $O(n)$ duyệt + $O(n \log n)$ dựng lại | Đọc $n$ bản ghi sống + ghi tuần tự $n$ bản ghi ra `.compact` + `fsync` + `ATOMIC_MOVE` | Giảm dung lượng đĩa từ $O(N)$ về $O(n)$, cần thêm bộ nhớ tạm cho danh sách bản ghi sống trong lúc nén. |

---

## CHƯƠNG 5. CÀI ĐẶT HỆ THỐNG, SƠ ĐỒ UML/ER VÀ GIAO DIỆN GUI

### 5.1 Sơ đồ Kiến trúc Lớp (UML Class Diagram)

```mermaid
classDiagram
    class Index {
        <<interface>>
        +get(key: String) Entry
        +get(key: String, visitedOut: int[]) Entry
        +put(key: String, e: Entry) void
        +remove(key: String) boolean
        +range(low: String, high: String, out: BiConsumer) void
        +forEach(out: BiConsumer) void
        +clear() void
        +size() int
    }

    class Entry {
        <<record>>
        +long offset
        +int length
    }

    class Stats {
        <<record>>
        +int indexEntriesVisited
        +int diskReads
        +long bytesRead
        +int totalLogRecords
    }

    class TreeMapIndex
    class SkipListIndex {
        -Node head
        -int currentLevel
        -int size
        ~checkInvariants() void
    }
    class BPlusTreeIndex {
        -int order
        -int minKeys
        -Node root
        -int size
        ~checkInvariants() void
    }

    class RecordCodec {
        +encodeFileHeader() byte[]
        +encode(type, key, value) byte[]
        +decode(raw) DecodedRecord
    }

    class Compactor {
        +compact(logPath, liveEntries, listener) void
        +recoverPendingCompaction(logPath) boolean
    }

    class LogStore {
        -RandomAccessFile raf
        -Index index
        -long end
        +put(key, value) void
        +get(key) GetResult
        +delete(key) boolean
        +range(low, high) RangeResult
        +reopen() ReopenResult
        +reopenWithIndex(factory) ReopenResult
        +compact() void
    }

    class KvdbController {
        -LogStore store
        -IndexType currentIndexType
        -List~HistoryEntry~ history
        +snapshot() DashboardSnapshot
        +switchIndex(type) ActionOutcome
    }

    class MainWindow {
        -KvdbController controller
        -JTable inventoryTable
        -JTable historyTable
        -runAsync(msg, task) void
    }

    Index <|.. TreeMapIndex
    Index <|.. SkipListIndex
    Index <|.. BPlusTreeIndex
    Index --> Entry
    LogStore --> Index
    LogStore --> RecordCodec
    LogStore --> Compactor
    LogStore --> Stats
    KvdbController --> LogStore
    MainWindow --> KvdbController
```

### 5.2 Sơ đồ Thực thể — Bố cục Lưu trữ (Storage ER Diagram)

```mermaid
erDiagram
    LOG_FILE ||--o{ RECORD : "contains sequentially"
    LOG_FILE {
        string path
        bytes_4 magic "KVDB"
        int32 version "1"
        long fileSizeBytes
    }
    RECORD {
        int32 crc32
        byte type "1=PUT, 2=DELETE"
        int32 keyLen "1..64KB"
        int32 valLen "0..16MB"
        utf8 key
        utf8 value
    }
    IN_MEMORY_INDEX ||--o| RECORD : "points via offset, length"
    IN_MEMORY_INDEX {
        string key PK
        long offset
        int32 length
    }
    COMPACT_MANIFEST ||--o| LOG_FILE : "commits 2-phase replacement"
    COMPACT_MANIFEST {
        bytes_4 magic "KVDR"
        int32 liveRecordCount
    }
```

### 5.3 Chi tiết Cài đặt, Tách tầng và Xử lý Trường hợp Biên
- **Tổ chức package:** `kvdb.core` (lõi lưu trữ và 3 index), `kvdb.oracle` (`ReferenceStore`), `kvdb.bench` (`Workload`, `Benchmark`, `BenchmarkSuite`, `ChartGenerator`), `kvdb.gui` (`KvdbController`, `MainWindow`).
- **Những lỗi quan trọng đã phát hiện và xử lý triệt để trong quá trình kiểm toán kỹ thuật:**
  1. **Mất khóa Unicode biên khi compaction:** Phiên bản đầu dùng `index.range("", "\uFFFF", ...)` làm rớt các khóa như `"\uFFFFx"` hoặc ký tự surrogate emoji. Đã khắc phục bằng cách bổ sung `Index.forEach(...)` để duyệt toàn bộ tập khóa sống.
  2. **Đóng tài nguyên an toàn khi mở tệp hỏng header:** Trong `LogStore.openInternal()`, nếu header ngắn dưới `8` bytes hoặc sai magic `"KVDB"`, khối `catch` đảm bảo đóng `RandomAccessFile` và đặt `raf = null`, không để store ở trạng thái mở nửa vời.
  3. **Kiểm tra đầu vào nhất quán:** `PUT`, `GET`, `DELETE` đều từ chối khóa `null` hoặc rỗng bằng `IllegalArgumentException`.
  4. **Đọc tuần tự có bộ đệm khi replay:** Dùng `BufferedInputStream` 64 KB trong `replayFrom` thay vì gọi `raf.readFully` hai lần cho mỗi bản ghi, giảm hàng trăm triệu syscall khi chạy kiểm thử `REOPEN` lặp lại.

### 5.4 Giao diện Swing (`MainWindow`) và Ảnh chụp Thực tế
Giao diện [MainWindow.java](file:///c:/Users/THIS%20PC/Documents/A05_Project/src/main/java/kvdb/gui/MainWindow.java) kết nối trực tiếp với [KvdbController.java](file:///c:/Users/THIS%20PC/Documents/A05_Project/src/main/java/kvdb/gui/KvdbController.java) và đẩy toàn bộ thao tác I/O sang `SwingWorker` để không khóa luồng EDT:
- **Điều khiển & Dữ liệu:** Nhập `Key / Range Low`, `Value`, `Range High`, chọn `Active Index` (`B+ Tree`, `Skip List`, `TreeMap`), các nút `PUT / Update`, `GET`, `DELETE`, `RANGE`, `REOPEN`, `COMPACT`, `Load Demo`.
- **Statistics Dashboard (8 thẻ live):** `Active Index`, `Live Keys`, `Log Records (N)`, `Log Size (Disk)`, `Ops (P/G/D/R)`, `Disk I/O (Reads/Writes)`, `Last Op Latency`, `Compaction Status`.
- **Bảng Live Inventory & Operation History:** Hiển thị khóa, giá trị, `Offset`, `Length (B)` thật trên đĩa; click vào dòng tự nạp lên ô nhập để sửa/xóa nhanh.

| Kịch bản demo trên B+ Tree | Chuyển sang Skip List & RANGE | Sau REOPEN & COMPACT (Offset xếp lại từ byte 8) |
|---|---|---|
| ![GUI B+ Tree Demo](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/screenshots/01_gui_bplustree_demo.png) | ![GUI Skip List Range](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/screenshots/02_gui_skiplist_range.png) | ![GUI Reopen and Compact](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/screenshots/03_gui_reopen_compact.png) |

---

## CHƯƠNG 6. THỰC NGHIỆM VÀ ĐÁNH GIÁ

### 6.1 Thiết lập Môi trường và Bộ dữ liệu
- **Phần cứng & Hệ điều hành:** Windows 11 (`amd64`), 16 CPU logical cores.
- **Môi trường JVM:** Java `25.0.3` LTS (`-Xms512m -Xmx2g`), mã nguồn biên dịch với cờ `--release 17` qua Maven 3.9.6 / JUnit Jupiter 5.10.2.
- **Cấu hình Benchmark ([environment.txt](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/benchmark/environment.txt)):** `Seed = 20261202` cố định, warm-up JVM 5.000 bản ghi cho mỗi index trước khi đo, tách thời gian chuẩn bị dữ liệu khỏi vùng `System.nanoTime()`, chế độ `FsyncMode.NONE` để đo thuần hiệu năng thuật toán/lưu trữ mà không bị giới hạn phần cứng đĩa `fsync`.
- **Quy mô thử nghiệm:** $N \in \{10{,}000,\ 100{,}000,\ 1{,}000{,}000\}$ khóa (`item:00000000` ...), 3 trials lấy trung vị cho 10k/100k và 1 trial cho 1M; đo `GET` (5k–10k mẫu), `RANGE` (cửa sổ 50 khóa, 200–400 mẫu), `DELETE` + `PUT` update để kiểm tra `REOPEN` và `COMPACT`, và đo riêng heap RAM của Index sau ổn định GC.

### 6.2 Kiểm chứng Tính đúng đắn (52/52 JUnit 5 Tests PASS)
Toàn bộ bộ kiểm thử tự động chạy sau lần chỉnh sửa cuối cùng ([full-p0-p1-test.log](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/full-p0-p1-test.log)) đạt **52/52 PASS, 0 failures, 0 errors** (11 lớp test):
- **`OracleTest` (3 × 100.000 thao tác hỗn hợp):** Đối chiếu từng bước `PUT`, `DELETE`, `GET`, `RANGE` (kể cả `low > high`), `REOPEN` và `COMPACT` giữa chừng so với `ReferenceStore` (`TreeMap` độc lập) với `SEED = 20261128L` cho cả 3 index.
- **`BPlusTreeIndexTest` (10 tests) & `SkipListIndexTest` (5 tests):** Kiểm tra bất biến cấu trúc (`checkInvariants()`) liên tục mỗi 500 bước trong 50.000 thao tác ngẫu nhiên và kiểm tra xóa cạn hai chiều xuôi/ngược ở `order = 3, 4` (ép borrow & merge liên tục).
- **`CrashRecoveryTest` (5 tests):** Kiểm chứng Normal Restart, Truncated Record (cắt giữa header & payload), Corrupted Checksum (lật bit), và **Crash During Compaction tại đầy đủ 5 giai đoạn** + giả lập tiến trình chết đột ngột để lại tệp tạm trên đĩa.
- **`LogStoreTest` (14 tests), `RecordCodecTest` (7 tests), `MainWindowTest` (2 tests), `BenchmarkSuiteTest` (1 test), `BenchmarkTest` (1 test), `WorkloadTest` (2 tests), `SmokeTest` (2 tests).**

### 6.3 Kết quả Thực nghiệm (trích từ [benchmark_results.csv](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/benchmark/benchmark_results.csv))

| Quy mô ($N$) | Index | PUT p50 / p95 (µs) | GET p50 / p95 / p99 (µs) | DELETE p50 / p95 (µs) | RANGE p50 / p95 (µs) | REOPEN (ms) | COMPACT (ms) | Index RAM (MB / B per key) | Log Before → After Compact (Bytes) |
|---|---|---|---|---|---|---|---|---|---|
| **10,000** | TreeMap | 7.50 / 10.40 | 6.20 / 8.00 / 10.00 | 7.70 / 10.20 | 291.10 / 392.00 | 25.4 | 62.9 | 0.61 MB (64.01 B) | 535,798 → 320,260 |
| **10,000** | SkipList | 5.00 / 9.70 | 4.30 / 7.90 / 10.30 | 10.30 / 14.60 | 262.00 / 295.90 | 26.3 | 60.5 | 0.71 MB (74.67 B) | 535,798 → 320,260 |
| **10,000** | **B+Tree** | **4.80 / 8.80** | **3.90 / 7.00 / 8.20** | **7.00 / 12.10** | **197.80 / 300.40** | **21.8** | **56.0** | **0.36 MB (37.73 B)** | 535,798 → 320,260 |
| **100,000** | TreeMap | 5.90 / 11.40 | 7.00 / 13.60 / 22.40 | 5.90 / 10.70 | 253.10 / 442.90 | 166.1 | 677.1 | 6.11 MB (64.07 B) | 5,377,898 → 3,222,170 |
| **100,000** | SkipList | 6.30 / 12.00 | 7.30 / 15.60 / 25.50 | 7.10 / 13.00 | 246.30 / 447.20 | 279.5 | 545.8 | 7.12 MB (74.67 B) | 5,377,898 → 3,222,170 |
| **100,000** | **B+Tree** | **5.30 / 9.90** | **5.80 / 13.20 / 22.00** | **5.60 / 10.40** | **245.30 / 450.10** | **183.9** | **558.4** | **3.64 MB (38.15 B)** | 5,377,898 → 3,222,170 |
| **1,000,000** | TreeMap | 6.80 / 12.90 | 8.10 / 20.20 / 33.30 | 6.90 / 12.40 | 333.60 / 629.30 | 2,078.9 | 9,372.4 | 64.07 MB (64.07 B) | 44,128,898 → 38,739,833 |
| **1,000,000** | SkipList | 7.70 / 14.60 | 8.70 / 20.00 / 31.00 | 8.10 / 14.60 | 331.80 / 578.60 | 2,949.1 | 7,852.3 | 74.67 MB (74.67 B) | 44,128,898 → 38,739,833 |
| **1,000,000** | **B+Tree** | **6.10 / 11.40** | **7.40 / 18.40 / 30.90** | **6.40 / 11.40** | **325.40 / 560.70** | **2,199.2** | **7,716.7** | **38.17 MB (38.17 B)** | 44,128,898 → 38,739,833 |

### 6.4 Biểu đồ So sánh Thực nghiệm (sinh trực tiếp từ CSV)

| GET Latency theo quy mô | PUT Latency theo quy mô |
|---|---|
| ![GET Latency](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/charts/get_latency_by_scale.png) | ![PUT Latency](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/charts/put_latency_by_scale.png) |

| RANGE Latency theo quy mô | So sánh p50 vs p95 tại 1M bản ghi |
|---|---|
| ![RANGE Latency](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/charts/range_latency_by_scale.png) | ![p50 vs p95](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/charts/p50_p95_comparison.png) |

| Bộ nhớ RAM Index theo quy mô | Dung lượng Log trước/sau Compaction |
|---|---|
| ![Index Memory](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/charts/index_memory_usage.png) | ![Log Compaction](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/charts/log_size_compaction.png) |

| Thời gian REOPEN và COMPACTION theo quy mô |
|---|
| ![Reopen and Compaction Time](file:///c:/Users/THIS%20PC/Documents/A05_Project/evidence/p1/charts/reopen_compaction_time.png) |

### 6.5 Phân tích và Diễn giải Kết quả Thực nghiệm
1. **Lợi thế vượt trội về RAM của B+ Tree (`~38.2 B/key`):** Tại 1 triệu khóa, `BPlusTreeIndex` chỉ tiêu tốn `38.17 MB` — tiết kiệm **40.4%** so với `TreeMap` (`64.07 MB`) và **48.9%** so với `SkipList` (`74.67 MB`). Nguyên nhân là `BPlusTreeIndex` (`order = 64`) gom tối đa 64 khóa vào hai mảng `String[]` và `Entry[]` dùng chung trong một đối tượng `LeafNode`, loại bỏ phần lớn *object header* (12–16 bytes/object trên JVM 64-bit) và các con trỏ `left/right/parent/color` (của Red-Black Tree) hay mảng `Node[] forward` (của Skip List).
2. **Độ trễ `GET` và `PUT` tăng rất chậm theo hàm logarit:** Khi dữ liệu tăng gấp **100 lần** (từ 10k lên 1M), `GET p50` của `B+Tree` chỉ tăng từ `3.90 µs` lên `7.40 µs` (chưa tới 2×), chứng minh trực quan chi phí $O(\log n)$ + `1` lần seek đĩa. `B+Tree` đạt `GET p50` và `PUT p50` nhanh nhất ở mọi quy mô nhờ chiều cao cây $\le 4$ và tính cục bộ bộ nhớ (*CPU cache locality*).
3. **Vì sao `RANGE` hội tụ quanh ~325 µs cho cả 3 index tại 1M?** Vì truy vấn khoảng đọc 50 khóa phải thực hiện 50 lần `raf.seek` + `raf.readFully` + tính `CRC32` trên đĩa (chi phí I/O chiếm đa số thời gian của 325 µs, lấn át chênh lệch vài trăm nanosecond tìm kiếm trong RAM). Dù vậy, `B+Tree` vẫn nhanh nhất (`325.4 µs` vs `333.6 µs` ở p50 và `560.7 µs` vs `629.3 µs` ở p95) nhờ duyệt lá liên kết trực tiếp.
4. **Hiệu năng `REOPEN` và `COMPACT`:** Khi `REOPEN` 1 triệu bản ghi, `SkipList` mất `2,949 ms` chậm hơn `TreeMap` (`2,079 ms`) và `B+Tree` (`2,199 ms`) do chi phí cấp phát ngẫu nhiên mảng `forward[]` và duyệt nhiều tầng con trỏ cho mỗi lần chèn khi replay. Về lưu trữ, ở kịch bản 100k với 20% cập nhật + 20% xóa, `COMPACT` thu hồi được **40.1% dung lượng đĩa** (`5.38 MB` xuống `3.22 MB`).

---

## CHƯƠNG 7. THẢO LUẬN VÀ KẾT LUẬN

### 7.1 Kết quả đạt được
Đồ án đã xây dựng hoàn chỉnh một hệ thống **Persistent Mini Key-Value Database** bằng Java 17 gồm: định dạng nhị phân có `CRC32`, engine append-only `LogStore`, 3 chỉ mục (`TreeMap`, `SkipList`, `B+Tree` tự cài đầy đủ borrow/merge), `Compactor` hai pha an toàn sự cố, giao diện Swing trực quan chạy nền bằng `SwingWorker`, và bộ kiểm thử/benchmark chứng minh qua 52 unit/oracle/crash/GUI tests cùng thực nghiệm tới `1,000,000` bản ghi.

### 7.2 Điểm mạnh và Hạn chế
- **Điểm mạnh:** Tách bạch rõ tầng lõi với GUI; đảm bảo bền vững và chống mất dữ liệu khi mất điện ở cả đuôi log lẫn giữa quá trình compaction; B+ Tree tự cài giảm gần 50% RAM so với Skip List và vượt qua kiểm tra bất biến nghiêm ngặt.
- **Hạn chế hiện tại:**
  1. Toàn bộ tập khóa đang sống phải nằm vừa trong RAM (chỉ mục *dense*).
  2. Mô hình đơn luồng (`synchronized`) chưa hỗ trợ nhiều client đọc song song không khóa (*concurrent reads*).
  3. Trước compaction, `RANGE` rộng phải thực hiện nhiều seek ngẫu nhiên trên đĩa.
  4. Bộ đo `BenchmarkSuite` chạy ở `FsyncMode.NONE` và quy mô 1M thực hiện 1 lượt chạy.

### 7.3 Hướng phát triển trong tương lai
1. **Sparse Index + SSTable / LSM-Tree:** Chia dữ liệu thành nhiều phân đoạn bất biến đã sắp xếp trên đĩa, chỉ lưu mốc thưa trong RAM để vượt giới hạn bộ nhớ vật lý.
2. **Bloom Filter & Hint File:** Dùng Bloom Filter chặn nhanh các `GET` khóa không tồn tại (giảm I/O vô ích) và Hint File (như Bitcask) lưu sẵn `(key, offset, length)` để rút ngắn `REOPEN` mà không cần đọc lại phần `value`.
3. **Đồng thời hóa (Concurrency):** Nâng cấp sang `ReentrantReadWriteLock` hoặc cấu trúc lock-free/MVCC cho phép nhiều luồng `GET`/`RANGE` chạy song song.

---

## CHƯƠNG 8. TÀI LIỆU THAM KHẢO

1. Justin Sheehy & David Smith (2010), *Bitcask: A Log-Structured Hash Table for Fast Key/Value Data*, Basho Technologies Whitepaper.
2. Sanjay Ghemawat & Jeff Dean (2011), *LevelDB Implementation Notes & Log/SSTable Format*, Google Open Source.
3. William Pugh (1990), *Skip Lists: A Probabilistic Alternative to Balanced Trees*, Communications of the ACM, Vol. 33, No. 6, pp. 668–676.
4. Douglas Comer (1979), *The Ubiquitous B-Tree*, ACM Computing Surveys, Vol. 11, No. 2, pp. 121–137.
5. Martin Kleppmann (2017), *Designing Data-Intensive Applications*, Chapter 3: Storage and Retrieval, O'Reilly Media.
6. Oracle Corporation, *Java Platform, Standard Edition 17 API Specification (`java.util.TreeMap`, `java.nio.channels.FileChannel`, `java.util.zip.CRC32`, `javax.swing.SwingWorker`)*.
