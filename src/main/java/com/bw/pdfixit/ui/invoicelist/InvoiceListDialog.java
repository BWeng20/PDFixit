package com.bw.pdfixit.ui.invoicelist;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Log;
import com.bw.pdfixit.Preferences;
import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceList;
import com.bw.pdfixit.invoice.InvoiceScan;
import com.bw.pdfixit.ui.LafStyle;
import com.bw.pdfixit.ui.RoundSvgButton;
import com.bw.pdfixit.ui.wizard.WizardHost;
import com.bw.pdfixit.ui.invoice.DateField;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumnModel;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Collator;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;

/**
 * The invoice overview: reads the e-invoices of a folder (see {@link InvoiceScan}) and shows them in a table that can
 * be sorted and filtered by date, seller and buyer. Below the table are the totals of the shown invoices, one row per
 * currency (see {@link InvoiceList}).<br>
 * The window is not modal: a double-click opens a PDF in the main window, and the list stays open beside it.
 */
final class InvoiceListDialog extends JDialog {

    private final WizardHost host;
    private final JTextField folder = new JTextField();
    private final JCheckBox subfolders = new JCheckBox(I18n.t("invoiceList.subfolders"));
    private final JButton scan = new JButton(I18n.t("invoiceList.scan"));
    private final DateField from = new DateField(I18n.getLocale());
    private final DateField to = new DateField(I18n.getLocale());
    private final JComboBox<String> seller = nameBox();
    private final JComboBox<String> buyer = nameBox();
    private final InvoiceTable table;
    private final TotalsModel totalsModel = new TotalsModel();
    /**
     * The files read so far, with their invoice data: null for a file without.
     */
    private final Map<Path, InvoiceEntry> readFiles = new LinkedHashMap<>();
    /**
     * The folder that was read, null before the first scan.
     */
    private Path dir;
    /**
     * When the list was last grouped while reading, see {@link Scan#process}.
     */
    private long shownAt;
    private final JLabel status = new JLabel(" ");
    private final JProgressBar progress = new JProgressBar(0, 100);
    private final RoundSvgButton copy = new RoundSvgButton("/svg/button-copy.svg",
            RoundSvgButton.NAVIGATION_SIZE_IN_FONT_HEIGHTS);

    private final NumberFormat amounts = InvoiceTable.amountFormat();

    /**
     * The running scan, null if none.
     */
    private Scan worker;
    /**
     * The number of files of the last scan, invoices or not.
     */
    private int fileCount;

    private InvoiceListDialog(WizardHost host) {
        super(host.window(), I18n.t("wizard.invoiceList.title"), ModalityType.MODELESS);
        this.host = host;
        table = new InvoiceTable(host, InvoiceTable.NUMBER, InvoiceTable.DATE, InvoiceTable.TYPE, InvoiceTable.SELLER,
                InvoiceTable.BUYER, InvoiceTable.NET, InvoiceTable.TAX, InvoiceTable.GROSS, InvoiceTable.CURRENCY,
                InvoiceTable.FILES, InvoiceTable.FILE, InvoiceTable.NOTE);

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        JPanel top = new JPanel(new BorderLayout(0, 8));
        top.add(createFolderRow(), BorderLayout.NORTH);
        top.add(createFilterRow(), BorderLayout.SOUTH);
        content.add(top, BorderLayout.NORTH);
        content.add(createTable(), BorderLayout.CENTER);
        content.add(createStatusRow(), BorderLayout.SOUTH);
        setContentPane(content);

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                stopScan();
            }
        });
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        updateStatus();
        setSize(1200, 680);
        setMinimumSize(new Dimension(760, 400));
    }

    /**
     * Opens the overview beside the main window.
     */
    static void show(WizardHost host) {
        InvoiceListDialog dialog = new InvoiceListDialog(host);
        Window owner = dialog.getOwner();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }

    // ---------------------------------------------------------------- parts of the window

    private JComponent createFolderRow() {
        Preferences prefs = Preferences.getInstance();
        String last = prefs.getString(Preferences.USER_PREF_INVOICE_LIST_DIR, null);
        folder.setText(last != null ? last : prefs.getString(Preferences.USER_PREF_LAST_PDF_DIR, ""));
        folder.addActionListener(e -> startScan());
        subfolders.setSelected(prefs.getBoolean(Preferences.USER_PREF_INVOICE_LIST_SUBFOLDERS, true));

        RoundSvgButton browse = new RoundSvgButton("/svg/button-browse.svg", RoundSvgButton.NAVIGATION_SIZE_IN_FONT_HEIGHTS);
        browse.setToolTipText(I18n.t("invoiceList.browse"));
        browse.getAccessibleContext().setAccessibleName(I18n.t("invoiceList.browse"));
        browse.addActionListener(e -> chooseFolder());

        scan.setToolTipText(I18n.t("invoiceList.scan.tip"));
        scan.addActionListener(e -> {
            if (worker != null)
                stopScan();
            else
                startScan();
        });

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.add(browse);
        right.add(subfolders);
        right.add(scan);
        JPanel row = new JPanel(new BorderLayout(8, 0));
        JLabel label = new JLabel(I18n.t("invoiceList.folder"));
        label.setLabelFor(folder);
        row.add(label, BorderLayout.WEST);
        row.add(folder, BorderLayout.CENTER);
        row.add(right, BorderLayout.EAST);
        return row;
    }

    private JComponent createFilterRow() {
        from.addChangeListener(this::applyFilter);
        to.addChangeListener(this::applyFilter);
        for (JComboBox<String> box : List.of(seller, buyer)) {
            editor(box).getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    applyFilter();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    applyFilter();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    applyFilter();
                }
            });
        }
        JButton reset = new JButton(I18n.t("invoiceList.reset"));
        reset.addActionListener(e -> {
            from.setDate(null);
            to.setDate(null);
            editor(seller).setText("");
            editor(buyer).setText("");
        });

        // The dates keep their size, the name boxes share the rest of the width.
        JPanel row = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.fill = GridBagConstraints.HORIZONTAL;
        row.add(label(I18n.t("invoiceList.from"), from, 0), gc);
        row.add(from, gc);
        row.add(label(I18n.t("invoiceList.to"), to, 12), gc);
        row.add(to, gc);
        row.add(label(I18n.t("invoiceList.seller"), seller, 20), gc);
        gc.weightx = 1;
        row.add(seller, gc);
        gc.weightx = 0;
        row.add(label(I18n.t("invoiceList.buyer"), buyer, 16), gc);
        gc.weightx = 1;
        row.add(buyer, gc);
        gc.weightx = 0;
        gc.insets = new Insets(0, 16, 0, 0);
        row.add(reset, gc);
        return row;
    }

    private static JLabel label(String text, JComponent target, int space) {
        JLabel label = new JLabel(text);
        label.setLabelFor(target);
        label.setBorder(BorderFactory.createEmptyBorder(0, space, 0, 6));
        return label;
    }

    private static JComboBox<String> nameBox() {
        JComboBox<String> box = new JComboBox<>();
        box.setEditable(true);
        // The width the box starts with: the window makes it wider, long names are cut in the closed box.
        box.setPrototypeDisplayValue("Mmmmmmmmmmmm");
        return box;
    }

    private static JTextComponent editor(JComboBox<String> box) {
        return (JTextComponent) box.getEditor().getEditorComponent();
    }

    /**
     * The table and, below it, the totals. The totals are a second table with the same columns: its columns have the
     * same widths, also when the user changes them, and move with the columns of the list.
     */
    private JComponent createTable() {
        table.setSort(InvoiceTable.DATE, true);
        table.setToolTipText(I18n.t("invoiceList.open.tip"));
        TableColumnModel columns = table.getColumnModel();

        JScrollPane scroll = new JScrollPane(table, ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

        JTable totals = new JTable(totalsModel, columns) {
            /**
             * The list sets the widths of the shared columns. Both tables have the same width, see the border below.
             */
            @Override
            public void doLayout() {
            }
        };
        totals.setFocusable(false);
        totals.setRowSelectionAllowed(false);
        totals.setRowHeight(table.getRowHeight());
        totals.setShowGrid(false);
        TotalCell totalCell = new TotalCell();
        totals.setDefaultRenderer(Object.class, totalCell);
        totals.setDefaultRenderer(String.class, totalCell);
        totals.setDefaultRenderer(BigDecimal.class, totalCell);

        // The totals start where the list starts and end where it ends, left of its scroll bar.
        int scrollBar = scroll.getVerticalScrollBar().getPreferredSize().width;
        JPanel footer = new JPanel(new BorderLayout());
        footer.setBorder(BorderFactory.createCompoundBorder(
                LafStyle.matteBorder(1, 0, 0, 0, "Component.borderColor"),
                BorderFactory.createEmptyBorder(0, 0, 0, scrollBar)));
        footer.add(totals, BorderLayout.CENTER);

        JPanel box = new JPanel(new BorderLayout());
        box.setBorder(scroll.getBorder());
        scroll.setBorder(BorderFactory.createEmptyBorder());
        box.add(scroll, BorderLayout.CENTER);
        box.add(footer, BorderLayout.SOUTH);
        return box;
    }

    private JComponent createStatusRow() {
        progress.setVisible(false);
        progress.setPreferredSize(new Dimension(160, progress.getPreferredSize().height));
        copy.setToolTipText(I18n.t("invoiceList.copy"));
        copy.getAccessibleContext().setAccessibleName(I18n.t("invoiceList.copy"));
        copy.addActionListener(e -> copyTable());
        JButton close = new JButton(I18n.t("common.close"));
        close.addActionListener(e -> dispose());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.add(status);
        left.add(Box.createHorizontalStrut(12));
        left.add(progress);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0));
        right.add(copy);
        right.add(close);
        JPanel row = new JPanel(new BorderLayout());
        row.add(left, BorderLayout.CENTER);
        row.add(right, BorderLayout.EAST);
        return row;
    }

    // ---------------------------------------------------------------- reading the folder

    private void chooseFolder() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(I18n.t("invoiceList.chooseFolder"));
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        File current = new File(folder.getText().trim());
        if (current.isDirectory())
            chooser.setCurrentDirectory(current);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            folder.setText(chooser.getSelectedFile().getAbsolutePath());
            startScan();
        }
    }

    private void startScan() {
        stopScan();
        Path dir;
        try {
            dir = Path.of(folder.getText().trim()).toAbsolutePath();
        } catch (Exception e) {
            dir = null;
        }
        if (dir == null || folder.getText().isBlank() || !Files.isDirectory(dir)) {
            JOptionPane.showMessageDialog(this, I18n.t("invoiceList.noFolder", folder.getText().trim()),
                    I18n.t("wizard.invoiceList.title"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        Preferences prefs = Preferences.getInstance();
        prefs.set(Preferences.USER_PREF_INVOICE_LIST_DIR, dir.toString());
        prefs.set(Preferences.USER_PREF_INVOICE_LIST_SUBFOLDERS, subfolders.isSelected());

        this.dir = dir;
        readFiles.clear();
        table.setFolder(dir);
        table.setInvoices(List.of());
        fileCount = 0;
        worker = new Scan(dir, subfolders.isSelected());
        scan.setText(I18n.t("common.cancel"));
        progress.setValue(0);
        progress.setVisible(true);
        status.setText(I18n.t("invoiceList.reading"));
        worker.execute();
    }

    private void stopScan() {
        if (worker != null) {
            worker.cancel(false);
            fileCount = worker.read;
            scanEnded();
        }
    }

    private void scanEnded() {
        worker = null;
        table.setInvoices(InvoiceFiles.group(dir, readFiles, false));
        scan.setText(I18n.t("invoiceList.scan"));
        progress.setVisible(false);
        fillNames();
        updateStatus();
    }

    /**
     * A file and its invoice data, null if it has none.
     */
    private record Read(Path file, InvoiceEntry entry) {
    }

    /**
     * Reads the files in the background and adds the invoices to the list as they come.
     */
    private final class Scan extends SwingWorker<Integer, Read> {
        private final Path dir;
        private final boolean withSubfolders;
        /**
         * The number of files read so far.
         */
        private volatile int read;

        Scan(Path dir, boolean withSubfolders) {
            this.dir = dir;
            this.withSubfolders = withSubfolders;
            addPropertyChangeListener(e -> {
                if ("progress".equals(e.getPropertyName()) && worker == this)
                    progress.setValue((Integer) e.getNewValue());
            });
        }

        @Override
        protected Integer doInBackground() throws Exception {
            List<Path> files = InvoiceScan.files(dir, withSubfolders);
            for (Path file : files) {
                if (isCancelled())
                    break;
                publish(new Read(file, InvoiceScan.read(file)));
                setProgress(++read * 100 / files.size());
            }
            return files.size();
        }

        /**
         * Groups the files read so far again: a file read now can belong to an invoice shown before. At most four times
         * a second, the end of the scan shows all.
         */
        @Override
        protected void process(List<Read> files) {
            if (worker != this)
                return;
            for (Read r : files)
                readFiles.put(r.file(), r.entry());
            if (System.nanoTime() - shownAt > 250_000_000L) {
                table.setInvoices(InvoiceFiles.group(dir, readFiles, false));
                shownAt = System.nanoTime();
                updateStatus();
            }
        }

        @Override
        protected void done() {
            if (worker != this)
                return;
            try {
                fileCount = get();
            } catch (CancellationException e) {
                // stopped by the user, see stopScan
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException e) {
                Log.exception(e);
                JOptionPane.showMessageDialog(InvoiceListDialog.this,
                        I18n.t("invoiceList.failed", String.valueOf(e.getCause().getMessage())),
                        I18n.t("wizard.invoiceList.title"), JOptionPane.ERROR_MESSAGE);
            }
            scanEnded();
        }
    }

    // ---------------------------------------------------------------- filter, totals, status

    /**
     * Offers the sellers and buyers of the list in the boxes. The typed text stays.
     */
    private void fillNames() {
        Collator collator = Collator.getInstance(I18n.getLocale());
        Set<String> sellers = new TreeSet<>(collator);
        Set<String> buyers = new TreeSet<>(collator);
        for (InvoiceFiles i : table.invoices()) {
            InvoiceEntry e = i.data();
            if (e.seller() != null)
                sellers.add(e.seller());
            if (e.buyer() != null)
                buyers.add(e.buyer());
        }
        fillNames(seller, sellers);
        fillNames(buyer, buyers);
    }

    private static void fillNames(JComboBox<String> box, Set<String> names) {
        String text = editor(box).getText();
        DefaultComboBoxModel<String> items = new DefaultComboBoxModel<>();
        items.addElement("");
        items.addAll(names);
        box.setModel(items);
        editor(box).setText(text);
    }

    private void applyFilter() {
        InvoiceList.Filter filter = new InvoiceList.Filter(from.getDate(), to.getDate(), editor(seller).getText(),
                editor(buyer).getText());
        table.setFilter(filter);
        updateStatus();
    }

    /**
     * Updates the totals of the shown invoices and the line below the table.
     */
    private void updateStatus() {
        List<InvoiceFiles> shown = table.shown();
        totalsModel.setTotals(InvoiceList.totals(shown));
        copy.setEnabled(!shown.isEmpty());
        if (worker != null)
            return;
        List<InvoiceFiles> all = table.invoices();
        long unreadable = all.stream().filter(i -> !i.data().isReadable()).count();
        int invoices = all.size() - (int) unreadable;
        status.setText(dir == null ? I18n.t("invoiceList.start")
                : I18n.t("invoiceList.status", fileCount, invoices, unreadable, shown.size()));
    }

    // ---------------------------------------------------------------- clipboard

    /**
     * Copies the shown invoices (not their files), in the order and with the columns of the table, and below them the
     * totals to the
     * clipboard: text with a tab between the cells, for a spreadsheet. Amounts and dates are in the format of the system
     * (not of the language of the program), amounts without thousands separator, so that the spreadsheet reads them as
     * numbers and dates.
     */
    private void copyTable() {
        Locale system = I18n.getSystemFormatLocale();
        NumberFormat numbers = NumberFormat.getNumberInstance(system);
        numbers.setGroupingUsed(false);
        numbers.setMinimumFractionDigits(2);
        numbers.setMaximumFractionDigits(4);
        DateTimeFormatter systemDates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(system);

        StringBuilder text = new StringBuilder();
        int columns = table.getColumnCount();
        for (int c = 0; c < columns; ++c)
            cell(text, c, table.getColumnName(c));
        List<InvoiceFiles> shown = table.shown();
        for (InvoiceFiles invoice : shown)
            for (int c = 0; c < columns; ++c)
                cell(text, c, format(table.value(invoice, table.columnId(table.convertColumnIndexToModel(c))), numbers,
                        systemDates));
        text.append('\n');
        for (int row = 0; row < totalsModel.getRowCount(); ++row)
            for (int c = 0; c < columns; ++c)
                cell(text, c, format(totalsModel.getValueAt(row, table.convertColumnIndexToModel(c)), numbers, systemDates));
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text.toString()), null);
            status.setText(I18n.t("invoiceList.copied", shown.size()));
        } catch (Exception e) {
            Log.error("Can't copy to clipboard: %s", e.getMessage());
            status.setText(I18n.t("invoiceList.copyFailed"));
        }
    }

    /**
     * Appends a cell: a new line before the first column, a tab before the others. Tabs and line breaks in the value
     * become spaces.
     */
    private static void cell(StringBuilder text, int column, String value) {
        if (column == 0) {
            if (!text.isEmpty())
                text.append('\n');
        } else
            text.append('\t');
        if (value != null)
            text.append(value.replaceAll("[\t\r\n]+", " ").trim());
    }

    private static String format(Object value, NumberFormat numbers, DateTimeFormatter dates) {
        return value instanceof BigDecimal d ? numbers.format(d)
                : value instanceof LocalDate d ? dates.format(d) : value == null ? null : value.toString();
    }

    // ---------------------------------------------------------------- totals

    /**
     * The totals, one row per currency. Without invoices one row with the count 0.
     */
    private final class TotalsModel extends AbstractTableModel {
        private List<InvoiceList.Total> totals = List.of();

        void setTotals(List<InvoiceList.Total> totals) {
            this.totals = totals;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return Math.max(1, totals.size());
        }

        @Override
        public int getColumnCount() {
            return table.getModel().getColumnCount();
        }

        @Override
        public String getColumnName(int column) {
            return InvoiceTable.columnName(table.columnId(column));
        }

        @Override
        public Class<?> getColumnClass(int column) {
            int id = table.columnId(column);
            return id == InvoiceTable.DATE ? String.class : InvoiceTable.columnClass(id);
        }

        /**
         * "Total" in the date column, the count in the number column.
         */
        @Override
        public Object getValueAt(int row, int column) {
            int id = table.columnId(column);
            if (totals.isEmpty())
                return id == InvoiceTable.DATE ? I18n.t("invoiceList.total")
                        : id == InvoiceTable.NUMBER ? I18n.t("invoiceList.count", 0) : null;
            InvoiceList.Total t = totals.get(row);
            return switch (id) {
                case InvoiceTable.DATE -> row == 0 ? I18n.t("invoiceList.total") : null;
                case InvoiceTable.NUMBER -> I18n.t("invoiceList.count", t.count());
                case InvoiceTable.NET -> t.net();
                case InvoiceTable.TAX -> t.tax();
                case InvoiceTable.GROSS -> t.gross();
                case InvoiceTable.CURRENCY -> t.currency() != null ? t.currency() : I18n.t("invoiceList.noCurrency");
                default -> null;
            };
        }
    }

    /**
     * Cells of the totals: bold, amounts right-aligned in the format of the language.
     */
    private final class TotalCell extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            Object text = value instanceof BigDecimal d ? amounts.format(d) : value;
            super.getTableCellRendererComponent(t, text, false, false, row, column);
            setHorizontalAlignment(value instanceof BigDecimal ? RIGHT : LEFT);
            setFont(t.getFont().deriveFont(Font.BOLD));
            setForeground(t.getForeground());
            return this;
        }
    }
}
