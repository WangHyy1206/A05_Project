package kvdb.core;

import java.util.function.BiConsumer;

/**
 * Interface cho in-memory ordered index: key → Entry(offset, length).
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
     * Chèn hoặc cập nhật entry cho key.
     */
    void put(String key, Entry e);

    /**
     * Xóa key khỏi index.
     * @return true nếu key đã tồn tại và bị xóa, false nếu key không có.
     */
    boolean remove(String key);

    /**
     * Duyệt tất cả entry có key trong [low, high] (đóng hai đầu),
     * theo thứ tự tăng dần, gọi callback cho từng cặp (key, entry).
     */
    void range(String low, String high, BiConsumer<String, Entry> out);

    /**
     * Số entry hiện có trong index.
     */
    int size();
}
