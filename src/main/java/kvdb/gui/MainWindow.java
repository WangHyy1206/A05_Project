package kvdb.gui;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Path;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import kvdb.core.BPlusTreeIndex;
import kvdb.core.LogStore;
import kvdb.core.Stats;

public final class MainWindow extends JFrame {

    private final LogStore store;
    private final JTextField keyField = new JTextField(28);
    private final JTextField valueField = new JTextField(28);
    private final JTextField rangeHighField = new JTextField(28);
    private final JTextArea output = new JTextArea(18, 68);
    private final JLabel status = new JLabel("Ready");

    public MainWindow(Path logPath) throws IOException {
        super("Mini Key-Value Database");
        store = new LogStore(logPath, BPlusTreeIndex::new);
        buildWindow(logPath);
        if (store.lastTruncatedBytes() > 0) {
            showResult("Startup recovery truncated " + store.lastTruncatedBytes() + " corrupt tail bytes");
        }
    }

    private void buildWindow(Path logPath) {
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setLayout(new BorderLayout(8, 8));

        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        content.add(buildInputs(logPath), BorderLayout.NORTH);

        output.setEditable(false);
        output.setLineWrap(true);
        output.setWrapStyleWord(true);
        JScrollPane outputScroll = new JScrollPane(output);
        outputScroll.setBorder(BorderFactory.createTitledBorder("Results"));
        content.add(outputScroll, BorderLayout.CENTER);

        status.setBorder(BorderFactory.createEmptyBorder(4, 10, 8, 10));
        add(content, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                closeStore();
            }
        });

        setMinimumSize(getPreferredSize());
        pack();
        setLocationByPlatform(true);
    }

    private JPanel buildInputs(Path logPath) {
        JPanel panel = new JPanel(new BorderLayout(6, 8));
        panel.setBorder(BorderFactory.createTitledBorder("Database: " + logPath.toAbsolutePath()));

        JPanel fields = new JPanel(new GridBagLayout());
        addField(fields, 0, "Key / range low", keyField);
        addField(fields, 1, "Value", valueField);
        addField(fields, 2, "Range high", rangeHighField);
        panel.add(fields, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        addAction(actions, "PUT / Update", "putButton", this::put);
        addAction(actions, "GET", "getButton", this::get);
        addAction(actions, "DELETE", "deleteButton", this::delete);
        addAction(actions, "RANGE", "rangeButton", this::range);
        addAction(actions, "REOPEN", "reopenButton", this::reopen);
        addAction(actions, "COMPACT", "compactButton", this::compact);
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private static void addField(JPanel panel, int row, String label, JTextField field) {
        GridBagConstraints labelConstraints = new GridBagConstraints();
        labelConstraints.gridx = 0;
        labelConstraints.gridy = row;
        labelConstraints.anchor = GridBagConstraints.LINE_START;
        labelConstraints.insets = new Insets(3, 5, 3, 10);
        panel.add(new JLabel(label), labelConstraints);

        GridBagConstraints fieldConstraints = new GridBagConstraints();
        fieldConstraints.gridx = 1;
        fieldConstraints.gridy = row;
        fieldConstraints.weightx = 1;
        fieldConstraints.fill = GridBagConstraints.HORIZONTAL;
        fieldConstraints.insets = new Insets(3, 0, 3, 5);
        panel.add(field, fieldConstraints);
    }

    private void addAction(JPanel panel, String label, String name, StoreAction action) {
        JButton button = new JButton(label);
        button.setName(name);
        button.addActionListener(event -> execute(action));
        panel.add(button);
    }

    private void put() throws IOException {
        String key = keyField.getText();
        String value = valueField.getText();
        store.put(key, value);
        showResult("PUT " + key + " = " + value + " (stored)");
    }

    private void get() throws IOException {
        String key = keyField.getText();
        LogStore.GetResult result = store.get(key);
        if (result.found()) {
            showResult("GET " + key + " = " + result.value() + System.lineSeparator()
                    + formatStats(result.stats()));
        } else {
            showResult("GET " + key + " -> NOT_FOUND");
        }
    }

    private void delete() throws IOException {
        String key = keyField.getText();
        boolean deleted = store.delete(key);
        showResult("DELETE " + key + (deleted ? " -> DELETED" : " -> NOT_FOUND"));
    }

    private void range() throws IOException {
        String low = keyField.getText();
        String high = rangeHighField.getText();
        LogStore.RangeResult result = store.range(low, high);
        if (result.invalidRange()) {
            showResult("RANGE " + low + ".." + high + " -> INVALID_RANGE");
            JOptionPane.showMessageDialog(this,
                    "The lower key must not sort after the upper key.",
                    "Invalid range", JOptionPane.WARNING_MESSAGE);
            return;
        }

        StringBuilder text = new StringBuilder("RANGE [")
                .append(low).append(", ").append(high).append("]")
                .append(System.lineSeparator());
        for (LogStore.KeyValue item : result.items()) {
            text.append(item.key()).append(" = ").append(item.value())
                    .append(System.lineSeparator());
        }
        text.append(formatStats(result.stats()));
        showResult(text.toString());
    }

    private void reopen() throws IOException {
        LogStore.ReopenResult result = store.reopen();
        showResult("REOPEN: replayed " + result.replayedRecords() + " records, "
                + result.liveKeys() + " live keys, truncated "
                + result.truncatedBytes() + " bytes");
    }

    private void compact() throws IOException {
        store.compact();
        showResult("COMPACT: rewritten " + store.totalLogRecords()
                + " live records (" + store.fileSizeBytes() + " bytes)");
    }

    private static String formatStats(Stats stats) {
        return String.format("Index entries visited: %d; disk reads: %d; bytes read: %d; log records: %d",
                stats.indexEntriesVisited(), stats.diskReads(), stats.bytesRead(), stats.totalLogRecords());
    }

    private void execute(StoreAction action) {
        try {
            action.run();
        } catch (IOException | IllegalArgumentException e) {
            status.setText("Error: " + e.getMessage());
            output.append("ERROR: " + e.getMessage() + System.lineSeparator());
        }
    }

    private void showResult(String message) {
        output.append(message + System.lineSeparator() + System.lineSeparator());
        status.setText("Ready");
    }

    private void closeStore() {
        try {
            store.close();
            dispose();
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, e.getMessage(),
                    "Could not close database", JOptionPane.ERROR_MESSAGE);
        }
    }

    @FunctionalInterface
    private interface StoreAction {
        void run() throws IOException;
    }

    public static void main(String[] args) {
        if (args.length > 1) {
            throw new IllegalArgumentException("Usage: java -jar mini-kvdb.jar [log-file]");
        }
        Path logPath = args.length == 1 ? Path.of(args[0]) : Path.of("data", "data.log");
        SwingUtilities.invokeLater(() -> {
            try {
                new MainWindow(logPath).setVisible(true);
            } catch (IOException e) {
                JOptionPane.showMessageDialog(null, e.getMessage(),
                        "Could not open database", JOptionPane.ERROR_MESSAGE);
            }
        });
    }
}
