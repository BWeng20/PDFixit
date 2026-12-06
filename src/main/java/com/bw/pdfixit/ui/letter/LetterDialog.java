package com.bw.pdfixit.ui.letter;

import com.bw.pdfixit.DocumentTypes;
import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Log;
import com.bw.pdfixit.Preferences;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.Party;
import com.bw.pdfixit.invoice.Role;
import com.bw.pdfixit.letter.LetterData;
import com.bw.pdfixit.letter.LetterDocument;
import com.bw.pdfixit.letter.LetterRenderer;
import com.bw.pdfixit.template.BlankTemplate;
import com.bw.pdfixit.template.Problem;
import com.bw.pdfixit.template.TemplateEngine;
import com.bw.pdfixit.template.TemplateFile;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.ui.wizard.WizardHost;
import com.bw.pdfixit.ui.invoice.DateField;
import com.bw.pdfixit.ui.invoice.FormPanel;
import com.bw.pdfixit.ui.invoice.LinesField;
import com.bw.pdfixit.ui.invoice.PagesView;
import com.bw.pdfixit.ui.invoice.PartyPanel;
import com.bw.pdfixit.ui.invoice.PresetChooser;
import com.bw.pdfixit.ui.invoice.TemplateStep;
import com.bw.pdfixit.ui.template.FieldMenu;
import com.bw.pdfixit.ui.template.LayoutEditorDialog;
import com.bw.pdfixit.ui.template.TemplateFiles;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Writes a letter on a letter template: on the left the template, sender, recipient and the text, on the right the
 * pages as they are printed, made again a moment after each change. "Finish" hands the PDF to the main window, where
 * it is saved. The PDF carries the data of the letter ({@link LetterData}), "Open letter" reads it again.<br>
 * The window is not modal: the main window can be used beside it.
 */
final class LetterDialog extends JDialog {

    private static final Locale[] LANGUAGES = {Locale.GERMAN, Locale.ENGLISH};

    private final WizardHost host;
    /**
     * The letter. The party panels write into its sender and recipient, the other fields are read by {@link #collect}.
     */
    private final LetterData data = new LetterData();

    private final JComboBox<Path> templates = new JComboBox<>();
    private final JComboBox<Locale> language = new JComboBox<>(LANGUAGES);
    private final JButton edit = new JButton(I18n.t("letter.template.edit"));
    private final PresetChooser senderChooser;
    private final JLabel senderSummary = new JLabel();
    private final PresetChooser recipientChooser;
    private final PartyPanel recipientPanel;
    private final DateField date = new DateField(I18n.getLocale());
    private final JTextField yourReference = new JTextField(10);
    private final JTextField ourReference = new JTextField(10);
    private final JTextField subject = new JTextField(30);
    private final JTextField salutation = new JTextField(30);
    private final JTextArea body = new JTextArea(14, 30);
    private final JTextField closing = new JTextField(30);
    private final LinesField signer = new LinesField(30);
    /**
     * The text the "Insert field" button writes into: the last of subject, salutation, text and closing that had the
     * focus.
     */
    private JTextComponent fieldTarget = body;

    private final PagesView pages = new PagesView();
    private final JPanel findings = new JPanel();
    private final JButton finish = new JButton(I18n.t("letter.finish"));

    /**
     * The template file and what it contains, null if none could be opened.
     */
    private Path templateFile;
    private TemplateFile.Template opened;

    private final Timer previewTimer = new Timer(400, e -> renderPreview());
    private int generation;
    /**
     * True while the fields are set from the data: that is no change of the user.
     */
    private boolean filling;

    private LetterDialog(WizardHost host) {
        super(host.window(), I18n.t("wizard.letter.title"), ModalityType.MODELESS);
        this.host = host;
        previewTimer.setRepeats(false);
        Preferences prefs = Preferences.getInstance();
        String lang = prefs.getString(Preferences.USER_PREF_LETTER_LANGUAGE, I18n.getLocale().getLanguage());
        data.language = "en".equals(lang) ? "en" : "de";
        data.date = LocalDate.now();
        data.salutation = I18n.t(printed(), "letter.default.salutation");
        data.closing = I18n.t(printed(), "letter.default.closing");
        // The sender of the last letters: the first seller of the parties.
        List<Party> sellers = InvoiceData.loadParties(host.partiesFile(Role.SELLER), Role.SELLER);
        if (!sellers.isEmpty())
            data.sender.copyFrom(sellers.get(0));
        data.signer = data.sender.contactName;

        senderChooser = new PresetChooser(Role.SELLER, host.partiesFile(Role.SELLER), data.sender, () -> {
            updateSender();
            changed();
        });
        recipientChooser = new PresetChooser(Role.BUYER, host.partiesFile(Role.BUYER), data.recipient, () -> {
            recipientPanel().reload();
            changed();
        });
        recipientPanel = new PartyPanel(false, I18n.t("editor.preset"), recipientChooser);
        recipientPanel.setParty(data.recipient);
        recipientPanel.setOnChange(() -> {
            recipientChooser.refreshButton();
            changed();
        });

        JPanel content = new JPanel(new BorderLayout(10, 10));
        content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        JScrollPane form = new JScrollPane(createForm(), ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        form.getVerticalScrollBar().setUnitIncrement(16);
        form.setPreferredSize(new Dimension(560, 600));
        content.add(form, BorderLayout.WEST);
        content.add(createPreview(), BorderLayout.CENTER);
        content.add(createButtons(), BorderLayout.SOUTH);
        setContentPane(content);

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        setSize(1280, 860);
        setMinimumSize(new Dimension(900, 500));

        fillFields();
        updateSender();
        String last = prefs.getString(Preferences.USER_PREF_LETTER_TEMPLATE, null);
        Path start = last != null && Files.isRegularFile(Path.of(last)) ? Path.of(last) : BlankTemplate.file(DocumentTypes.LETTER);
        fillTemplates(start);
        selectTemplate(start);
    }

    /**
     * Opens the dialog beside the main window.
     */
    static void show(WizardHost host) {
        show(host, null);
    }

    /**
     * Opens the dialog beside the main window with a letter that is written already in part, e.g. a payment reminder.
     *
     * @param start The values to start with; those that are null keep the defaults (e.g. salutation and closing). Its
     *              language is the printed one.
     */
    static void show(WizardHost host, LetterData start) {
        LetterDialog dialog = new LetterDialog(host);
        if (start != null)
            dialog.start(start);
        dialog.setLocationRelativeTo(dialog.getOwner());
        dialog.setVisible(true);
    }

    private void start(LetterData start) {
        // The language first: salutation and closing that aren't given are the defaults of it.
        if (start.language != null && !start.language.equals(data.language)) {
            data.language = "en".equals(start.language) ? "en" : "de";
            data.salutation = I18n.t(printed(), "letter.default.salutation");
            data.closing = I18n.t(printed(), "letter.default.closing");
        }
        if (start.sender.name != null)
            data.sender.copyFrom(start.sender);
        if (start.recipient.name != null)
            data.recipient.copyFrom(start.recipient);
        if (start.date != null)
            data.date = start.date;
        if (start.yourReference != null)
            data.yourReference = start.yourReference;
        if (start.ourReference != null)
            data.ourReference = start.ourReference;
        if (start.subject != null)
            data.subject = start.subject;
        if (start.salutation != null)
            data.salutation = start.salutation;
        if (start.body != null)
            data.body = start.body;
        if (start.closing != null)
            data.closing = start.closing;
        if (start.signer != null)
            data.signer = start.signer;
        else if (start.sender.name != null)
            data.signer = data.sender.contactName;
        fillFields();
        senderChooser.selectMatching();
        recipientChooser.selectMatching();
        recipientPanel.reload();
        updateSender();
        renderPreview();
    }

    private PartyPanel recipientPanel() {
        return recipientPanel;
    }

    private Locale printed() {
        return "en".equals(data.language) ? Locale.ENGLISH : Locale.GERMAN;
    }

    // ---------------------------------------------------------------------------------------------- form

    private JComponent createForm() {
        JPanel column = new JPanel();
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));

        FormPanel top = new FormPanel(false);
        top.section(I18n.t("letter.templateSection"));
        templates.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected,
                                                          boolean hasFocus) {
                Path p = (Path) value;
                String text = p == null ? "" : BlankTemplate.isBlank(DocumentTypes.LETTER, p) ? I18n.t("letter.template.blank")
                        : p.getFileName().toString();
                Component c = super.getListCellRendererComponent(list, text, index, isSelected, hasFocus);
                if (p != null && !BlankTemplate.isBlank(DocumentTypes.LETTER, p))
                    ((JComponent) c).setToolTipText(p.toString());
                return c;
            }
        });
        templates.addActionListener(e -> {
            if (!filling && templates.getSelectedItem() instanceof Path p && !p.equals(templateFile))
                selectTemplate(p);
        });
        JButton choose = new JButton(I18n.t("letter.template.choose"));
        choose.addActionListener(e -> {
            Path file = TemplateFiles.choose(this);
            if (file != null)
                selectTemplate(file);
        });
        edit.setToolTipText(I18n.t("letter.template.edit.tip"));
        edit.addActionListener(e -> editTemplate());
        JButton create = new JButton(I18n.t("letter.template.new"));
        create.setToolTipText(I18n.t("letter.template.new.tip"));
        create.addActionListener(e -> {
            Path file = LayoutEditorDialog.create(this, DocumentTypes.LETTER);
            if (file != null)
                selectTemplate(file);
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        buttons.add(choose);
        buttons.add(edit);
        buttons.add(create);
        top.row(I18n.t("letter.template"), templates);
        top.row("", buttons);
        language.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected,
                                                          boolean hasFocus) {
                return super.getListCellRendererComponent(list,
                        ((Locale) value).getDisplayLanguage(I18n.getLocale()), index, isSelected, hasFocus);
            }
        });
        language.setToolTipText(I18n.t("letter.language.tip"));
        language.addActionListener(e -> {
            if (!filling)
                languageChanged();
        });
        top.compactRow(I18n.t("letter.language"), language);

        top.section(I18n.t("letter.sender"));
        top.row(I18n.t("editor.preset"), senderChooser);
        top.row("", senderSummary);
        top.section(I18n.t("letter.recipient"));
        column.add(top);
        column.add(recipientPanel);

        FormPanel letter = new FormPanel(false);
        letter.section(I18n.t("letter.letter"));
        letter.pairRow(I18n.t("letter.yourReference"), yourReference, I18n.t("letter.ourReference"), ourReference,
                false);
        letter.compactRow(I18n.t("letter.date"), date);
        letter.row(I18n.t("letter.subject"), subject);
        letter.row(I18n.t("letter.salutation"), salutation);
        body.setLineWrap(true);
        body.setWrapStyleWord(true);
        JScrollPane bodyScroll = new JScrollPane(body);
        bodyScroll.setPreferredSize(new Dimension(300, body.getPreferredScrollableViewportSize().height));
        letter.row(I18n.t("letter.body"), bodyScroll);
        JButton insert = new JButton(I18n.t("template.text.insert"));
        insert.setToolTipText(I18n.t("letter.insert.tip"));
        insert.addActionListener(e -> FieldMenu.create(fieldTarget, DocumentTypes.LETTER.fields())
                .show(insert, 0, insert.getHeight()));
        JPanel insertRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        insertRow.add(insert);
        letter.row("", insertRow);
        letter.row(I18n.t("letter.closing"), closing);
        letter.row(I18n.t("letter.signer"), signer);
        column.add(letter);

        for (JTextComponent t : List.of(yourReference, ourReference, subject, salutation, body, closing, signer.area()))
            t.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    changed();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    changed();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    changed();
                }
            });
        for (JTextComponent t : List.of(subject, salutation, body, closing))
            t.addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    fieldTarget = t;
                }
            });
        date.addChangeListener(this::changed);
        return column;
    }

    private JComponent createPreview() {
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        JScrollPane scroll = new JScrollPane(pages);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        panel.add(scroll, BorderLayout.CENTER);
        findings.setLayout(new BoxLayout(findings, BoxLayout.Y_AXIS));
        panel.add(findings, BorderLayout.SOUTH);
        return panel;
    }

    private JComponent createButtons() {
        JButton open = new JButton(I18n.t("letter.open"));
        open.setToolTipText(I18n.t("letter.open.tip"));
        open.addActionListener(e -> openLetter());
        finish.setToolTipText(I18n.t("letter.finish.tip"));
        finish.addActionListener(e -> finishLetter());
        JButton close = new JButton(I18n.t("common.close"));
        close.addActionListener(e -> dispose());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        left.add(open);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        right.add(finish);
        right.add(close);
        JPanel row = new JPanel(new BorderLayout());
        row.add(left, BorderLayout.WEST);
        row.add(right, BorderLayout.EAST);
        getRootPane().setDefaultButton(null);
        return row;
    }

    /**
     * Shows the sender of the letter below its preset, or how to make one.
     */
    private void updateSender() {
        Party s = data.sender;
        if (s.name == null || s.name.isBlank()) {
            senderSummary.setText(I18n.t("letter.sender.none"));
            return;
        }
        List<String> parts = new ArrayList<>();
        for (String v : new String[]{s.name, s.street, ((s.zip == null ? "" : s.zip) + " " + (s.city == null ? "" : s.city)).trim()})
            if (v != null && !v.isBlank())
                parts.add(v.trim());
        senderSummary.setText(String.join(", ", parts));
        if (!filling && (data.signer == null || data.signer.isBlank()) && s.contactName != null) {
            filling = true;
            signer.area().setText(s.contactName);
            filling = false;
        }
    }

    /**
     * Shows the values of the letter in the fields.
     */
    private void fillFields() {
        filling = true;
        try {
            language.setSelectedItem(printed());
            date.setDate(data.date);
            yourReference.setText(nonNull(data.yourReference));
            ourReference.setText(nonNull(data.ourReference));
            subject.setText(nonNull(data.subject));
            salutation.setText(nonNull(data.salutation));
            body.setText(nonNull(data.body));
            body.setCaretPosition(0);
            closing.setText(nonNull(data.closing));
            signer.area().setText(nonNull(data.signer));
        } finally {
            filling = false;
        }
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }

    /**
     * Reads the fields into the letter. The parties are already there.
     */
    private void collect() {
        data.date = date.getDate();
        data.yourReference = yourReference.getText();
        data.ourReference = ourReference.getText();
        data.subject = subject.getText();
        data.salutation = salutation.getText();
        data.body = body.getText();
        data.closing = closing.getText();
        data.signer = signer.area().getText();
        data.language = ((Locale) language.getSelectedItem()).getLanguage();
    }

    /**
     * A salutation or closing that is still the default of the other language becomes the one of the new language.
     */
    private void languageChanged() {
        Locale before = printed();
        collect();
        Locale now = printed();
        filling = true;
        if (I18n.t(before, "letter.default.salutation").equals(salutation.getText()))
            salutation.setText(I18n.t(now, "letter.default.salutation"));
        if (I18n.t(before, "letter.default.closing").equals(closing.getText()))
            closing.setText(I18n.t(now, "letter.default.closing"));
        filling = false;
        changed();
    }

    private void changed() {
        if (!filling)
            previewTimer.restart();
    }

    // ---------------------------------------------------------------------------------------------- template

    /**
     * Fills the list of templates: the empty page, the last letter templates, the template of the letter.
     */
    private void fillTemplates(Path current) {
        filling = true;
        try {
            DefaultComboBoxModel<Path> model = new DefaultComboBoxModel<>();
            model.addElement(BlankTemplate.file(DocumentTypes.LETTER));
            for (String path : Preferences.getInstance().getRecentTemplates(DocumentTypes.LETTER)) {
                Path p = Path.of(path).toAbsolutePath();
                if (Files.isRegularFile(p))
                    model.addElement(p);
                else
                    Preferences.getInstance().removeRecentTemplate(DocumentTypes.LETTER, path);
            }
            if (current != null && model.getIndexOf(current) < 0)
                model.addElement(current);
            templates.setModel(model);
            templates.setSelectedItem(current);
        } finally {
            filling = false;
        }
    }

    /**
     * Opens a template for the letter. A template that can't be used (no template, a template of an invoice, a wrong
     * password) is not taken: the one before stays.
     */
    private void selectTemplate(Path file) {
        TemplateFile.Template t;
        try {
            if (BlankTemplate.isBlank(DocumentTypes.LETTER, file))
                BlankTemplate.create(DocumentTypes.LETTER);
            t = TemplateFiles.open(this, file);
        } catch (TemplateFile.NotATemplateException e) {
            if (JOptionPane.showConfirmDialog(this, I18n.t("template.notTemplate.create", file.getFileName()),
                    getTitle(), JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION) {
                Path created = LayoutEditorDialog.create(this, file, DocumentTypes.LETTER);
                if (created != null)
                    selectTemplate(created);
                return;
            }
            t = null;
        } catch (Exception e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("layoutEditor.openFailed", e.getMessage()), getTitle(),
                    JOptionPane.ERROR_MESSAGE);
            t = null;
        }
        if (t != null && !LetterDocument.ID.equals(t.layout().document)) {
            JOptionPane.showMessageDialog(this, I18n.t("letter.invoiceTemplate", file.getFileName()), getTitle(),
                    JOptionPane.WARNING_MESSAGE);
            t = null;
        }
        if (t == null) {
            // The list shows the template that is used.
            fillTemplates(templateFile);
            if (opened == null)
                pages.setMessage(I18n.t("letter.noTemplate"));
            return;
        }
        templateFile = file.toAbsolutePath();
        opened = t;
        if (!BlankTemplate.isBlank(DocumentTypes.LETTER, templateFile))
            Preferences.getInstance().addRecentTemplate(DocumentTypes.LETTER, templateFile.toString());
        fillTemplates(templateFile);
        renderPreview();
    }

    private void editTemplate() {
        if (templateFile == null)
            return;
        LayoutEditorDialog.edit(this, templateFile);
        // Read again, also if it was not saved: the file may have been saved before the editor was closed.
        Path file = templateFile;
        templateFile = null;
        selectTemplate(file);
    }

    // ---------------------------------------------------------------------------------------------- preview

    /**
     * Makes the pages of the letter in the background and shows them with the problems below.
     */
    private void renderPreview() {
        previewTimer.stop();
        if (opened == null)
            return;
        collect();
        final int gen = ++generation;
        final byte[] letterhead = opened.letterhead();
        final Layout layout = opened.layout();
        final LetterData copy;
        try {
            copy = LetterData.fromJson(data.toJson());
        } catch (Exception e) {
            Log.exception(e);
            return;
        }
        final Locale lang = printed();
        // As sharp as the zoom of the preview needs: the pages are not rendered twice.
        final float dpi = pages.renderDpi();
        new SwingWorker<Object[], Void>() {
            @Override
            protected Object[] doInBackground() throws Exception {
                TemplateEngine.Result r = LetterRenderer.render(letterhead, layout, copy, lang);
                PagesView.Rendered rendered = r.pdf() == null ? null : PagesView.render(r.pdf(), dpi);
                return new Object[]{r, rendered, LetterRenderer.check(copy)};
            }

            @Override
            @SuppressWarnings("unchecked")
            protected void done() {
                if (gen != generation)
                    return;
                try {
                    Object[] result = get();
                    TemplateEngine.Result r = (TemplateEngine.Result) result[0];
                    if (result[1] != null)
                        pages.setPages((PagesView.Rendered) result[1], null);
                    else
                        pages.setMessage(I18n.t("letter.noPreview"));
                    showFindings(r.problems(), (List<String>) result[2]);
                } catch (Exception e) {
                    Log.exception(e);
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    pages.setMessage(I18n.t("letter.failed", String.valueOf(cause.getMessage())));
                    showFindings(List.of(), List.of());
                }
            }
        }.execute();
    }

    private void showFindings(List<Problem> problems, List<String> letterProblems) {
        findings.removeAll();
        for (String p : letterProblems)
            findings.add(TemplateStep.row(TemplateStep.icon(Problem.Severity.ERROR), p));
        for (Problem p : problems)
            findings.add(TemplateStep.row(TemplateStep.icon(p.severity()), p.message()));
        findings.revalidate();
        findings.repaint();
    }

    // ---------------------------------------------------------------------------------------------- finish, open

    /**
     * Generates the letter and hands it to the main window, where it is saved. The dialog is closed then.
     */
    private void finishLetter() {
        if (opened == null)
            return;
        collect();
        List<String> problems = LetterRenderer.check(data);
        if (!problems.isEmpty()) {
            JOptionPane.showMessageDialog(this, String.join("\n", problems), getTitle(), JOptionPane.WARNING_MESSAGE);
            return;
        }
        data.template = BlankTemplate.isBlank(DocumentTypes.LETTER, templateFile) ? null : templateFile.getFileName().toString();
        final LetterData letter;
        try {
            letter = LetterData.fromJson(data.toJson());
        } catch (Exception e) {
            Log.exception(e);
            return;
        }
        finish.setEnabled(false);
        setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.WAIT_CURSOR));
        final byte[] letterhead = opened.letterhead();
        final Layout layout = opened.layout();
        final Locale lang = printed();
        new SwingWorker<LetterRenderer.Generated, Void>() {
            @Override
            protected LetterRenderer.Generated doInBackground() throws Exception {
                return LetterRenderer.generate(letterhead, layout, letter, lang);
            }

            @Override
            protected void done() {
                finish.setEnabled(true);
                setCursor(null);
                LetterRenderer.Generated g;
                try {
                    g = get();
                } catch (Exception e) {
                    Log.exception(e);
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    JOptionPane.showMessageDialog(LetterDialog.this, I18n.t("letter.failed", cause.getMessage()),
                            getTitle(), JOptionPane.ERROR_MESSAGE);
                    return;
                }
                if (g.pdf() == null) {
                    showFindings(g.render().problems(), List.of());
                    JOptionPane.showMessageDialog(LetterDialog.this, I18n.t("letter.errors"), getTitle(),
                            JOptionPane.WARNING_MESSAGE);
                    return;
                }
                Preferences prefs = Preferences.getInstance();
                prefs.set(Preferences.USER_PREF_LETTER_LANGUAGE, data.language);
                prefs.set(Preferences.USER_PREF_LETTER_TEMPLATE,
                        BlankTemplate.isBlank(DocumentTypes.LETTER, templateFile) ? null : templateFile.toString());
                if (host.openGenerated(g.pdf())) {
                    Window main = host.window();
                    dispose();
                    if (main != null)
                        main.toFront();
                }
            }
        }.execute();
    }

    /**
     * Reads a letter this program made, to change it. Its template is looked for by name among the last letter
     * templates and in the folder of the templates; if it is not found the letter gets the empty page.
     */
    private void openLetter() {
        JFileChooser chooser = new JFileChooser();
        String dir = Preferences.getInstance().getString(Preferences.USER_PREF_LAST_LETTER_DIR,
                Preferences.getInstance().getString(Preferences.USER_PREF_LAST_PDF_DIR, null));
        if (dir != null)
            chooser.setCurrentDirectory(new File(dir));
        chooser.setFileFilter(new FileNameExtensionFilter("PDF", "pdf"));
        chooser.setDialogTitle(I18n.t("letter.open"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION)
            return;
        Path file = chooser.getSelectedFile().toPath();
        if (file.getParent() != null)
            Preferences.getInstance().set(Preferences.USER_PREF_LAST_LETTER_DIR, file.getParent().toString());
        LetterData loaded;
        try {
            loaded = LetterRenderer.read(Files.readAllBytes(file));
        } catch (Exception e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("letter.openFailed", e.getMessage()), getTitle(),
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (loaded == null) {
            JOptionPane.showMessageDialog(this, I18n.t("letter.notLetter", file.getFileName()), getTitle(),
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        data.sender.copyFrom(loaded.sender);
        data.recipient.copyFrom(loaded.recipient);
        data.date = loaded.date;
        data.yourReference = loaded.yourReference;
        data.ourReference = loaded.ourReference;
        data.subject = loaded.subject;
        data.salutation = loaded.salutation;
        data.body = loaded.body;
        data.closing = loaded.closing;
        data.signer = loaded.signer;
        data.language = "en".equals(loaded.language) ? "en" : "de";
        fillFields();
        senderChooser.selectMatching();
        recipientChooser.selectMatching();
        recipientPanel.reload();
        updateSender();
        Path template = findTemplate(loaded.template);
        if (template == null) {
            JOptionPane.showMessageDialog(this, I18n.t("letter.templateMissing", loaded.template), getTitle(),
                    JOptionPane.INFORMATION_MESSAGE);
            template = BlankTemplate.file(DocumentTypes.LETTER);
        }
        if (template.equals(templateFile))
            renderPreview();
        else
            selectTemplate(template);
    }

    /**
     * The template file of a name: the empty page for none, else one of the last letter templates or one in the folder
     * of the templates. Null if there is none of that name.
     */
    private static Path findTemplate(String name) {
        if (name == null || name.isBlank())
            return BlankTemplate.file(DocumentTypes.LETTER);
        for (String path : Preferences.getInstance().getRecentTemplates(DocumentTypes.LETTER)) {
            Path p = Path.of(path);
            if (p.getFileName() != null && p.getFileName().toString().equals(name) && Files.isRegularFile(p))
                return p.toAbsolutePath();
        }
        Path folder = TemplateFiles.directory();
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.{pdf,PDF}")) {
                for (Path p : files)
                    if (p.getFileName().toString().equals(name))
                        return p.toAbsolutePath();
            } catch (Exception e) {
                Log.debug("Template folder can't be read: %s", e.getMessage());
            }
        }
        return null;
    }
}
