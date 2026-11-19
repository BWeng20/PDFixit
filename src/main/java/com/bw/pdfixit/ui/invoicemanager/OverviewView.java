package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoicemanager.Ledger;
import com.bw.pdfixit.ui.LafStyle;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;

import javax.swing.BorderFactory;
import javax.swing.Box;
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
import java.util.Map;

/**
 * The overview of the business: what is open, what is overdue, what was paid this month and this year, and which
 * invoice is due next. The boxes of open and overdue invoices lead to the list of those invoices.
 */
final class OverviewView extends JPanel {

    private final Box open = new Box("manager.overview.open");
    private final Box overdue = new Box("manager.overview.overdue");
    private final Box paidMonth = new Box("manager.overview.paidMonth");
    private final Box paidYear = new Box("manager.overview.paidYear");
    private final Box nextDue = new Box("manager.overview.nextDue");
    private final Box remind = new Box("manager.overview.remind");
    private final NumberFormat amounts = InvoiceTable.amountFormat();
    private final DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(I18n.getLocale());

    /**
     * A box: a caption, a large value and a line below.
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
            add(javax.swing.Box.createVerticalStrut(8));
            add(actions);
        }
    }

    OverviewView(InvoiceManagerWindow window) {
        super(new BorderLayout());
        setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        JButton showOpen = new JButton(I18n.t("manager.overview.showOpen"));
        showOpen.addActionListener(e -> window.showInvoices(InvoicesView.Show.OPEN));
        open.actions.add(showOpen);
        JButton showOverdue = new JButton(I18n.t("manager.overview.showOverdue"));
        showOverdue.addActionListener(e -> window.showInvoices(InvoicesView.Show.OVERDUE));
        overdue.actions.add(showOverdue);
        JButton showRemind = new JButton(I18n.t("manager.overview.showRemind"));
        showRemind.addActionListener(e -> window.showInvoices(InvoicesView.Show.REMIND));
        remind.actions.add(showRemind);

        JPanel grid = new JPanel(new GridLayout(0, 3, 14, 14));
        grid.add(open);
        grid.add(overdue);
        grid.add(nextDue);
        grid.add(paidMonth);
        grid.add(paidYear);
        grid.add(remind);
        add(grid, BorderLayout.NORTH);
    }

    void setSummary(Ledger.Summary s) {
        open.value.setText(sums(s.openSums()));
        open.detail.setText(I18n.t("invoiceList.count", s.open()));
        overdue.value.setText(sums(s.overdueSums()));
        overdue.detail.setText(I18n.t("invoiceList.count", s.overdue()));
        Color error = s.overdue() > 0 ? UIManager.getColor("Component.error.focusedBorderColor") : null;
        overdue.value.setForeground(error != null ? error : s.overdue() > 0 ? new Color(0xcc3333) : null);
        remind.value.setText(String.valueOf(s.remind()));
        remind.detail.setText(I18n.t("manager.overview.remindDetail"));
        remind.value.setForeground(s.remind() > 0 ? overdue.value.getForeground() : null);
        paidMonth.value.setText(sums(s.paidMonth()));
        paidYear.value.setText(sums(s.paidYear()));
        if (s.nextDue() == null) {
            nextDue.value.setText("–");
            nextDue.detail.setText(" ");
        } else {
            nextDue.value.setText(dates.format(s.nextDueDate()));
            String buyer = s.nextDue().data().buyer();
            nextDue.detail.setText(s.nextDue().data().number() + (buyer == null ? "" : " – " + buyer));
        }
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
