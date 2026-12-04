package kvdb.core;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Random;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Skip List tự cài — cấu trúc dữ liệu xác suất có thứ tự, hỗ trợ
 * GET/PUT/REMOVE O(log n) kỳ vọng và RANGE O(log n + k).
 *
 * <h3>Ý tưởng</h3>
 * Mỗi node có một mảng forward pointers (level 0 đến level ngẫu nhiên).
 * Level 0 là danh sách liên kết đơn chứa toàn bộ phần tử theo thứ tự.
 * Các level cao hơn hoạt động như "đường tắt" — giống mục lục phân cấp
 * của một cuốn sách — giúp nhảy qua nhiều phần tử cùng lúc.
 *
 * <h3>Xác suất</h3>
 * Khi chèn, mỗi node được "tung đồng xu" (p = 0.5) để quyết định
 * nâng lên bao nhiêu level. Trung bình, 50% node ở level 0, 25% ở level 1,
 * 12.5% ở level 2, v.v. → chi phí tìm kiếm kỳ vọng O(log n).
 *
 * <h3>So sánh với B+ tree</h3>
 * - Skip list: cài đặt đơn giản, insert nhanh (không cần split node),
 *   nhưng cache locality kém hơn (các node rải rác trên heap).
 * - B+ tree: nút lớn (gom nhiều key), ít cache miss, lá liên kết tốt cho range,
 *   nhưng cài đặt phức tạp hơn (split, merge).
 *
 * @see <a href="https://doi.org/10.1145/78973.78977">Pugh, 1990 — Skip Lists</a>
 */
public class SkipListIndex implements Index {

    /**
     * Số level tối đa. 32 level hỗ trợ tốt đến 2^32 ≈ 4 tỷ phần tử.
     */
    private static final int MAX_LEVEL = 32;

    /**
     * Xác suất nâng level (p = 0.5). Mỗi lần chèn, node "tung đồng xu":
     * nếu mặt ngửa thì nâng lên 1 level, tiếp tục tung cho đến khi mặt sấp
     * hoặc đạt MAX_LEVEL.
     */
    private static final double P = 0.5;

    /**
     * Node sentinel đầu danh sách — không chứa dữ liệu thật,
     * chỉ làm điểm neo cho các forward pointer ở mọi level.
     */
    private final Node head;

    /**
     * Level cao nhất hiện tại (0-based).
     * Bắt đầu từ 0, tăng dần khi có node mới được nâng lên level cao hơn.
     */
    private int currentLevel;

    /** Số phần tử hiện có. */
    private int size;

    /** Bộ sinh ngẫu nhiên cho việc quyết định level. */
    private final Random random;

    /**
     * Tạo Skip List với seed ngẫu nhiên mặc định.
     */
    public SkipListIndex() {
        this(new Random());
    }

    /**
     * Tạo Skip List với bộ sinh ngẫu nhiên cho trước (hữu ích cho test deterministic).
     */
    public SkipListIndex(Random random) {
        this.head = new Node(null, null, MAX_LEVEL);
        this.currentLevel = 0;
        this.size = 0;
        this.random = random;
    }

    /**
     * Một node trong Skip List. Mỗi node có:
     * - key, entry: dữ liệu
     * - forward[]: mảng con trỏ đến node kế tiếp ở từng level
     *
     * Level 0 luôn trỏ đến phần tử liền kề; level cao trỏ xa hơn.
     */
    private static class Node {
        String key;
        Entry entry;
        final Node[] forward;

        Node(String key, Entry entry, int level) {
            this.key = key;
            this.entry = entry;
            // forward[0..level] — cần level+1 ô
            this.forward = new Node[level + 1];
        }
    }

    /**
     * Sinh level ngẫu nhiên cho node mới bằng cách "tung đồng xu" lặp lại.
     * Kỳ vọng: level trung bình = 1/(1-p) = 2 khi p = 0.5.
     */
    private int randomLevel() {
        int lvl = 0;
        // nextDouble() < P ≈ tung đồng xu ra mặt ngửa
        while (lvl < MAX_LEVEL - 1 && random.nextDouble() < P) {
            lvl++;
        }
        return lvl;
    }

    @Override
    public Entry get(String key) {
        Node node = findNode(key, null);
        return (node != null) ? node.entry : null;
    }

    @Override
    public Entry get(String key, int[] visitedOut) {
        int[] visited = {0};
        Node node = findNode(key, visited);
        if (visitedOut != null && visitedOut.length > 0) {
            visitedOut[0] = visited[0];
        }
        return (node != null) ? node.entry : null;
    }

    @Override
    public void put(String key, Entry e) {
        // update[i] = node cuối cùng ở level i mà key nhỏ hơn key cần chèn
        // Dùng để nối lại forward pointer sau khi chèn.
        Node[] update = new Node[MAX_LEVEL];
        Node current = head;

        // Tìm vị trí chèn: đi từ level cao nhất xuống level 0
        for (int i = currentLevel; i >= 0; i--) {
            while (current.forward[i] != null
                    && current.forward[i].key.compareTo(key) < 0) {
                current = current.forward[i];
            }
            update[i] = current;
        }

        // Kiểm tra key đã tồn tại chưa (node ngay sau vị trí tìm được ở level 0)
        Node next = current.forward[0];
        if (next != null && next.key.equals(key)) {
            // Upsert: chỉ cập nhật entry, không thay đổi cấu trúc
            next.entry = e;
            return;
        }

        // Chèn node mới
        int newLevel = randomLevel();

        // Nếu level mới cao hơn level hiện tại, mở rộng update[] với head
        if (newLevel > currentLevel) {
            for (int i = currentLevel + 1; i <= newLevel; i++) {
                update[i] = head;
            }
            currentLevel = newLevel;
        }

        Node newNode = new Node(key, e, newLevel);

        // Nối forward pointer: newNode chen vào giữa update[i] và update[i].forward[i]
        for (int i = 0; i <= newLevel; i++) {
            newNode.forward[i] = update[i].forward[i];
            update[i].forward[i] = newNode;
        }

        size++;
    }

    @Override
    public boolean remove(String key) {
        Node[] update = new Node[MAX_LEVEL];
        Node current = head;

        for (int i = currentLevel; i >= 0; i--) {
            while (current.forward[i] != null
                    && current.forward[i].key.compareTo(key) < 0) {
                current = current.forward[i];
            }
            update[i] = current;
        }

        Node target = current.forward[0];
        if (target == null || !target.key.equals(key)) {
            return false;
        }

        // Bỏ target ra khỏi mỗi level bằng cách nối update[i] qua target
        for (int i = 0; i <= currentLevel; i++) {
            if (update[i].forward[i] != target) {
                break;
            }
            update[i].forward[i] = target.forward[i];
        }

        // Thu hẹp currentLevel nếu các level cao trở nên rỗng
        while (currentLevel > 0 && head.forward[currentLevel] == null) {
            currentLevel--;
        }

        size--;
        return true;
    }

    @Override
    public void range(String low, String high, BiConsumer<String, Entry> out) {
        range(low, high, out, null);
    }

    @Override
    public void range(String low, String high, BiConsumer<String, Entry> out, int[] visitedOut) {
        int visited = 0;
        // Tìm node đầu tiên có key >= low
        Node current = head;
        for (int i = currentLevel; i >= 0; i--) {
            while (current.forward[i] != null) {
                visited++;
                if (current.forward[i].key.compareTo(low) < 0) {
                    current = current.forward[i];
                } else {
                    break;
                }
            }
        }

        // Duyệt level 0 từ vị trí tìm được đến khi key > high
        current = current.forward[0];
        while (current != null) {
            visited++;
            if (current.key.compareTo(high) > 0) {
                break;
            }
            out.accept(current.key, current.entry);
            current = current.forward[0];
        }
        if (visitedOut != null && visitedOut.length > 0) {
            visitedOut[0] = visited;
        }
    }

    @Override
    public void forEach(BiConsumer<String, Entry> out) {
        Node current = head.forward[0];
        while (current != null) {
            out.accept(current.key, current.entry);
            current = current.forward[0];
        }
    }

    @Override
    public void clear() {
        Arrays.fill(head.forward, null);
        currentLevel = 0;
        size = 0;
    }

    @Override
    public int size() {
        return size;
    }

    /**
     * Tìm node có key cho trước. Trả null nếu không tồn tại.
     */
    private Node findNode(String key, int[] visitedOut) {
        int visited = 0;
        Node current = head;
        for (int i = currentLevel; i >= 0; i--) {
            while (current.forward[i] != null) {
                visited++;
                if (current.forward[i].key.compareTo(key) < 0) {
                    current = current.forward[i];
                } else {
                    break;
                }
            }
        }
        Node candidate = current.forward[0];
        Node result = null;
        if (candidate != null) {
            visited++;
            if (candidate.key.equals(key)) {
                result = candidate;
            }
        }
        if (visitedOut != null && visitedOut.length > 0) {
            visitedOut[0] = visited;
        }
        return result;
    }

    /**
     * Kiểm tra các bất biến cấu trúc của Skip List (dùng cho kiểm thử).
     */
    void checkInvariants() {
        assert size >= 0 : "Negative size: " + size;
        assert currentLevel >= 0 && currentLevel < MAX_LEVEL :
                "Invalid currentLevel: " + currentLevel;

        // 1. Kiểm tra level 0 tăng dần nghiêm ngặt và đúng size
        int count0 = 0;
        String prevKey = null;
        Set<Node> level0Nodes = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        Node cur = head.forward[0];
        while (cur != null) {
            assert cur.key != null : "Null key in SkipList node";
            assert cur.entry != null : "Null entry for key " + cur.key;
            if (prevKey != null) {
                assert prevKey.compareTo(cur.key) < 0 :
                        "Level 0 order/duplicate violation: " + prevKey + " >= " + cur.key;
            }
            level0Nodes.add(cur);
            prevKey = cur.key;
            count0++;
            cur = cur.forward[0];
        }
        assert count0 == size : "Level 0 count " + count0 + " != size " + size;

        // 2. Kiểm tra mỗi level cao hơn: tăng dần nghiêm ngặt và là tập con của level thấp hơn
        Set<Node> prevLevelNodes = level0Nodes;
        for (int lvl = 1; lvl < MAX_LEVEL; lvl++) {
            Node n = head.forward[lvl];
            if (lvl > currentLevel) {
                assert n == null : "Level " + lvl + " > currentLevel " + currentLevel + " must be empty";
                continue;
            }
            Set<Node> curLevelNodes = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            String prevLvlKey = null;
            while (n != null) {
                assert n.forward.length > lvl : "Node forward array too short for level " + lvl;
                assert prevLevelNodes.contains(n) :
                        "Node at level " + lvl + " (" + n.key + ") missing from level " + (lvl - 1);
                if (prevLvlKey != null) {
                    assert prevLvlKey.compareTo(n.key) < 0 :
                            "Level " + lvl + " order violation: " + prevLvlKey + " >= " + n.key;
                }
                curLevelNodes.add(n);
                prevLvlKey = n.key;
                n = n.forward[lvl];
            }
            prevLevelNodes = curLevelNodes;
        }

        if (size > 0) {
            assert head.forward[currentLevel] != null :
                    "currentLevel " + currentLevel + " is empty despite size=" + size;
        } else {
            assert currentLevel == 0 && head.forward[0] == null :
                    "Empty SkipList must have currentLevel=0";
        }
    }
}
