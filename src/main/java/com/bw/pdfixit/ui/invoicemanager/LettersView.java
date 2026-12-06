package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Point;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The letters of the business, also the payment reminders: date, recipient, subject, our reference and file. A double
 * click opens a letter.
 */
final class LettersView extends JPanel {

    /**
     * A letter in the folder of the business. What can't be read from the file (a PDF that wasn't made by PDFixit) is
     * null.
     *
     * @param reference Our reference; the invoice number for a payment reminder.
     */
    record Letter(Path file, LocalDate date, String recipient, String subject, String reference) {
    }

    private final InvoiceManagerWindow window;
    private final List<Letter> letters = new ArrayList<>();
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final TableRowSorter<Model> sorter = new TableRowSorter<>(model);
    private final JTextField search = new JTextField(16);
    private final JLabel count = new JLabel(" ");
    private final DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(I18n.getLocale());
    private Path folder;

    private final class Model extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return letters.size();
        }

        @Override
        public int getColumnCount() {
            return 5;
        }

        @Override
        public String getColumnName(int column) {
            return I18n.t("manager.letters.col." + column);
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == 0 ? LocalDate.class : String.class;
        }

        @Override
        public Object getValueAt(int row, int column) {
            Letter l = letters.get(row);
            return switch (column) {
                case 0 -> l.date();
                case 1 -> l.recipient();
                case 2 -> l.subject();
                case 3 -> l.reference();
                default -> folder != null && l.file().startsWith(folder) ? folder.relativize(l.file()).toString()
                        : l.file().toString();
            };
        }
    }

    LettersView(InvoiceManagerWindow window) {
        super(new BorderLayout(0, 8));
        this.window = window;
        setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        search.putClientProperty("JTextField.placeholderText", I18n.t("manager.letters.search"));
        search.putClientProperty("JTextField.showClearButton", true);
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                filter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                filter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                filter();
            }
        });
        JButton newLetter = new JButton(I18n.t("manager.newLetter"));
        newLetter.addActionListener(e -> window.newLetter());
        JButton openFolder = new JButton(I18n.t("manager.openFolder"));
        openFolder.addActionListener(e -> window.openLettersFolder());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        left.add(search);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        right.add(newLetter);
        right.add(openFolder);
        JPanel top = new JPanel(new BorderLayout());
        top.add(left, BorderLayout.CENTER);
        top.add(right, BorderLayout.EAST);
        add(top, BorderLayout.NORTH);

        table.setRowSorter(sorter);
        sorter.setSortKeys(List.of(new RowSorter.SortKey(0, SortOrder.DESCENDING)));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setDefaultRenderer(LocalDate.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus,
                                                           int row, int column) {
                return super.getTableCellRendererComponent(t, value == null ? "" : dates.format((LocalDate) value),
                        selected, focus, row, column);
            }
        });
        int[] widths = {90, 200, 320, 130, 220};
        for (int c = 0; c < widths.length; ++c)
            table.getColumnModel().getColumn(c).setPreferredWidth(widths[c]);
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && selected() != null)
                    window.openFile(selected().file());
            }
        });
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openLetter");
        table.getActionMap().put("openLetter", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (selected() != null)
                    window.openFile(selected().file());
            }
        });
        table.setComponentPopupMenu(createPopup());
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(count, BorderLayout.SOUTH);
    }

    private JPopupMenu createPopup() {
        JPopupMenu popup = new JPopupMenu();
        JMenuItem open = new JMenuItem(I18n.t("invoiceList.open"));
        open.addActionListener(e -> window.openFile(selected().file()));
        JMenuItem system = new JMenuItem(I18n.t("invoiceList.openWithSystem"));
        system.addActionListener(e -> InvoiceTable.openWithSystem(this, selected().file()));
        JMenuItem show = new JMenuItem(I18n.t("manager.showInFolder"));
        show.addActionListener(e -> window.showInFolder(selected().file()));
        JMenuItem email = new JMenuItem(I18n.t("manager.email"));
        email.addActionListener(e -> window.emailLetter(selected()));
        JMenuItem invoice = new JMenuItem(I18n.t("manager.letters.showInvoice"));
        invoice.addActionListener(e -> window.showInvoice(selected().reference()));
        for (JMenuItem i : new JMenuItem[]{open, system, show, email, invoice})
            popup.add(i);
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                Point p = table.getMousePosition();
                int row = p == null ? -1 : table.rowAtPoint(p);
                if (row >= 0)
                    table.setRowSelectionInterval(row, row);
                Letter l = selected();
                for (JMenuItem i : new JMenuItem[]{open, system, show, email})
                    i.setEnabled(l != null);
                invoice.setEnabled(l != null && l.reference() != null && window.hasInvoice(l.reference()));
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

    void setLetters(Path folder, List<Letter> letters) {
        Letter keep = selected();
        this.folder = folder;
        this.letters.clear();
        this.letters.addAll(letters);
        model.fireTableDataChanged();
        if (keep != null)
            for (int i = 0; i < this.letters.size(); ++i)
                if (this.letters.get(i).file().equals(keep.file())) {
                    int row = table.convertRowIndexToView(i);
                    if (row >= 0)
                        table.setRowSelectionInterval(row, row);
                }
        count.setText(I18n.t("manager.letters.count", letters.size()));
    }

    private Letter selected() {
        int row = table.getSelectedRow();
        return row < 0 ? null : letters.get(table.convertRowIndexToModel(row));
    }

    private void filter() {
        String text = search.getText().trim();
        sorter.setRowFilter(text.isEmpty() ? null : RowFilter.regexFilter("(?iu)" + Pattern.quote(text), 1, 2, 3, 4));
    }
}
