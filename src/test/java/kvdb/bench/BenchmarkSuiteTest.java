package kvdb.bench;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử BenchmarkSuite và ChartGenerator sinh CSV + PNG hợp lệ.
 */
class BenchmarkSuiteTest {

    @TempDir
    Path tempDir;

    @Test
    void benchmarkSuiteExportsCsvAndGeneratesAllSevenCharts() throws Exception {
        Path benchDir = tempDir.resolve("bench");
        Path chartDir = tempDir.resolve("charts");

        List<BenchmarkSuite.ScaleConfig> scales = List.of(
                new BenchmarkSuite.ScaleConfig(200, 1, 100, 20, 40),
                new BenchmarkSuite.ScaleConfig(400, 1, 100, 20, 40)
        );
        List<BenchmarkSuite.IndexRow> rows = BenchmarkSuite.runAll(benchDir, scales);
        assertEquals(6, rows.size());

        Path csv = benchDir.resolve("benchmark_results.csv");
        assertTrue(Files.exists(csv));
        assertTrue(Files.exists(benchDir.resolve("environment.txt")));

        ChartGenerator.generateAll(csv, chartDir);
        for (String chart : List.of(
                "get_latency_by_scale.png",
                "put_latency_by_scale.png",
                "range_latency_by_scale.png",
                "p50_p95_comparison.png",
                "index_memory_usage.png",
                "log_size_compaction.png",
                "reopen_compaction_time.png")) {
            Path p = chartDir.resolve(chart);
            assertTrue(Files.exists(p), "Missing chart: " + chart);
            assertTrue(Files.size(p) > 5_000, "Chart too small: " + chart);
        }
    }
}
