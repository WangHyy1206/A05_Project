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
 *   <li>Mỗi node khác gốc có {@code order / 2 <= keyCount <= order}; gốc có {@code 1 <= keyCount <= order}.</li>
 *   <li>Khóa trong mỗi node được sắp xếp tăng dần nghiêm ngặt.</li>
 *   <li>Lá liên kết theo thứ tự tăng dần qua con trỏ {@code next}.</li>
 *   <li>Nút trong: {@code children[i]} chứa mọi khóa {@code < keys[i]};
 *       {@code children[keyCount]} chứa mọi khóa {@code >= keys[keyCount-1]}.</li>
 * </ol>
 *
 * <h3>Split &amp; Delete</h3>
 * <ul>
 *   <li><b>Split lá:</b> tách đôi, <em>sao chép</em> khóa đầu tiên của lá phải lên cha.</li>
 *   <li><b>Split nút trong:</b> tách đôi, <em>di chuyển</em> khóa giữa lên cha (không giữ bản sao).</li>
 *   <li><b>Delete:</b> xóa tại lá; nếu dưới ngưỡng {@code minKeys = order / 2}, ưu tiên
 *       <b>mượn (redistribution)</b> từ sibling trái/phải, nếu không đủ thì <b>gộp (merge)</b>
 *       và cập nhật separator key ở cha; tự thu gọn chiều cao gốc nếu gốc rỗng.</li>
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
    private final int minKeys;
    private Node root;
    private int size;

    public BPlusTreeIndex() {
        this(DEFAULT_ORDER);
    }

    /**
     * @param order số khóa tối đa trong mỗi node (tối thiểu 3 để split/merge hợp lệ).
     */
    public BPlusTreeIndex(int order) {
        if (order < 3) {
            throw new IllegalArgumentException("Order must be >= 3, got " + order);
        }
        this.order = order;
        this.minKeys = order / 2;
        this.root = null;
        this.size = 0;
    }

    // ============================
    //         Node types
    // ============================

    private static abstract class Node {
        String[] keys;
        int keyCount;

        abstract boolean isLeaf();
    }

    private static final class LeafNode extends Node {
        Entry[] entries;
        LeafNode next;

        LeafNode(int order) {
            this.keys = new String[order + 1];       // +1 cho overflow trước khi split
            this.entries = new Entry[order + 1];
            this.keyCount = 0;
            this.next = null;
        }

        @Override
        boolean isLeaf() { return true; }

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

        void insertAt(int pos, String key, Entry entry) {
            System.arraycopy(keys, pos, keys, pos + 1, keyCount - pos);
            System.arraycopy(entries, pos, entries, pos + 1, keyCount - pos);
            keys[pos] = key;
            entries[pos] = entry;
            keyCount++;
        }

        void removeAt(int pos) {
            int moveCount = keyCount - pos - 1;
            if (moveCount > 0) {
                System.arraycopy(keys, pos + 1, keys, pos, moveCount);
                System.arraycopy(entries, pos + 1, entries, pos, moveCount);
            }
            keyCount--;
            keys[keyCount] = null;
            entries[keyCount] = null;
        }
    }

    private static final class InternalNode extends Node {
        Node[] children;

        InternalNode(int order) {
            this.keys = new String[order + 1];       // +1 cho overflow
            this.children = new Node[order + 2];     // +2 vì children = keys + 1 + 1 overflow
            this.keyCount = 0;
        }

        @Override
        boolean isLeaf() { return false; }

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

        void insertKeyAndChild(int pos, String key, Node child) {
            System.arraycopy(keys, pos, keys, pos + 1, keyCount - pos);
            System.arraycopy(children, pos + 1, children, pos + 2, keyCount - pos);
            keys[pos] = key;
            children[pos + 1] = child;
            keyCount++;
        }

        void removeKeyAndChild(int keyPos, int childPos) {
            int moveKeys = keyCount - keyPos - 1;
            if (moveKeys > 0) {
                System.arraycopy(keys, keyPos + 1, keys, keyPos, moveKeys);
            }
            keys[keyCount - 1] = null;

            int moveChildren = keyCount - childPos;
            if (moveChildren > 0) {
                System.arraycopy(children, childPos + 1, children, childPos, moveChildren);
            }
            children[keyCount] = null;
            keyCount--;
        }
    }

    private record SplitResult(String promotedKey, Node newNode) {}

    // ============================
    //         Public API
    // ============================

    @Override
    public Entry get(String key) {
        return get(key, null);
    }

    @Override
    public Entry get(String key, int[] visitedOut) {
        if (root == null) {
            if (visitedOut != null && visitedOut.length > 0) {
                visitedOut[0] = 0;
            }
            return null;
        }
        int[] visited = {0};
        LeafNode leaf = findLeaf(key, visited);
        visited[0] += Math.max(1, 32 - Integer.numberOfLeadingZeros(Math.max(1, leaf.keyCount)));
        int idx = leaf.find(key);
        if (visitedOut != null && visitedOut.length > 0) {
            visitedOut[0] = visited[0];
        }
        return (idx >= 0) ? leaf.entries[idx] : null;
    }

    @Override
    public void put(String key, Entry e) {
        if (root == null) {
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
        if (root == null) {
            return false;
        }
        boolean removed = deleteRecursive(root, key);
        if (!removed) {
            return false;
        }
        if (root.isLeaf()) {
            if (root.keyCount == 0) {
                root = null;
            }
        } else {
            InternalNode internalRoot = (InternalNode) root;
            if (internalRoot.keyCount == 0) {
                root = internalRoot.children[0];
            }
        }
        return true;
    }

    @Override
    public void range(String low, String high, BiConsumer<String, Entry> out) {
        range(low, high, out, null);
    }

    @Override
    public void range(String low, String high, BiConsumer<String, Entry> out, int[] visitedOut) {
        if (root == null) {
            if (visitedOut != null && visitedOut.length > 0) {
                visitedOut[0] = 0;
            }
            return;
        }

        int[] visited = {0};
        LeafNode leaf = findLeaf(low, visited);
        int startIdx = firstGE(leaf, low);

        while (leaf != null) {
            for (int i = startIdx; i < leaf.keyCount; i++) {
                visited[0]++;
                if (leaf.keys[i].compareTo(high) > 0) {
                    if (visitedOut != null && visitedOut.length > 0) {
                        visitedOut[0] = visited[0];
                    }
                    return;
                }
                out.accept(leaf.keys[i], leaf.entries[i]);
            }
            leaf = leaf.next;
            startIdx = 0;
        }
        if (visitedOut != null && visitedOut.length > 0) {
            visitedOut[0] = visited[0];
        }
    }

    @Override
    public void forEach(BiConsumer<String, Entry> out) {
        if (root == null) {
            return;
        }
        Node node = root;
        while (!node.isLeaf()) {
            node = ((InternalNode) node).children[0];
        }
        LeafNode leaf = (LeafNode) node;
        while (leaf != null) {
            for (int i = 0; i < leaf.keyCount; i++) {
                out.accept(leaf.keys[i], leaf.entries[i]);
            }
            leaf = leaf.next;
        }
    }

    @Override
    public void clear() {
        root = null;
        size = 0;
    }

    @Override
    public int size() {
        return size;
    }

    // ============================
    //     Insert / Split helpers
    // ============================

    private LeafNode findLeaf(String key, int[] visited) {
        Node node = root;
        while (!node.isLeaf()) {
            if (visited != null) {
                visited[0]++;
            }
            InternalNode internal = (InternalNode) node;
            int childIdx = internal.findChildIndex(key);
            node = internal.children[childIdx];
        }
        if (visited != null) {
            visited[0]++;
        }
        return (LeafNode) node;
    }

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

    private SplitResult insertRecursive(Node node, String key, Entry e) {
        if (node.isLeaf()) {
            return insertIntoLeaf((LeafNode) node, key, e);
        }
        return insertIntoInternal((InternalNode) node, key, e);
    }

    private SplitResult insertIntoLeaf(LeafNode leaf, String key, Entry e) {
        int idx = leaf.find(key);
        if (idx >= 0) {
            leaf.entries[idx] = e;
            return null;
        }

        int insertPos = -(idx + 1);
        leaf.insertAt(insertPos, key, e);
        size++;

        if (leaf.keyCount <= order) {
            return null;
        }
        return splitLeaf(leaf);
    }

    private SplitResult splitLeaf(LeafNode leaf) {
        int total = leaf.keyCount;
        int splitAt = total / 2;
        int rightCount = total - splitAt;

        LeafNode newLeaf = new LeafNode(order);
        System.arraycopy(leaf.keys, splitAt, newLeaf.keys, 0, rightCount);
        System.arraycopy(leaf.entries, splitAt, newLeaf.entries, 0, rightCount);
        newLeaf.keyCount = rightCount;

        for (int i = splitAt; i < total; i++) {
            leaf.keys[i] = null;
            leaf.entries[i] = null;
        }
        leaf.keyCount = splitAt;

        newLeaf.next = leaf.next;
        leaf.next = newLeaf;

        return new SplitResult(newLeaf.keys[0], newLeaf);
    }

    private SplitResult insertIntoInternal(InternalNode node, String key, Entry e) {
        int childIdx = node.findChildIndex(key);
        SplitResult childSplit = insertRecursive(node.children[childIdx], key, e);

        if (childSplit == null) {
            return null;
        }

        node.insertKeyAndChild(childIdx, childSplit.promotedKey, childSplit.newNode);
        if (node.keyCount <= order) {
            return null;
        }
        return splitInternal(node);
    }

    private SplitResult splitInternal(InternalNode node) {
        int total = node.keyCount;
        int splitAt = total / 2;
        String promotedKey = node.keys[splitAt];
        int rightKeyCount = total - splitAt - 1;

        InternalNode newNode = new InternalNode(order);
        System.arraycopy(node.keys, splitAt + 1, newNode.keys, 0, rightKeyCount);
        System.arraycopy(node.children, splitAt + 1, newNode.children, 0, rightKeyCount + 1);
        newNode.keyCount = rightKeyCount;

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
    //   Delete / Borrow / Merge
    // ============================

    private boolean deleteRecursive(Node node, String key) {
        if (node.isLeaf()) {
            LeafNode leaf = (LeafNode) node;
            int idx = leaf.find(key);
            if (idx < 0) {
                return false;
            }
            leaf.removeAt(idx);
            size--;
            return true;
        }

        InternalNode internal = (InternalNode) node;
        int childIdx = internal.findChildIndex(key);
        Node child = internal.children[childIdx];

        if (!deleteRecursive(child, key)) {
            return false;
        }

        if (child.keyCount < minKeys) {
            if (child.isLeaf()) {
                rebalanceLeaf(internal, childIdx);
            } else {
                rebalanceInternal(internal, childIdx);
            }
        }
        return true;
    }

    private void rebalanceLeaf(InternalNode parent, int idx) {
        LeafNode leaf = (LeafNode) parent.children[idx];

        // 1. Thử mượn từ sibling trái
        if (idx > 0) {
            LeafNode left = (LeafNode) parent.children[idx - 1];
            if (left.keyCount > minKeys) {
                int last = left.keyCount - 1;
                leaf.insertAt(0, left.keys[last], left.entries[last]);
                left.removeAt(last);
                parent.keys[idx - 1] = leaf.keys[0];
                return;
            }
        }

        // 2. Thử mượn từ sibling phải
        if (idx < parent.keyCount) {
            LeafNode right = (LeafNode) parent.children[idx + 1];
            if (right.keyCount > minKeys) {
                leaf.insertAt(leaf.keyCount, right.keys[0], right.entries[0]);
                right.removeAt(0);
                parent.keys[idx] = right.keys[0];
                return;
            }
        }

        // 3. Không mượn được -> gộp (merge)
        if (idx > 0) {
            LeafNode left = (LeafNode) parent.children[idx - 1];
            mergeLeaves(left, leaf);
            parent.removeKeyAndChild(idx - 1, idx);
        } else {
            LeafNode right = (LeafNode) parent.children[1];
            mergeLeaves(leaf, right);
            parent.removeKeyAndChild(0, 1);
        }
    }

    private static void mergeLeaves(LeafNode target, LeafNode source) {
        System.arraycopy(source.keys, 0, target.keys, target.keyCount, source.keyCount);
        System.arraycopy(source.entries, 0, target.entries, target.keyCount, source.keyCount);
        target.keyCount += source.keyCount;
        target.next = source.next;
    }

    private void rebalanceInternal(InternalNode parent, int idx) {
        InternalNode node = (InternalNode) parent.children[idx];

        // 1. Thử mượn từ sibling trái
        if (idx > 0) {
            InternalNode left = (InternalNode) parent.children[idx - 1];
            if (left.keyCount > minKeys) {
                System.arraycopy(node.keys, 0, node.keys, 1, node.keyCount);
                System.arraycopy(node.children, 0, node.children, 1, node.keyCount + 1);
                node.keys[0] = parent.keys[idx - 1];
                node.children[0] = left.children[left.keyCount];
                node.keyCount++;

                parent.keys[idx - 1] = left.keys[left.keyCount - 1];
                left.keys[left.keyCount - 1] = null;
                left.children[left.keyCount] = null;
                left.keyCount--;
                return;
            }
        }

        // 2. Thử mượn từ sibling phải
        if (idx < parent.keyCount) {
            InternalNode right = (InternalNode) parent.children[idx + 1];
            if (right.keyCount > minKeys) {
                node.keys[node.keyCount] = parent.keys[idx];
                node.children[node.keyCount + 1] = right.children[0];
                node.keyCount++;

                parent.keys[idx] = right.keys[0];
                System.arraycopy(right.keys, 1, right.keys, 0, right.keyCount - 1);
                System.arraycopy(right.children, 1, right.children, 0, right.keyCount);
                right.keys[right.keyCount - 1] = null;
                right.children[right.keyCount] = null;
                right.keyCount--;
                return;
            }
        }

        // 3. Không mượn được -> gộp (merge) kèm separator từ cha
        if (idx > 0) {
            InternalNode left = (InternalNode) parent.children[idx - 1];
            mergeInternals(left, parent.keys[idx - 1], node);
            parent.removeKeyAndChild(idx - 1, idx);
        } else {
            InternalNode right = (InternalNode) parent.children[1];
            mergeInternals(node, parent.keys[0], right);
            parent.removeKeyAndChild(0, 1);
        }
    }

    private static void mergeInternals(InternalNode target, String separator, InternalNode source) {
        target.keys[target.keyCount] = separator;
        System.arraycopy(source.keys, 0, target.keys, target.keyCount + 1, source.keyCount);
        System.arraycopy(source.children, 0, target.children, target.keyCount + 1, source.keyCount + 1);
        target.keyCount += 1 + source.keyCount;
    }

    // ============================
    //   Kiểm tra bất biến (test)
    // ============================

    /**
     * Kiểm tra tất cả bất biến cấu trúc B+ tree (bao gồm occupancy tối thiểu sau delete).
     * @throws AssertionError nếu vi phạm bất biến
     */
    void checkInvariants() {
        if (root == null) {
            assert size == 0 : "Root is null but size = " + size;
            return;
        }

        // 1. Occupancy ở gốc và mọi node con
        checkOccupancy(root, true);

        // 2. Đếm tổng key ở lá phải = size
        int leafKeyCount = countLeafKeys(root);
        assert leafKeyCount == size :
                "Leaf key count " + leafKeyCount + " != size " + size;

        // 3. Mọi lá cùng độ sâu
        int leafDepth = measureLeafDepth(root, 0);
        checkAllLeavesAtDepth(root, 0, leafDepth);

        // 4. Khóa trong mỗi node sorted và nằm trong biên cha
        checkOrdering(root, null, null);

        // 5. Lá liên kết đúng thứ tự
        checkLeafLinks();
    }

    private void checkOccupancy(Node node, boolean isRoot) {
        assert node.keyCount <= order :
                "Node overflow: keyCount=" + node.keyCount + " > order=" + order;
        if (isRoot) {
            assert node.keyCount >= 1 : "Root must have >= 1 key when tree non-empty";
        } else {
            assert node.keyCount >= minKeys :
                    "Underfull non-root node: keyCount=" + node.keyCount + " < minKeys=" + minKeys;
        }
        if (!node.isLeaf()) {
            InternalNode in = (InternalNode) node;
            for (int i = 0; i <= in.keyCount; i++) {
                assert in.children[i] != null : "Null child at " + i;
                checkOccupancy(in.children[i], false);
            }
        }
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
