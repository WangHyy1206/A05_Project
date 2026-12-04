package kvdb.gui;

import kvdb.core.LogStore;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;

/**
 * Giao diện Swing chính cho Persistent Mini Key-Value Database.
 * Tích hợp hoàn toàn với {@link KvdbController} và thực thi mọi I/O nền qua {@link SwingWorker}
 * để giữ Event Dispatch Thread luôn mượt.
 */
public final class MainWindow extends JFrame {

    private final KvdbController controller;
    private boolean dialogsEnabled = true;

    private final JTextField keyField = new JTextField(22);
    private final JTextField valueField = new JTextField(22);
    private final JTextField rangeHighField = new JTextField(22);
    private final JComboBox<KvdbController.IndexType> indexCombo =
            new JComboBox<>(KvdbController.IndexType.values());

    private final JButton putButton = new JButton("PUT / Update");
    private final JButton getButton = new JButton("GET");
    private final JButton deleteButton = new JButton("DELETE");
    private final JButton rangeButton = new JButton("RANGE");
    private final JButton reopenButton = new JButton("REOPEN");
    private final JButton compactButton = new JButton("COMPACT");
    private final JButton demoButton = new JButton("Load Demo");
    private final List<JButton> actionButtons = new ArrayList<>();

    private final JLabel activeIndexVal = metricValue("B+ Tree");
    private final JLabel liveKeysVal = metricValue("0");
    private final JLabel logRecordsVal = metricValue("0");
    private final JLabel logSizeVal = metricValue("8 B");
    private final JLabel opCountsVal = metricValue("P:0 G:0 D:0 R:0");
    private final JLabel diskIoVal = metricValue("R:0 / W:0");
    private final JLabel latencyVal = metricValue("0.000 ms");
    private final JLabel compactionVal = metricValue("Not run");

    private final DefaultTableModel inventoryModel = new DefaultTableModel(
            new Object[]{"Key", "Value", "Offset", "Length (B)"}, 0) {
        @Override
        public boolean isCellEditable(int row, int col) {
            return false;
        }
    };
    private final JTable inventoryTable = new JTable(inventoryModel);

    private final DefaultTableModel historyModel = new DefaultTableModel(
            new Object[]{"#", "Operation", "Key / Range", "Result", "Time (ms)"}, 0) {
        @Override
        public boolean isCellEditable(int row, int col) {
            return false;
        }
    };
    private final JTable historyTable = new JTable(historyModel);

    private final JTextArea output = new JTextArea(7, 56);
    private final JLabel status = new JLabel("Ready");

    private boolean suppressIndexEvent;
    private volatile boolean busy;

    public MainWindow(Path logPath) throws IOException {
        super("Persistent Mini Key-Value Database (A05)");
        this.controller = new KvdbController(logPath);
        buildWindow(logPath);
        refreshDashboardSync();
    }

    private void buildWindow(Path logPath) {
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setLayout(new BorderLayout(8, 8));

        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 10, 8, 10));

        JPanel topSection = new JPanel(new BorderLayout(8, 8));
        topSection.add(buildControlAndInputs(logPath), BorderLayout.NORTH);
        topSection.add(buildDashboard(), BorderLayout.CENTER);
        root.add(topSection, BorderLayout.NORTH);

        root.add(buildCenterWorkspace(), BorderLayout.CENTER);

        status.setName("statusLabel");
        status.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(210, 214, 220)),
                BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        add(root, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                closeStore();
            }
        });

        setPreferredSize(new Dimension(1120, 740));
        setMinimumSize(new Dimension(920, 620));
        pack();
        setLocationByPlatform(true);
    }

    private JPanel buildControlAndInputs(Path logPath) {
        JPanel container = new JPanel(new BorderLayout(8, 8));
        container.setBorder(BorderFactory.createTitledBorder("Database Control & Operations — " + logPath.toAbsolutePath()));

        JPanel fields = new JPanel(new GridBagLayout());
        keyField.setName("keyField");
        valueField.setName("valueField");
        rangeHighField.setName("rangeHighField");
        indexCombo.setName("indexCombo");

        addField(fields, 0, 0, "Key / Range Low:", keyField);
        addField(fields, 0, 2, "Value:", valueField);
        addField(fields, 1, 0, "Range High:", rangeHighField);

        GridBagConstraints idxLabel = new GridBagConstraints();
        idxLabel.gridx = 2;
        idxLabel.gridy = 1;
        idxLabel.anchor = GridBagConstraints.LINE_START;
        idxLabel.insets = new Insets(3, 12, 3, 8);
        fields.add(new JLabel("Active Index:"), idxLabel);

        GridBagConstraints idxBox = new GridBagConstraints();
        idxBox.gridx = 3;
        idxBox.gridy = 1;
        idxBox.weightx = 1;
        idxBox.fill = GridBagConstraints.HORIZONTAL;
        idxBox.insets = new Insets(3, 0, 3, 5);
        fields.add(indexCombo, idxBox);

        indexCombo.addActionListener(e -> {
            if (!suppressIndexEvent) {
                KvdbController.IndexType selected = (KvdbController.IndexType) indexCombo.getSelectedItem();
                if (selected != null) {
                    runAsync("Switching index to " + selected + "...", () -> controller.switchIndex(selected));
                }
            }
        });

        container.add(fields, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 4));
        registerButton(actions, putButton, "putButton", () ->
                runAsync("Running PUT...", () -> controller.put(keyField.getText(), valueField.getText())));
        registerButton(actions, getButton, "getButton", () ->
                runAsync("Running GET...", () -> controller.get(keyField.getText())));
        registerButton(actions, deleteButton, "deleteButton", () ->
                runAsync("Running DELETE...", () -> controller.delete(keyField.getText())));
        registerButton(actions, rangeButton, "rangeButton", () ->
                runAsync("Running RANGE...", () -> controller.range(keyField.getText(), rangeHighField.getText())));
        registerButton(actions, reopenButton, "reopenButton", () ->
                runAsync("Reopening database...", controller::reopen));
        registerButton(actions, compactButton, "compactButton", () ->
                runAsync("Compacting log...", controller::compact));
        registerButton(actions, demoButton, "demoButton", () ->
                runAsync("Loading catalog demo...", controller::loadDemoScenario));

        container.add(actions, BorderLayout.SOUTH);
        return container;
    }

    private JPanel buildDashboard() {
        JPanel dashboard = new JPanel(new GridLayout(2, 4, 8, 6));
        dashboard.setBorder(BorderFactory.createTitledBorder("Statistics Dashboard (Live)"));
        dashboard.add(metricCard("Active Index", activeIndexVal));
        dashboard.add(metricCard("Live Keys", liveKeysVal));
        dashboard.add(metricCard("Log Records (N)", logRecordsVal));
        dashboard.add(metricCard("Log Size (Disk)", logSizeVal));
        dashboard.add(metricCard("Ops (P / G / D / R)", opCountsVal));
        dashboard.add(metricCard("Disk I/O (Reads / Writes)", diskIoVal));
        dashboard.add(metricCard("Last Op Latency", latencyVal));
        dashboard.add(metricCard("Compaction Status", compactionVal));
        return dashboard;
    }

    private JSplitPane buildCenterWorkspace() {
        inventoryTable.setName("inventoryTable");
        inventoryTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        inventoryTable.setAutoCreateRowSorter(true);
        inventoryTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                int viewRow = inventoryTable.getSelectedRow();
                if (viewRow >= 0) {
                    int modelRow = inventoryTable.convertRowIndexToModel(viewRow);
                    keyField.setText(String.valueOf(inventoryModel.getValueAt(modelRow, 0)));
                    valueField.setText(String.valueOf(inventoryModel.getValueAt(modelRow, 1)));
                }
            }
        });
        JScrollPane invScroll = new JScrollPane(inventoryTable);
        invScroll.setBorder(BorderFactory.createTitledBorder("Live Inventory (Click row to edit/delete)"));

        output.setName("outputArea");
        output.setEditable(false);
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        output.setLineWrap(true);
        output.setWrapStyleWord(true);
        JScrollPane outScroll = new JScrollPane(output);
        outScroll.setBorder(BorderFactory.createTitledBorder("Operation Result & Query Stats"));

        historyTable.setName("historyTable");
        JScrollPane histScroll = new JScrollPane(historyTable);
        histScroll.setBorder(BorderFactory.createTitledBorder("Operation History"));

        JSplitPane rightSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, outScroll, histScroll);
        rightSplit.setResizeWeight(0.48);

        JSplitPane mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, invScroll, rightSplit);
        mainSplit.setResizeWeight(0.42);
        return mainSplit;
    }

    private static JPanel metricCard(String title, JLabel valueLabel) {
        JPanel card = new JPanel(new BorderLayout(2, 2));
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(210, 215, 222)),
                BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        card.setBackground(new Color(248, 250, 252));
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(titleLabel.getFont().deriveFont(Font.PLAIN, 11f));
        titleLabel.setForeground(new Color(90, 100, 115));
        card.add(titleLabel, BorderLayout.NORTH);
        card.add(valueLabel, BorderLayout.CENTER);
        return card;
    }

    private static JLabel metricValue(String initial) {
        JLabel label = new JLabel(initial);
        label.setFont(label.getFont().deriveFont(Font.BOLD, 13f));
        label.setForeground(new Color(22, 33, 52));
        return label;
    }

    private static void addField(JPanel panel, int row, int startCol, String label, JTextField field) {
        GridBagConstraints lc = new GridBagConstraints();
        lc.gridx = startCol;
        lc.gridy = row;
        lc.anchor = GridBagConstraints.LINE_START;
        lc.insets = new Insets(3, startCol == 0 ? 5 : 12, 3, 8);
        panel.add(new JLabel(label), lc);

        GridBagConstraints fc = new GridBagConstraints();
        fc.gridx = startCol + 1;
        fc.gridy = row;
        fc.weightx = 1;
        fc.fill = GridBagConstraints.HORIZONTAL;
        fc.insets = new Insets(3, 0, 3, 5);
        panel.add(field, fc);
    }

    private void registerButton(JPanel panel, JButton button, String name, Runnable handler) {
        button.setName(name);
        button.addActionListener(e -> handler.run());
        actionButtons.add(button);
        panel.add(button);
    }

    private void runAsync(String busyMessage, Callable<KvdbController.ActionOutcome> task) {
        setBusy(true, busyMessage);
        new SwingWorker<KvdbController.ActionOutcome, Void>() {
            @Override
            protected KvdbController.ActionOutcome doInBackground() throws Exception {
                return task.call();
            }

            @Override
            protected void done() {
                try {
                    KvdbController.ActionOutcome outcome = get();
                    applySnapshot(outcome.snapshot());
                    appendOutput(outcome.outputText());
                    if (outcome.invalidRange()) {
                        setStatusError("INVALID_RANGE: low > high");
                        if (dialogsEnabled) {
                            JOptionPane.showMessageDialog(MainWindow.this,
                                    outcome.warningMessage(),
                                    "Invalid Range", JOptionPane.WARNING_MESSAGE);
                        }
                    } else {
                        setStatusReady("Ready");
                    }
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    setStatusError("Error: " + cause.getMessage());
                    appendOutput("ERROR: " + cause.getMessage());
                    // Đồng bộ lại combobox nếu chuyển index thất bại
                    try {
                        applySnapshot(controller.snapshot());
                    } catch (IOException ignored) {
                    }
                } finally {
                    setBusy(false, null);
                }
            }
        }.execute();
    }

    private void refreshDashboardSync() throws IOException {
        applySnapshot(controller.snapshot());
    }

    private void applySnapshot(KvdbController.DashboardSnapshot snap) {
        suppressIndexEvent = true;
        try {
            indexCombo.setSelectedItem(snap.indexType());
        } finally {
            suppressIndexEvent = false;
        }

        activeIndexVal.setText(snap.indexType().toString());
        liveKeysVal.setText(String.format(Locale.ROOT, "%,d", snap.liveKeys()));
        logRecordsVal.setText(String.format(Locale.ROOT, "%,d", snap.totalLogRecords()));
        logSizeVal.setText(formatBytes(snap.logSizeBytes()));
        opCountsVal.setText(String.format(Locale.ROOT, "P:%d G:%d D:%d R:%d",
                snap.putCount(), snap.getCount(), snap.deleteCount(), snap.rangeCount()));
        diskIoVal.setText(String.format(Locale.ROOT, "R:%d / W:%d",
                snap.diskReads(), snap.diskWrites()));
        latencyVal.setText(String.format(Locale.ROOT, "%.3f ms", snap.lastOpMs()));
        compactionVal.setText(snap.compactionStatus());

        inventoryModel.setRowCount(0);
        for (LogStore.InventoryRow row : snap.inventory()) {
            inventoryModel.addRow(new Object[]{row.key(), row.value(), row.offset(), row.length()});
        }

        historyModel.setRowCount(0);
        for (KvdbController.HistoryEntry h : snap.history()) {
            historyModel.addRow(new Object[]{
                    h.seq(), h.operation(), h.keyOrRange(), h.result(),
                    String.format(Locale.ROOT, "%.3f", h.elapsedMs())
            });
        }
    }

    private void setBusy(boolean isBusy, String message) {
        this.busy = isBusy;
        for (JButton btn : actionButtons) {
            btn.setEnabled(!isBusy);
        }
        indexCombo.setEnabled(!isBusy);
        setCursor(Cursor.getPredefinedCursor(isBusy ? Cursor.WAIT_CURSOR : Cursor.DEFAULT_CURSOR));
        if (isBusy && message != null) {
            status.setForeground(new Color(30, 64, 175));
            status.setText(message);
        }
    }

    private void setStatusReady(String text) {
        status.setForeground(new Color(22, 101, 52));
        status.setText(text);
    }

    private void setStatusError(String text) {
        status.setForeground(new Color(185, 28, 28));
        status.setText(text);
    }

    private void appendOutput(String text) {
        output.append(text + System.lineSeparator() + System.lineSeparator());
        output.setCaretPosition(output.getDocument().getLength());
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.2f KB (%d B)", bytes / 1024.0, bytes);
        }
        return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    private void closeStore() {
        try {
            controller.close();
            dispose();
        } catch (IOException e) {
            if (dialogsEnabled) {
                JOptionPane.showMessageDialog(this, e.getMessage(),
                        "Could not close database", JOptionPane.ERROR_MESSAGE);
            }
            dispose();
        }
    }

    // ---- Package-private hooks cho kiểm thử GUI & chụp màn hình ----

    void setDialogsEnabled(boolean enabled) {
        this.dialogsEnabled = enabled;
    }

    boolean isBusy() {
        return busy;
    }

    JTextField keyField() { return keyField; }
    JTextField valueField() { return valueField; }
    JTextField rangeHighField() { return rangeHighField; }
    JComboBox<KvdbController.IndexType> indexCombo() { return indexCombo; }
    JButton putButton() { return putButton; }
    JButton getButton() { return getButton; }
    JButton deleteButton() { return deleteButton; }
    JButton rangeButton() { return rangeButton; }
    JButton reopenButton() { return reopenButton; }
    JButton compactButton() { return compactButton; }
    JButton demoButton() { return demoButton; }
    JTable inventoryTable() { return inventoryTable; }
    JTable historyTable() { return historyTable; }
    JTextArea outputArea() { return output; }
    JLabel statusLabel() { return status; }
    JLabel liveKeysLabel() { return liveKeysVal; }
    JLabel activeIndexLabel() { return activeIndexVal; }
    JLabel compactionLabel() { return compactionVal; }
    JLabel logSizeLabel() { return logSizeVal; }
    KvdbController controller() { return controller; }

    public static void main(String[] args) {
        if (args.length > 1) {
            throw new IllegalArgumentException("Usage: java -jar mini-kvdb.jar [log-file]");
        }
        Path logPath = args.length == 1 ? Path.of(args[0]) : Path.of("data", "data.log");
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
            }
            try {
                new MainWindow(logPath).setVisible(true);
            } catch (IOException e) {
                JOptionPane.showMessageDialog(null, e.getMessage(),
                        "Could not open database", JOptionPane.ERROR_MESSAGE);
            }
        });
    }
}
