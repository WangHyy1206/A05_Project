package kvdb.bench;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

public final class Workload {

    public enum Type {
        PUT,
        GET,
        DELETE,
        RANGE
    }

    public record Operation(Type type, String key, String value, String highKey) {
        public Operation {
            Objects.requireNonNull(type, "type");
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("Operation key must not be null or empty");
            }
            if (type == Type.PUT && value == null) {
                throw new IllegalArgumentException("PUT value must not be null");
            }
            if (type != Type.PUT && value != null) {
                throw new IllegalArgumentException("Only PUT operations may have a value");
            }
            if (type == Type.RANGE && highKey == null) {
                throw new IllegalArgumentException("RANGE operation requires a high key");
            }
            if (type != Type.RANGE && highKey != null) {
                throw new IllegalArgumentException("Only RANGE operations may have a high key");
            }
        }
    }

    private Workload() {}

    public static List<Operation> generate(int operationCount, int keySpace, long seed) {
        if (operationCount < 0) {
            throw new IllegalArgumentException("Operation count must not be negative");
        }
        if (keySpace <= 0) {
            throw new IllegalArgumentException("Key space must be positive");
        }

        Random random = new Random(seed);
        List<Operation> operations = new ArrayList<>(operationCount);
        for (int i = 0; i < operationCount; i++) {
            int keyNumber = random.nextInt(keySpace);
            String key = formatKey(keyNumber);
            int choice = random.nextInt(100);
            if (choice < 45) {
                operations.add(new Operation(Type.PUT, key, "value-" + i, null));
            } else if (choice < 80) {
                operations.add(new Operation(Type.GET, key, null, null));
            } else if (choice < 90) {
                operations.add(new Operation(Type.DELETE, key, null, null));
            } else {
                String highKey = formatKey(random.nextInt(keySpace));
                if (key.compareTo(highKey) > 0) {
                    String swap = key;
                    key = highKey;
                    highKey = swap;
                }
                operations.add(new Operation(Type.RANGE, key, null, highKey));
            }
        }
        return List.copyOf(operations);
    }

    private static String formatKey(int keyNumber) {
        return "item:" + String.format(java.util.Locale.ROOT, "%08d", keyNumber);
    }
}
