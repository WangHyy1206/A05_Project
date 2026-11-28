package kvdb.bench;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BenchmarkTest {

    @TempDir
    Path tempDir;

    @Test
    void comparesAllIndexesUsingTheSamePersistentWorkload() throws IOException {
        var operations = List.of(
                new Workload.Operation(Workload.Type.PUT, "a", "1", null),
                new Workload.Operation(Workload.Type.PUT, "b", "2", null),
                new Workload.Operation(Workload.Type.PUT, "a", "updated", null),
                new Workload.Operation(Workload.Type.GET, "a", null, null),
                new Workload.Operation(Workload.Type.DELETE, "b", null, null),
                new Workload.Operation(Workload.Type.RANGE, "a", null, "z")
        );

        List<Benchmark.Result> results = Benchmark.compare(tempDir, operations);

        assertEquals(3, results.size());
        assertTrue(results.stream().allMatch(result -> result.operationCount() == operations.size()));
        assertTrue(results.stream().allMatch(result -> result.finalLiveKeys() == 1));
        assertTrue(results.stream().allMatch(result -> result.logRecords() == 4));
        assertTrue(results.stream().allMatch(result -> result.diskReads() == 2));
        try (var files = Files.list(tempDir)) {
            assertTrue(files.findAny().isEmpty());
        }
    }
}
