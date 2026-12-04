package kvdb.bench;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Sinh toàn bộ biểu đồ PNG chất lượng cao trực tiếp từ tệp {@code benchmark_results.csv} thực tế.
 */
public final class ChartGenerator {

    private static final int WIDTH = 1200;
    private static final int HEIGHT = 720;

    private static final Color BG = Color.WHITE;
    private static final Color GRID = new Color(228, 232, 238);
    private static final Color AXIS = new Color(75, 85, 99);
    private static final Color TEXT = new Color(17, 24, 39);

    private static final Color C_TREEMAP = new Color(37, 99, 235);     // Blue
    private static final Color C_SKIPLIST = new Color(234, 88, 12);    // Orange
    private static final Color C_BPLUSTREE = new Color(22, 163, 74);   // Green

    private static final Color C_P50 = new Color(59, 130, 246);
    private static final Color C_P95 = new Color(239, 68, 68);
    private static final Color C_BEFORE = new Color(100, 116, 139);
    private static final Color C_AFTER = new Color(16, 185, 129);
    private static final Color C_REOPEN = new Color(99, 102, 241);
    private static final Color C_COMPACT = new Color(245, 158, 11);

    private ChartGenerator() {}

    public static void generateAll(Path csvPath, Path chartsDir) throws IOException {
        Files.createDirectories(chartsDir);
        List<BenchmarkSuite.IndexRow> rows = readCsv(csvPath);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Empty CSV: " + csvPath);
        }

        List<Integer> scales = rows.stream().map(BenchmarkSuite.IndexRow::scale).distinct().sorted().toList();
        int maxScale = scales.get(scales.size() - 1);

        // 1. GET latency theo số lượng records (p50 & p95)
        drawMultiSeriesBarChart(
                chartsDir.resolve("get_latency_by_scale.png"),
                "GET Latency (p50 & p95) by Dataset Scale",
                "Dataset Size (records)",
                "Latency (microseconds)",
                scales,
                rows,
                List.of(
                        new SeriesDef("TreeMap p50", "TreeMap", C_TREEMAP, BenchmarkSuite.IndexRow::getP50Us),
                        new SeriesDef("TreeMap p95", "TreeMap", C_TREEMAP.darker(), BenchmarkSuite.IndexRow::getP95Us),
                        new SeriesDef("SkipList p50", "SkipList", C_SKIPLIST, BenchmarkSuite.IndexRow::getP50Us),
                        new SeriesDef("SkipList p95", "SkipList", C_SKIPLIST.darker(), BenchmarkSuite.IndexRow::getP95Us),
                        new SeriesDef("B+Tree p50", "B+Tree", C_BPLUSTREE, BenchmarkSuite.IndexRow::getP50Us),
                        new SeriesDef("B+Tree p95", "B+Tree", C_BPLUSTREE.darker(), BenchmarkSuite.IndexRow::getP95Us)
                ));

        // 2. PUT latency theo số lượng records (mean & p95)
        drawMultiSeriesBarChart(
                chartsDir.resolve("put_latency_by_scale.png"),
                "PUT Latency (p50 & p95) by Dataset Scale",
                "Dataset Size (records)",
                "Latency (microseconds)",
                scales,
                rows,
                List.of(
                        new SeriesDef("TreeMap p50", "TreeMap", C_TREEMAP, BenchmarkSuite.IndexRow::putP50Us),
                        new SeriesDef("TreeMap p95", "TreeMap", C_TREEMAP.darker(), BenchmarkSuite.IndexRow::putP95Us),
                        new SeriesDef("SkipList p50", "SkipList", C_SKIPLIST, BenchmarkSuite.IndexRow::putP50Us),
                        new SeriesDef("SkipList p95", "SkipList", C_SKIPLIST.darker(), BenchmarkSuite.IndexRow::putP95Us),
                        new SeriesDef("B+Tree p50", "B+Tree", C_BPLUSTREE, BenchmarkSuite.IndexRow::putP50Us),
                        new SeriesDef("B+Tree p95", "B+Tree", C_BPLUSTREE.darker(), BenchmarkSuite.IndexRow::putP95Us)
                ));

        // 3. RANGE latency theo số lượng records (p50 & p95)
        drawMultiSeriesBarChart(
                chartsDir.resolve("range_latency_by_scale.png"),
                "RANGE Latency (50-key window, p50 & p95) by Dataset Scale",
                "Dataset Size (records)",
                "Latency (microseconds)",
                scales,
                rows,
                List.of(
                        new SeriesDef("TreeMap p50", "TreeMap", C_TREEMAP, BenchmarkSuite.IndexRow::rangeP50Us),
                        new SeriesDef("TreeMap p95", "TreeMap", C_TREEMAP.darker(), BenchmarkSuite.IndexRow::rangeP95Us),
                        new SeriesDef("SkipList p50", "SkipList", C_SKIPLIST, BenchmarkSuite.IndexRow::rangeP50Us),
                        new SeriesDef("SkipList p95", "SkipList", C_SKIPLIST.darker(), BenchmarkSuite.IndexRow::rangeP95Us),
                        new SeriesDef("B+Tree p50", "B+Tree", C_BPLUSTREE, BenchmarkSuite.IndexRow::rangeP50Us),
                        new SeriesDef("B+Tree p95", "B+Tree", C_BPLUSTREE.darker(), BenchmarkSuite.IndexRow::rangeP95Us)
                ));

        // 4. So sánh p50 và p95 tại quy mô lớn nhất
        drawP50P95Comparison(chartsDir.resolve("p50_p95_comparison.png"), maxScale, rows);

        // 5. Memory usage của từng index (MB)
        drawMultiSeriesBarChart(
                chartsDir.resolve("index_memory_usage.png"),
                "In-Memory Index Footprint (MB) by Dataset Scale",
                "Dataset Size (records)",
                "Heap Memory Used (MB)",
                scales,
                rows,
                List.of(
                        new SeriesDef("TreeMap", "TreeMap", C_TREEMAP, r -> r.memoryBytes() / (1024.0 * 1024.0)),
                        new SeriesDef("SkipList", "SkipList", C_SKIPLIST, r -> r.memoryBytes() / (1024.0 * 1024.0)),
                        new SeriesDef("B+Tree", "B+Tree", C_BPLUSTREE, r -> r.memoryBytes() / (1024.0 * 1024.0))
                ));

        // 6. Log size trước và sau compaction
        drawCompactionSizeChart(chartsDir.resolve("log_size_compaction.png"), scales, rows);

        // 7. REOPEN và COMPACTION time (ms)
        drawReopenCompactionChart(chartsDir.resolve("reopen_compaction_time.png"), scales, rows);
    }

    private interface MetricExtractor {
        double extract(BenchmarkSuite.IndexRow row);
    }

    private record SeriesDef(String label, String indexName, Color color, MetricExtractor extractor) {}

    private static void drawMultiSeriesBarChart(
            Path outPath,
            String title,
            String xLabel,
            String yLabel,
            List<Integer> scales,
            List<BenchmarkSuite.IndexRow> rows,
            List<SeriesDef> series) throws IOException {

        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = prepareGraphics(img);

        int left = 110, right = WIDTH - 50, top = 95, bottom = HEIGHT - 135;
        int plotW = right - left, plotH = bottom - top;

        double maxVal = 1e-6;
        for (int scale : scales) {
            for (SeriesDef s : series) {
                BenchmarkSuite.IndexRow r = findRow(rows, scale, s.indexName());
                if (r != null) {
                    maxVal = Math.max(maxVal, s.extractor().extract(r));
                }
            }
        }
        maxVal *= 1.15;

        drawTitleAndAxes(g, title, xLabel, yLabel, left, right, top, bottom, maxVal);

        int groups = scales.size();
        double groupW = plotW / (double) groups;
        int nSeries = series.size();
        int barW = Math.max(10, (int) ((groupW * 0.76) / nSeries));
        int totalBarsW = barW * nSeries + (nSeries - 1) * 3;

        for (int gi = 0; gi < groups; gi++) {
            int scale = scales.get(gi);
            int groupStartX = (int) (left + gi * groupW + (groupW - totalBarsW) / 2.0);
            drawCenteredXTick(g, formatScale(scale), (int) (left + (gi + 0.5) * groupW), bottom + 24);

            for (int si = 0; si < nSeries; si++) {
                SeriesDef s = series.get(si);
                BenchmarkSuite.IndexRow r = findRow(rows, scale, s.indexName());
                double val = r == null ? 0.0 : s.extractor().extract(r);
                int barH = (int) Math.round((val / maxVal) * plotH);
                int x = groupStartX + si * (barW + 3);
                int y = bottom - barH;

                g.setColor(s.color());
                g.fillRect(x, y, barW, barH);

                g.setColor(TEXT);
                g.setFont(new Font("SansSerif", Font.PLAIN, 10));
                String vLabel = formatNumber(val);
                int lw = g.getFontMetrics().stringWidth(vLabel);
                g.drawString(vLabel, x + (barW - lw) / 2, Math.max(top + 12, y - 4));
            }
        }

        drawLegend(g, series.stream().map(s -> new LegendItem(s.label(), s.color())).toList(),
                left, HEIGHT - 55, WIDTH - 100);

        g.dispose();
        ImageIO.write(img, "png", outPath.toFile());
    }

    private static void drawP50P95Comparison(Path outPath, int scale, List<BenchmarkSuite.IndexRow> rows)
            throws IOException {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = prepareGraphics(img);

        int left = 110, right = WIDTH - 50, top = 95, bottom = HEIGHT - 135;
        int plotW = right - left, plotH = bottom - top;

        List<String> categories = List.of(
                "TreeMap GET", "SkipList GET", "B+Tree GET",
                "TreeMap RANGE", "SkipList RANGE", "B+Tree RANGE"
        );
        double[] p50s = new double[6];
        double[] p95s = new double[6];
        String[] idxs = {"TreeMap", "SkipList", "B+Tree"};
        for (int i = 0; i < 3; i++) {
            BenchmarkSuite.IndexRow r = findRow(rows, scale, idxs[i]);
            p50s[i] = r != null ? r.getP50Us() : 0;
            p95s[i] = r != null ? r.getP95Us() : 0;
            p50s[i + 3] = r != null ? r.rangeP50Us() : 0;
            p95s[i + 3] = r != null ? r.rangeP95Us() : 0;
        }

        double maxVal = 1e-6;
        for (int i = 0; i < 6; i++) {
            maxVal = Math.max(maxVal, Math.max(p50s[i], p95s[i]));
        }
        maxVal *= 1.15;

        drawTitleAndAxes(g,
                "p50 vs p95 Latency Comparison at N = " + formatScale(scale) + " Records (GET & RANGE)",
                "Index & Operation", "Latency (microseconds)",
                left, right, top, bottom, maxVal);

        double groupW = plotW / 6.0;
        int barW = 42;
        for (int i = 0; i < 6; i++) {
            int cx = (int) (left + (i + 0.5) * groupW);
            drawCenteredXTick(g, categories.get(i), cx, bottom + 24);

            int x1 = cx - barW - 3;
            int h1 = (int) Math.round((p50s[i] / maxVal) * plotH);
            g.setColor(C_P50);
            g.fillRect(x1, bottom - h1, barW, h1);
            drawBarValue(g, formatNumber(p50s[i]), x1, bottom - h1, barW, top);

            int x2 = cx + 3;
            int h2 = (int) Math.round((p95s[i] / maxVal) * plotH);
            g.setColor(C_P95);
            g.fillRect(x2, bottom - h2, barW, h2);
            drawBarValue(g, formatNumber(p95s[i]), x2, bottom - h2, barW, top);
        }

        drawLegend(g, List.of(
                new LegendItem("p50 Latency (us)", C_P50),
                new LegendItem("p95 Latency (us)", C_P95)
        ), left, HEIGHT - 55, WIDTH - 100);

        g.dispose();
        ImageIO.write(img, "png", outPath.toFile());
    }

    private static void drawCompactionSizeChart(
            Path outPath, List<Integer> scales, List<BenchmarkSuite.IndexRow> rows) throws IOException {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = prepareGraphics(img);

        int left = 110, right = WIDTH - 50, top = 95, bottom = HEIGHT - 135;
        int plotW = right - left, plotH = bottom - top;

        double[] beforeMb = new double[scales.size()];
        double[] afterMb = new double[scales.size()];
        double maxVal = 1e-6;
        for (int i = 0; i < scales.size(); i++) {
            BenchmarkSuite.IndexRow r = findRow(rows, scales.get(i), "B+Tree");
            if (r != null) {
                beforeMb[i] = r.logBeforeCompactBytes() / (1024.0 * 1024.0);
                afterMb[i] = r.logAfterCompactBytes() / (1024.0 * 1024.0);
                maxVal = Math.max(maxVal, Math.max(beforeMb[i], afterMb[i]));
            }
        }
        maxVal *= 1.15;

        drawTitleAndAxes(g,
                "Disk Log Size Before vs After Compaction",
                "Dataset Size (records)", "File Size (MB)",
                left, right, top, bottom, maxVal);

        double groupW = plotW / (double) scales.size();
        int barW = 70;
        for (int i = 0; i < scales.size(); i++) {
            int cx = (int) (left + (i + 0.5) * groupW);
            drawCenteredXTick(g, formatScale(scales.get(i)), cx, bottom + 24);

            int x1 = cx - barW - 6;
            int h1 = (int) Math.round((beforeMb[i] / maxVal) * plotH);
            g.setColor(C_BEFORE);
            g.fillRect(x1, bottom - h1, barW, h1);
            drawBarValue(g, String.format(Locale.ROOT, "%.2f MB", beforeMb[i]), x1, bottom - h1, barW, top);

            int x2 = cx + 6;
            int h2 = (int) Math.round((afterMb[i] / maxVal) * plotH);
            g.setColor(C_AFTER);
            g.fillRect(x2, bottom - h2, barW, h2);
            drawBarValue(g, String.format(Locale.ROOT, "%.2f MB", afterMb[i]), x2, bottom - h2, barW, top);
        }

        drawLegend(g, List.of(
                new LegendItem("Before Compaction (MB)", C_BEFORE),
                new LegendItem("After Compaction (MB)", C_AFTER)
        ), left, HEIGHT - 55, WIDTH - 100);

        g.dispose();
        ImageIO.write(img, "png", outPath.toFile());
    }

    private static void drawReopenCompactionChart(
            Path outPath, List<Integer> scales, List<BenchmarkSuite.IndexRow> rows) throws IOException {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = prepareGraphics(img);

        int left = 110, right = WIDTH - 50, top = 95, bottom = HEIGHT - 135;
        int plotW = right - left, plotH = bottom - top;

        List<String> labels = new ArrayList<>();
        List<Double> reopenVals = new ArrayList<>();
        List<Double> compactVals = new ArrayList<>();
        double maxVal = 1e-6;
        for (int scale : scales) {
            for (String idx : List.of("TreeMap", "SkipList", "B+Tree")) {
                BenchmarkSuite.IndexRow r = findRow(rows, scale, idx);
                if (r != null) {
                    labels.add(formatScale(scale) + " " + idx);
                    reopenVals.add(r.reopenMs());
                    compactVals.add(r.compactMs());
                    maxVal = Math.max(maxVal, Math.max(r.reopenMs(), r.compactMs()));
                }
            }
        }
        maxVal *= 1.15;

        drawTitleAndAxes(g,
                "REOPEN vs COMPACTION Time by Scale and Index",
                "Scale & Index", "Duration (ms)",
                left, right, top, bottom, maxVal);

        int n = labels.size();
        double groupW = plotW / (double) n;
        int barW = Math.max(16, (int) (groupW * 0.34));
        for (int i = 0; i < n; i++) {
            int cx = (int) (left + (i + 0.5) * groupW);
            drawCenteredXTick(g, labels.get(i), cx, bottom + 24);

            int x1 = cx - barW - 2;
            int h1 = (int) Math.round((reopenVals.get(i) / maxVal) * plotH);
            g.setColor(C_REOPEN);
            g.fillRect(x1, bottom - h1, barW, h1);
            drawBarValue(g, formatNumber(reopenVals.get(i)), x1, bottom - h1, barW, top);

            int x2 = cx + 2;
            int h2 = (int) Math.round((compactVals.get(i) / maxVal) * plotH);
            g.setColor(C_COMPACT);
            g.fillRect(x2, bottom - h2, barW, h2);
            drawBarValue(g, formatNumber(compactVals.get(i)), x2, bottom - h2, barW, top);
        }

        drawLegend(g, List.of(
                new LegendItem("REOPEN Time (ms)", C_REOPEN),
                new LegendItem("COMPACTION Time (ms)", C_COMPACT)
        ), left, HEIGHT - 55, WIDTH - 100);

        g.dispose();
        ImageIO.write(img, "png", outPath.toFile());
    }

    private static Graphics2D prepareGraphics(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(BG);
        g.fillRect(0, 0, WIDTH, HEIGHT);
        return g;
    }

    private static void drawTitleAndAxes(
            Graphics2D g, String title, String xLabel, String yLabel,
            int left, int right, int top, int bottom, double maxVal) {

        g.setColor(TEXT);
        g.setFont(new Font("SansSerif", Font.BOLD, 20));
        FontMetrics tfm = g.getFontMetrics();
        g.drawString(title, (WIDTH - tfm.stringWidth(title)) / 2, 42);

        g.setColor(new Color(107, 114, 128));
        g.setFont(new Font("SansSerif", Font.PLAIN, 12));
        String sub = "Measured empirically from LogStore + Index implementation (Java 17 / JVM warmed up)";
        FontMetrics sfm = g.getFontMetrics();
        g.drawString(sub, (WIDTH - sfm.stringWidth(sub)) / 2, 66);

        int plotH = bottom - top;
        int ticks = 6;
        g.setFont(new Font("SansSerif", Font.PLAIN, 11));
        for (int i = 0; i <= ticks; i++) {
            double frac = i / (double) ticks;
            int y = bottom - (int) Math.round(frac * plotH);
            g.setColor(GRID);
            g.drawLine(left, y, right, y);

            g.setColor(AXIS);
            String label = formatNumber(frac * maxVal);
            int lw = g.getFontMetrics().stringWidth(label);
            g.drawString(label, left - lw - 10, y + 4);
        }

        g.setColor(AXIS);
        g.setStroke(new BasicStroke(1.5f));
        g.drawLine(left, top, left, bottom);
        g.drawLine(left, bottom, right, bottom);

        g.setColor(TEXT);
        g.setFont(new Font("SansSerif", Font.BOLD, 13));
        int xw = g.getFontMetrics().stringWidth(xLabel);
        g.drawString(xLabel, left + (right - left - xw) / 2, bottom + 52);

        Graphics2D g2 = (Graphics2D) g.create();
        g2.rotate(-Math.PI / 2.0, 28, top + plotH / 2.0);
        int yw = g2.getFontMetrics().stringWidth(yLabel);
        g2.drawString(yLabel, 28 - yw / 2, top + plotH / 2);
        g2.dispose();
    }

    private static void drawCenteredXTick(Graphics2D g, String label, int cx, int y) {
        g.setColor(TEXT);
        g.setFont(new Font("SansSerif", Font.PLAIN, 11));
        int w = g.getFontMetrics().stringWidth(label);
        g.drawString(label, cx - w / 2, y);
    }

    private static void drawBarValue(Graphics2D g, String label, int x, int y, int barW, int top) {
        g.setColor(TEXT);
        g.setFont(new Font("SansSerif", Font.PLAIN, 10));
        int w = g.getFontMetrics().stringWidth(label);
        g.drawString(label, x + (barW - w) / 2, Math.max(top + 12, y - 4));
    }

    private record LegendItem(String label, Color color) {}

    private static void drawLegend(Graphics2D g, List<LegendItem> items, int startX, int y, int maxWidth) {
        g.setFont(new Font("SansSerif", Font.PLAIN, 12));
        FontMetrics fm = g.getFontMetrics();
        int x = startX;
        for (LegendItem item : items) {
            int itemW = 20 + fm.stringWidth(item.label()) + 18;
            if (x + itemW > startX + maxWidth) {
                x = startX;
                y += 22;
            }
            g.setColor(item.color());
            g.fillRect(x, y - 11, 14, 14);
            g.setColor(TEXT);
            g.drawString(item.label(), x + 20, y);
            x += itemW;
        }
    }

    private static BenchmarkSuite.IndexRow findRow(
            List<BenchmarkSuite.IndexRow> rows, int scale, String indexName) {
        for (BenchmarkSuite.IndexRow r : rows) {
            if (r.scale() == scale && r.indexName().equals(indexName)) {
                return r;
            }
        }
        return null;
    }

    private static String formatScale(int scale) {
        if (scale >= 1_000_000) return (scale / 1_000_000) + "M";
        if (scale >= 1_000) return (scale / 1_000) + "k";
        return String.valueOf(scale);
    }

    private static String formatNumber(double v) {
        if (v >= 1000) return String.format(Locale.ROOT, "%.0f", v);
        if (v >= 10) return String.format(Locale.ROOT, "%.1f", v);
        return String.format(Locale.ROOT, "%.2f", v);
    }

    public static List<BenchmarkSuite.IndexRow> readCsv(Path csvPath) throws IOException {
        List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);
        List<BenchmarkSuite.IndexRow> rows = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.isEmpty()) continue;
            String[] c = line.split(",");
            rows.add(new BenchmarkSuite.IndexRow(
                    Integer.parseInt(c[0]), c[1],
                    Double.parseDouble(c[2]), Double.parseDouble(c[3]), Double.parseDouble(c[4]),
                    Double.parseDouble(c[5]), Double.parseDouble(c[6]), Double.parseDouble(c[7]), Double.parseDouble(c[8]),
                    Double.parseDouble(c[9]), Double.parseDouble(c[10]), Double.parseDouble(c[11]),
                    Double.parseDouble(c[12]), Double.parseDouble(c[13]), Double.parseDouble(c[14]), Double.parseDouble(c[15]),
                    Double.parseDouble(c[16]), Double.parseDouble(c[17]),
                    Long.parseLong(c[18]), Double.parseDouble(c[19]),
                    Long.parseLong(c[20]), Long.parseLong(c[21])
            ));
        }
        return rows;
    }

    public static void main(String[] args) throws IOException {
        Path csv = args.length > 0 ? Path.of(args[0]) : Path.of("evidence", "p1", "benchmark", "benchmark_results.csv");
        Path out = args.length > 1 ? Path.of(args[1]) : Path.of("evidence", "p1", "charts");
        generateAll(csv, out);
        System.out.println("Generated 7 PNG charts in: " + out.toAbsolutePath());
    }
}
