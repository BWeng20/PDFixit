package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceList;
import com.bw.pdfixit.invoice.InvoiceStatus;
import com.bw.pdfixit.invoice.InvoiceStatus.State;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The invoices of the business: a table with their status, filters for the year and the status, the sums, and the
 * actions on the selected invoice (payments, cancellation).
 */
final class InvoicesView extends JPanel {

    /**
     * The choices of the status filter, in the order of the list.
     */
    enum Show {
        ALL, OPEN, OVERDUE, REMIND, PAID, CANCELLED;

        boolean accepts(InvoiceStatus s) {
            return switch (this) {
                case ALL -> true;
                case OPEN -> s != null && s.state().isOpen();
                case OVERDUE -> s != null && s.state() == State.OVERDUE;
                case REMIND -> s != null && s.remind();
                case PAID -> s != null && s.state() == State.PAID;
                case CANCELLED -> s != null && (s.state() == State.CANCELLED || s.state() == State.CREDIT_NOTE);
            };
        }

        @Override
        public String toString() {
            return I18n.t("manager.show." + name().toLowerCase());
        }
    }

    private final InvoiceManagerWindow window;
    private final InvoiceTable table;
    private final JComboBox<String> year = new JComboBox<>();
    private final JComboBox<Show> show = new JComboBox<>(Show.values());
    private final JButton payments = new JButton(I18n.t("manager.payments"));
    private final JButton remind = new JButton(I18n.t("manager.remind"));
    private final JButton cancel = new JButton(I18n.t("manager.cancelInvoice"));
    private final JLabel totals = new JLabel(" ");
    private final JLabel unreadable = new JLabel();
    private List<InvoiceFiles> invoices = List.of();
    private Map<Path, InvoiceStatus> statuses = Map.of();
    private boolean filling;

    InvoicesView(InvoiceManagerWindow window) {
        super(new BorderLayout(0, 8));
        this.window = window;
        setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        table = new InvoiceTable(window, InvoiceTable.NUMBER, InvoiceTable.DATE, InvoiceTable.DUE, InvoiceTable.BUYER,
                InvoiceTable.CUSTOMER, InvoiceTable.GROSS, InvoiceTable.OPEN, InvoiceTable.STATUS,
                InvoiceTable.REMINDER, InvoiceTable.CURRENCY, InvoiceTable.TYPE, InvoiceTable.FILES, InvoiceTable.NOTE);
        table.setColumnName(InvoiceTable.BUYER, I18n.t("manager.col.customer"));

        JButton refresh = new JButton(I18n.t("manager.refresh"));
        refresh.addActionListener(e -> window.reloadInvoices());
        JButton folder = new JButton(I18n.t("manager.openFolder"));
        folder.addActionListener(e -> window.openInvoicesFolder());
        year.addActionListener(e -> {
            if (!filling)
                showFiltered();
        });
        show.addActionListener(e -> showFiltered());
        payments.setToolTipText(I18n.t("manager.payments.tip"));
        payments.addActionListener(e -> {
            InvoiceFiles i = table.selectedInvoice();
            if (i != null && statuses.containsKey(i.data().file()))
                PaymentsDialog.show(window, i);
        });
        remind.setToolTipText(I18n.t("manager.remind.tip"));
        remind.addActionListener(e -> {
            InvoiceFiles i = table.selectedInvoice();
            if (i != null)
                window.remind(i);
        });
        cancel.setToolTipText(I18n.t("manager.cancelInvoice.tip"));
        cancel.addActionListener(e -> {
            InvoiceFiles i = table.selectedInvoice();
            if (i != null)
                window.cancelInvoice(i);
        });
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting())
                updateActions();
        });
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        top.add(refresh);
        top.add(folder);
        top.add(new JLabel("   " + I18n.t("manager.year")));
        top.add(year);
        top.add(new JLabel("   " + I18n.t("manager.show")));
        top.add(show);
        top.add(new JLabel("   "));
        top.add(payments);
        top.add(remind);
        top.add(cancel);
        add(top, BorderLayout.NORTH);

        add(new JScrollPane(table), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(12, 0));
        bottom.add(totals, BorderLayout.CENTER);
        bottom.add(unreadable, BorderLayout.EAST);
        add(bottom, BorderLayout.SOUTH);
        updateActions();
    }

    /**
     * Shows the invoices. The years of the filter are those of the invoices, the chosen one is kept if it is there.
     *
     * @param statuses The status of the invoices, see {@link com.bw.pdfixit.invoicemanager.Ledger#status}.
     */
    void setInvoices(List<InvoiceFiles> invoices, Map<Path, InvoiceStatus> statuses) {
        this.invoices = invoices;
        this.statuses = statuses;
        Object chosen = year.getSelectedItem();
        TreeSet<Integer> years = new TreeSet<>();
        int errors = 0;
        for (InvoiceFiles i : invoices) {
            InvoiceEntry e = i.data();
            if (e.issueDate() != null)
                years.add(e.issueDate().getYear());
            if (!e.isReadable())
                ++errors;
        }
        filling = true;
        try {
            year.removeAllItems();
            year.addItem(I18n.t("manager.allYears"));
            for (Integer y : years.descendingSet())
                year.addItem(String.valueOf(y));
            year.setSelectedItem(chosen);
            if (year.getSelectedIndex() < 0)
                year.setSelectedIndex(0);
        } finally {
            filling = false;
        }
        unreadable.setText(errors == 0 ? "" : I18n.t("manager.unreadable", errors));
        table.setStatuses(statuses);
        showFiltered();
    }

    /**
     * Shows the invoices of a status, of all years; e.g. from the overview.
     */
    void show(Show what) {
        filling = true;
        try {
            year.setSelectedIndex(year.getItemCount() > 0 ? 0 : -1);
        } finally {
            filling = false;
        }
        show.setSelectedItem(what);
        showFiltered();
    }

    private void showFiltered() {
        List<InvoiceFiles> shown = new ArrayList<>();
        int index = year.getSelectedIndex();
        String y = index <= 0 ? null : (String) year.getSelectedItem();
        Show what = (Show) show.getSelectedItem();
        for (InvoiceFiles i : invoices) {
            LocalDate date = i.data().issueDate();
            if ((y == null || (date != null && String.valueOf(date.getYear()).equals(y)))
                    && (what == null || what.accepts(statuses.get(i.data().file()))))
                shown.add(i);
        }
        table.setInvoices(shown);
        totals.setText(totals(shown, statuses));
        updateActions();
    }

    /**
     * Payments for an invoice with a status; a reminder for an overdue one; cancel for an invoice that isn't a credit
     * note and isn't cancelled.
     */
    private void updateActions() {
        InvoiceFiles i = table.selectedInvoice();
        InvoiceStatus s = i == null ? null : statuses.get(i.data().file());
        payments.setEnabled(s != null);
        remind.setEnabled(s != null && s.state() == State.OVERDUE);
        cancel.setEnabled(s != null && s.state() != State.CREDIT_NOTE && s.state() != State.CANCELLED);
    }

    /**
     * The sums of the invoices, per currency, as one line: e.g. "3 invoices: net 100.00, gross 119.00 EUR, open 19.00".
     * Invoices that can't be read aren't counted.
     */
    static String totals(List<InvoiceFiles> invoices, Map<Path, InvoiceStatus> statuses) {
        List<InvoiceList.Total> totals = InvoiceList.totals(invoices);
        if (totals.isEmpty())
            return I18n.t("invoiceList.count", 0);
        Map<String, BigDecimal> open = new TreeMap<>();
        for (InvoiceFiles i : invoices) {
            InvoiceStatus s = statuses.get(i.data().file());
            if (s != null && s.state().isOpen())
                open.merge(i.data().currency() == null ? "" : i.data().currency(), s.open(), BigDecimal::add);
        }
        NumberFormat amounts = InvoiceTable.amountFormat();
        StringBuilder sb = new StringBuilder();
        for (InvoiceList.Total t : totals) {
            if (!sb.isEmpty())
                sb.append("   |   ");
            String currency = t.currency() == null ? "" : t.currency();
            sb.append(I18n.t("manager.total", I18n.t("invoiceList.count", t.count()), amounts.format(t.net()),
                    amounts.format(t.gross()), t.currency() == null ? I18n.t("invoiceList.noCurrency") : t.currency(),
                    amounts.format(open.getOrDefault(currency, BigDecimal.ZERO))));
        }
        return sb.toString();
    }
}
