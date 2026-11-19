package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Log;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.Party;
import com.bw.pdfixit.invoice.Role;
import com.bw.pdfixit.invoicemanager.Contacts;
import com.bw.pdfixit.invoicemanager.Business;
import com.bw.pdfixit.ui.invoice.PartyPanel;
import com.bw.pdfixit.ui.wizard.WizardDialog;
import com.bw.pdfixit.ui.wizard.WizardStep;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.SpinnerNumberModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Makes a new business: name and folder, the own data (the first identity), the numbers, and the contacts to take over
 * from the global presets.
 */
final class BusinessWizard {

    private final JTextField name = new JTextField(28);
    private final JTextField location = new JTextField(28);
    private final JLabel folderLabel = new JLabel(" ");
    private final Party identity = new Party();
    private final PartyPanel identityPanel;
    private final JTextField invoicePattern = new JTextField(Business.DEFAULT_INVOICE_PATTERN, 20);
    private final JSpinner nextInvoice = new JSpinner(new SpinnerNumberModel(1, 1, 99_999_999, 1));
    private final JTextField customerPattern = new JTextField(Business.DEFAULT_CUSTOMER_PATTERN, 20);
    private final JSpinner nextCustomer = new JSpinner(new SpinnerNumberModel(1, 1, 99_999_999, 1));
    private final JLabel examples = new JLabel(" ");
    private final List<Party> globalBuyers = InvoiceData.loadParties(InvoiceData.partiesFile(), Role.BUYER);
    private final PartyPicker contactPicker = new PartyPicker(globalBuyers);

    private BusinessWizard() {
        location.setText(new File(System.getProperty("user.home"), I18n.t("manager.folder.default")).getPath());
        // Only reads the presets of PDFixit: a plain list, without the buttons that change them.
        JComboBox<Party> fromGlobal = new JComboBox<>();
        fromGlobal.addItem(null);
        for (Party p : InvoiceData.loadParties(InvoiceData.partiesFile(), Role.SELLER))
            fromGlobal.addItem(p);
        fromGlobal.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                String text = value instanceof Party p ? p.displayName() : "-";
                return super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus);
            }
        });
        fromGlobal.setEnabled(fromGlobal.getItemCount() > 1);
        identityPanel = new PartyPanel(true, I18n.t("manager.wizard.fromPresets"), fromGlobal);
        identityPanel.setParty(identity);
        fromGlobal.addActionListener(e -> {
            if (fromGlobal.getSelectedItem() instanceof Party p) {
                identity.copyFrom(p);
                identityPanel.reload();
            }
        });
    }

    /**
     * Runs the wizard.
     *
     * @return The new business, null if the user cancelled.
     */
    static Business run(Window owner) {
        BusinessWizard w = new BusinessWizard();
        Business[] created = new Business[1];
        List<WizardStep> steps = List.of(w.nameStep(), w.identityStep(), w.numbersStep(), w.contactsStep());
        WizardDialog dialog = new WizardDialog(owner, I18n.t("manager.wizard.title"), steps) {
            @Override
            protected boolean finish() {
                created[0] = w.create(this);
                return created[0] != null;
            }
        };
        dialog.run();
        return created[0];
    }

    private Path folder() {
        String n = name.getText().trim().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (n.isEmpty() || location.getText().isBlank())
            return null;
        try {
            return Path.of(location.getText().trim()).resolve(n).toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Business create(Window parent) {
        Path folder = folder();
        try {
            Business m = new Business(folder);
            m.name = name.getText().trim();
            m.invoicePattern = invoicePattern.getText().trim();
            m.setNextInvoiceCounter(LocalDate.now().getYear(), (Integer) nextInvoice.getValue());
            m.customerPattern = customerPattern.getText().trim();
            m.lastCustomerNumber = (Integer) nextCustomer.getValue() - 1;
            m.create(identity);
            List<Party> contacts = new ArrayList<>();
            Contacts.copy(contactPicker.selected(), contacts, true);
            m.assignCustomerNumbers(contacts);
            InvoiceData.saveParties(m.contactsFile(), contacts);
            m.save();
            return m;
        } catch (Exception e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(parent, I18n.t("manager.createFailed", folder, e.getMessage()),
                    I18n.t("manager.wizard.title"), JOptionPane.ERROR_MESSAGE);
            return null;
        }
    }

    // ---------------------------------------------------------------- steps

    private static JPanel form() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        return p;
    }

    private static void row(JPanel form, int row, String caption, JComponent field) {
        GridBagConstraints gc = new GridBagConstraints();
        gc.gridy = row;
        gc.anchor = GridBagConstraints.WEST;
        gc.insets = new Insets(4, 0, 4, 12);
        form.add(new JLabel(caption), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.insets = new Insets(4, 0, 4, 0);
        form.add(field, gc);
    }

    private static JPanel top(JComponent c) {
        JPanel p = new JPanel(new BorderLayout());
        p.add(c, BorderLayout.NORTH);
        return p;
    }

    private abstract static class Step implements WizardStep {
        private final String title;
        private final JComponent component;

        Step(String title, JComponent component) {
            this.title = title;
            this.component = component;
        }

        @Override
        public String title() {
            return title;
        }

        @Override
        public JComponent component() {
            return component;
        }

        @Override
        public void onEnter() {
        }
    }

    private WizardStep nameStep() {
        JPanel form = form();
        row(form, 0, I18n.t("manager.settings.name"), name);
        JButton browse = new JButton(I18n.t("invoiceList.browse"));
        browse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(location.getText());
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            chooser.setDialogTitle(I18n.t("manager.wizard.location"));
            if (chooser.showOpenDialog(form) == JFileChooser.APPROVE_OPTION)
                location.setText(chooser.getSelectedFile().getPath());
        });
        JPanel locationRow = new JPanel(new BorderLayout(6, 0));
        locationRow.add(location, BorderLayout.CENTER);
        locationRow.add(browse, BorderLayout.EAST);
        row(form, 1, I18n.t("manager.wizard.location"), locationRow);
        row(form, 2, I18n.t("manager.settings.folder"), folderLabel);
        JPanel panel = top(form);
        panel.add(wrapped(I18n.t("manager.wizard.name.text")), BorderLayout.CENTER);
        return new Step(I18n.t("manager.wizard.name"), panel) {
            @Override
            public List<String> problems() {
                Path folder = folder();
                folderLabel.setText(folder == null ? " " : folder.toString());
                if (name.getText().isBlank())
                    return List.of(I18n.t("manager.problem.name"));
                if (folder == null)
                    return List.of(I18n.t("manager.problem.location"));
                if (Business.isBusiness(folder))
                    return List.of(I18n.t("manager.problem.exists"));
                if (Files.exists(folder) && !Files.isDirectory(folder))
                    return List.of(I18n.t("manager.problem.location"));
                if (Files.isDirectory(folder)) {
                    try (Stream<Path> content = Files.list(folder)) {
                        if (content.findAny().isPresent())
                            return List.of(I18n.t("manager.problem.notEmpty"));
                    } catch (Exception e) {
                        return List.of(I18n.t("manager.problem.location"));
                    }
                }
                return List.of();
            }
        };
    }

    private WizardStep identityStep() {
        JScrollPane scroll = new JScrollPane(identityPanel, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null);
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.add(wrapped(I18n.t("manager.wizard.identity.text")), BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        return new Step(I18n.t("manager.wizard.identity"), panel) {
            @Override
            public List<String> problems() {
                return identity.name == null || identity.name.isBlank()
                        ? List.of(I18n.t("manager.problem.identityName")) : List.of();
            }

            @Override
            public void onEnter() {
                if ((identity.name == null || identity.name.isBlank()) && !name.getText().isBlank()) {
                    identity.name = name.getText().trim();
                    identityPanel.reload();
                }
            }
        };
    }

    private WizardStep numbersStep() {
        JPanel form = form();
        row(form, 0, I18n.t("manager.settings.invoiceNumbers"), line(invoicePattern, new JLabel(I18n.t("manager.settings.pattern.help"))));
        row(form, 1, I18n.t("manager.settings.nextInvoice", String.valueOf(LocalDate.now().getYear())), line(nextInvoice));
        row(form, 2, I18n.t("manager.settings.customerNumbers"), line(customerPattern));
        row(form, 3, I18n.t("manager.settings.nextCustomer"), line(nextCustomer));
        row(form, 4, "", examples);
        JPanel panel = top(form);
        panel.add(wrapped(I18n.t("manager.wizard.numbers.text")), BorderLayout.CENTER);
        return new Step(I18n.t("manager.wizard.numbers"), panel) {
            @Override
            public List<String> problems() {
                boolean ok = Business.isValidPattern(invoicePattern.getText()) && Business.isValidPattern(customerPattern.getText());
                int year = LocalDate.now().getYear();
                examples.setText(ok ? I18n.t("manager.wizard.examples",
                        Business.format(invoicePattern.getText().trim(), year, (Integer) nextInvoice.getValue()),
                        Business.format(customerPattern.getText().trim(), year, (Integer) nextCustomer.getValue())) : " ");
                return ok ? List.of() : List.of(I18n.t("manager.problem.pattern"));
            }
        };
    }

    /**
     * A text that wraps at the width of a step.
     */
    private static JLabel wrapped(String text) {
        JLabel label = new JLabel("<html><div style='width:480px'>" + text + "</div></html>");
        label.setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));
        label.setVerticalAlignment(JLabel.TOP);
        return label;
    }

    private static JPanel line(JComponent... components) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        for (JComponent c : components)
            p.add(c);
        return p;
    }

    private WizardStep contactsStep() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.add(wrapped(I18n.t("manager.wizard.contacts.text")), BorderLayout.NORTH);
        if (globalBuyers.isEmpty())
            panel.add(top(new JLabel(I18n.t("manager.pick.empty"))), BorderLayout.CENTER);
        else
            panel.add(contactPicker, BorderLayout.CENTER);
        return new Step(I18n.t("manager.wizard.contacts"), panel) {
            @Override
            public List<String> problems() {
                return List.of();
            }
        };
    }
}
