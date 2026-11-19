package com.bw.pdfixit.ui.invoice;

import com.bw.pdfixit.DocumentTypes;
import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.Party;
import com.bw.pdfixit.invoice.SampleInvoice;
import com.bw.pdfixit.template.TextTemplate;
import com.bw.pdfixit.ui.LafStyle;
import com.bw.pdfixit.ui.template.FieldMenu;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Edits the data of a seller or buyer. Changes are written directly into the party.<br>
 * Used by the invoice editor and the party settings.
 */
public class PartyPanel extends FormPanel {

    /**
     * @param field     The component with the text.
     * @param component The component in the form: the field, or a {@link LinesField} around it.
     * @param group    Field group the profile of the invoice must support, null if every profile has the field.
     * @param template True if the value is a {@link TextTemplate}.
     */
    private record Binding(JTextComponent field, JComponent component, InvoiceData.Field group, String toolTip,
                           Function<Party, String> getter, BiConsumer<Party, String> setter, boolean template) {
    }

    private final List<Binding> bindings = new ArrayList<>();
    private final JTextField nameField;
    private JTextField labelField;
    private Party party;
    private Party baseline;
    private Runnable onChange;
    private boolean updating;
    private Predicate<InvoiceData.Field> supported = f -> true;

    /**
     * @param seller        True for a seller: with tax number, contact and bank account.
     * @param headerCaption Caption of the header row.
     * @param header        Optional component shown in the first row, e.g. the preset chooser of the editor.
     */
    public PartyPanel(boolean seller, String headerCaption, JComponent header) {
        this(seller, headerCaption, header, false);
    }

    /**
     * @param withLabel True to show the label of a preset, which tells apart versions of the same party.
     */
    PartyPanel(boolean seller, String headerCaption, JComponent header, boolean withLabel) {
        if (header != null)
            row(headerCaption, header);
        if (withLabel) {
            labelField = field(null, 14, I18n.t("party.label.tip"),
                    p -> p.label, (p, v) -> p.label = v);
            row(I18n.t("party.label"), labelField);
        }
        InvoiceData.Field address = seller ? InvoiceData.Field.SELLER_ADDRESS : InvoiceData.Field.BUYER_DETAILS;
        InvoiceData.Field details = seller ? null : InvoiceData.Field.BUYER_DETAILS;
        InvoiceData.Field email = seller ? InvoiceData.Field.SELLER_EMAIL : InvoiceData.Field.BUYER_DETAILS;

        // Business terms of the specification for the help: seller / buyer. The e-mail address is written as
        // electronic address and as e-mail of the contact.
        nameField = field(null, 14, null, p -> p.name, (p, v) -> p.name = v, seller ? "BT-27" : "BT-44");
        row(I18n.t("party.name"), nameField);
        row(I18n.t("party.street"), field(address, 14, null, p -> p.street, (p, v) -> p.street = v, seller ? "BT-35" : "BT-50"));
        row(I18n.t("party.postcode"), field(address, 6, null, p -> p.zip, (p, v) -> p.zip = v, seller ? "BT-38" : "BT-53"),
                I18n.t("party.city"), field(address, 10, null, p -> p.city, (p, v) -> p.city = v, seller ? "BT-37" : "BT-52"));
        // As wide as the country below: in the same column, the other one is empty.
        row(I18n.t("party.state"), field(address, 3, I18n.t("party.state.tip"), p -> p.state, (p, v) -> p.state = v,
                seller ? "BT-39" : "BT-54"), "", new JLabel());
        row(I18n.t("party.country"), field(details, 3, I18n.t("party.country.tip"), p -> p.country, (p, v) -> p.country = v,
                        seller ? "BT-40" : "BT-55"),
                I18n.t("party.vatId"), field(details, 10, null, p -> p.vatId, (p, v) -> p.vatId = v, seller ? "BT-31" : "BT-48"));
        if (seller) {
            row(I18n.t("party.taxNumber"), field(null, 10, I18n.t("party.taxNumber.tip"),
                            p -> p.taxId, (p, v) -> p.taxId = v, "BT-32"),
                    I18n.t("party.email"), field(email, 10, null, p -> p.email, (p, v) -> p.email = v, "BT-34", "BT-43"));
            row(I18n.t("party.contact"), field(InvoiceData.Field.SELLER_CONTACT, 10, null, p -> p.contactName, (p, v) -> p.contactName = v, "BT-41"),
                    I18n.t("party.phone"), field(InvoiceData.Field.SELLER_CONTACT, 10, null, p -> p.phone, (p, v) -> p.phone = v, "BT-42"));
            section(I18n.t("party.bankAccount"));
            row("IBAN", field(InvoiceData.Field.BANK_ACCOUNT, 14, null,
                            p -> p.iban == null ? null : InvoiceDialog.formatIban(p.iban), (p, v) -> p.iban = v, "BT-84"),
                    I18n.t("party.bic"), field(InvoiceData.Field.ACCOUNT_DETAILS, 8, null, p -> p.bic, (p, v) -> p.bic = v, "BT-86"));
            row(I18n.t("party.accountHolder"), field(InvoiceData.Field.ACCOUNT_DETAILS, 14, null,
                    p -> p.accountHolder, (p, v) -> p.accountHolder = v, "BT-85"));
        } else {
            row(I18n.t("party.email"), field(email, 14, null, p -> p.email, (p, v) -> p.email = v, "BT-49", "BT-58"));
            row(I18n.t("print.label.buyer.customerId"), customerId(), "", new JLabel());
        }
        if (withLabel) {
            addTemplates();
            section(I18n.t("party.paymentAsBuyer"));
            row(I18n.t("print.label.buyer.customerId"), customerId(), "", new JLabel());
            LinesField terms = new LinesField(14);
            bind(new Binding(terms.area(), terms, null, I18n.t("party.terms.tip"), p -> p.paymentTerms,
                    (p, v) -> p.paymentTerms = v, false));
            row(I18n.t("party.terms"), terms);
            row(I18n.t("party.daysUntilDue"), field(null, 6, I18n.t("party.daysUntilDue.tip"),
                    p -> p.paymentDays == null ? null : String.valueOf(p.paymentDays), (p, v) -> p.paymentDays = parseDays(v)));
        }
        setParty(null);
    }

    private JTextField customerId() {
        return field(InvoiceData.Field.BUYER_DETAILS, 3, null, p -> p.customerId, (p, v) -> p.customerId = v, "BT-46");
    }

    /**
     * Adds the text templates of a seller, and below them an example of the one that is edited (or its error).
     */
    private void addTemplates() {
        section(I18n.t("party.templates"));
        InvoiceData sample = SampleInvoice.create(3);
        sample.totals();
        // The text comes from the user: never as HTML.
        JLabel example = new JLabel(" ");
        example.putClientProperty("html.disable", Boolean.TRUE);
        LafStyle.foreground(example, "Label.disabledForeground");
        // A long text doesn't make the form wider.
        example.setPreferredSize(new Dimension(10, example.getPreferredSize().height));
        // The reference is for the bank, it has one line.
        JTextField reference = new JTextField(14);
        LinesField terms = new LinesField(14);
        LinesField note = new LinesField(14);
        templateRow("paymentCode.text", new Binding(reference, reference, null, I18n.t("party.templates.tip"),
                p -> p.referenceTemplate, (p, v) -> p.referenceTemplate = v, true), sample, example);
        templateRow("party.terms", new Binding(terms.area(), terms, null, I18n.t("party.templates.tip"),
                p -> p.termsTemplate, (p, v) -> p.termsTemplate = v, true), sample, example);
        templateRow("editor.note", new Binding(note.area(), note, null, I18n.t("party.templates.tip"),
                p -> p.noteTemplate, (p, v) -> p.noteTemplate = v, true), sample, example);
        row("", example);
    }

    private void templateRow(String caption, Binding b, InvoiceData sample, JLabel example) {
        bind(b);
        JTextComponent f = b.field;
        f.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                showExample(b, sample, example);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                showExample(b, sample, example);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                showExample(b, sample, example);
            }
        });
        f.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                showExample(b, sample, example);
            }
        });
        JButton insert = new JButton(I18n.t("template.text.insert"));
        insert.setToolTipText(I18n.t("template.text.insert.tip"));
        insert.setFocusable(false);
        insert.addActionListener(e -> {
            if (f.isEnabled())
                FieldMenu.create(f, InvoiceData.TEMPLATE_FIELDS, DocumentTypes.INVOICE.fields()).show(insert, 0, insert.getHeight());
        });
        JPanel panel = new JPanel(new BorderLayout(6, 0));
        panel.add(b.component, BorderLayout.CENTER);
        // It doesn't grow with the lines of the text.
        JPanel button = new JPanel(new BorderLayout());
        button.add(insert, BorderLayout.NORTH);
        panel.add(button, BorderLayout.EAST);
        row(I18n.t(caption), panel);
    }

    /**
     * Shows the text of a template for a made-up invoice, or the error of the template. Not while the fields are
     * filled: the last one would be shown.
     */
    private void showExample(Binding b, InvoiceData sample, JLabel example) {
        String error = templateError(b);
        String template = b.field.getText();
        example.setText(updating || template.isBlank() ? " "
                : error != null ? error : I18n.t("party.templates.example", sample.fill(template).replace("\n", " | ")));
        example.setToolTipText(null);
        mark(b);
    }

    /**
     * @return What is wrong with a template, null if nothing is or the field is none.
     */
    private String templateError(Binding b) {
        if (!b.template || b.field.getText().isBlank())
            return null;
        try {
            TextTemplate.parse(b.field.getText(), InvoiceData.templateFields());
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    /**
     * @return The number of days, null if the text is no number from 0 to 9999.
     */
    private static Integer parseDays(String text) {
        String t = text == null ? "" : text.trim();
        return t.matches("\\d{1,4}") ? Integer.valueOf(t) : null;
    }

    /**
     * Called after each change by the user.
     */
    public void setOnChange(Runnable onChange) {
        this.onChange = onChange;
    }

    JTextField getNameField() {
        return nameField;
    }

    /**
     * The label field, null if the panel was created without one.
     */
    JTextField getLabelField() {
        return labelField;
    }

    /**
     * Disables the fields the profile of the invoice doesn't have. Their values are kept, but not written.
     */
    void setSupported(Predicate<InvoiceData.Field> supported) {
        this.supported = supported;
        updateEnabled();
    }

    /**
     * Shows and edits this party. Null clears and disables the fields.
     */
    public void setParty(Party party) {
        this.party = party;
        reload();
    }

    /**
     * The values to compare with: fields that differ get marked. Null marks nothing.
     */
    void setBaseline(Party baseline) {
        this.baseline = baseline;
        bindings.forEach(this::mark);
    }

    /**
     * The values shown now are the ones to compare with: nothing is marked until the user changes something again.
     */
    void captureBaseline() {
        setBaseline(party == null ? null : party.copy());
    }

    private void mark(Binding b) {
        boolean modified = party != null && baseline != null
                && !Outline.same(b.getter.apply(party), b.getter.apply(baseline));
        Outline.apply(b.component, templateError(b) != null, modified);
    }

    /**
     * Shows the values of the party again, e.g. after it was changed from outside.
     */
    public void reload() {
        updating = true;
        try {
            for (Binding b : bindings) {
                String v = party == null ? null : b.getter.apply(party);
                b.field.setText(v == null ? "" : v);
                b.field.setCaretPosition(0);
            }
        } finally {
            updating = false;
        }
        bindings.forEach(this::mark);
        updateEnabled();
    }

    private void updateEnabled() {
        for (Binding b : bindings) {
            boolean ok = b.group == null || supported.test(b.group);
            b.component.setEnabled(party != null && ok);
            b.component.setToolTipText(ok ? b.toolTip : I18n.t("party.notInProfile"));
        }
    }

    /**
     * @param ids Business terms of the value, their help is added to the tool tip.
     */
    private JTextField field(InvoiceData.Field group, int columns, String toolTip, Function<Party, String> getter,
                             BiConsumer<Party, String> setter, String... ids) {
        JTextField f = new JTextField(columns);
        bind(new Binding(f, f, group, TermHelp.combine(toolTip, ids), getter, setter, false));
        return f;
    }

    private void bind(Binding b) {
        bindings.add(b);
        b.field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                changed(b);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                changed(b);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                changed(b);
            }
        });
    }

    private void changed(Binding b) {
        if (updating || party == null)
            return;
        String v = b.field.getText();
        b.setter.accept(party, v.isBlank() ? null : v);
        mark(b);
        if (onChange != null)
            onChange.run();
    }
}
