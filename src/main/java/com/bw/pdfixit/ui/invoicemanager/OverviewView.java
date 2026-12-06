package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoicemanager.Ledger;
import com.bw.pdfixit.ui.LafStyle;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Map;

/**
 * The overview of the business: what is open and overdue, which reminders are due, which invoice is due next, which
 * recurring invoices are to be written, what was paid, what was invoiced and to whom. The boxes lead to the invoices
 * they count.
 */
final class OverviewView extends JPanel {

    private static final int CUSTOMERS = 3;

    private final Box open = new Box("manager.overview.open");
    private final Box overdue = new Box("manager.overview.overdue");
    private final Box remind = new Box("manager.overview.remind");
    private final Box nextDue = new Box("manager.overview.nextDue");
    private final Box recurring = new Box("manager.overview.recurring");
    private final Box paid = new Box("manager.overview.paidMonth");
    private final Box invoicedMonth = new Box("manager.overview.invoicedMonth");
    private final Box invoicedYear = new Box("manager.overview.invoicedYear");
    private final Box customers = new Box("manager.overview.customers");
    private final JButton openNext = new JButton(I18n.t("manager.overview.showInvoice"));
    private final JButton writeRecurring = new JButton(I18n.t("manager.overview.writeRecurring"));
    private final NumberFormat amounts = InvoiceTable.amountFormat();
    private final DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(I18n.getLocale());
    private String nextNumber;

    /**
     * A box: a caption, a large value, a line below and the buttons.
     */
    private static final class Box extends JPanel {
        final JLabel value = new JLabel(" ");
        final JLabel detail = new JLabel(" ");
        final JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));

        Box(String key) {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setBorder(BorderFactory.createCompoundBorder(LafStyle.lineBorder("Component.borderColor", true),
                    BorderFactory.createEmptyBorder(12, 14, 12, 14)));
            JLabel caption = new JLabel(I18n.t(key));
            LafStyle.font(caption, "Label.font", Font.BOLD, 1f);
            LafStyle.font(value, "Label.font", Font.BOLD, 1.8f);
            actions.setOpaque(false);
            for (JLabel l : new JLabel[]{caption, value, detail})
                l.setAlignmentX(Component.LEFT_ALIGNMENT);
            actions.setAlignmentX(Component.LEFT_ALIGNMENT);
            add(caption);
            add(javax.swing.Box.createVerticalStrut(6));
            add(value);
            add(javax.swing.Box.createVerticalStrut(4));
            add(detail);
            add(javax.swing.Box.createVerticalGlue());
            add(javax.swing.Box.createVerticalStrut(8));
            add(actions);
        }

        JButton button(String key) {
            JButton b = new JButton(I18n.t(key));
            actions.add(b);
            return b;
        }
    }

    OverviewView(InvoiceManagerWindow window) {
        super(new BorderLayout());
        setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        open.button("manager.overview.showOpen").addActionListener(e -> window.showInvoices(InvoicesView.Show.OPEN));
        overdue.button("manager.overview.showOverdue")
                .addActionListener(e -> window.showInvoices(InvoicesView.Show.OVERDUE));
        remind.button("manager.overview.showRemind")
                .addActionListener(e -> window.showInvoices(InvoicesView.Show.REMIND));
        openNext.addActionListener(e -> {
            if (nextNumber != null)
                window.showInvoice(nextNumber);
        });
        nextDue.actions.add(openNext);
        writeRecurring.setToolTipText(I18n.t("manager.overview.writeRecurring.tip"));
        writeRecurring.addActionListener(e -> window.writeRecurring());
        recurring.actions.add(writeRecurring);
        recurring.button("manager.overview.showRecurring")
                .addActionListener(e -> window.showInvoices(InvoicesView.Show.RECURRING));
        paid.button("manager.overview.showPaid").addActionListener(e -> window.showInvoices(InvoicesView.Show.PAID));
        invoicedYear.button("manager.export.invoices")
                .addActionListener(e -> window.exportInvoices(null, null));
        customers.button("manager.overview.showContacts").addActionListener(e -> window.showContacts());
        LafStyle.font(customers.value, "Label.font", Font.BOLD, 1.1f);

        JPanel grid = new JPanel(new GridLayout(0, 3, 14, 14));
        for (Box b : new Box[]{open, overdue, remind, nextDue, recurring, paid, invoicedMonth, invoicedYear, customers})
            grid.add(b);
        add(grid, BorderLayout.NORTH);
    }

    /**
     * @param recurringDue The recurring invoices whose next one is to be written.
     * @param recurringAll All recurring invoices.
     */
    void setSummary(Ledger.Summary s, int recurringDue, int recurringAll) {
        open.value.setText(sums(s.openSums()));
        open.detail.setText(I18n.t("invoiceList.count", s.open()));
        overdue.value.setText(sums(s.overdueSums()));
        overdue.detail.setText(I18n.t("invoiceList.count", s.overdue()));
        Color error = UIManager.getColor("Component.error.focusedBorderColor");
        if (error == null)
            error = new Color(0xcc3333);
        overdue.value.setForeground(s.overdue() > 0 ? error : null);
        remind.value.setText(String.valueOf(s.remind()));
        remind.detail.setText(I18n.t("manager.overview.remindDetail"));
        remind.value.setForeground(s.remind() > 0 ? error : null);
        paid.value.setText(sums(s.paidMonth()));
        paid.detail.setText(I18n.t("manager.overview.paidYear", sums(s.paidYear())));
        if (s.nextDue() == null) {
            nextNumber = null;
            nextDue.value.setText("–");
            nextDue.detail.setText(" ");
        } else {
            nextNumber = s.nextDue().data().number();
            nextDue.value.setText(dates.format(s.nextDueDate()));
            String buyer = s.nextDue().data().buyer();
            nextDue.detail.setText(nextNumber + (buyer == null ? "" : " – " + buyer));
        }
        openNext.setEnabled(nextNumber != null);
        recurring.value.setText(String.valueOf(recurringDue));
        recurring.detail.setText(I18n.t("manager.overview.recurringDetail", recurringAll));
        writeRecurring.setEnabled(recurringDue > 0);
        invoicedMonth.value.setText(sums(s.invoicedMonth()));
        invoicedMonth.detail.setText(I18n.t("manager.overview.net"));
        invoicedYear.value.setText(sums(s.invoicedYear()));
        invoicedYear.detail.setText(I18n.t("manager.overview.lastYear", sums(s.invoicedLastYear())));
        List<Ledger.CustomerSum> top = s.customers();
        if (top.isEmpty()) {
            customers.value.setText("–");
            customers.detail.setText(" ");
        } else {
            StringBuilder html = new StringBuilder("<html>");
            for (int i = 0; i < Math.min(CUSTOMERS, top.size()); ++i) {
                Ledger.CustomerSum c = top.get(i);
                html.append(i == 0 ? "" : "<br>").append(escape(c.customer().isEmpty() ? "?" : c.customer()))
                        .append(": ").append(amounts.format(c.net()))
                        .append(c.currency().isEmpty() ? "" : " " + c.currency());
            }
            customers.value.setText(html.append("</html>").toString());
            customers.detail.setText(I18n.t("manager.overview.customersDetail", top.size()));
        }
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * The sums per currency, e.g. "1.234,00 EUR"; "0,00" if there are none.
     */
    private String sums(Map<String, BigDecimal> sums) {
        if (sums.isEmpty())
            return amounts.format(BigDecimal.ZERO);
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, BigDecimal> e : sums.entrySet()) {
            if (!sb.isEmpty())
                sb.append("   ");
            sb.append(amounts.format(e.getValue()));
            if (!e.getKey().isEmpty())
                sb.append(' ').append(e.getKey());
        }
        return sb.toString();
    }
}
