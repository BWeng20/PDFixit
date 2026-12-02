package com.bw.pdfixit.ui.template;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoice.TextTemplate;
import com.bw.pdfixit.template.model.LayoutField;

import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.text.JTextComponent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * The menu that inserts fields of the invoice into a text, see {@link TextTemplate}.
 */
public final class FieldMenu {

    /**
     * The fields of the invoice in groups: the name of the group and the ids of its fields.
     */
    static final String[][] GROUPS = {
            {"invoice", "number", "issueDate", "deliveryDate", "period", "periodStart", "periodEnd", "buyerReference",
                    "note", "vatExemptionReason", "lines", "totals", "page"},
            {"payment", "due", "dueDate", "paymentTerms", "paymentReference", "seller.accountHolder", "seller.iban",
                    "seller.bic", "paymentCode"},
            {"seller", "seller.address", "seller.name", "seller.street", "seller.zip", "seller.city", "seller.state",
                    "seller.country", "seller.vatId", "seller.taxId", "seller.email", "seller.contactName",
                    "seller.phone"},
            {"buyer", "buyer.customerId", "buyer.address", "buyer.name", "buyer.street", "buyer.zip", "buyer.city",
                    "buyer.state", "buyer.country", "buyer.vatId", "buyer.taxId", "buyer.email"}};

    private static final List<String> DATE_FORMATS = List.of("dd.MM.yyyy", "d. MMMM yyyy", "MMMM yyyy", "MM/yyyy",
            "yyyy");

    private FieldMenu() {
    }

    /**
     * A readable name of a field, e.g. "Verkäufer: Straße".
     */
    public static String fieldName(String id) {
        String label = I18n.t("print.label." + id);
        if (label.startsWith("["))
            return id;
        if ((id.startsWith("seller.") || id.startsWith("buyer.")) && !id.endsWith(".name") && !id.endsWith(".address")
                && !id.equals("seller.iban") && !id.equals("seller.bic") && !id.equals("seller.accountHolder"))
            return I18n.t("layoutEditor.group." + id.substring(0, id.indexOf('.'))) + ": " + label;
        return label;
    }

    /**
     * Creates the menu for a text.
     *
     * @param text   The chosen field replaces its selection.
     * @param fields The ids of the fields that can be used.
     */
    public static JPopupMenu create(JTextComponent text, Collection<String> fields) {
        JPopupMenu menu = new JPopupMenu();
        for (String[] group : GROUPS) {
            JMenu sub = new JMenu(I18n.t("layoutEditor.group." + group[0]));
            for (int i = 1; i < group.length; ++i)
                if (fields.contains(group[i]))
                    sub.add(item(text, group[i]));
            if (sub.getItemCount() > 0)
                menu.add(sub);
        }
        menu.addSeparator();
        JMenuItem optional = new JMenuItem(I18n.t("template.text.optional"));
        optional.setToolTipText(I18n.t("template.text.optional.tip"));
        optional.addActionListener(e -> {
            String selected = text.getSelectedText();
            text.replaceSelection("[" + (selected == null ? "" : selected) + "]");
            // Go on inside of the brackets.
            text.setCaretPosition(text.getCaretPosition() - 1);
            text.requestFocusInWindow();
        });
        menu.add(optional);
        return menu;
    }

    /**
     * The item of a field; for one that can have a format a menu with examples of them.
     */
    private static JMenuItem item(JTextComponent text, String id) {
        boolean amount = TextTemplate.DUE.equals(id);
        if (!amount && !TextTemplate.PERIOD.equals(id) && !TextTemplate.DATES.contains(id))
            return insert(text, fieldName(id), "{" + id + "}");
        JMenu menu = new JMenu(fieldName(id));
        menu.add(insert(text, I18n.t("template.text.defaultFormat"), "{" + id + "}"));
        LocalDate start = LocalDate.of(2026, 2, 1);
        LocalDate end = LocalDate.of(2026, 2, 28);
        Map<String, LocalDate> dates = Map.of("issueDate", end, "deliveryDate", end, "dueDate", end, "periodStart",
                start, "periodEnd", end);
        for (String format : amount ? TextTemplate.AMOUNT_FORMATS : DATE_FORMATS) {
            String field = "{" + id + ":" + format + "}";
            menu.add(insert(text, TextTemplate.parse(field, LayoutField.textFields())
                    .fill(Map.of(), dates, new BigDecimal("1234.5"), I18n.getLocale()), field));
        }
        return menu;
    }

    private static JMenuItem insert(JTextComponent text, String name, String field) {
        JMenuItem item = new JMenuItem(name);
        item.addActionListener(e -> {
            text.replaceSelection(field);
            text.requestFocusInWindow();
        });
        return item;
    }
}
