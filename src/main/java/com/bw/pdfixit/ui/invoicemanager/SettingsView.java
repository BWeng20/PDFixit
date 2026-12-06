package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoice.Party;
import com.bw.pdfixit.invoicemanager.Business;
import com.bw.pdfixit.invoicemanager.ReminderLevel;
import com.bw.pdfixit.ui.LafStyle;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * The settings of the business: name, invoice and customer numbers, payment, the levels of payment reminders, the own
 * identities (sellers) and the data (backup, close). Changes are kept until they are saved or discarded; the window
 * asks before they would be lost (see {@link #isChanged}).
 */
final class SettingsView extends JPanel {

    private final JTextField name = new JTextField(30);
    private final JLabel folder = new JLabel();
    private final JTextField invoicePattern = new JTextField(20);
    private final JSpinner nextInvoice = new JSpinner(new SpinnerNumberModel(1, 1, 99_999_999, 1));
    private final JLabel invoiceExample = new JLabel();
    private final JTextField customerPattern = new JTextField(20);
    private final JSpinner nextCustomer = new JSpinner(new SpinnerNumberModel(1, 1, 99_999_999, 1));
    private final JLabel customerExample = new JLabel();
    private final JSpinner paymentDays = new JSpinner(new SpinnerNumberModel(14, 0, 365, 1));
    private final JTextField interestRate = new JTextField(6);
    /**
     * The levels of payment reminders as they are edited; the one shown is {@link #shownLevel}.
     */
    private final List<ReminderLevel> levels = new ArrayList<>();
    private int shownLevel = -1;
    private final JComboBox<String> level = new JComboBox<>();
    private final JSpinner levelDays = new JSpinner(new SpinnerNumberModel(14, 0, 365, 1));
    private final JSpinner deadlineDays = new JSpinner(new SpinnerNumberModel(7, 0, 365, 1));
    private final JTextField levelFee = new JTextField(8);
    private final JTextField levelSubject = new JTextField(40);
    private final JTextArea levelText = new JTextArea(7, 50);
    private final JButton removeLevel = new JButton(I18n.t("manager.settings.reminder.remove"));
    private final JLabel identities = new JLabel();
    private final JLabel problem = new JLabel(" ");
    private final JButton save = new JButton(I18n.t("manager.settings.save"));
    private final JButton discard = new JButton(I18n.t("manager.settings.discard"));
    private final InvoiceManagerWindow window;
    /**
     * The values as they were loaded or saved, see {@link #snapshot()}.
     */
    private String loaded = "";
    private boolean loading;

    SettingsView(InvoiceManagerWindow window) {
        super(new BorderLayout());
        this.window = window;
        setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));
        JPanel form = new JPanel(new GridBagLayout());
        int row = 0;
        row = section(form, row, I18n.t("manager.settings.general"));
        row = row(form, row, I18n.t("manager.settings.name"), name);
        JButton openFolder = new JButton(I18n.t("manager.openFolder"));
        openFolder.addActionListener(e -> InvoiceTable.openWithSystem(this, window.business().folder()));
        row = row(form, row, I18n.t("manager.settings.folder"), line(folder, openFolder));

        row = section(form, row, I18n.t("manager.settings.invoiceNumbers"));
        row = row(form, row, I18n.t("manager.settings.pattern"), line(invoicePattern, new JLabel(I18n.t("manager.settings.pattern.help"))));
        row = row(form, row, I18n.t("manager.settings.nextInvoice", String.valueOf(LocalDate.now().getYear())), line(nextInvoice, invoiceExample));

        row = section(form, row, I18n.t("manager.settings.customerNumbers"));
        row = row(form, row, I18n.t("manager.settings.pattern"), customerPattern);
        row = row(form, row, I18n.t("manager.settings.nextCustomer"), line(nextCustomer, customerExample));

        row = section(form, row, I18n.t("manager.settings.payment"));
        row = row(form, row, I18n.t("manager.settings.paymentDays"),
                line(paymentDays, new JLabel(I18n.t("manager.settings.paymentDays.help"))));
        interestRate.setToolTipText(I18n.t("manager.settings.interest.tip"));
        row = row(form, row, I18n.t("manager.settings.interest"),
                line(interestRate, new JLabel(I18n.t("manager.settings.interest.help"))));

        row = section(form, row, I18n.t("manager.settings.reminders"));
        JButton addLevel = new JButton(I18n.t("manager.settings.reminder.add"));
        addLevel.addActionListener(e -> addLevel());
        removeLevel.addActionListener(e -> removeLevel());
        level.addActionListener(e -> showLevel(level.getSelectedIndex()));
        row = row(form, row, I18n.t("manager.settings.reminder.level"), line(level, addLevel, removeLevel));
        row = row(form, row, I18n.t("manager.settings.reminder.days"),
                line(levelDays, new JLabel(I18n.t("manager.settings.reminder.days.help"))));
        row = row(form, row, I18n.t("manager.settings.reminder.deadline"),
                line(deadlineDays, new JLabel(I18n.t("manager.settings.reminder.deadline.help"))));
        row = row(form, row, I18n.t("manager.settings.reminder.fee"),
                line(levelFee, new JLabel(I18n.t("manager.settings.reminder.fee.help"))));
        row = row(form, row, I18n.t("manager.settings.reminder.subject"), levelSubject);
        levelText.setLineWrap(true);
        levelText.setWrapStyleWord(true);
        row = row(form, row, I18n.t("manager.settings.reminder.text"), new JScrollPane(levelText));
        JLabel fields = new JLabel(I18n.t("manager.settings.reminder.fields",
                "{" + String.join("}, {", ReminderLevel.FIELDS) + "}"));
        LafStyle.font(fields, "Label.font", Font.PLAIN, 0.9f);
        JButton preview = new JButton(I18n.t("manager.settings.reminder.preview"));
        preview.setToolTipText(I18n.t("manager.settings.reminder.preview.tip"));
        preview.addActionListener(e -> preview());
        row = row(form, row, "", line(preview, fields));

        row = section(form, row, I18n.t("manager.settings.identities"));
        JButton editIdentities = new JButton(I18n.t("manager.settings.editIdentities"));
        editIdentities.setToolTipText(I18n.t("manager.settings.editIdentities.tip"));
        editIdentities.addActionListener(e -> window.editIdentities());
        row = row(form, row, "", line(identities, editIdentities));

        row = section(form, row, I18n.t("manager.settings.data"));
        JButton backup = new JButton(I18n.t("manager.settings.backup"));
        backup.setToolTipText(I18n.t("manager.settings.backup.tip"));
        backup.addActionListener(e -> window.backup());
        JButton close = new JButton(I18n.t("manager.settings.close"));
        close.setToolTipText(I18n.t("manager.settings.close.tip"));
        close.addActionListener(e -> window.closeBusinessByUser());
        row = row(form, row, "", line(backup, close));

        GridBagConstraints gc = new GridBagConstraints();
        gc.gridy = row;
        gc.weighty = 1;
        form.add(new JPanel(), gc);
        JScrollPane scroll = new JScrollPane(form);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);

        save.addActionListener(e -> window.saveSettings(this));
        discard.setToolTipText(I18n.t("manager.settings.discard.tip"));
        discard.addActionListener(e -> window.discardSettings());
        JPanel bottom = new JPanel(new BorderLayout(12, 0));
        bottom.add(problem, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        buttons.add(discard);
        buttons.add(save);
        bottom.add(buttons, BorderLayout.EAST);
        add(bottom, BorderLayout.SOUTH);

        DocumentListener update = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updateExamples();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updateExamples();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updateExamples();
            }
        };
        for (JTextComponent t : new JTextComponent[]{name, invoicePattern, customerPattern, interestRate, levelFee,
                levelSubject, levelText})
            t.getDocument().addDocumentListener(update);
        for (JSpinner sp : new JSpinner[]{nextInvoice, nextCustomer, paymentDays, levelDays, deadlineDays})
            sp.addChangeListener(e -> updateExamples());
    }

    private static JPanel line(JComponent... components) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        for (JComponent c : components)
            p.add(c);
        return p;
    }

    private static int section(JPanel form, int row, String title) {
        JLabel label = new JLabel(title);
        LafStyle.font(label, "Label.font", Font.BOLD, 1f);
        GridBagConstraints gc = new GridBagConstraints();
        gc.gridy = row;
        gc.gridwidth = 2;
        gc.anchor = GridBagConstraints.WEST;
        gc.insets = new Insets(row == 0 ? 0 : 16, 0, 6, 0);
        form.add(label, gc);
        return row + 1;
    }

    private static int row(JPanel form, int row, String caption, JComponent field) {
        GridBagConstraints gc = new GridBagConstraints();
        gc.gridy = row;
        gc.anchor = GridBagConstraints.WEST;
        gc.insets = new Insets(3, 12, 3, 12);
        form.add(new JLabel(caption), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        gc.insets = new Insets(3, 0, 3, 0);
        form.add(field, gc);
        return row + 1;
    }

    /**
     * Shows the settings of the business.
     */
    void load(Business m, List<Party> sellers) {
        loading = true;
        int year = LocalDate.now().getYear();
        name.setText(m.name);
        folder.setText(m.folder().toString());
        invoicePattern.setText(m.invoicePattern);
        nextInvoice.setValue(m.nextInvoiceCounter(year));
        customerPattern.setText(m.customerPattern);
        nextCustomer.setValue(m.lastCustomerNumber + 1);
        paymentDays.setValue(m.paymentDays);
        interestRate.setText(m.interestRate == null ? "" : InvoiceTable.amountFormat().format(m.interestRate));
        levels.clear();
        levels.addAll(m.reminderLevels);
        shownLevel = -1;
        fillLevels(0);
        StringBuilder names = new StringBuilder();
        for (Party p : sellers) {
            if (!names.isEmpty())
                names.append(", ");
            names.append(p.displayName());
        }
        identities.setText(names.isEmpty() ? I18n.t("manager.settings.noIdentity") : names.toString());
        loading = false;
        loaded = snapshot();
        updateExamples();
    }

    /**
     * True if a value differs from the one that was loaded or saved.
     */
    boolean isChanged() {
        return !loaded.equals(snapshot());
    }

    /**
     * All values in one text, to see whether something was changed.
     */
    private String snapshot() {
        keepLevel();
        StringBuilder sb = new StringBuilder();
        for (Object o : new Object[]{name.getText(), invoicePattern.getText(), nextInvoice.getValue(),
                customerPattern.getText(), nextCustomer.getValue(), paymentDays.getValue(), interestRate.getText().trim()})
            sb.append(o).append('\u0000');
        for (ReminderLevel l : levels)
            sb.append(l.days()).append('|').append(l.deadlineDays()).append('|')
                    .append(l.fee().stripTrailingZeros().toPlainString()).append('|').append(l.subject()).append('|')
                    .append(l.text()).append('\u0000');
        return sb.toString();
    }

    /**
     * Takes over the values into the business (not saved).
     *
     * @return False if a value is wrong, nothing was changed then.
     */
    boolean apply(Business m) {
        if (problem() != null)
            return false;
        int year = LocalDate.now().getYear();
        m.name = name.getText().trim();
        m.invoicePattern = invoicePattern.getText().trim();
        m.setNextInvoiceCounter(year, (Integer) nextInvoice.getValue());
        m.customerPattern = customerPattern.getText().trim();
        m.lastCustomerNumber = (Integer) nextCustomer.getValue() - 1;
        m.paymentDays = (Integer) paymentDays.getValue();
        m.interestRate = amount(interestRate.getText());
        if (m.interestRate != null && m.interestRate.signum() == 0)
            m.interestRate = null;
        keepLevel();
        m.reminderLevels = List.copyOf(levels);
        return true;
    }

    /**
     * An amount as the user typed it, with a decimal comma or point; null if the field is empty or it is no amount.
     */
    static BigDecimal amount(String text) {
        String s = text.replace(" ", "").replace("\u00a0", "").trim();
        if (s.isEmpty())
            return null;
        // 1.234,56 or 1,234.56: the last separator is the decimal one.
        int comma = s.lastIndexOf(','), dot = s.lastIndexOf('.');
        if (comma > dot)
            s = s.replace(".", "").replace(',', '.');
        else
            s = s.replace(",", "");
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * The level that is shown, as it is edited; null if there is none.
     */
    ReminderLevel shownLevel() {
        keepLevel();
        return shownLevel < 0 || shownLevel >= levels.size() ? null : levels.get(shownLevel);
    }

    private void preview() {
        ReminderLevel l = shownLevel();
        if (l != null)
            window.previewReminder(l, shownLevel + 1, amount(interestRate.getText()));
    }

    // ---------------------------------------------------------------- reminder levels

    /**
     * Fills the list of levels and shows one of them.
     */
    private void fillLevels(int show) {
        shownLevel = -1;
        level.removeAllItems();
        for (int i = 1; i <= levels.size(); ++i)
            level.addItem(I18n.t("manager.settings.reminder.levelName", i));
        removeLevel.setEnabled(levels.size() > 1);
        if (!levels.isEmpty())
            level.setSelectedIndex(Math.min(show, levels.size() - 1));
    }

    /**
     * Shows a level, after the shown one is kept.
     */
    private void showLevel(int index) {
        if (index < 0 || index == shownLevel)
            return;
        keepLevel();
        shownLevel = index;
        ReminderLevel l = levels.get(index);
        boolean wasLoading = loading;
        loading = true;
        levelDays.setValue(l.days());
        deadlineDays.setValue(l.deadlineDays());
        levelFee.setText(l.fee().signum() == 0 ? "" : InvoiceTable.amountFormat().format(l.fee()));
        levelSubject.setText(l.subject());
        levelText.setText(l.text());
        levelText.setCaretPosition(0);
        loading = wasLoading;
        updateExamples();
    }

    /**
     * Takes the fields into the level that is shown.
     */
    private void keepLevel() {
        if (shownLevel < 0 || shownLevel >= levels.size())
            return;
        if (loading)
            return;
        BigDecimal fee = amount(levelFee.getText());
        levels.set(shownLevel, new ReminderLevel((Integer) levelDays.getValue(), (Integer) deadlineDays.getValue(),
                fee == null || fee.signum() < 0 ? BigDecimal.ZERO : fee, levelSubject.getText().trim(),
                levelText.getText()));
    }

    /**
     * A new last level, a copy of the last one.
     */
    private void addLevel() {
        keepLevel();
        ReminderLevel last = levels.isEmpty() ? ReminderLevel.defaults().get(0) : levels.get(levels.size() - 1);
        levels.add(last);
        fillLevels(levels.size() - 1);
        updateExamples();
    }

    /**
     * Removes the last level; there is at least one.
     */
    private void removeLevel() {
        if (levels.size() <= 1)
            return;
        keepLevel();
        levels.remove(levels.size() - 1);
        fillLevels(Math.min(shownLevel, levels.size() - 1));
        updateExamples();
    }

    private String problem() {
        if (name.getText().isBlank())
            return I18n.t("manager.problem.name");
        if (!Business.isValidPattern(invoicePattern.getText()) || !Business.isValidPattern(customerPattern.getText()))
            return I18n.t("manager.problem.pattern");
        BigDecimal rate = amount(interestRate.getText());
        if (!interestRate.getText().isBlank() && (rate == null || rate.signum() < 0 || rate.compareTo(BigDecimal.valueOf(100)) > 0))
            return I18n.t("manager.problem.interest");
        BigDecimal fee = amount(levelFee.getText());
        if (!levelFee.getText().isBlank() && (fee == null || fee.signum() < 0))
            return I18n.t("manager.problem.fee");
        return null;
    }

    private void updateExamples() {
        if (loading)
            return;
        int year = LocalDate.now().getYear();
        String p = problem();
        boolean changed = isChanged();
        problem.setText(p != null ? p : changed ? I18n.t("manager.settings.unsaved") : " ");
        save.setEnabled(p == null && changed);
        discard.setEnabled(changed);
        window.settingsChanged(changed);
        invoiceExample.setText(Business.isValidPattern(invoicePattern.getText())
                ? I18n.t("manager.settings.example", Business.format(invoicePattern.getText().trim(), year, (Integer) nextInvoice.getValue())) : "");
        customerExample.setText(Business.isValidPattern(customerPattern.getText())
                ? I18n.t("manager.settings.example", Business.format(customerPattern.getText().trim(), year, (Integer) nextCustomer.getValue())) : "");
    }
}
