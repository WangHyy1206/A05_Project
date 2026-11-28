package kvdb.oracle;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import kvdb.core.LogStore.KeyValue;

/**
 * Oracle tham chiếu hoàn toàn trong RAM dùng {@link TreeMap} của JDK.
 * Dùng để kiểm chứng tính đúng đắn của {@link kvdb.core.LogStore} và các Index tự cài.
 */
public class ReferenceStore {

    public record RangeResult(List<KeyValue> items, boolean invalidRange) {}

    private final TreeMap<String, String> map = new TreeMap<>();

    public void put(String key, String value) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be null or empty");
        }
        if (value == null) {
            throw new IllegalArgumentException("Value must not be null");
        }
        map.put(key, value);
    }

    public boolean delete(String key) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be null or empty");
        }
        return map.remove(key) != null;
    }

    public String get(String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        return map.get(key);
    }

    /**
     * Truy vấn khoảng đóng [low, high].
     * Xử lý riêng trường hợp low > high để không bị TreeMap.subMap ném IllegalArgumentException.
     */
    public RangeResult range(String low, String high) {
        if (low == null || high == null || low.compareTo(high) > 0) {
            return new RangeResult(List.of(), true);
        }
        List<KeyValue> items = new ArrayList<>();
        for (Map.Entry<String, String> e : map.subMap(low, true, high, true).entrySet()) {
            items.add(new KeyValue(e.getKey(), e.getValue()));
        }
        return new RangeResult(items, false);
    }

    public int size() {
        return map.size();
    }
}
