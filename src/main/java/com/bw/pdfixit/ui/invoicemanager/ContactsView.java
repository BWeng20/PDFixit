package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceStatus;
import com.bw.pdfixit.invoice.Party;
import com.bw.pdfixit.invoicemanager.Contacts;
import com.bw.pdfixit.ui.LafStyle;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The address book of the business: the contacts, and the invoices to the selected one with their sums.
 */
final class ContactsView extends JPanel {

    private final List<Party> contacts = new ArrayList<>();
    private List<InvoiceFiles> invoices = List.of();
    private Map<Path, InvoiceStatus> statuses = Map.of();
    /**
     * What is open per contact (index in the list), as text, e.g. "119,00 EUR".
     */
    private final List<String> openTexts = new ArrayList<>();
    private final NumberFormat amounts = InvoiceTable.amountFormat();
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final JLabel invoicesTitle = new JLabel(" ");
    private final InvoiceTable invoiceTable;
    private final JLabel totals = new JLabel(" ");

    private final class Model extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return contacts.size();
        }

        @Override
        public int getColumnCount() {
            return 5;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case 0 -> I18n.t("party.name");
                case 1 -> I18n.t("invoiceList.col.customerId");
                case 2 -> I18n.t("party.city");
                case 3 -> I18n.t("party.email");
                default -> I18n.t("invoiceList.col.open");
            };
        }

        @Override
        public Object getValueAt(int row, int column) {
            Party p = contacts.get(row);
            return switch (column) {
                case 0 -> p.displayName();
                case 1 -> p.customerId;
                case 2 -> p.city;
                case 3 -> p.email;
                default -> row < openTexts.size() ? openTexts.get(row) : null;
            };
        }
    }

    ContactsView(InvoiceManagerWindow window) {
        super(new BorderLayout(0, 8));
        invoiceTable = new InvoiceTable(window, InvoiceTable.NUMBER, InvoiceTable.DATE, InvoiceTable.DUE,
                InvoiceTable.GROSS, InvoiceTable.OPEN, InvoiceTable.STATUS, InvoiceTable.CURRENCY, InvoiceTable.TYPE,
                InvoiceTable.FILES, InvoiceTable.NOTE);
        setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JButton edit = new JButton(I18n.t("manager.contacts.edit"));
        edit.setToolTipText(I18n.t("manager.contacts.edit.tip"));
        edit.addActionListener(e -> window.editContacts());
        JButton importGlobal = new JButton(I18n.t("manager.contacts.import"));
        importGlobal.setToolTipText(I18n.t("manager.contacts.import.tip"));
        importGlobal.addActionListener(e -> window.importContacts());
        JButton exportGlobal = new JButton(I18n.t("manager.contacts.export"));
        exportGlobal.setToolTipText(I18n.t("manager.contacts.export.tip"));
        exportGlobal.addActionListener(e -> window.exportContacts());
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        top.add(edit);
        top.add(importGlobal);
        top.add(exportGlobal);
        add(top, BorderLayout.NORTH);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.setFillsViewportHeight(true);
        DefaultTableCellRenderer rightAligned = new DefaultTableCellRenderer();
        rightAligned.setHorizontalAlignment(SwingConstants.RIGHT);
        table.getColumnModel().getColumn(4).setCellRenderer(rightAligned);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting())
                showInvoices();
        });

        JPanel right = new JPanel(new BorderLayout(0, 6));
        LafStyle.font(invoicesTitle, "Label.font", Font.BOLD, 1f);
        right.add(invoicesTitle, BorderLayout.NORTH);
        right.add(new JScrollPane(invoiceTable), BorderLayout.CENTER);
        right.add(totals, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(table), right);
        split.setResizeWeight(0.5);
        split.setBorder(null);
        add(split, BorderLayout.CENTER);
        showInvoices();
    }

    /**
     * Shows the contacts and the invoices. The selected contact stays selected if it is still there.
     *
     * @param statuses The status of the invoices, see {@link com.bw.pdfixit.invoicemanager.Ledger#status}.
     */
    void setData(List<Party> contacts, List<InvoiceFiles> invoices, Map<Path, InvoiceStatus> statuses) {
        Party selected = selected();
        this.contacts.clear();
        this.contacts.addAll(contacts);
        this.invoices = invoices;
        this.statuses = statuses;
        openTexts.clear();
        for (Party p : contacts)
            openTexts.add(openText(Contacts.invoicesOf(p, invoices)));
        invoiceTable.setStatuses(statuses);
        model.fireTableDataChanged();
        if (selected != null)
            for (int i = 0; i < this.contacts.size(); ++i)
                if (this.contacts.get(i).sameIdentity(selected)) {
                    int row = table.convertRowIndexToView(i);
                    table.getSelectionModel().setSelectionInterval(row, row);
                    break;
                }
        showInvoices();
    }

    private Party selected() {
        int row = table.getSelectedRow();
        return row < 0 ? null : contacts.get(table.convertRowIndexToModel(row));
    }

    private void showInvoices() {
        Party p = selected();
        if (p == null) {
            invoicesTitle.setText(I18n.t("manager.contacts.choose"));
            invoiceTable.setInvoices(List.of());
            totals.setText(" ");
            return;
        }
        List<InvoiceFiles> own = Contacts.invoicesOf(p, invoices);
        invoicesTitle.setText(I18n.t("manager.contacts.invoicesOf", p.displayName()));
        invoiceTable.setInvoices(own);
        totals.setText(InvoicesView.totals(own, statuses));
    }

    /**
     * What is open on the invoices, per currency; null if nothing.
     */
    private String openText(List<InvoiceFiles> own) {
        Map<String, BigDecimal> open = new TreeMap<>();
        for (InvoiceFiles i : own) {
            InvoiceStatus s = statuses.get(i.data().file());
            if (s != null && s.state().isOpen())
                open.merge(i.data().currency() == null ? "" : i.data().currency(), s.open(), BigDecimal::add);
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, BigDecimal> e : open.entrySet()) {
            if (!sb.isEmpty())
                sb.append(", ");
            sb.append(amounts.format(e.getValue())).append(e.getKey().isEmpty() ? "" : " " + e.getKey());
        }
        return sb.isEmpty() ? null : sb.toString();
    }
}
