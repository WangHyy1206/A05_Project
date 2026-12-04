package kvdb.gui;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử tích hợp GUI Swing ({@link MainWindow} + {@link KvdbController} + {@link kvdb.core.LogStore}).
 */
class MainWindowTest {

    @TempDir
    Path tempDir;

    @Test
    void fullGuiWorkflowPutGetDeleteRangeSwitchIndexReopenCompactAndValidation() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "Requires non-headless display");

        Path logPath = tempDir.resolve("gui-test.log");
        MainWindow[] holder = new MainWindow[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                MainWindow w = new MainWindow(logPath);
                w.setDialogsEnabled(false);
                w.setVisible(true);
                holder[0] = w;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        MainWindow window = holder[0];
        try {
            // 1. PUT a=7, b=3, a=9
            performPut(window, "a", "7");
            performPut(window, "b", "3");
            performPut(window, "a", "9");
            assertEquals("2", window.liveKeysLabel().getText());

            // 2. GET a -> 9
            SwingUtilities.invokeAndWait(() -> {
                window.keyField().setText("a");
                window.getButton().doClick();
            });
            waitIdle(window);
            assertTrue(window.outputArea().getText().contains("GET \"a\" = \"9\""));

            // 3. DELETE b -> DELETED
            SwingUtilities.invokeAndWait(() -> {
                window.keyField().setText("b");
                window.deleteButton().doClick();
            });
            waitIdle(window);
            assertEquals("1", window.liveKeysLabel().getText());
            assertTrue(window.outputArea().getText().contains("DELETE \"b\" -> DELETED"));

            // 4. RANGE [a, z] -> chỉ còn a=9
            SwingUtilities.invokeAndWait(() -> {
                window.keyField().setText("a");
                window.rangeHighField().setText("z");
                window.rangeButton().doClick();
            });
            waitIdle(window);
            assertTrue(window.outputArea().getText().contains("RANGE [a, z] -> 1 items"));

            // 5. Invalid range (low > high)
            SwingUtilities.invokeAndWait(() -> {
                window.keyField().setText("z");
                window.rangeHighField().setText("a");
                window.rangeButton().doClick();
            });
            waitIdle(window);
            assertTrue(window.statusLabel().getText().contains("INVALID_RANGE"));

            // 6. Invalid empty key input
            SwingUtilities.invokeAndWait(() -> {
                window.keyField().setText("");
                window.getButton().doClick();
            });
            waitIdle(window);
            assertTrue(window.statusLabel().getText().contains("Error:"));

            // 7. Chuyển đổi qua cả 3 loại index
            for (KvdbController.IndexType type : new KvdbController.IndexType[]{
                    KvdbController.IndexType.SKIP_LIST,
                    KvdbController.IndexType.TREE_MAP,
                    KvdbController.IndexType.BPLUS_TREE}) {
                SwingUtilities.invokeAndWait(() -> window.indexCombo().setSelectedItem(type));
                waitIdle(window);
                assertEquals(type.toString(), window.activeIndexLabel().getText());
                assertEquals("1", window.liveKeysLabel().getText());
            }

            // 8. REOPEN
            SwingUtilities.invokeAndWait(() -> window.reopenButton().doClick());
            waitIdle(window);
            assertTrue(window.outputArea().getText().contains("REOPEN (B+ Tree): replayed 4 records, 1 live keys"));

            // 9. COMPACT -> giảm log từ 4 records về 1 record
            SwingUtilities.invokeAndWait(() -> window.compactButton().doClick());
            waitIdle(window);
            assertTrue(window.compactionLabel().getText().contains("4->1 recs"));
            assertEquals(1, window.inventoryTable().getRowCount());
            assertTrue(window.historyTable().getRowCount() >= 8);
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    window.controller().close();
                } catch (Exception ignored) {
                }
                window.dispose();
            });
        }
    }

    @Test
    void captureGuiScreenshotsWhenRequested() throws Exception {
        String targetDir = System.getProperty("kvdb.captureScreenshots");
        Assumptions.assumeTrue(targetDir != null && !targetDir.isBlank(),
                "Set -Dkvdb.captureScreenshots=<dir> to capture GUI screenshots");
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "Requires non-headless display");

        Path outDir = Path.of(targetDir);
        Files.createDirectories(outDir);
        Path logPath = tempDir.resolve("demo-screenshots.log");
        MainWindow[] holder = new MainWindow[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                MainWindow w = new MainWindow(logPath);
                w.setDialogsEnabled(false);
                w.setVisible(true);
                holder[0] = w;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        MainWindow window = holder[0];
        try {
            // Screenshot 1: Demo scenario + PUT/GET trên B+ Tree
            SwingUtilities.invokeAndWait(() -> window.demoButton().doClick());
            waitIdle(window);
            performPut(window, "item:03", "Monitor:12");
            SwingUtilities.invokeAndWait(() -> {
                window.keyField().setText("item:02");
                window.getButton().doClick();
            });
            waitIdle(window);
            saveFramePng(window, outDir.resolve("01_gui_bplustree_demo.png"));

            // Screenshot 2: Chuyển sang Skip List + RANGE(item:02, item:10)
            SwingUtilities.invokeAndWait(() -> window.indexCombo().setSelectedItem(KvdbController.IndexType.SKIP_LIST));
            waitIdle(window);
            SwingUtilities.invokeAndWait(() -> {
                window.keyField().setText("item:02");
                window.rangeHighField().setText("item:10");
                window.rangeButton().doClick();
            });
            waitIdle(window);
            saveFramePng(window, outDir.resolve("02_gui_skiplist_range.png"));

            // Screenshot 3: REOPEN + COMPACT + TreeMap comparison
            SwingUtilities.invokeAndWait(() -> window.reopenButton().doClick());
            waitIdle(window);
            SwingUtilities.invokeAndWait(() -> window.compactButton().doClick());
            waitIdle(window);
            saveFramePng(window, outDir.resolve("03_gui_reopen_compact.png"));
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    window.controller().close();
                } catch (Exception ignored) {
                }
                window.dispose();
            });
        }
    }

    private static void saveFramePng(MainWindow window, Path outFile) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            window.validate();
            BufferedImage img = new BufferedImage(window.getWidth(), window.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            window.paintAll(g);
            g.dispose();
            try {
                ImageIO.write(img, "png", outFile.toFile());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    private static void performPut(MainWindow window, String key, String value) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            window.keyField().setText(key);
            window.valueField().setText(value);
            window.putButton().doClick();
        });
        waitIdle(window);
    }

    private static void waitIdle(MainWindow window) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            boolean[] done = new boolean[1];
            SwingUtilities.invokeAndWait(() -> done[0] = !window.isBusy());
            if (done[0]) {
                return;
            }
            Thread.sleep(15);
        }
        fail("Timed out waiting for SwingWorker operation to finish");
    }
}
