package kvdb.core;

import java.util.function.BiConsumer;

/**
 * B+ tree tự cài — cây cân bằng có thứ tự, tối ưu cho cả point lookup và range scan.
 *
 * <h3>Cấu trúc</h3>
 * <ul>
 *   <li><b>Nút trong (InternalNode):</b> chứa khóa phân tách và con trỏ tới node con.
 *       Với {@code order} khóa tối đa, mỗi nút có tối đa {@code order + 1} nhánh con.</li>
 *   <li><b>Nút lá (LeafNode):</b> chứa cặp (key, Entry) theo thứ tự và con trỏ {@code next}
 *       tới lá kế tiếp — tạo thành danh sách liên kết đơn ở tầng lá.</li>
 * </ul>
 *
 * <h3>Bất biến (Invariants)</h3>
 * <ol>
 *   <li>Mọi lá đều ở cùng độ sâu (cây cân bằng hoàn toàn).</li>
 *   <li>Khóa trong mỗi node được sắp xếp tăng dần.</li>
 *   <li>Lá liên kết theo thứ tự tăng dần qua con trỏ {@code next}.</li>
 *   <li>Nút trong: {@code children[i]} chứa mọi khóa {@code < keys[i]};
 *       {@code children[keyCount]} chứa mọi khóa {@code >= keys[keyCount-1]}.</li>
 * </ol>
 *
 * <h3>Split</h3>
 * Khi nút đầy (keyCount > order) sau khi chèn:
 * <ul>
 *   <li><b>Lá:</b> tách đôi, <em>sao chép</em> khóa đầu tiên của lá phải lên cha.</li>
 *   <li><b>Nút trong:</b> tách đôi, <em>di chuyển</em> khóa giữa lên cha (không giữ bản sao).</li>
 * </ul>
 *
 * <h3>Delete</h3>
 * Lazy: chỉ xóa khóa khỏi lá, <b>không merge hay redistribute</b>.
 * Nút có thể dưới nửa đầy (underfull). Đây là sự đánh đổi hợp lý: cài đặt đơn giản,
 * và compaction sẽ xây lại cây từ đầu nên không tích lũy lá rỗng mãi.
 *
 * <h3>So sánh với Skip List</h3>
 * <ul>
 *   <li>B+ tree: nút gom nhiều khóa liền nhau → cache locality tốt; lá liên kết → range
 *       scan tuần tự gần O(k) truy cập cache thay vì O(k) nhảy con trỏ ngẫu nhiên.</li>
 *   <li>Skip List: cài đặt đơn giản hơn (không cần split), insert nhanh vì chỉ nối con trỏ.</li>
 * </ul>
 *
 * @see <a href="https://doi.org/10.1145/356770.356776">Comer, 1979 — The Ubiquitous B-Tree</a>
 */
public class BPlusTreeIndex implements Index {

    /**
     * Order mặc định: mỗi node chứa tối đa 64 khóa.
     * Với 1 triệu khóa: chiều cao ≈ log₆₄(1M) ≈ 3.3 → 4 tầng.
     */
    static final int DEFAULT_ORDER = 64;

    private final int order;
    private Node root;
    private int size;

    public BPlusTreeIndex() {
        this(DEFAULT_ORDER);
    }

    /**
     * @param order số khóa tối đa trong mỗi node (tối thiểu 3 để split có nghĩa).
     */
    public BPlusTreeIndex(int order) {
        if (order < 3) {
            throw new IllegalArgumentException("Order must be >= 3, got " + order);
        }
        this.order = order;
        this.root = null;
        this.size = 0;
    }

    // ============================
    //         Node types
    // ============================

    /**
     * Node trừu tượng. Mỗi node chứa một mảng khóa đã sắp xếp.
     */
    private static abstract class Node {
        String[] keys;
        int keyCount;

        abstract boolean isLeaf();
    }

    /**
     * Nút lá: chứa cặp (key, Entry) và con trỏ tới lá kế tiếp.
     * Mảng được cấp phát {@code order + 1} ô để chứa tạm khi tràn trước khi split.
     */
    private static final class LeafNode extends Node {
        Entry[] entries;
        LeafNode next;  // liên kết lá → hỗ trợ range scan tuần tự

        LeafNode(int order) {
            this.keys = new String[order + 1];       // +1 cho overflow
            this.entries = new Entry[order + 1];
            this.keyCount = 0;
            this.next = null;
        }

        @Override
        boolean isLeaf() { return true; }

        /**
         * Tìm nhị phân key trong lá.
         * @return chỉ số nếu tìm thấy (≥ 0), hoặc {@code -(insertionPoint + 1)} nếu không.
         */
        int find(String key) {
            int lo = 0, hi = keyCount - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int cmp = keys[mid].compareTo(key);
                if (cmp < 0)      lo = mid + 1;
                else if (cmp > 0) hi = mid - 1;
                else              return mid;
            }
            return -(lo + 1);
        }

        /** Chèn key-entry vào vị trí pos, dịch phần tử phía sau sang phải. */
        void insertAt(int pos, String key, Entry entry) {
            System.arraycopy(keys, pos, keys, pos + 1, keyCount - pos);
            System.arraycopy(entries, pos, entries, pos + 1, keyCount - pos);
            keys[pos] = key;
            entries[pos] = entry;
            keyCount++;
        }

        /** Xóa phần tử tại pos, dịch phần tử phía sau sang trái. */
        void removeAt(int pos) {
            int moveCount = keyCount - pos - 1;
            if (moveCount > 0) {
                System.arraycopy(keys, pos + 1, keys, pos, moveCount);
                System.arraycopy(entries, pos + 1, entries, pos, moveCount);
            }
            keyCount--;
            keys[keyCount] = null;      // giải phóng tham chiếu
            entries[keyCount] = null;
        }
    }

    /**
     * Nút trong: chứa khóa phân tách và con trỏ tới node con.
     * Với keyCount khóa, có keyCount + 1 nhánh con.
     * children[i] chứa mọi khóa < keys[i]; children[keyCount] chứa mọi khóa ≥ keys[keyCount-1].
     */
    private static final class InternalNode extends Node {
        Node[] children;

        InternalNode(int order) {
            this.keys = new String[order + 1];       // +1 cho overflow
            this.children = new Node[order + 2];     // +2 vì children = keys + 1 + 1 overflow
            this.keyCount = 0;
        }

        @Override
        boolean isLeaf() { return false; }

        /**
         * Tìm chỉ số nhánh con phù hợp cho key bằng binary search.
         * Trả về i sao cho: keys[i-1] ≤ key < keys[i] (nếu tồn tại).
         */
        int findChildIndex(String key) {
            int lo = 0, hi = keyCount;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (keys[mid].compareTo(key) <= 0) {
                    lo = mid + 1;
                } else {
                    hi = mid;
                }
            }
            return lo;
        }

        /** Chèn khóa phân tách và nhánh con mới vào vị trí pos. */
        void insertKeyAndChild(int pos, String key, Node child) {
            System.arraycopy(keys, pos, keys, pos + 1, keyCount - pos);
            System.arraycopy(children, pos + 1, children, pos + 2, keyCount - pos);
            keys[pos] = key;
            children[pos + 1] = child;
            keyCount++;
        }
    }

    /** Kết quả split: khóa được đẩy lên cha và node mới (nửa phải). */
    private record SplitResult(String promotedKey, Node newNode) {}

    // ============================
    //         Public API
    // ============================

    @Override
    public Entry get(String key) {
        if (root == null) return null;
        LeafNode leaf = findLeaf(key);
        int idx = leaf.find(key);
        return (idx >= 0) ? leaf.entries[idx] : null;
    }

    @Override
    public void put(String key, Entry e) {
        if (root == null) {
            // Cây rỗng → tạo lá đầu tiên
            LeafNode leaf = new LeafNode(order);
            leaf.keys[0] = key;
            leaf.entries[0] = e;
            leaf.keyCount = 1;
            root = leaf;
            size = 1;
            return;
        }

        SplitResult split = insertRecursive(root, key, e);

        if (split != null) {
            // Gốc bị split → tạo gốc mới (nút trong) cao hơn 1 tầng
            InternalNode newRoot = new InternalNode(order);
            newRoot.keys[0] = split.promotedKey;
            newRoot.children[0] = root;
            newRoot.children[1] = split.newNode;
            newRoot.keyCount = 1;
            root = newRoot;
        }
    }

    @Override
    public boolean remove(String key) {
        if (root == null) return false;

        LeafNode leaf = findLeaf(key);
        int idx = leaf.find(key);
        if (idx < 0) return false;

        leaf.removeAt(idx);
        size--;

        // Nếu cây rỗng hoàn toàn, reset gốc
        if (size == 0) {
            root = null;
        }

        return true;
    }

    @Override
    public void range(String low, String high, BiConsumer<String, Entry> out) {
        if (root == null) return;

        // Bước 1: Tìm lá chứa (hoặc gần nhất với) low — O(log n)
        LeafNode leaf = findLeaf(low);

        // Bước 2: Tìm vị trí bắt đầu trong lá (khóa đầu tiên ≥ low)
        int startIdx = firstGE(leaf, low);

        // Bước 3: Duyệt tuần tự qua lá liên kết cho đến khi key > high — O(k)
        while (leaf != null) {
            for (int i = startIdx; i < leaf.keyCount; i++) {
                if (leaf.keys[i].compareTo(high) > 0) {
                    return; // vượt biên trên
                }
                out.accept(leaf.keys[i], leaf.entries[i]);
            }
            leaf = leaf.next;
            startIdx = 0;
        }
    }

    @Override
    public int size() {
        return size;
    }

    // ============================
    //       Private helpers
    // ============================

    /** Tìm lá chứa (hoặc sẽ chứa) key bằng cách đi từ gốc xuống. */
    private LeafNode findLeaf(String key) {
        Node node = root;
        while (!node.isLeaf()) {
            InternalNode internal = (InternalNode) node;
            int childIdx = internal.findChildIndex(key);
            node = internal.children[childIdx];
        }
        return (LeafNode) node;
    }

    /** Tìm chỉ số đầu tiên trong lá có key ≥ target. */
    private static int firstGE(LeafNode leaf, String target) {
        int lo = 0, hi = leaf.keyCount;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (leaf.keys[mid].compareTo(target) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /**
     * Chèn đệ quy vào cây con có gốc là node.
     * @return SplitResult nếu node bị tách, null nếu không.
     */
    private SplitResult insertRecursive(Node node, String key, Entry e) {
        if (node.isLeaf()) {
            return insertIntoLeaf((LeafNode) node, key, e);
        } else {
            return insertIntoInternal((InternalNode) node, key, e);
        }
    }

    private SplitResult insertIntoLeaf(LeafNode leaf, String key, Entry e) {
        int idx = leaf.find(key);
        if (idx >= 0) {
            // Key đã tồn tại → upsert, không tăng size, không split
            leaf.entries[idx] = e;
            return null;
        }

        // Chèn vào vị trí đúng thứ tự
        int insertPos = -(idx + 1);
        leaf.insertAt(insertPos, key, e);
        size++;

        // Kiểm tra overflow
        if (leaf.keyCount <= order) {
            return null;
        }

        // --- Split lá ---
        return splitLeaf(leaf);
    }

    /**
     * Tách lá thành 2 nửa.
     * <pre>
     * Trước: [k0, k1, k2, k3, k4]  (overflow, order=4)
     * splitAt = 5/2 = 2
     *
     * Sau:   [k0, k1]          ← lá cũ (nửa trái)
     *        [k2, k3, k4]      ← lá mới (nửa phải)
     *        promotedKey = k2  ← SAO CHÉP lên cha
     *
     * Liên kết: cũ.next → mới → (cũ.next cũ)
     * </pre>
     */
    private SplitResult splitLeaf(LeafNode leaf) {
        int total = leaf.keyCount;        // = order + 1
        int splitAt = total / 2;
        int rightCount = total - splitAt;

        LeafNode newLeaf = new LeafNode(order);
        System.arraycopy(leaf.keys, splitAt, newLeaf.keys, 0, rightCount);
        System.arraycopy(leaf.entries, splitAt, newLeaf.entries, 0, rightCount);
        newLeaf.keyCount = rightCount;

        // Dọn nửa phải của lá cũ
        for (int i = splitAt; i < total; i++) {
            leaf.keys[i] = null;
            leaf.entries[i] = null;
        }
        leaf.keyCount = splitAt;

        // Nối liên kết lá
        newLeaf.next = leaf.next;
        leaf.next = newLeaf;

        // Sao chép khóa đầu tiên của lá phải lên cha
        return new SplitResult(newLeaf.keys[0], newLeaf);
    }

    private SplitResult insertIntoInternal(InternalNode node, String key, Entry e) {
        int childIdx = node.findChildIndex(key);
        SplitResult childSplit = insertRecursive(node.children[childIdx], key, e);

        if (childSplit == null) {
            return null;
        }

        // Con bị split → chèn khóa phân tách và con mới vào node này
        node.insertKeyAndChild(childIdx, childSplit.promotedKey, childSplit.newNode);

        if (node.keyCount <= order) {
            return null;
        }

        // --- Split nút trong ---
        return splitInternal(node);
    }

    /**
     * Tách nút trong thành 2 nửa.
     * <pre>
     * Trước: keys = [k0, k1, k2, k3, k4], children = [c0, c1, c2, c3, c4, c5]
     * splitAt = 5/2 = 2
     *
     * Sau:   keys = [k0, k1],              children = [c0, c1, c2]       ← nửa trái
     *        promotedKey = k2               ← DI CHUYỂN lên cha (không giữ bản sao)
     *        newKeys = [k3, k4],            newChildren = [c3, c4, c5]    ← nửa phải
     * </pre>
     */
    private SplitResult splitInternal(InternalNode node) {
        int total = node.keyCount;        // = order + 1
        int splitAt = total / 2;

        // Khóa tại splitAt được đẩy lên cha
        String promotedKey = node.keys[splitAt];

        int rightKeyCount = total - splitAt - 1;
        InternalNode newNode = new InternalNode(order);

        // Copy nửa phải (sau khóa promotedKey)
        System.arraycopy(node.keys, splitAt + 1, newNode.keys, 0, rightKeyCount);
        System.arraycopy(node.children, splitAt + 1, newNode.children, 0, rightKeyCount + 1);
        newNode.keyCount = rightKeyCount;

        // Dọn nửa phải của node cũ
        for (int i = splitAt; i < total; i++) {
            node.keys[i] = null;
        }
        for (int i = splitAt + 1; i <= total; i++) {
            node.children[i] = null;
        }
        node.keyCount = splitAt;

        return new SplitResult(promotedKey, newNode);
    }

    // ============================
    //   Kiểm tra bất biến (test)
    // ============================

    /**
     * Kiểm tra tất cả bất biến cấu trúc B+ tree.
     * Dùng trong unit test để phát hiện lỗi logic khi split/delete.
     * @throws AssertionError nếu vi phạm bất biến
     */
    void checkInvariants() {
        if (root == null) {
            assert size == 0 : "Root is null but size = " + size;
            return;
        }
        // 1. Đếm tổng key ở lá phải = size
        int leafKeyCount = countLeafKeys(root);
        assert leafKeyCount == size :
                "Leaf key count " + leafKeyCount + " != size " + size;

        // 2. Mọi lá cùng độ sâu
        int leafDepth = measureLeafDepth(root, 0);
        checkAllLeavesAtDepth(root, 0, leafDepth);

        // 3. Khóa trong mỗi node sorted và nằm trong biên cha
        checkOrdering(root, null, null);

        // 4. Lá liên kết đúng thứ tự
        checkLeafLinks();
    }

    private int countLeafKeys(Node node) {
        if (node.isLeaf()) return node.keyCount;
        InternalNode in = (InternalNode) node;
        int total = 0;
        for (int i = 0; i <= in.keyCount; i++) {
            total += countLeafKeys(in.children[i]);
        }
        return total;
    }

    private int measureLeafDepth(Node node, int depth) {
        if (node.isLeaf()) return depth;
        return measureLeafDepth(((InternalNode) node).children[0], depth + 1);
    }

    private void checkAllLeavesAtDepth(Node node, int depth, int expectedDepth) {
        if (node.isLeaf()) {
            assert depth == expectedDepth :
                    "Leaf at depth " + depth + ", expected " + expectedDepth;
            return;
        }
        InternalNode in = (InternalNode) node;
        for (int i = 0; i <= in.keyCount; i++) {
            assert in.children[i] != null :
                    "Internal node has null child at index " + i;
            checkAllLeavesAtDepth(in.children[i], depth + 1, expectedDepth);
        }
    }

    private void checkOrdering(Node node, String lowerBound, String upperBound) {
        for (int i = 0; i < node.keyCount; i++) {
            String k = node.keys[i];
            assert k != null : "Null key at index " + i;
            if (i > 0) {
                assert node.keys[i - 1].compareTo(k) < 0 :
                        "Keys not sorted: " + node.keys[i - 1] + " >= " + k;
            }
            if (lowerBound != null) {
                assert k.compareTo(lowerBound) >= 0 :
                        "Key " + k + " < lowerBound " + lowerBound;
            }
            if (upperBound != null) {
                assert k.compareTo(upperBound) < 0 :
                        "Key " + k + " >= upperBound " + upperBound;
            }
        }
        if (!node.isLeaf()) {
            InternalNode in = (InternalNode) node;
            for (int i = 0; i <= in.keyCount; i++) {
                String lo = (i == 0) ? lowerBound : in.keys[i - 1];
                String hi = (i == in.keyCount) ? upperBound : in.keys[i];
                checkOrdering(in.children[i], lo, hi);
            }
        }
    }

    private void checkLeafLinks() {
        // Tìm lá trái nhất
        Node node = root;
        while (!node.isLeaf()) {
            node = ((InternalNode) node).children[0];
        }
        LeafNode leaf = (LeafNode) node;
        String prevMax = null;
        int totalKeys = 0;
        while (leaf != null) {
            totalKeys += leaf.keyCount;
            if (leaf.keyCount > 0 && prevMax != null) {
                assert leaf.keys[0].compareTo(prevMax) > 0 :
                        "Leaf link order broken: " + prevMax + " >= " + leaf.keys[0];
            }
            if (leaf.keyCount > 0) {
                prevMax = leaf.keys[leaf.keyCount - 1];
            }
            leaf = leaf.next;
        }
        assert totalKeys == size :
                "Leaf link traversal counted " + totalKeys + " keys, expected " + size;
    }
}
