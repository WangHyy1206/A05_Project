package kvdb.bench;

import kvdb.core.BPlusTreeIndex;
import kvdb.core.Index;
import kvdb.core.LogStore;
import kvdb.core.SkipListIndex;
import kvdb.core.TreeMapIndex;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

public final class Benchmark {

    public record Result(
            String indexName,
            int operationCount,
            long elapsedNanos,
            int finalLiveKeys,
            int logRecords,
            long logBytes,
            long diskReads,
            long bytesRead) {

        public double operationsPerSecond() {
            return elapsedNanos <= 0 ? 0 : operationCount * 1_000_000_000d / elapsedNanos;
        }
    }

    private Benchmark() {}

    public static Result run(
            String indexName,
            Supplier<Index> indexFactory,
            Path logPath,
            List<Workload.Operation> operations) throws IOException {
        Objects.requireNonNull(indexName, "indexName");
        Objects.requireNonNull(indexFactory, "indexFactory");
        Objects.requireNonNull(logPath, "logPath");
        Objects.requireNonNull(operations, "operations");
        if (Files.exists(logPath)) {
            throw new IOException("Benchmark log already exists: " + logPath);
        }

        long diskReads = 0;
        long bytesRead = 0;
        long started = System.nanoTime();
        int liveKeys;
        int logRecords;
        long logBytes;
        try (LogStore store = new LogStore(logPath, indexFactory)) {
            for (Workload.Operation operation : operations) {
                switch (operation.type()) {
                    case PUT -> store.put(operation.key(), operation.value());
                    case GET -> {
                        LogStore.GetResult result = store.get(operation.key());
                        diskReads += result.stats().diskReads();
                        bytesRead += result.stats().bytesRead();
                    }
                    case DELETE -> store.delete(operation.key());
                    case RANGE -> {
                        LogStore.RangeResult result =
                                store.range(operation.key(), operation.highKey());
                        diskReads += result.stats().diskReads();
                        bytesRead += result.stats().bytesRead();
                    }
                }
            }
            liveKeys = store.size();
            logRecords = store.totalLogRecords();
            logBytes = store.fileSizeBytes();
        }
        long elapsedNanos = System.nanoTime() - started;
        return new Result(indexName, operations.size(), elapsedNanos,
                liveKeys, logRecords, logBytes, diskReads, bytesRead);
    }

    public static List<Result> compare(Path workDirectory, List<Workload.Operation> operations)
            throws IOException {
        Objects.requireNonNull(workDirectory, "workDirectory");
        Files.createDirectories(workDirectory);
        Path runDirectory = Files.createTempDirectory(workDirectory, "mini-kvdb-benchmark-");
        List<Result> results = new ArrayList<>(3);
        try {
            results.add(run("TreeMap", TreeMapIndex::new,
                    runDirectory.resolve("treemap.log"), operations));
            results.add(run("SkipList", SkipListIndex::new,
                    runDirectory.resolve("skiplist.log"), operations));
            results.add(run("B+ tree", BPlusTreeIndex::new,
                    runDirectory.resolve("bplustree.log"), operations));
            return List.copyOf(results);
        } finally {
            Files.deleteIfExists(runDirectory.resolve("treemap.log"));
            Files.deleteIfExists(runDirectory.resolve("skiplist.log"));
            Files.deleteIfExists(runDirectory.resolve("bplustree.log"));
            Files.deleteIfExists(runDirectory);
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length > 3) {
            throw new IllegalArgumentException(
                    "Usage: Benchmark [operationCount] [keySpace] [seed]");
        }
        int operationCount = args.length > 0 ? Integer.parseInt(args[0]) : 100_000;
        int keySpace = args.length > 1 ? Integer.parseInt(args[1]) : 10_000;
        long seed = args.length > 2 ? Long.parseLong(args[2]) : 42L;
        List<Workload.Operation> workload = Workload.generate(operationCount, keySpace, seed);
        Path temporaryDirectory = Path.of(System.getProperty("java.io.tmpdir"));

        for (Result result : compare(temporaryDirectory, workload)) {
            System.out.printf(Locale.ROOT,
                    "%s: %,d ops in %.3f s (%,.0f ops/s), live keys %,d, log %,d bytes, reads %,d%n",
                    result.indexName(), result.operationCount(), result.elapsedNanos() / 1_000_000_000d,
                    result.operationsPerSecond(), result.finalLiveKeys(), result.logBytes(),
                    result.diskReads());
        }
    }
}
