package kvdb.core;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/**
 * Index baseline dùng TreeMap (Red-Black tree) của JDK.
 * Dùng làm oracle/baseline để so sánh với SkipList và B+ tree tự cài.
 */
public class TreeMapIndex implements Index {

    private final TreeMap<String, Entry> map = new TreeMap<>();

    @Override
    public Entry get(String key) {
        return map.get(key);
    }

    @Override
    public void put(String key, Entry e) {
        map.put(key, e);
    }

    @Override
    public boolean remove(String key) {
        return map.remove(key) != null;
    }

    @Override
    public void range(String low, String high, BiConsumer<String, Entry> out) {
        // subMap(low, true, high, true) → đóng hai đầu
        for (Map.Entry<String, Entry> e : map.subMap(low, true, high, true).entrySet()) {
            out.accept(e.getKey(), e.getValue());
        }
    }

    @Override
    public int size() {
        return map.size();
    }
}
