# Báo cáo kiểm tra tổng thể dự án

**Ngày kiểm tra:** 29-11-2026  
**Phạm vi:** Đọc toàn bộ `Require.md`; khảo sát tài liệu, cấu hình, toàn bộ 13 tệp mã Java chính và 8 tệp kiểm thử; đối chiếu logic theo các luồng dữ liệu chính.
**Kết luận ngắn:** Dự án có lõi KV store hoạt động với log bền vững, ba cách cài đặt chỉ mục, giao diện Swing và bộ kiểm thử đối chiếu đáng kể. Tuy vậy, `COMPACT` có trường hợp làm mất dữ liệu; thống kê truy cập chỉ mục không phản ánh đúng số lượt thăm; báo cáo kỹ thuật và bằng chứng đánh giá chưa có trong kho mã.

## 1. Tổng quan dự án

- **Loại ứng dụng:** Cơ sở dữ liệu khóa-giá trị bền vững quy mô nhỏ, ứng dụng máy tính để bàn Java/Swing; dữ liệu lưu bằng nhật ký chỉ ghi nối tiếp.
- **Công nghệ:** Java, Maven Wrapper, JUnit 5. Maven khai báo `maven.compiler.release=25`; JAR có điểm khởi chạy `kvdb.gui.MainWindow`.
- **Lưu trữ:** `data/data.log` là tệp dữ liệu; không thấy SQL, ORM hay máy chủ cơ sở dữ liệu riêng. Chỉ mục được dựng lại trong RAM từ nhật ký.
- **API, xác thực và phân quyền:** Không tìm thấy máy chủ HTTP/API, cơ chế đăng nhập hoặc phân quyền. Với ứng dụng máy tính để bàn cục bộ hiện tại, các thành phần này không được yêu cầu rõ trong `Require.md`; không xem sự vắng mặt đó là lỗi chức năng. Nếu định phục vụ nhiều người dùng hoặc mở API, cần thiết kế chúng trước khi triển khai.
- **Các module chính:** `kvdb.core`, `kvdb.gui`, `kvdb.bench`, `kvdb.oracle`; kiểm thử tương ứng nằm dưới `src/test/java`.
- **Tài liệu:** Có `Require.md`, `SPEC.md`, `RUNNABILITY_REPORT.md`; chưa thấy báo cáo kỹ thuật khoảng 20 trang theo yêu cầu.
- **Phạm vi dữ liệu:** Không sửa hoặc xóa tệp dữ liệu/cơ sở dữ liệu. `data/data.log` được giữ nguyên.
- **Giới hạn xác minh:** Không biên dịch/chạy kiểm thử trong đợt audit để tránh thay đổi các tệp sinh trong `target/`. Các báo cáo Surefire có sẵn ghi nhận tổng cộng 36 kiểm thử đạt, 0 lỗi/thất bại/bỏ qua; dấu thời gian trên các tệp báo cáo là 28-11-2026. Đây là bằng chứng lịch sử trong không gian dự án, không phải kết quả chạy lại trên mã nguồn hiện tại. `RUNNABILITY_REPORT.md` cũng ghi giao diện từng khởi động được nhưng chưa thao tác kiểm chứng các nút.

## 2. Danh sách module và chức năng

| Module | Thành phần | Chức năng và đánh giá |
|---|---|---|
| Lưu trữ / lõi | `LogStore`, `RecordCodec`, `Entry`, `Stats` | Mã hóa bản ghi CRC32; ghi nối tiếp PUT/DELETE; GET/RANGE; phát lại/phục hồi; chế độ fsync; báo thống kê. Có xử lý giới hạn kích thước khóa/giá trị và kiểm tra CRC. Có lỗi thống kê và vòng đời tệp được liệt kê ở phần 6. |
| Chỉ mục | `Index`, `TreeMapIndex`, `SkipListIndex`, `BPlusTreeIndex` | Giao diện chỉ mục có thứ tự và ba cách cài đặt; range đóng, thứ tự theo `String.compareTo`. Có kiểm thử ngẫu nhiên đối chiếu với TreeMap chuẩn. |
| Nén log | `Compactor` và `LogStore.compact()` | Ghi lại các bản ghi còn sống, ép tệp tạm xuống đĩa rồi thay thế log; hiện có lỗi giới hạn trên khi thu thập khóa trước khi compact. |
| Giao diện | `MainWindow` | Các nút PUT/Update, GET, DELETE, RANGE, REOPEN, COMPACT; có thông báo khoảng sai và bắt lỗi I/O/đầu vào tại giao diện. Các thao tác tệp chạy đồng bộ trên luồng sự kiện Swing. |
| Đo hiệu năng | `Workload`, `Benchmark` | Sinh khối lượng thao tác cố định theo hạt giống và chạy cùng khối lượng trên TreeMap, Skip List, B+ tree; đo thời gian thực thi và bộ đếm lượt đọc. Chưa có quy trình đo lặp/làm nóng hay kết quả phân tích được lưu. |
| Oracle | `ReferenceStore` | Mô hình TreeMap độc lập để so sánh trạng thái/đầu ra của LogStore trong kiểm thử. |
| Kiểm thử | 8 lớp JUnit | Kiểm tra mã hóa, chỉ mục, LogStore, đuôi tệp hỏng, compact, khối lượng thao tác và đo hiệu năng; có 100.000 thao tác đối chiếu cho từng chỉ mục. Chưa có kiểm thử giao diện và một số trường hợp lỗi biên nêu tại phần 8. |

### Đối chiếu chức năng triển khai theo `SPEC.md`

| Chức năng | Trạng thái | Bằng chứng/ghi chú |
|---|---|---|
| PUT/upsert và ghi nối tiếp log | Đã triển khai | Ghi bản ghi trước rồi cập nhật chỉ mục; kiểm thử upsert và mở lại. |
| GET và kiểm tra CRC | Đã triển khai | Lấy offset từ chỉ mục, đọc bản ghi và xác minh CRC/loại bản ghi. |
| DELETE/tombstone | Đã triển khai | Không ghi tombstone khi khóa không tồn tại; kiểm thử xác nhận. |
| RANGE đóng hai đầu | Đã triển khai | Các chỉ mục trả thứ tự tăng dần; LogStore đọc giá trị từng bản ghi. |
| REOPEN/phát lại, cắt phần đuôi hỏng | Đã triển khai | Có kiểm tra kích thước, loại bản ghi, CRC và kiểm thử phần đuôi bị ghi dở/hỏng. Header sai thì báo lỗi thay vì tự phục hồi. |
| EVERY_WRITE/BATCH/NONE | Đã triển khai | Có force theo chế độ; hàm tạo tự đổi `batchSize <= 0` thành 1 thay vì báo dữ liệu nhập không hợp lệ. |
| COMPACT | Có triển khai nhưng có lỗi | Có force tệp tạm và thay thế nguyên tử; một nhóm khóa hợp lệ bị bỏ khỏi phạm vi thu thập trước khi ghi lại. |
| Giao diện | Một phần | Có luồng xử lý các nút trong mã; tài liệu chạy ứng dụng chỉ xác nhận khởi động, chưa chứng minh tương tác thực tế. |
| Đo hiệu năng và khối lượng thao tác | Một phần | Có mã đo/chạy khối lượng thao tác và kiểm thử so trạng thái cuối; chưa có báo cáo kết quả/thí nghiệm tái lập. |

## 3. Bảng đối chiếu yêu cầu trong `Require.md`

Quy ước: **Hoàn thành** = có bằng chứng trực tiếp đầy đủ trong mã/tài liệu; **Một phần** = có triển khai nhưng thiếu bằng chứng hoặc thiếu phần yêu cầu; **Chưa triển khai** = không tìm thấy sản phẩm bàn giao/chức năng yêu cầu; **Không đủ bằng chứng** = không thể xác nhận chỉ từ kho mã.

| ID | Yêu cầu | Trạng thái | Đối chiếu với kho mã |
|---|---|---|---|
| REQ-01 | Hiểu rõ vấn đề, mục tiêu, ràng buộc và cách giải quyết (mục 2.1) | Một phần | `SPEC.md` mô tả KV store, định dạng log, thao tác và một số quyết định. Chưa thấy phát biểu bài toán, động lực, mục tiêu/giới hạn và ứng dụng thực tế được trình bày đầy đủ như báo cáo kỹ thuật yêu cầu. |
| REQ-02 | Giải thích cấu trúc dữ liệu/thuật toán, lý do chọn và phương án thay thế (mục 2.2) | Một phần | Có TreeMap làm mốc đối chiếu, Skip List, B+ tree; chú thích trong mã giải thích một số bất biến và sự đánh đổi. Chưa có tài liệu tổng hợp đầy đủ so sánh/lý do lựa chọn cho toàn bộ thuật toán. |
| REQ-03 | Phân tích độ phức tạp thời gian và không gian của thuật toán/chức năng chính (mục 2.3) | Một phần | Có vài độ phức tạp trong chú thích Skip List/B+ tree và O(N) cho một số thao tác trong `SPEC.md`; thiếu bảng phân tích nhất quán theo thao tác, trường hợp tốt/trung bình/xấu và bộ nhớ. |
| REQ-04 | Có chương trình hoạt động và giao diện minh họa ví dụ có ý nghĩa (mục 2.4) | Một phần | Lõi và giao diện có thật; `RUNNABILITY_REPORT.md` ghi nhận ứng dụng mở được nhưng nêu rõ chưa kiểm tra tương tác. Không thể dùng việc có nút hoặc tên hàm làm bằng chứng toàn bộ luồng giao diện đã hoạt động. |
| REQ-05 | Kiểm thử tính đúng, hiệu năng, nhiều kích thước/điều kiện đầu vào; phân tích ưu/nhược điểm (mục 2.5) | Một phần | Có kiểm thử đơn vị/đối chiếu ngẫu nhiên, đối chiếu 100.000 thao tác và chương trình đo hiệu năng. Chưa thấy kết quả đo, so sánh theo nhiều quy mô, bảng/biểu đồ hoặc diễn giải thực nghiệm; chương trình hiện chỉ đo một lượt cho mỗi chỉ mục. |
| REQ-06 | Mỗi thành viên nhóm hiểu và giải thích được phần kỹ thuật (mục 2.6) | Không đủ bằng chứng | Không thể xác minh năng lực/hiểu biết từng thành viên từ mã nguồn. |
| REQ-07.1 | Báo cáo kỹ thuật: giới thiệu, động lực, phát biểu bài toán, mục tiêu, phạm vi, ứng dụng | Chưa triển khai | Chưa thấy báo cáo kỹ thuật trong kho mã. `SPEC.md` chỉ là đặc tả hệ thống, không thay thế đầy đủ phần này. |
| REQ-07.2 | Báo cáo kỹ thuật: nền tảng lý thuyết, khái niệm, phương án và hạn chế | Chưa triển khai | Không thấy tài liệu báo cáo tương ứng. |
| REQ-07.3 | Báo cáo kỹ thuật: thuật toán, mục đích cấu trúc dữ liệu, giải thích, biện minh, mã giả/lưu đồ/ví dụ | Một phần | Có mã triển khai và chú thích giải thích; chưa có phần trình bày hệ thống trong báo cáo kỹ thuật, mã giả/lưu đồ hoặc biện minh bao quát. |
| REQ-07.4 | Báo cáo kỹ thuật: độ phức tạp thời gian/không gian, trường hợp tốt/trung bình/xấu, đánh đổi | Một phần | Mã nguồn/`SPEC.md` có một số mô tả tiệm cận; chưa đủ phạm vi/chi tiết theo yêu cầu. |
| REQ-07.5 | Báo cáo kỹ thuật: chi tiết triển khai, tích hợp, chức năng/giao diện, thách thức và giải pháp | Một phần | Có mã và `SPEC.md`; thiếu báo cáo giải thích triển khai, giao diện và các thách thức/giải pháp. |
| REQ-07.6 | Báo cáo kỹ thuật: thiết lập thí nghiệm, dữ liệu, tính đúng/các trường hợp biên, hiệu năng, so sánh, kết quả và diễn giải | Một phần | Kiểm thử cung cấp một phần bằng chứng tính đúng/các trường hợp biên; khối lượng thao tác/chương trình đo hiệu năng tồn tại nhưng không có kết quả hoặc phân tích thực nghiệm lưu trong kho mã. |
| REQ-07.7 | Báo cáo kỹ thuật: phát hiện, điểm mạnh/yếu, bài học, hướng phát triển | Chưa triển khai | Chưa có báo cáo kỹ thuật/phần thảo luận và kết luận. |
| REQ-07.8 | Báo cáo kỹ thuật: tài liệu tham khảo | Một phần | Có liên kết tham khảo trong chú thích B+ tree/Skip List; chưa có mục tài liệu tham khảo trong báo cáo kỹ thuật. |
| REQ-07 | Báo cáo kỹ thuật khoảng 20 trang (không tính bìa, mục lục, tài liệu tham khảo, phụ lục) | Chưa triển khai | Không thấy tệp báo cáo kỹ thuật. |
| REQ-08 | Mã nguồn đầy đủ (mục 4.1) | Hoàn thành | Mã Java và dự án Maven có mặt trong kho mã. Tính đúng đắn hoàn toàn vẫn bị giới hạn bởi AUD-01. |
| REQ-09 | Giao diện chức năng (mục 4.2) | Một phần | Có giao diện Swing và luồng gọi phần lõi; chưa có kiểm thử tương tác giao diện, tài liệu chạy nêu rõ các nút chưa được thao tác kiểm chứng. |
| REQ-10 | Báo cáo kỹ thuật theo yêu cầu (mục 4.3) | Chưa triển khai | Không có báo cáo 20 trang trong kho mã. |
| REQ-11 | Demo hoạt động và giải thích kỹ thuật (mục 4.4) | Không đủ bằng chứng | `RUNNABILITY_REPORT.md` ghi nhận ứng dụng khởi động, không có bằng chứng demo thao tác và phần hỏi đáp/giải thích. |
| REQ-12 | Nếu đề tài cơ bản quá đơn giản thì mở rộng theo hướng chiều sâu DSA, không chỉ thêm giao diện (mục 1, 5) | Một phần | So sánh ba chỉ mục, phục hồi sau sự cố và compaction là mở rộng có chiều sâu DSA. Chưa có đánh giá thực nghiệm đủ để chứng minh hiệu quả/giới hạn của các mở rộng. |
| REQ-13 | Hiểu vì sao/cách hệ thống hoạt động và cách cải thiện hiệu quả (mục 6) | Một phần | Mã nguồn và `SPEC.md` thể hiện thiết kế; phân tích/đánh giá giải thích có hệ thống còn thiếu trong báo cáo kỹ thuật. |

## 4. Danh sách chức năng còn thiếu

1. **Báo cáo kỹ thuật khoảng 20 trang** và các phần bắt buộc của nó (REQ-07, REQ-10).
2. **Bằng chứng đánh giá hiệu năng thực nghiệm:** kết quả trên nhiều quy mô dữ liệu, so sánh có lặp/làm nóng, bảng/biểu đồ và phần diễn giải (REQ-05, REQ-07.6).
3. **Xác minh tương tác giao diện:** kiểm tra các nút và phản hồi lỗi bằng kiểm thử/hướng dẫn thao tác; hiện chỉ có bằng chứng khởi động trong tài liệu cũ.
4. **Giải thích độ phức tạp đầy đủ:** bảng thời gian/không gian cho GET, PUT, DELETE, RANGE, REOPEN, COMPACT và từng loại chỉ mục; trường hợp tốt/trung bình/xấu khi thích hợp.
5. **Đánh giá biên Unicode cho compaction:** kiểm thử khóa lớn hơn `"\uFFFF"` theo `String.compareTo`, cùng kiểm chứng dữ liệu trước/sau compact.
6. **Xác nhận demo/hiểu biết cá nhân:** không thể xác minh trong kho mã; cần bằng chứng ngoài chương trình theo yêu cầu môn học.

Không thấy yêu cầu về REST API, authentication, authorization hay database quan hệ trong `Require.md`; không liệt kê chúng là chức năng bắt buộc còn thiếu.

## 5. Danh sách lỗi và rủi ro

| ID | Mức độ | File/dòng | Mô tả | Yêu cầu liên quan | Khắc phục |
|---|---|---|---|---|---|
| AUD-01 | **P1 – Cao (mất dữ liệu)** | `src/main/java/kvdb/core/LogStore.java:313` | `compact()` lấy toàn bộ khóa bằng `index.range("", "\uFFFF", ...)`. Theo `String.compareTo`, khóa hợp lệ như `"\uFFFFx"` lớn hơn `"\uFFFF"` nên không được đưa vào danh sách; `Compactor` chỉ ghi lại danh sách nhận được. Sau compact, khóa đó biến mất khỏi log/chỉ mục. Bộ mã hóa cho phép khóa Unicode và không giới hạn ký tự này. | REQ-05, REQ-08, REQ-13; `SPEC.md` mục 5, 9 về COMPACT và giữ các khóa còn sống. | Không dùng mốc hữu hạn để biểu diễn vô cực; thêm API duyệt toàn chỉ mục hoặc dùng bộ lặp/toàn bộ entries; bổ sung kiểm thử compact với khóa `"\uFFFFx"` và kiểm tra sau khi mở lại. |
| AUD-02 | **P2 – Trung bình (độ tin cậy số liệu)** | `src/main/java/kvdb/core/LogStore.java:249,253,256,280`; `src/main/java/kvdb/core/Stats.java:5-12` | `indexEntriesVisited` trong RANGE được gán bằng số kết quả (`entries.size()`), không đo số nút/phần tử mà chỉ mục thật sự đi qua; GET không tìm thấy luôn báo 1 kể cả chỉ mục rỗng. Do đó số liệu không đáp ứng định nghĩa “số entry index đã duyệt” trong `SPEC.md` mục 6 và không thể dùng so sánh chi phí chỉ mục chính xác. | REQ-03, REQ-05; `SPEC.md` mục 6. | Định nghĩa rõ số liệu và đo trong từng chỉ mục khi tìm kiếm/range; hoặc đổi tên thành số kết quả nếu chỉ muốn báo số phần tử khớp; thêm kiểm thử cho tìm thấy/không tìm thấy/chỉ mục rỗng và range có vùng quét lớn hơn số kết quả. |
| AUD-03 | **P2 – Trung bình (tài nguyên/vòng đời tệp)** | `src/main/java/kvdb/core/LogStore.java:68-100,300-303` | `openInternal()` gán `raf` trước khi kiểm tra header/phát lại log. Nếu tệp quá ngắn hoặc header sai, hàm ném `IOException` nhưng không đóng tài nguyên tệp. Đặc biệt, khi `reopen()` thất bại, đối tượng còn tồn tại với `raf` đang mở và chỉ mục/trạng thái đã đặt lại một phần; bên gọi có thể tiếp tục dùng store ở trạng thái không nhất quán. | REQ-05; `SPEC.md` mục 8 về kiểm tra header/phục hồi. | Bọc quá trình mở/phát lại trong xử lý dọn tài nguyên; chỉ gán handle vào trạng thái đối tượng sau khi mở/phát lại thành công, hoặc đóng và đánh dấu store không thể dùng khi lỗi; kiểm thử khởi tạo/mở lại với header hỏng và kiểm tra trạng thái/tài nguyên. |
| AUD-04 | **P2 – Trung bình (khả năng phản hồi giao diện)** | `src/main/java/kvdb/gui/MainWindow.java:146-178,187-190,221-225` | Listener của nút thực hiện RANGE, REOPEN và COMPACT đồng bộ trên luồng sự kiện Swing. Các thao tác này đọc/ghi nhiều bản ghi; với log lớn, cửa sổ có thể đứng lâu và không xử lý thao tác nhập/vẽ lại. | REQ-04, REQ-05; REQ-07.5. | Chạy tác vụ I/O dài trong `SwingWorker`/executor và trả kết quả về EDT; hiển thị trạng thái tiến độ/lỗi; thêm kiểm thử tương tác với tập dữ liệu lớn. |
| AUD-05 | **P2 – Trung bình (khả năng mở rộng/bộ nhớ)** | `src/main/java/kvdb/core/LogStore.java:264-280,309-318`; `src/main/java/kvdb/core/Compactor.java:20-31` | RANGE giữ toàn bộ `MapEntry`, sau đó giữ toàn bộ `KeyValue` và giá trị đã giải mã trong RAM. COMPACT cũng giữ toàn bộ entries/values trước khi ghi; rồi `Compactor` sắp xếp lại danh sách dù LogStore đã thu thập theo thứ tự chỉ mục. Với nhiều khóa hoặc giá trị lớn (giới hạn 16 MB mỗi giá trị), bộ nhớ tăng theo tổng dữ liệu còn sống và có thể gây áp lực heap/OOM. | REQ-01, REQ-03, REQ-05, REQ-12; `SPEC.md` mục 5 về RANGE/COMPACT. | Dùng iterator/callback dạng luồng để đọc và ghi tuần tự; thiết kế API range phân trang/luồng nếu phù hợp; tránh giữ bản sao cả danh sách và tránh sắp xếp trùng; đo bộ nhớ đỉnh theo quy mô. |
| AUD-06 | **P2 – Trung bình (bảo mật dữ liệu, có điều kiện)** | `src/main/java/kvdb/core/RecordCodec.java:77-109`; `src/main/java/kvdb/core/LogStore.java:208-216` | Giá trị/khóa được mã hóa UTF-8 trực tiếp vào log, không mã hóa khi lưu trữ. Người có quyền đọc tệp có thể xem dữ liệu. Đây là rủi ro nếu ứng dụng lưu dữ liệu nhạy cảm; `Require.md` hiện không đặt yêu cầu cụ thể về bảo mật/bí mật, nên không kết luận đây là vi phạm yêu cầu hiện tại. | Không có yêu cầu cụ thể về bảo mật dữ liệu lưu trữ trong `Require.md`; REQ-01 về xác định ràng buộc. | Ghi rõ mô hình đe dọa/phạm vi dữ liệu; nếu dữ liệu nhạy cảm thì cân nhắc mã hóa khi lưu và quản lý khóa phù hợp, đồng thời giới hạn quyền tệp theo hệ điều hành. |
| AUD-07 | **P3 – Thấp (kiểm tra dữ liệu nhất quán)** | `src/main/java/kvdb/core/LogStore.java:246-254` | `get(null)` và `get("")` trả kết quả `NOT_FOUND`, trong khi PUT/DELETE từ chối khóa rỗng. Điều này biến dữ liệu nhập không hợp lệ thành trường hợp “không tồn tại”, khó phân biệt lỗi nhập liệu với kết quả hợp lệ. | `SPEC.md` mục 2 về khóa hợp lệ; yêu cầu kiểm tra dữ liệu/xử lý lỗi trong phạm vi audit. | Áp dụng cùng quy tắc kiểm tra dữ liệu cho GET/PUT/DELETE và kiểm tra giao diện hiển thị lỗi dữ liệu nhập riêng với NOT_FOUND. |
| AUD-08 | **P2 – Trung bình (độ tin cậy đo hiệu năng)** | `src/main/java/kvdb/bench/Benchmark.java:36-82,85-96` | Mỗi chỉ mục được chạy một lần, theo thứ tự cố định TreeMap → SkipList → B+ tree, không có bước làm nóng/lặp đo hoặc phân tích biến thiên. Thời gian `elapsedNanos` vì vậy dễ chịu ảnh hưởng của JIT/GC/thứ tự chạy và chưa đủ để kết luận chỉ mục nào nhanh hơn. | REQ-03, REQ-05, REQ-07.6. | Thêm bước làm nóng và nhiều lần đo; đảo thứ tự chạy hoặc tách tiến trình; báo trung vị/phân vị, cấu hình máy/JDK, khối lượng thao tác/seed và nhiều kích thước; lưu kết quả và diễn giải. |

## 6. Vấn đề kiến trúc và chất lượng code

| ID | Mức độ | File/dòng | Mô tả | Yêu cầu liên quan | Hướng cải thiện |
|---|---|---|---|---|---|
| AUD-09 | **P1 – Cao (sản phẩm bàn giao)** | Không có tệp báo cáo tương ứng ở thư mục gốc; yêu cầu tại `Require.md` mục 3, 4.3 | Không tìm thấy báo cáo kỹ thuật ~20 trang. `SPEC.md` và `RUNNABILITY_REPORT.md` có giá trị nhưng không bao phủ cấu trúc báo cáo, độ phức tạp, phân tích thí nghiệm, thảo luận/kết luận và tài liệu tham khảo theo yêu cầu. | REQ-07 và REQ-10. | Tạo báo cáo kỹ thuật riêng theo đủ mục 3.1–3.8, dùng kết quả đo hiệu năng có thể tái lập; không coi báo cáo audit này là báo cáo kỹ thuật môn học. |
| AUD-10 | **P1 – Cao (bằng chứng đánh giá)** | `src/main/java/kvdb/bench/Benchmark.java:52-82,85-96`; chưa có kết quả thực nghiệm trong tài liệu | Có chương trình đo hiệu năng nhưng kho mã không có kết quả theo kích thước đầu vào, bảng/biểu đồ hoặc phân tích ưu/nhược điểm. Bản thân chương trình đo mỗi cách cài đặt một lượt; chưa đủ bằng chứng cho yêu cầu đánh giá. | REQ-05, REQ-07.6, REQ-12. | Xây dựng quy trình đo có kiểm soát, chạy nhiều kích thước và khối lượng thao tác, lưu dữ liệu thô/tóm tắt; phân tích tính đúng, thông lượng, lượt đọc, số byte và giới hạn. |
| AUD-11 | **P2 – Trung bình (khả năng xác nhận chất lượng)** | Không có thư mục `src/test/java/kvdb/gui/`; `src/test/java/kvdb/core/LogStoreTest.java`, `RecordCodecTest.java` | Kiểm thử lõi tốt nhưng chưa có kiểm thử giao diện; chưa thấy kiểm thử cụ thể cho compact với khóa `> "\uFFFF"`, header sai qua `reopen()`, trạng thái sau khi `openInternal()` lỗi, GET với dữ liệu nhập sai, hoặc tính đúng của `indexEntriesVisited`. Không có bằng chứng độ bao phủ dòng/nhánh. | REQ-04, REQ-05, REQ-07.6. | Ưu tiên kiểm thử hồi quy cho AUD-01–04, kiểm thử lỗi tệp và thao tác giao diện; bổ sung báo cáo độ bao phủ nếu cần đánh giá định lượng. |
| AUD-12 | **P3 – Thấp (dọn dẹp/duy trì)** | `src/main/java/kvdb/core/Stats.java:12`; `src/test/java/kvdb/core/BPlusTreeIndexTest.java:4`; `src/main/java/kvdb/core/Compactor.java:23` | `Stats.EMPTY` không được tham chiếu nơi khác; import `RepeatedTest` không dùng; danh sách do `LogStore.compact()` lấy từ chỉ mục có thứ tự lại được sắp xếp lần nữa trong `Compactor`. Đây là dư thừa nhỏ, không phải lỗi chức năng chính. | REQ-03; chất lượng mã. | Xóa phần không dùng trong lần thay đổi mã được phê duyệt; chỉ bỏ bước sắp xếp nếu quy ước thứ tự của API Compactor được xác định rõ hoặc có thiết kế thay thế an toàn. |

### Kiến trúc, trùng lặp và mã không dùng

- Kiến trúc phân package tương đối rõ, phần lõi không phụ thuộc giao diện; nhật ký là nguồn dữ liệu chính và các chỉ mục có giao diện chung.
- `LogStore` hiện tập trung mã hóa/phát lại, quản lý tệp, fsync, truy vấn, thống kê, mở lại và điều phối compaction. Khi mở rộng nên cân nhắc tách trách nhiệm, nhưng tránh phân rã quá mức trước khi có yêu cầu mới.
- Không phát hiện bản sao nguyên khối rõ ràng của thuật toán lõi; ba chỉ mục có phần lặp là khác biệt cần thiết giữa các cấu trúc. Có bước sắp xếp thừa nêu tại AUD-12.
- Không thấy mã API/mạng/xác thực cần kiểm tra sâu hơn; đây là ứng dụng máy tính để bàn cục bộ.
- Bảo mật hiện chủ yếu là giới hạn dữ liệu đầu vào và CRC để phát hiện hỏng dữ liệu; CRC không phải cơ chế chống sửa đổi có chủ đích hay mã hóa.

## 7. Những phần cần bổ sung test

Ưu tiên bổ sung kiểm thử có thể tái hiện lỗi/khẳng định yêu cầu sau:

1. **Compaction không mất khóa:** lưu khóa `"\uFFFFx"` (và khóa Unicode biên khác), compact, đóng/mở lại, xác minh khóa/giá trị và range còn nguyên.
2. **Thất bại khi mở lại:** làm hỏng header sau khi store được mở; xác minh `reopen()` báo lỗi rõ ràng, store không ở trạng thái mở nửa vời, tài nguyên được đóng và không cho ghi nhầm.
3. **Số liệu chỉ mục:** kiểm tra GET tìm thấy/không tìm thấy trên chỉ mục rỗng/không rỗng; RANGE có ít kết quả nhưng phải đi qua nhiều nút; xác minh định nghĩa `indexEntriesVisited`.
4. **Validation:** `get(null)`/`get("")` có kết quả lỗi input nhất quán với PUT/DELETE thay vì `NOT_FOUND`.
5. **Kiểm thử giao diện:** PUT→GET, DELETE, RANGE hợp lệ/sai, REOPEN/COMPACT và lỗi I/O/kiểm tra dữ liệu; kiểm tra giao diện vẫn phản hồi trong thao tác dài.
6. **Fsync và phục hồi:** kiểm tra ngưỡng BATCH, đồng bộ khi đóng, kích thước lô sai, lỗi ghi/force; phân biệt điều có thể khẳng định từ kiểm thử với đảm bảo vật lý của hệ điều hành.
7. **Thí nghiệm đo hiệu năng:** chạy khối lượng thao tác lặp lại ở nhiều kích thước miền khóa/số thao tác, kiểm tra trạng thái kết quả giữa các chỉ mục và lưu dữ liệu thời gian/bộ nhớ.
8. **Độ bao phủ:** chưa có báo cáo độ bao phủ trong kho mã nên không đủ bằng chứng để đưa tỷ lệ; nếu môn học yêu cầu định lượng, chạy công cụ đo độ bao phủ trong lượt xác minh riêng được phê duyệt.

## 8. Đề xuất cải thiện

1. Sửa cách duyệt toàn bộ chỉ mục trong compact, rồi thêm kiểm thử hồi quy cho AUD-01 trước khi phát hành.
2. Chốt định nghĩa số liệu và đo trực tiếp trong chỉ mục; không báo số lượng kết quả như số lượt thăm.
3. Đảm bảo open/reopen có trạng thái nhất quán, đóng tài nguyên khi mở/phát lại thất bại.
4. Chuyển thao tác I/O dài ra khỏi luồng sự kiện Swing; cân nhắc xử lý dạng luồng cho RANGE/COMPACT để kiểm soát RAM.
5. Chuẩn hóa kiểm tra dữ liệu đầu vào và thông báo lỗi giữa phần lõi/giao diện.
6. Nâng chương trình đo hiệu năng thành quy trình có thể tái lập, đo nhiều quy mô, lặp/làm nóng, ghi kết quả và phân tích giới hạn.
7. Bổ sung báo cáo kỹ thuật theo yêu cầu môn học, gồm phần độ phức tạp đầy đủ và kết quả thử nghiệm thực tế; ghi rõ điều nào là đo được, điều nào là phân tích lý thuyết.
8. Xác định liệu ứng dụng có xử lý dữ liệu nhạy cảm không; chỉ bổ sung mã hóa/xác thực nếu mô hình đe dọa hoặc yêu cầu triển khai đòi hỏi.

## 9. Kế hoạch khắc phục theo mức ưu tiên

| Ưu tiên | Việc cần làm | Finding / yêu cầu | Tiêu chí hoàn thành |
|---|---|---|---|
| **P0** | Không có vấn đề P0 được xác nhận trong phạm vi audit tĩnh này. | — | Không suy diễn mức khẩn cấp cao nhất khi chưa có bằng chứng. |
| **P1** | Sửa cách duyệt toàn bộ khóa khi compact; thêm kiểm thử Unicode biên và mở lại. | AUD-01; REQ-05, REQ-08 | Mọi khóa hợp lệ được bảo toàn qua compact/mở lại; kiểm thử hồi quy đạt. |
| **P1** | Hoàn thành báo cáo kỹ thuật ~20 trang theo đề cương, gồm tài liệu tham khảo và kết quả đo. | AUD-09; REQ-07, REQ-10 | Có đủ mục 3.1–3.8, không chỉ có SPEC/báo cáo audit. |
| **P1** | Chạy đo hiệu năng có kiểm soát trên nhiều quy mô và đưa kết quả/phân tích vào báo cáo. | AUD-10; REQ-05, REQ-07.6 | Có thiết lập/hạt giống/khối lượng thao tác/môi trường, số liệu lặp lại, bảng/biểu đồ và giải thích sự đánh đổi. |
| **P2** | Sửa cách tính lượt thăm chỉ mục và thêm kiểm thử phân biệt lượt thăm/kết quả. | AUD-02; REQ-03, REQ-05 | Bộ đếm đúng theo định nghĩa hoặc đổi tên và tài liệu hóa nhất quán. |
| **P2** | Đóng/hoàn tác tài nguyên khi mở/mở lại lỗi, đảm bảo đối tượng không thể dùng sai trạng thái. | AUD-03 | Kiểm thử header hỏng/mở lại thất bại xác nhận dọn tài nguyên và trạng thái an toàn. |
| **P2** | Chuyển RANGE/REOPEN/COMPACT khỏi EDT; xử lý/kiểm tra giao diện phản hồi. | AUD-04; REQ-04, REQ-09 | Giao diện vẫn nhận thao tác/vẽ lại, kết quả và lỗi trở lại EDT đúng cách. |
| **P2** | Đánh giá/giảm bộ nhớ đỉnh cho RANGE/COMPACT; xem xét xử lý dạng luồng và bước sắp xếp dư thừa. | AUD-05; REQ-03, REQ-05 | Đo bộ nhớ theo kích cỡ; không cần giữ toàn bộ dữ liệu trong heap nếu yêu cầu quy mô lớn. |
| **P2** | Bổ sung kiểm thử giao diện, lỗi tệp/header, số liệu và các biên kiểm tra dữ liệu. | AUD-11; REQ-04, REQ-05 | Tất cả luồng và phát hiện có kiểm thử hồi quy tương ứng. |
| **P2** | Xác lập chính sách bảo mật dữ liệu cục bộ nếu lưu thông tin nhạy cảm. | AUD-06; REQ-01 | Mô hình đe dọa/quyền truy cập được ghi nhận; biện pháp tương ứng được chọn có chủ đích. |
| **P3** | Chuẩn hóa GET với khóa sai, dọn mã/import/hằng số không dùng khi có thay đổi mã được duyệt. | AUD-07, AUD-12 | Quy tắc kiểm tra dữ liệu thống nhất; không còn phần dư thừa không có chủ đích. |

---

**Ghi chú phạm vi:** Báo cáo này chỉ đánh giá bằng chứng trong kho mã tại thời điểm kiểm tra. Không xác nhận năng lực thành viên, chất lượng demo thực tế, môi trường triển khai ngoài máy cục bộ, hoặc dữ liệu đang có trong log. Không sửa mã nguồn/cấu hình/cơ sở dữ liệu; tệp được tạo theo yêu cầu là `PROJECT_AUDIT_REPORT.md`.
