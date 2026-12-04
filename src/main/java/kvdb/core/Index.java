package kvdb.core;

import java.util.function.BiConsumer;

/**
 * Interface cho in-memory ordered index: key -> Entry(offset, length).
 * <p>
 * Ba implementation: TreeMapIndex (baseline/oracle), SkipListIndex, BPlusTreeIndex.
 * Range duyệt đóng hai đầu [low, high], theo thứ tự tăng dần (String.compareTo).
 */
public interface Index {

    /**
     * Tra cứu entry của key.
     * @return Entry nếu tìm thấy, null nếu không có.
     */
    Entry get(String key);

    /**
     * Tra cứu entry của key và ghi lại số phần tử/nút trong index đã duyệt qua vào {@code visitedOut[0]}.
     */
    default Entry get(String key, int[] visitedOut) {
        Entry e = get(key);
        if (visitedOut != null && visitedOut.length > 0) {
            visitedOut[0] = (size() == 0) ? 0 : 1;
        }
        return e;
    }

    /**
     * Chèn hoặc cập nhật entry cho key.
     */
    void put(String key, Entry e);

    /**
     * Xóa key khỏi index.
     * @return true nếu key đã tồn tại và bị xóa, false nếu key không có.
     */
    boolean remove(String key);

    /**
     * Bí danh ngữ nghĩa tương đương {@link #remove(String)}.
     */
    default boolean delete(String key) {
        return remove(key);
    }

    /**
     * Duyệt tất cả entry có key trong [low, high] (đóng hai đầu),
     * theo thứ tự tăng dần, gọi callback cho từng cặp (key, entry).
     */
    void range(String low, String high, BiConsumer<String, Entry> out);

    /**
     * Duyệt khoảng [low, high] và ghi lại số phần tử/nút trong index đã duyệt vào {@code visitedOut[0]}.
     */
    default void range(String low, String high, BiConsumer<String, Entry> out, int[] visitedOut) {
        final int[] count = {0};
        range(low, high, (k, e) -> {
            count[0]++;
            out.accept(k, e);
        });
        if (visitedOut != null && visitedOut.length > 0) {
            visitedOut[0] = count[0];
        }
    }

    /**
     * Duyệt toàn bộ entry còn sống trong index theo thứ tự key tăng dần.
     */
    void forEach(BiConsumer<String, Entry> out);

    /**
     * Xóa sạch toàn bộ dữ liệu trong index.
     */
    void clear();

    /**
     * Số entry hiện có trong index.
     */
    int size();
}
