package kvdb.core;

/**
 * Thống kê số lượng truy cập cho một thao tác GET hoặc RANGE.
 *
 * @param indexEntriesVisited số entry trong index đã duyệt
 * @param diskReads           số lần đọc đĩa (seek + read)
 * @param bytesRead           tổng số bytes đã đọc từ đĩa
 * @param totalLogRecords     tổng số record N hiện có trong file log (để đối chiếu với quét toàn file)
 */
public record Stats(int indexEntriesVisited, int diskReads, long bytesRead, int totalLogRecords) {
    public static final Stats EMPTY = new Stats(0, 0, 0, 0);
}
