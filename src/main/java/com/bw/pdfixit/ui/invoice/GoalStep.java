package com.bw.pdfixit.ui.invoice;

import com.bw.pdfixit.DocumentTypes;
import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Log;
import com.bw.pdfixit.Preferences;
import com.bw.pdfixit.template.BlankTemplate;
import com.bw.pdfixit.template.PaperSetup;
import com.bw.pdfixit.template.TemplateFile;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.PageSize;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.ui.HtmlLabel;
import com.bw.pdfixit.ui.RoundSvgButton;
import com.bw.pdfixit.ui.template.LayoutEditorDialog;
import com.bw.pdfixit.ui.template.PaperPanel;
import com.bw.pdfixit.ui.template.TemplateFiles;
import com.bw.pdfixit.ui.wizard.WizardStep;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Step 1: where the data of the invoice come from (entered new, or an XML file to start with), with the kind of
 * document and the profile, and where its pages come from (an empty page without letterhead with its paper, a template,
 * or an existing PDF the invoice is attached to). Each pair of answers is possible; the following steps follow from
 * them. The controls of an answer can only be used while it is selected. The source of the pages is remembered for
 * the next invoice.
 */
final class GoalStep implements WizardStep {

    private final InvoiceWizardSession session;
    private final JPanel component = new JPanel(new BorderLayout(0, 10));

    /**
     * The choices of both boxes; they are as wide as the widest, so all controls start at the same place.
     */
    private final List<JRadioButton> choices = new ArrayList<>();
    private final JRadioButton dataNew = choice("wizard.goal.dataNew");
    private final JRadioButton dataXml = choice("wizard.goal.dataXml");
    private final JLabel xmlName = new JLabel(" ");
    private boolean xmlLoaded;

    private final JRadioButton blank = choice("wizard.goal.blank");
    private final JRadioButton onTemplate = choice("wizard.goal.template");
    private final JRadioButton add = choice("wizard.goal.add");
    /**
     * The paper of the empty page.
     */
    private final PaperPanel paper = new PaperPanel(null);
    /**
     * The layout of the empty page as it was before its paper was changed here, null if it wasn't. Each change starts
     * with it: trying several sizes doesn't change the positions again and again.
     */
    private byte[] original;
    /**
     * The last templates and those in the folder of the templates, as paths.
     */
    private final JComboBox<String> templates = new JComboBox<>();
    private final JLabel pdfName = new JLabel(" ");
    private boolean filling;

    GoalStep(InvoiceWizardSession session) {
        this.session = session;

        ButtonGroup data = new ButtonGroup();
        data.add(dataNew);
        data.add(dataXml);
        dataNew.setSelected(true);
        JButton browseXml = browse("wizard.goal.browseXml");
        browseXml.addActionListener(e -> chooseXml());
        // Back to new data: what was read from the file is dropped.
        dataNew.addActionListener(e -> {
            if (xmlLoaded)
                startNew();
        });
        // Without a file "from XML" can't be chosen: the browser comes first.
        dataXml.addActionListener(e -> {
            if (!xmlLoaded) {
                dataNew.setSelected(true);
                chooseXml();
            }
        });

        ButtonGroup pages = new ButtonGroup();
        pages.add(blank);
        pages.add(onTemplate);
        pages.add(add);
        blank.addActionListener(e -> select(InvoiceWizardSession.Pages.BLANK));
        onTemplate.addActionListener(e -> selectTemplate());
        add.addActionListener(e -> {
            if (session.existingPdf == null)
                choosePdf();
            else
                select(InvoiceWizardSession.Pages.EXISTING);
        });
        paper.setOnChange(() -> {
            if (!filling)
                changePaper();
        });
        templates.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected,
                                                          boolean cellHasFocus) {
                String text = " ";
                if (value != null) {
                    Path file = Path.of((String) value);
                    text = file.getFileName() + (file.getParent() == null ? "" : "   (" + file.getParent() + ")");
                }
                return super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus);
            }
        });
        // The width of a usual entry; it goes through the renderer, so it is a path.
        templates.setPrototypeDisplayValue(Path.of(System.getProperty("user.home"), "PDFixit",
                "Briefbogen der Firma - Vorlage.pdf").toString());
        templates.addActionListener(e -> {
            if (!filling)
                selectTemplate();
        });
        JButton browseTemplate = browse("wizard.goal.browseTemplate");
        browseTemplate.addActionListener(e -> {
            Path file = TemplateFiles.choose(component);
            if (file != null)
                chooseTemplate(file);
        });
        JButton newTemplate = new JButton(I18n.t("wizard.goal.newTemplate"));
        newTemplate.setToolTipText(I18n.t("menu.wizards.newTemplate.tip"));
        newTemplate.addActionListener(e -> {
            Path file = LayoutEditorDialog.create(SwingUtilities.getWindowAncestor(component), DocumentTypes.INVOICE);
            if (file != null)
                chooseTemplate(file);
        });
        JButton browsePdf = browse("wizard.goal.browsePdf");
        browsePdf.addActionListener(e -> choosePdf());

        JPanel dataBox = box(I18n.t("wizard.goal.data"));
        // Type and profile first, their captions at the edge of the choices; the choices below them, apart.
        int edge = dataNew.getInsets().left;
        JPanel kind = new JPanel(new GridBagLayout());
        GridBagConstraints k = new GridBagConstraints();
        k.anchor = GridBagConstraints.WEST;
        k.insets = new Insets(0, edge, 0, 8);
        kind.add(new JLabel(I18n.t("editor.type")), k);
        k.fill = GridBagConstraints.HORIZONTAL;
        k.weightx = 1;
        k.insets = new Insets(0, 0, 0, 18);
        kind.add(session.fields.documentType(), k);
        k.fill = GridBagConstraints.NONE;
        k.weightx = 0;
        k.insets = new Insets(0, 0, 0, 8);
        kind.add(new JLabel(I18n.t("editor.profile")), k);
        k.fill = GridBagConstraints.HORIZONTAL;
        k.weightx = 1;
        k.insets = new Insets(0, 0, 0, 0);
        kind.add(session.fields.profile(), k);
        HtmlLabel profileHint = new HtmlLabel(I18n.t("wizard.goal.profileHint"));
        profileHint.setForeground(UIManager.getColor("Label.disabledForeground"));
        dataBox.add(kind, line(new Insets(6, 0, 0, 0)));
        dataBox.add(profileHint, line(new Insets(6, edge, 0, 0)));
        dataBox.add(Box.createVerticalStrut(8), line(new Insets(0, 0, 0, 0)));
        option(dataBox, dataNew, null);
        option(dataBox, dataXml, I18n.t("wizard.goal.xmlHint"), browseXml, xmlName);

        JPanel pagesBox = box(I18n.t("wizard.goal.pages"));
        option(pagesBox, blank, I18n.t("wizard.goal.blankHint"), new JLabel(I18n.t("wizard.goal.paper")), paper);
        option(pagesBox, onTemplate, null, templates, browseTemplate, newTemplate);
        option(pagesBox, add, I18n.t("wizard.goal.addHint"), browsePdf, pdfName);

        JPanel both = new JPanel();
        both.setLayout(new BoxLayout(both, BoxLayout.Y_AXIS));
        for (JComponent c : new JComponent[]{dataBox, pagesBox})
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
        both.add(dataBox);
        both.add(Box.createVerticalStrut(10));
        both.add(pagesBox);
        component.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 0));
        component.add(both, BorderLayout.NORTH);

        InvoiceWizardSession.Pages last;
        try {
            last = InvoiceWizardSession.Pages.valueOf(Preferences.getInstance().getString(
                    Preferences.USER_PREF_WIZARD_PAGES, InvoiceWizardSession.Pages.TEMPLATE.name()));
        } catch (IllegalArgumentException e) {
            last = InvoiceWizardSession.Pages.TEMPLATE;
        }
        fillTemplates();
        // Without a template the empty page; an existing PDF is chosen anew each time.
        if (last == InvoiceWizardSession.Pages.EXISTING
                || last == InvoiceWizardSession.Pages.TEMPLATE && templates.getItemCount() == 0)
            last = templates.getItemCount() == 0 ? InvoiceWizardSession.Pages.BLANK
                    : InvoiceWizardSession.Pages.TEMPLATE;
        select(last);
    }

    /**
     * A choice as wide as the widest of all; measured each time, so it follows the font (the wizard makes it larger).
     */
    private JRadioButton choice(String key) {
        JRadioButton radio = new JRadioButton(I18n.t(key)) {
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                for (JRadioButton other : choices)
                    size.width = Math.max(size.width, other.getUI().getPreferredSize(other).width);
                return size;
            }
        };
        choices.add(radio);
        return radio;
    }

    /**
     * A round button with an open folder that chooses a file.
     */
    private static JButton browse(String tipKey) {
        RoundSvgButton button = new RoundSvgButton("/svg/button-browse.svg",
                RoundSvgButton.NAVIGATION_SIZE_IN_FONT_HEIGHTS);
        button.setToolTipText(I18n.t(tipKey));
        button.getAccessibleContext().setAccessibleName(I18n.t(tipKey));
        return button;
    }

    /**
     * A titled box whose rows are choices: a column of the choices, a column of their controls.
     */
    private static JPanel box(String title) {
        JPanel box = new JPanel(new GridBagLayout());
        box.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder(title),
                BorderFactory.createEmptyBorder(2, 8, 8, 8)));
        return box;
    }

    /**
     * Constraints of a row over both columns of a box.
     */
    private static GridBagConstraints line(Insets insets) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridwidth = GridBagConstraints.REMAINDER;
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.insets = insets;
        return c;
    }

    /**
     * Adds a choice to a box: its controls behind it, its hint below it where its text starts. The controls can only
     * be used while the choice is selected.
     */
    private static void option(JPanel box, JRadioButton radio, String hint, JComponent... controls) {
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(7, 0, 0, 0);
        if (controls.length == 0)
            c.gridwidth = GridBagConstraints.REMAINDER;
        box.add(radio, c);
        if (controls.length > 0) {
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
            for (int i = 0; i < controls.length; i++) {
                if (i > 0)
                    row.add(Box.createHorizontalStrut(6));
                row.add(controls[i]);
            }
            box.add(row, line(new Insets(7, 12, 0, 0)));
            radio.addItemListener(e -> enable(controls, radio.isSelected()));
            enable(controls, radio.isSelected());
        }
        if (hint != null) {
            Icon icon = UIManager.getIcon("RadioButton.icon");
            int indent = radio.getInsets().left + (icon == null ? 16 : icon.getIconWidth()) + radio.getIconTextGap();
            JLabel text = new JLabel(hint);
            text.setForeground(UIManager.getColor("Label.disabledForeground"));
            box.add(text, line(new Insets(0, indent, 0, 0)));
        }
    }

    private static void enable(JComponent[] controls, boolean enabled) {
        for (JComponent control : controls)
            control.setEnabled(enabled);
    }

    // ---------------------------------------------------------------------------------------------- pages

    /**
     * Takes a source of the pages, with its template.
     */
    private void select(InvoiceWizardSession.Pages pages) {
        session.pages = pages;
        filling = true;
        blank.setSelected(pages == InvoiceWizardSession.Pages.BLANK);
        onTemplate.setSelected(pages == InvoiceWizardSession.Pages.TEMPLATE);
        add.setSelected(pages == InvoiceWizardSession.Pages.EXISTING);
        filling = false;
        Path template = switch (pages) {
            case BLANK -> BlankTemplate.file(DocumentTypes.INVOICE);
            case TEMPLATE -> templates.getSelectedItem() == null ? null : Path.of((String) templates.getSelectedItem());
            case EXISTING -> null;
        };
        if (!Objects.equals(template, session.template)) {
            session.template = template;
            session.opened = null;
        }
        Preferences.getInstance().set(Preferences.USER_PREF_WIZARD_PAGES, pages.name());
    }

    /**
     * Takes the template of the list. If the PDF is no template, the user is told and the invoice is attached to it;
     * the PDF leaves the list.
     */
    private void selectTemplate() {
        Object item = templates.getSelectedItem();
        Path file = item == null ? null : Path.of((String) item);
        if (file != null && !file.equals(session.template) && !session.checkTemplate(component, file)) {
            Preferences.getInstance().removeRecentTemplate(DocumentTypes.INVOICE, (String) item);
            filling = true;
            ((DefaultComboBoxModel<String>) templates.getModel()).removeElement(item);
            filling = false;
            attached(file);
            return;
        }
        select(InvoiceWizardSession.Pages.TEMPLATE);
    }

    /**
     * Shows that the invoice is attached to a PDF.
     */
    private void attached(Path file) {
        pdfName.setText(file.getFileName().toString());
        select(InvoiceWizardSession.Pages.EXISTING);
    }

    /**
     * Takes another template file and selects it. If it is no template, the user is told and the invoice is attached
     * to it.
     */
    private void chooseTemplate(Path file) {
        if (!session.checkTemplate(component, file)) {
            attached(file);
            return;
        }
        Preferences.getInstance().addRecentTemplate(DocumentTypes.INVOICE, file.toAbsolutePath().toString());
        session.template = null;
        fillTemplates();
        filling = true;
        templates.setSelectedItem(file.toAbsolutePath().toString());
        filling = false;
        select(InvoiceWizardSession.Pages.TEMPLATE);
    }

    /**
     * Fills the list with the last templates (one that is gone is dropped) and the PDFs in the folder of the
     * templates. The template of the session stays selected.
     */
    private void fillTemplates() {
        filling = true;
        try {
            DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
            for (String path : Preferences.getInstance().getRecentTemplates(DocumentTypes.INVOICE)) {
                if (Files.isRegularFile(Path.of(path)))
                    model.addElement(path);
                else
                    Preferences.getInstance().removeRecentTemplate(DocumentTypes.INVOICE, path);
            }
            Path folder = TemplateFiles.directory();
            if (Files.isDirectory(folder)) {
                try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.{pdf,PDF}")) {
                    for (Path file : files) {
                        String path = file.toAbsolutePath().toString();
                        if (model.getIndexOf(path) < 0)
                            model.addElement(path);
                    }
                } catch (IOException e) {
                    Log.info("Templates folder: %s", e.getMessage());
                }
            }
            if (session.template != null && !BlankTemplate.isBlank(DocumentTypes.INVOICE, session.template)) {
                String current = session.template.toAbsolutePath().toString();
                if (model.getIndexOf(current) < 0)
                    model.insertElementAt(current, 0);
                model.setSelectedItem(current);
            }
            templates.setModel(model);
        } finally {
            filling = false;
        }
    }

    /**
     * Shows the paper of the layout of the empty page.
     */
    private void showPaper() {
        try {
            BlankTemplate.create(DocumentTypes.INVOICE);
            Layout layout = TemplateFile.read(BlankTemplate.file(DocumentTypes.INVOICE), null).layout();
            filling = true;
            paper.setPaper(BlankTemplate.paper(layout));
        } catch (IOException e) {
            Log.exception(e);
        } finally {
            filling = false;
        }
    }

    /**
     * Changes the paper in the layout of the empty page and takes its elements along, as the layout editor does.
     */
    private void changePaper() {
        select(InvoiceWizardSession.Pages.BLANK);
        try {
            BlankTemplate.create(DocumentTypes.INVOICE);
            TemplateFile.Template opened = TemplateFile.read(BlankTemplate.file(DocumentTypes.INVOICE), null);
            Layout current = opened.layout();
            PageSize chosen = paper.getPaper();
            if (chosen.equals(BlankTemplate.paper(current)))
                return;
            byte[] letterhead = opened.letterhead();
            // Following pages with their own paper may have to keep the one they have now.
            boolean separate = new PaperSetup(current, letterhead, true).isSeparate();
            byte[] start = original != null && !separate ? original : current.toJson();
            Layout layout = Layout.fromJson(start);
            PaperSetup setup = new PaperSetup(layout, letterhead, true);
            Boolean nextToo = false;
            if (setup.isSeparate() && !setup.isNext(chosen, null))
                nextToo = PaperPanel.askNext(component, setup.paper(true));
            if (nextToo == null) {
                showPaper();
                return;
            }
            if (nextToo || !chosen.equals(setup.paper(false)))
                setup.setPaper(chosen, null, nextToo);
            TemplateFile.write(BlankTemplate.file(DocumentTypes.INVOICE), letterhead, layout, null);
            original = start;
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(component, I18n.t("layoutEditor.saveFailed", e.getMessage()),
                    I18n.t("wizard.invoice.title"), JOptionPane.ERROR_MESSAGE);
        }
        session.opened = null;
    }

    private void choosePdf() {
        JFileChooser chooser = new JFileChooser();
        String dir = Preferences.getInstance().getString(Preferences.USER_PREF_LAST_PDF_DIR, null);
        if (dir != null)
            chooser.setCurrentDirectory(new File(dir));
        chooser.setFileFilter(new FileNameExtensionFilter("PDF", "pdf"));
        chooser.setDialogTitle(I18n.t("wizard.goal.choosePdf"));
        if (chooser.showOpenDialog(component) != JFileChooser.APPROVE_OPTION) {
            // The choice stays as it was.
            select(session.pages);
            return;
        }
        File file = chooser.getSelectedFile();
        session.existingPdf = file.toPath();
        pdfName.setText(file.getName());
        if (file.getParentFile() != null)
            Preferences.getInstance().set(Preferences.USER_PREF_LAST_PDF_DIR, file.getParentFile().getAbsolutePath());
        select(InvoiceWizardSession.Pages.EXISTING);
    }

    // ---------------------------------------------------------------------------------------------- data

    private void chooseXml() {
        JFileChooser chooser = new JFileChooser();
        // The folder of the last XML file, before the first one the folder of the last PDF.
        String dir = Preferences.getInstance().getString(Preferences.USER_PREF_LAST_XML_DIR,
                Preferences.getInstance().getString(Preferences.USER_PREF_LAST_PDF_DIR, null));
        if (dir != null)
            chooser.setCurrentDirectory(new File(dir));
        chooser.setFileFilter(new FileNameExtensionFilter("XML", "xml"));
        chooser.setDialogTitle(I18n.t("editor.loadTitle"));
        if (chooser.showOpenDialog(component) != JFileChooser.APPROVE_OPTION)
            return;
        File file = chooser.getSelectedFile();
        if (file.getParentFile() != null)
            Preferences.getInstance().set(Preferences.USER_PREF_LAST_XML_DIR, file.getParentFile().getAbsolutePath());
        loadXml(file);
    }

    /**
     * The data was given when the wizard started (e.g. a cancellation invoice): shown as data from an XML.
     */
    void dataLoaded(String name) {
        xmlLoaded = true;
        xmlName.setText(name);
        dataXml.setSelected(true);
    }

    private void loadXml(File file) {
        try {
            replace(Files.readAllBytes(file.toPath()));
            xmlLoaded = true;
            xmlName.setText(file.getName());
            dataXml.setSelected(true);
        } catch (Exception e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(component, I18n.t("editor.noValidInvoice") + "\n" + e.getMessage(),
                    I18n.t("wizard.invoice.title"), JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Starts again with the data of a new invoice.
     */
    private void startNew() {
        try {
            InvoiceData fresh = InvoiceEditor.newInvoice(session.sellersFile);
            session.host.prepareInvoice(fresh);
            replace(fresh.toXml());
            xmlLoaded = false;
            xmlName.setText(" ");
        } catch (Exception e) {
            Log.exception(e);
        }
    }

    private void replace(byte[] xml) throws IOException {
        session.items.stopEditing();
        session.data.replaceXml(xml);
        session.fields.reload();
        session.items.reload();
        session.items.reloaded();
        // Another seller and buyer: the presets that fit them.
        session.fields.selectMatchingPresets();
        session.fields.useMatchingBuyer();
        session.refresh();
    }

    @Override
    public String title() {
        return I18n.t("wizard.goal");
    }

    @Override
    public JComponent component() {
        return component;
    }

    @Override
    public List<String> problems() {
        if (session.pages == InvoiceWizardSession.Pages.EXISTING && session.existingPdf == null)
            return List.of(I18n.t("wizard.goal.noPdf"));
        if (session.pages == InvoiceWizardSession.Pages.TEMPLATE && session.template == null)
            return List.of(I18n.t("wizard.template.choose"));
        return List.of();
    }

    /**
     * The template may have been changed in the step of the template.
     */
    @Override
    public void onEnter() {
        pdfName.setText(session.existingPdf == null ? " " : session.existingPdf.getFileName().toString());
        fillTemplates();
        showPaper();
        select(session.pages);
    }
}
