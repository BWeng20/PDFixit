package com.bw.pdfixit.ui.invoicelist;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Log;
import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceList;
import com.bw.pdfixit.invoice.InvoiceStatus;
import com.bw.pdfixit.ui.wizard.WizardHost;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dialog;
import java.awt.Frame;
import java.awt.Point;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.text.Collator;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Invoices in a table, see {@link InvoiceFiles}: one row per invoice, which can be expanded to show its files. Used by
 * the invoice overview and by the Invoice Manager; each chooses its columns.<br>
 * The table sorts and filters itself, so the files stay below their invoice. A double click opens a PDF with
 * {@link WizardHost#openFile}, other files in the program of the system; on an invoice its PDF.
 */
public final class InvoiceTable extends JTable {

    /**
     * The columns. {@link #STATUS}, {@link #OPEN} and {@link #REMINDER} need {@link #setStatuses}.
     */
    public static final int NUMBER = 0, DATE = 1, DUE = 2, TYPE = 3, SELLER = 4, BUYER = 5, CUSTOMER = 6, NET = 7,
            TAX = 8, GROSS = 9, CURRENCY = 10, FILES = 11, FILE = 12, NOTE = 13, STATUS = 14, OPEN = 15, REMINDER = 16;

    private static final String[] COLUMN_KEYS = {"number", "date", "due", "type", "seller", "buyer", "customerId", "net",
            "tax", "gross", "currency", "files", "file", "note", "status", "open", "reminder"};
    private static final int[] COLUMN_WIDTHS = {200, 90, 90, 150, 190, 190, 90, 90, 80, 90, 70, 100, 170, 170, 150, 90,
            150};

    /**
     * A line of the table: an invoice, or one of its files if file is not null.
     */
    private record Row(InvoiceFiles invoice, Path file) {
    }

    private final WizardHost host;
    private final int[] columns;
    private final List<InvoiceFiles> invoices = new ArrayList<>();
    private final List<InvoiceFiles> shown = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    /**
     * The files of the expanded invoices, so an invoice stays expanded when it is read again or gets another file.
     */
    private final Set<Path> expanded = new HashSet<>();
    private final Model model = new Model();
    private final Collator collator = Collator.getInstance(I18n.getLocale());
    private final NumberFormat amounts = amountFormat();
    private final DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(I18n.getLocale());
    private InvoiceList.Filter filter = InvoiceList.Filter.NONE;
    /**
     * The status of the invoices by the file of their data, for {@link #STATUS} and {@link #OPEN}.
     */
    private Map<Path, InvoiceStatus> statuses = Map.of();
    /**
     * Column names that differ from the usual ones, by column.
     */
    private final Map<Integer, String> names = new HashMap<>();
    private Path folder;
    private int sortColumn;
    private boolean ascending;
    private JPopupMenu popup;

    private final class Model extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return columns.length;
        }

        @Override
        public String getColumnName(int column) {
            String name = names.get(columns[column]);
            return name != null ? name : columnName(columns[column]);
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return columnClass(columns[column]);
        }

        @Override
        public Object getValueAt(int row, int column) {
            Row r = rows.get(row);
            if (r.file() == null)
                return value(r.invoice(), columns[column]);
            if (column == 0)
                return relativeName(r.invoice(), r.file());
            return columns[column] == TYPE ? fileKind(r.invoice(), r.file()) : null;
        }
    }

    /**
     * Only holds the sort order, for the arrow in the header: the table sorts the invoices, so the files stay below
     * their invoice. The rows of the view are those of the model.
     */
    private final class Sorter extends RowSorter<Model> {
        @Override
        public Model getModel() {
            return model;
        }

        @Override
        public void toggleSortOrder(int column) {
            ascending = column == sortColumn ? !ascending : columns[column] != DATE && columns[column] != DUE;
            sortColumn = column;
            showRows();
            fireSortOrderChanged();
        }

        @Override
        public int convertRowIndexToModel(int index) {
            return index;
        }

        @Override
        public int convertRowIndexToView(int index) {
            return index;
        }

        @Override
        public void setSortKeys(List<? extends SortKey> keys) {
            if (keys == null || keys.isEmpty())
                return;
            sortColumn = keys.get(0).getColumn();
            ascending = keys.get(0).getSortOrder() != SortOrder.DESCENDING;
            showRows();
            fireSortOrderChanged();
        }

        @Override
        public List<? extends SortKey> getSortKeys() {
            return List.of(new SortKey(sortColumn, ascending ? SortOrder.ASCENDING : SortOrder.DESCENDING));
        }

        @Override
        public int getViewRowCount() {
            return rows.size();
        }

        @Override
        public int getModelRowCount() {
            return rows.size();
        }

        @Override
        public void modelStructureChanged() {
        }

        @Override
        public void allRowsChanged() {
        }

        @Override
        public void rowsInserted(int firstRow, int endRow) {
        }

        @Override
        public void rowsDeleted(int firstRow, int endRow) {
        }

        @Override
        public void rowsUpdated(int firstRow, int endRow) {
        }

        @Override
        public void rowsUpdated(int firstRow, int endRow, int column) {
        }
    }

    /**
     * @param host    Opens the PDF files, see {@link WizardHost#openFile}.
     * @param columns The columns, e.g. {@link #NUMBER}. The first one shows the files of an expanded invoice.
     */
    public InvoiceTable(WizardHost host, int... columns) {
        this.host = host;
        this.columns = columns.clone();
        setModel(model);
        setRowSorter(new Sorter());
        setSort(DATE, false);
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        setFillsViewportHeight(true);
        Cell cell = new Cell();
        setDefaultRenderer(Object.class, cell);
        setDefaultRenderer(String.class, cell);
        setDefaultRenderer(LocalDate.class, cell);
        setDefaultRenderer(BigDecimal.class, cell);
        for (int c = 0; c < columns.length; ++c)
            getColumnModel().getColumn(c).setPreferredWidth(COLUMN_WIDTHS[columns[c]]);

        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                Row r = toggleAt(e);
                if (r != null)
                    setExpanded(r.invoice(), !isExpanded(r.invoice()));
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && toggleAt(e) == null)
                    openSelected();
            }
        });
        bindKey(KeyEvent.VK_RIGHT, "expandInvoice", true);
        bindKey(KeyEvent.VK_LEFT, "collapseInvoice", false);
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openInvoice");
        getActionMap().put("openInvoice", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                openSelected();
            }
        });
        popup = createPopup();
        setComponentPopupMenu(popup);
    }

    /**
     * Adds entries to the menu of a row, after a separator, e.g. the actions of the Invoice Manager on an invoice. The
     * row under the mouse is selected before the menu is shown: actions that follow the selection are up to date.
     */
    public void addMenuItems(JMenuItem... items) {
        popup.addSeparator();
        for (JMenuItem i : items)
            popup.add(i);
    }

    /**
     * The menu of a row: open it as with a double click, or in the program the system has for the file.
     */
    private JPopupMenu createPopup() {
        JPopupMenu popup = new JPopupMenu();
        JMenuItem open = new JMenuItem(I18n.t("invoiceList.open"));
        open.addActionListener(e -> openSelected());
        JMenuItem system = new JMenuItem(I18n.t("invoiceList.openWithSystem"));
        system.addActionListener(e -> {
            Path file = selectedFile();
            if (file != null)
                openWithSystem(this, file);
        });
        popup.add(open);
        popup.add(system);
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                // The row under the mouse; null when the menu is opened by the keyboard.
                Point p = getMousePosition();
                int row = p == null ? -1 : rowAtPoint(p);
                if (row >= 0)
                    setRowSelectionInterval(row, row);
                boolean selected = getSelectedRow() >= 0;
                open.setEnabled(selected);
                system.setEnabled(selected);
            }

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent e) {
            }
        });
        return popup;
    }

    // ---------------------------------------------------------------- settings and data

    /**
     * Sorts by a column, see {@link #NUMBER}. Ignored if the table doesn't have the column.
     */
    public void setSort(int column, boolean ascending) {
        for (int c = 0; c < columns.length; ++c)
            if (columns[c] == column) {
                getRowSorter().setSortKeys(List.of(new RowSorter.SortKey(c,
                        ascending ? SortOrder.ASCENDING : SortOrder.DESCENDING)));
                return;
            }
    }

    /**
     * The folder that was read: the column {@link #FILE} shows the paths relative to it.
     */
    public void setFolder(Path folder) {
        this.folder = folder;
        model.fireTableDataChanged();
    }

    /**
     * Gives a column another name than the usual one, e.g. "Customer" for the buyer in the Invoice Manager.
     */
    public void setColumnName(int column, String name) {
        names.put(column, name);
        // Only the header: a new structure would lose the widths of the columns.
        for (int c = 0; c < columns.length; ++c)
            if (columns[c] == column)
                getColumnModel().getColumn(convertColumnIndexToView(c)).setHeaderValue(name);
        if (getTableHeader() != null)
            getTableHeader().repaint();
    }

    /**
     * The status of the invoices, by the file of their data (see {@link InvoiceStatus}).
     */
    public void setStatuses(Map<Path, InvoiceStatus> statuses) {
        this.statuses = Map.copyOf(statuses);
        showRows();
    }

    /**
     * The invoice of the selected row (also if a file of it is selected), null if none.
     */
    public InvoiceFiles selectedInvoice() {
        int row = getSelectedRow();
        return row < 0 || row >= rows.size() ? null : rows.get(row).invoice();
    }

    public void setInvoices(List<InvoiceFiles> invoices) {
        this.invoices.clear();
        this.invoices.addAll(invoices);
        showRows();
    }

    /**
     * Shows only the invoices the filter accepts.
     */
    public void setFilter(InvoiceList.Filter filter) {
        this.filter = filter;
        showRows();
    }

    /**
     * All invoices, also those the filter doesn't show.
     */
    public List<InvoiceFiles> invoices() {
        return List.copyOf(invoices);
    }

    /**
     * The invoices the filter shows, in the order of the table.
     */
    public List<InvoiceFiles> shown() {
        return List.copyOf(shown);
    }

    /**
     * The column (e.g. {@link #NUMBER}) of a column of the model.
     */
    int columnId(int modelColumn) {
        return columns[modelColumn];
    }

    static String columnName(int column) {
        return I18n.t("invoiceList.col." + COLUMN_KEYS[column]);
    }

    static Class<?> columnClass(int column) {
        return switch (column) {
            case DATE, DUE -> LocalDate.class;
            case NET, TAX, GROSS, OPEN -> BigDecimal.class;
            default -> String.class;
        };
    }

    /**
     * The value of an invoice in a column, see {@link #NUMBER}.
     */
    Object value(InvoiceFiles invoice, int column) {
        InvoiceEntry e = invoice.data();
        if (!e.isReadable())
            return switch (column) {
                case NUMBER -> e.number() != null ? e.number() : e.file().getFileName().toString();
                case SELLER -> e.seller();
                case FILE -> path(e.file());
                case NOTE -> e.error();
                default -> null;
            };
        return switch (column) {
            case NUMBER -> e.number();
            case DATE -> e.issueDate();
            case DUE -> e.dueDate();
            case TYPE -> e.isCreditNote() ? I18n.t("invoiceList.creditNote") : I18n.t("invoiceList.invoice");
            case SELLER -> e.seller();
            case BUYER -> e.buyer();
            case CUSTOMER -> e.buyerId();
            case NET -> e.net();
            case TAX -> e.tax();
            case GROSS -> e.gross();
            case CURRENCY -> e.currency();
            case FILES -> formats(invoice);
            case FILE -> path(invoice.files().get(0));
            case STATUS -> {
                InvoiceStatus s = statuses.get(e.file());
                yield s == null ? null : s.remind() ? I18n.t("invoiceList.status.remind", statusText(s.state()))
                        : statusText(s.state());
            }
            case REMINDER -> {
                InvoiceStatus s = statuses.get(e.file());
                yield s == null || s.reminder() == 0 ? null : I18n.t("invoiceList.reminderValue", s.reminder(),
                        dates.format(s.reminded()));
            }
            case OPEN -> {
                InvoiceStatus s = statuses.get(e.file());
                yield s == null || !s.state().isOpen() ? null : s.open();
            }
            default -> null;
        };
    }

    /**
     * The name of a state, e.g. "Overdue".
     */
    public static String statusText(InvoiceStatus.State state) {
        return I18n.t("invoiceList.status." + state.name().toLowerCase(Locale.ROOT));
    }

    private String path(Path file) {
        return folder != null && file.startsWith(folder) ? folder.relativize(file).toString() : file.toString();
    }

    public static NumberFormat amountFormat() {
        NumberFormat f = NumberFormat.getNumberInstance(I18n.getLocale());
        f.setMinimumFractionDigits(2);
        f.setMaximumFractionDigits(4);
        return f;
    }

    // ---------------------------------------------------------------- rows

    /**
     * Filters and sorts the invoices and lists them with the files of the expanded ones. The selection is kept.
     */
    private void showRows() {
        int selected = getSelectedRow();
        Row keep = selected < 0 || selected >= rows.size() ? null : rows.get(selected);
        shown.clear();
        for (InvoiceFiles i : invoices)
            if (filter.accepts(i.data()))
                shown.add(i);
        shown.sort(order(columns[sortColumn], ascending));
        rows.clear();
        for (InvoiceFiles i : shown) {
            rows.add(new Row(i, null));
            if (isExpanded(i))
                for (Path f : i.files())
                    rows.add(new Row(i, f));
        }
        model.fireTableDataChanged();
        if (keep != null)
            select(keep);
    }

    /**
     * The order of a column. Invoices without value come last in both directions.
     */
    private Comparator<InvoiceFiles> order(int column, boolean ascending) {
        return (a, b) -> {
            Object x = value(a, column), y = value(b, column);
            if (x == null || y == null)
                return x == null ? (y == null ? 0 : 1) : -1;
            int c;
            if (x instanceof String s)
                c = collator.compare(s, y);
            else if (x instanceof LocalDate d)
                c = d.compareTo((LocalDate) y);
            else
                c = ((BigDecimal) x).compareTo((BigDecimal) y);
            return ascending ? c : -c;
        };
    }

    /**
     * The kinds of files, e.g. "PDF, XML".
     */
    private static String formats(InvoiceFiles invoice) {
        Set<String> kinds = new LinkedHashSet<>();
        for (Path f : invoice.files())
            kinds.add(extension(f));
        return String.join(", ", kinds);
    }

    private static String extension(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1 ? name.substring(dot + 1).toUpperCase(Locale.ROOT)
                : I18n.t("invoiceList.file.other");
    }

    /**
     * The name of a file of the invoice; with its folder if it is in a folder below the one of the main file.
     */
    private static String relativeName(InvoiceFiles invoice, Path file) {
        Path base = invoice.files().get(0).getParent();
        return base != null && file.startsWith(base) ? base.relativize(file).toString() : file.getFileName().toString();
    }

    private static String fileKind(InvoiceFiles invoice, Path file) {
        if (!invoice.withData().contains(file))
            return extension(file);
        return extension(file).equals("XML") ? I18n.t("invoiceList.file.xml") : I18n.t("invoiceList.file.pdfWithXml");
    }

    private static boolean canExpand(InvoiceFiles invoice) {
        return invoice.data().isReadable();
    }

    private boolean isExpanded(InvoiceFiles invoice) {
        for (Path f : invoice.files())
            if (expanded.contains(f))
                return true;
        return false;
    }

    private void setExpanded(InvoiceFiles invoice, boolean expand) {
        if (expand == isExpanded(invoice))
            return;
        if (expand)
            expanded.addAll(invoice.files());
        else
            expanded.removeAll(invoice.files());
        showRows();
        if (!expand)
            select(new Row(invoice, null));
    }

    /**
     * Selects the row of the invoice (or of its file) that has the first file of the given one: after the invoices were
     * read again, it may have other files now.
     */
    private void select(Row row) {
        Path anchor = row.invoice().files().get(0);
        for (int i = 0; i < rows.size(); ++i) {
            Row r = rows.get(i);
            if (Objects.equals(r.file(), row.file()) && r.invoice().hasFile(anchor)) {
                getSelectionModel().setSelectionInterval(i, i);
                scrollRectToVisible(getCellRect(i, 0, true));
                return;
            }
        }
    }

    /**
     * The invoice whose sign to expand or collapse the mouse is on, null if it is not on one.
     */
    private Row toggleAt(MouseEvent e) {
        int row = rowAtPoint(e.getPoint());
        int column = columnAtPoint(e.getPoint());
        if (row < 0 || column < 0 || !SwingUtilities.isLeftMouseButton(e) || convertColumnIndexToModel(column) != 0)
            return null;
        Row r = rows.get(row);
        boolean onSign = e.getX() - getCellRect(row, column, false).x < expandIcon(false).getIconWidth() + 8;
        return r.file() == null && canExpand(r.invoice()) && onSign ? r : null;
    }

    /**
     * Right expands the selected invoice, left collapses it; on a file, left goes to its invoice.
     */
    private void bindKey(int key, String name, boolean expand) {
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(key, 0), name);
        getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                int row = getSelectedRow();
                if (row < 0)
                    return;
                Row r = rows.get(row);
                if (r.file() != null) {
                    if (!expand)
                        select(new Row(r.invoice(), null));
                } else if (canExpand(r.invoice()))
                    setExpanded(r.invoice(), expand);
            }
        });
    }

    // ---------------------------------------------------------------- opening a file

    /**
     * The selected file, or the PDF of the selected invoice (the main file if it has none); null if no row is selected.
     */
    private Path selectedFile() {
        int row = getSelectedRow();
        if (row < 0)
            return null;
        Row r = rows.get(row);
        Path file = r.file();
        if (file == null) {
            file = r.invoice().files().get(0);
            for (Path f : r.invoice().files())
                if (isPdf(f)) {
                    file = f;
                    break;
                }
        }
        return file;
    }

    /**
     * Opens the file of {@link #selectedFile()}: a PDF in the program, other files in the program of the system.
     */
    private void openSelected() {
        Path file = selectedFile();
        if (file == null)
            return;
        if (!isPdf(file)) {
            openWithSystem(this, file);
            return;
        }
        // A PDF in the program: bring its window to the front if it is another one.
        if (host.openFile(file)) {
            Window main = host.window();
            if (main != null && main != SwingUtilities.getWindowAncestor(this))
                main.toFront();
        }
    }

    private static boolean isPdf(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pdf");
    }

    /**
     * Opens a file or a folder in the program the system has for it. Shows a message if that fails.
     */
    public static void openWithSystem(Component parent, Path file) {
        try {
            Desktop.getDesktop().open(file.toFile());
        } catch (Exception e) {
            Log.debug("Failed to open %s: %s", file, e.getMessage());
            Window w = parent instanceof Window pw ? pw : SwingUtilities.getWindowAncestor(parent);
            String title = w instanceof Frame f ? f.getTitle() : w instanceof Dialog d ? d.getTitle() : null;
            JOptionPane.showMessageDialog(parent, I18n.t("invoiceList.openFailed", file.toString()), title,
                    JOptionPane.WARNING_MESSAGE);
        }
    }

    // ---------------------------------------------------------------- cells

    private Icon expandedIcon;
    private Icon collapsedIcon;

    private Icon expandIcon(boolean expanded) {
        Icon r;
        if ( expanded ) {
            if ( expandedIcon == null )
                expandedIcon = UIManager.getIcon("Tree.expandedIcon");
            if ( expandedIcon == null )
                expandedIcon = UIManager.getIcon("Tree.closedIcon");
            r = expandedIcon;
        } else {
            if ( collapsedIcon == null )
                collapsedIcon = UIManager.getIcon("Tree.collapsedIcon");
            if ( collapsedIcon == null )
                collapsedIcon = UIManager.getIcon("Tree.closedIcon");
            r = collapsedIcon;
        }
        return r;
    }

    @Override
    public void updateUI() {
        expandedIcon= null;
        collapsedIcon = null;
        super.updateUI();
    }

    static Color errorColor() {
        Color c = UIManager.getColor("Component.error.focusedBorderColor");
        return c != null ? c : new Color(0xcc3333);
    }

    /**
     * All cells: amounts right-aligned in the format of the language, dates in the medium format. The first column has
     * the sign to expand an invoice and the indented names of its files. Files that can't be read are shown in the
     * error color, and so are invoices whose files differ.
     */
    private final class Cell extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            int modelColumn = convertColumnIndexToModel(column);
            int id = columns[modelColumn];
            Row r = rows.get(row);
            boolean unreadable = r.file() == null && !r.invoice().data().isReadable();
            InvoiceStatus status = r.file() == null && id == STATUS ? statuses.get(r.invoice().data().file()) : null;
            boolean overdue = status != null && status.state() == InvoiceStatus.State.OVERDUE;
            // Before super: the renderer keeps this color for the rows that are not selected, null is the table's.
            setForeground(unreadable || overdue ? errorColor() : null);
            Object text = value instanceof BigDecimal d ? amounts.format(d)
                    : value instanceof LocalDate d ? dates.format(d) : value;
            super.getTableCellRendererComponent(table, text, isSelected, hasFocus, row, column);
            setHorizontalAlignment(columnClass(id) == BigDecimal.class ? SwingConstants.RIGHT : SwingConstants.LEFT);
            setIcon(null);
            setToolTipText(null);
            if (modelColumn == 0) {
                int gap = 4;
                int indent = expandIcon(false).getIconWidth() + gap;
                if (r.file() != null) {
                    setBorder(BorderFactory.createEmptyBorder(0, 2 + 2 * indent, 0, 0));
                    setToolTipText(r.file().toString());
                } else if (canExpand(r.invoice())) {
                    setIcon(expandIcon(isExpanded(r.invoice())));
                    setIconTextGap(gap);
                    setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 0));
                } else {
                    setBorder(BorderFactory.createEmptyBorder(0, 2 + indent, 0, 0));
                    setToolTipText(r.invoice().data().file().toString());
                }
            } else if (r.file() == null && id == FILE)
                setToolTipText(r.invoice().files().get(0).toString());
            else if (r.file() == null && id == NOTE && value != null)
                setToolTipText(I18n.t("invoiceList.differ").equals(value) ? I18n.t("invoiceList.differTip")
                        : value.toString());
            return this;
        }
    }
}
