package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Log;
import com.bw.pdfixit.Preferences;
import com.bw.pdfixit.SafeFile;
import com.bw.pdfixit.invoice.EInvoice;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceScan;
import com.bw.pdfixit.invoice.InvoiceStatus;
import com.bw.pdfixit.invoice.Party;
import com.bw.pdfixit.invoice.Role;
import com.bw.pdfixit.invoicemanager.Contacts;
import com.bw.pdfixit.letter.LetterData;
import com.bw.pdfixit.letter.LetterRenderer;
import com.bw.pdfixit.invoicemanager.Ledger;
import com.bw.pdfixit.invoicemanager.ReminderLevel;
import com.bw.pdfixit.invoicemanager.Business;
import com.bw.pdfixit.ui.LafStyle;
import com.bw.pdfixit.ui.UI;
import com.bw.pdfixit.ui.invoice.EInvoiceWizard;
import com.bw.pdfixit.ui.invoice.PartySettingsDialog;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;
import com.bw.pdfixit.ui.letter.LetterWizard;
import com.bw.pdfixit.ui.wizard.WizardHost;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Image;
import java.awt.KeyboardFocusManager;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The main window of PDFixit Invoice Manager: the business chooser at the top, its invoices, contacts and settings below.
 * The wizards of PDFixit run in it: their presets come from the business, and what they make is stored in its folder.
 */
public final class InvoiceManagerWindow extends JFrame implements WizardHost {

    private static final String WELCOME = "welcome";
    private static final String BUSINESS = "business";

    private Business business;
    private List<InvoiceFiles> invoices = List.of();
    private List<Party> contacts = List.of();
    private Ledger ledger = new Ledger();
    private Map<Path, InvoiceStatus> statuses = Map.of();
    /**
     * The payment reminders whose letter is being written: the level by invoice number. A reminder is noted when its
     * letter is stored (see {@link #openGenerated}); the letter tells by its reference which one it is.
     */
    private final Map<String, Integer> pendingReminders = new HashMap<>();

    private final JComboBox<String> chooser = new JComboBox<>();
    private boolean filling;
    private final JButton newInvoice = new JButton(I18n.t("manager.newInvoice"));
    private final JButton newLetter = new JButton(I18n.t("manager.newLetter"));
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final JTabbedPane tabs = new JTabbedPane(JTabbedPane.LEFT);
    private final OverviewView overviewView = new OverviewView(this);
    private final InvoicesView invoicesView = new InvoicesView(this);
    private final ContactsView contactsView = new ContactsView(this);
    private final SettingsView settingsView = new SettingsView(this);
    /**
     * Counts the scans of the invoices: only the result of the last one is shown.
     */
    private int scan;
    /**
     * Unlocks the business when the program ends while the window is open.
     */
    private final Thread unlockAtEnd = new Thread(() -> {
        Business m = business;
        if (m != null)
            m.unlock();
    });

    public InvoiceManagerWindow() {
        super(I18n.t("manager.app"));
        Image icon = UI.applicationIcon();
        if (icon != null)
            setIconImage(icon);
        // Also when the program is ended otherwise, e.g. by Exit in a PDF window.
        Runtime.getRuntime().addShutdownHook(unlockAtEnd);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                release();
                // Only this window: PDF windows may still be open in the program.
                UI.windowClosed();
            }
        });

        JPanel content = new JPanel(new BorderLayout());
        content.add(createHeader(), BorderLayout.NORTH);
        tabs.addTab(I18n.t("manager.tab.overview"), overviewView);
        tabs.addTab(I18n.t("manager.tab.invoices"), invoicesView);
        tabs.addTab(I18n.t("manager.tab.contacts"), contactsView);
        tabs.addTab(I18n.t("manager.tab.settings"), settingsView);
        center.add(createWelcome(), WELCOME);
        center.add(tabs, BUSINESS);
        content.add(center, BorderLayout.CENTER);
        setContentPane(content);
        setSize(1240, 800);
        setMinimumSize(new Dimension(900, 560));
        setLocationRelativeTo(null);
        fillChooser();
        showBusiness();
    }

    // ---------------------------------------------------------------- parts of the window

    private JPanel createHeader() {
        chooser.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                String text = value == null ? "" : displayName((String) value);
                Component c = super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus);
                if (c instanceof JLabel l)
                    l.setToolTipText(value == null ? null : value.toString());
                return c;
            }
        });
        chooser.setPrototypeDisplayValue("XXXXXXXXXXXXXXXXXXXXXXXXXXXXXX");
        chooser.setToolTipText(I18n.t("manager.chooser.tip"));
        chooser.addActionListener(e -> {
            if (!filling && chooser.getSelectedItem() instanceof String folder
                    && (business == null || !business.folder().equals(Path.of(folder).toAbsolutePath().normalize())))
                open(Path.of(folder));
        });
        JButton create = new JButton(I18n.t("manager.create"));
        create.addActionListener(e -> createBusiness());
        JButton openOther = new JButton(I18n.t("manager.open"));
        openOther.addActionListener(e -> chooseBusiness());
        newInvoice.addActionListener(e -> newInvoice());
        newLetter.addActionListener(e -> newLetter());

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        JLabel caption = new JLabel(I18n.t("manager.business"));
        LafStyle.font(caption, "Label.font", Font.BOLD, 1f);
        left.add(caption);
        left.add(chooser);
        left.add(create);
        left.add(openOther);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        right.add(newInvoice);
        right.add(newLetter);
        JPanel header = new JPanel(new BorderLayout());
        header.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        header.add(left, BorderLayout.WEST);
        header.add(right, BorderLayout.EAST);
        return header;
    }

    private JPanel createWelcome() {
        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        JLabel title = new JLabel(I18n.t("manager.welcome.title"), SwingConstants.CENTER);
        LafStyle.font(title, "Label.font", Font.BOLD, 1.6f);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel text = new JLabel("<html><div style='text-align:center;width:420px'>" + I18n.t("manager.welcome.text")
                + "</div></html>", SwingConstants.CENTER);
        text.setAlignmentX(Component.CENTER_ALIGNMENT);
        JButton create = new JButton(I18n.t("manager.create"));
        create.addActionListener(e -> createBusiness());
        JButton openOther = new JButton(I18n.t("manager.open"));
        openOther.addActionListener(e -> chooseBusiness());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));
        buttons.add(create);
        buttons.add(openOther);
        buttons.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(Box.createVerticalGlue());
        box.add(title);
        box.add(Box.createVerticalStrut(14));
        box.add(text);
        box.add(Box.createVerticalStrut(20));
        box.add(buttons);
        box.add(Box.createVerticalGlue());
        return box;
    }

    private static String displayName(String folder) {
        Path p = Path.of(folder);
        return p.getFileName() == null ? folder : p.getFileName().toString();
    }

    /**
     * Fills the chooser with the recently opened businesses that still exist, the open one selected.
     */
    private void fillChooser() {
        filling = true;
        try {
            chooser.removeAllItems();
            for (String folder : Preferences.getInstance().getRecentBusinesses())
                if (Business.isBusiness(Path.of(folder)))
                    chooser.addItem(Path.of(folder).toAbsolutePath().normalize().toString());
            chooser.setSelectedItem(business == null ? null : business.folder().toString());
            chooser.setEnabled(chooser.getItemCount() > 0);
        } finally {
            filling = false;
        }
    }

    private void showBusiness() {
        boolean open = business != null;
        cards.show(center, open ? BUSINESS : WELCOME);
        newInvoice.setEnabled(open);
        newLetter.setEnabled(open);
        setTitle(open ? I18n.t("manager.app") + " – " + business.name : I18n.t("manager.app"));
    }

    // ---------------------------------------------------------------- opening and closing

    /**
     * Opens the business used last, if it is still there.
     */
    public void openLast() {
        List<String> recent = Preferences.getInstance().getRecentBusinesses();
        if (!recent.isEmpty() && Business.isBusiness(Path.of(recent.get(0))))
            open(Path.of(recent.get(0)));
    }

    /**
     * Closes the business and the window; the rest of the program goes on. Also before the window is made anew, e.g. after
     * the language was changed.
     */
    public void release() {
        closeBusiness();
        dispose();
        Runtime.getRuntime().removeShutdownHook(unlockAtEnd);
    }

    /**
     * The folder of the open business, null if none is open.
     */
    public Path folder() {
        return business == null ? null : business.folder();
    }

    /**
     * The tab that is shown, e.g. the invoices.
     */
    public int selectedTab() {
        return tabs.getSelectedIndex();
    }

    public void selectTab(int index) {
        if (index >= 0 && index < tabs.getTabCount())
            tabs.setSelectedIndex(index);
    }

    /**
     * Opens a business in the window, the one open before is closed. If another program seems to have it open, the user
     * decides.
     */
    public void open(Path folder) {
        Business m;
        try {
            m = Business.open(folder);
        } catch (Exception e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("manager.openFailed", folder, e.getMessage()),
                    I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
            Preferences.getInstance().removeRecentBusiness(folder.toString());
            fillChooser();
            return;
        }
        String owner = m.lockOwner();
        if (owner != null && JOptionPane.showConfirmDialog(this, I18n.t("manager.locked", m.name, owner),
                I18n.t("manager.app"), JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
            fillChooser();
            return;
        }
        closeBusiness();
        try {
            m.lock();
        } catch (IOException e) {
            Log.error("Can't write the lock of %s: %s", m.folder(), e.getMessage());
        }
        business = m;
        ledger = loadLedger();
        Preferences.getInstance().addRecentBusiness(m.folder().toString());
        fillChooser();
        showBusiness();
        reloadContacts();
        reloadSettings();
        reloadInvoices();
    }

    private void closeBusiness() {
        if (business != null)
            business.unlock();
        business = null;
        invoices = List.of();
        contacts = List.of();
        ledger = new Ledger();
        statuses = Map.of();
        pendingReminders.clear();
    }

    private void createBusiness() {
        Business m = BusinessWizard.run(this);
        if (m != null)
            open(m.folder());
    }

    private void chooseBusiness() {
        JFileChooser fc = new JFileChooser(business == null ? null : business.folder().getParent().toFile());
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle(I18n.t("manager.open"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION)
            return;
        Path folder = fc.getSelectedFile().toPath();
        if (!Business.isBusiness(folder)) {
            JOptionPane.showMessageDialog(this, I18n.t("manager.noBusiness", folder), I18n.t("manager.open"),
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        open(folder);
    }

    Business business() {
        return business;
    }

    // ---------------------------------------------------------------- data

    /**
     * Reads the invoices again, in the background, and shows them.
     */
    void reloadInvoices() {
        if (business == null)
            return;
        final Business m = business;
        final int count = ++scan;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new SwingWorker<List<InvoiceFiles>, Void>() {
            @Override
            protected List<InvoiceFiles> doInBackground() throws Exception {
                return m.readInvoices();
            }

            @Override
            protected void done() {
                if (count != scan || m != business)
                    return;
                setCursor(Cursor.getDefaultCursor());
                try {
                    invoices = get();
                } catch (Exception e) {
                    Log.exception(e);
                    invoices = List.of();
                }
                showStatus();
            }
        }.execute();
    }

    /**
     * Calculates the status of the invoices from the payments and shows it in all views.
     */
    private void showStatus() {
        LocalDate today = LocalDate.now();
        statuses = ledger.status(invoices, business.paymentDays, business.reminderLevels, today);
        invoicesView.setInvoices(invoices, statuses);
        contactsView.setData(contacts, invoices, statuses);
        overviewView.setSummary(ledger.summary(invoices, statuses, today));
    }

    /**
     * Reads the payments. If they can't be read, the user is told and the business has none: nothing is written then
     * until the file is readable again (see {@link #addPayment}).
     */
    private Ledger loadLedger() {
        try {
            return business.loadLedger();
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("manager.ledgerFailed", business.ledgerFile(), e.getMessage()),
                    I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
            return new Ledger();
        }
    }

    Ledger ledger() {
        return ledger;
    }

    /**
     * The status of an invoice, null if it has none (e.g. it can't be read).
     */
    InvoiceStatus status(InvoiceEntry invoice) {
        return statuses.get(invoice.file());
    }

    /**
     * Notes a payment and saves the payments at once. The file is read again before: another program may have changed
     * it.
     *
     * @return False if it failed, the user was told.
     */
    boolean addPayment(Ledger.Payment payment) {
        Ledger l = readLedgerForChange();
        if (l == null)
            return false;
        l.add(payment);
        return saveLedger(l);
    }

    boolean removePayment(Ledger.Payment payment) {
        Ledger l = readLedgerForChange();
        if (l == null)
            return false;
        l.remove(payment);
        return saveLedger(l);
    }

    private Ledger readLedgerForChange() {
        try {
            return business.loadLedger();
        } catch (IOException e) {
            ledgerFailed(e);
            return null;
        }
    }

    private boolean saveLedger(Ledger l) {
        try {
            l.save(business.ledgerFile());
        } catch (IOException e) {
            ledgerFailed(e);
            return false;
        }
        ledger = l;
        showStatus();
        return true;
    }

    private void ledgerFailed(IOException e) {
        Log.exception(e);
        JOptionPane.showMessageDialog(activeWindow(), I18n.t("manager.ledgerFailed", business.ledgerFile(),
                e.getMessage()), I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
    }

    /**
     * Shows the invoices of a status, e.g. the overdue ones.
     */
    void showInvoices(InvoicesView.Show what) {
        tabs.setSelectedComponent(invoicesView);
        invoicesView.show(what);
    }

    /**
     * Starts a cancellation invoice for the invoice: the invoice wizard, with the data of the invoice as a credit note
     * that refers to it (BT-25), the next number and today as date. It is stored like every invoice when the wizard
     * is finished; from then on the invoice counts as cancelled.
     */
    void cancelInvoice(InvoiceFiles invoice) {
        InvoiceEntry e = invoice.data();
        if (JOptionPane.showConfirmDialog(this, I18n.t("manager.cancel.confirm", e.number()),
                I18n.t("manager.cancelInvoice"), JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION)
            return;
        InvoiceData data;
        try {
            byte[] xml = xmlOf(e.file());
            if (xml == null) {
                JOptionPane.showMessageDialog(this, I18n.t("manager.cancel.noXml", e.file().getFileName()),
                        I18n.t("manager.cancelInvoice"), JOptionPane.WARNING_MESSAGE);
                return;
            }
            data = InvoiceData.fromXml(xml);
        } catch (IOException ex) {
            Log.exception(ex);
            JOptionPane.showMessageDialog(this, I18n.t("manager.cancel.failed", e.number(), ex.getMessage()),
                    I18n.t("manager.cancelInvoice"), JOptionPane.ERROR_MESSAGE);
            return;
        }
        LocalDate today = LocalDate.now();
        data.documentCode = InvoiceData.TYPE_CREDIT_NOTE;
        data.precedingInvoice = e.number();
        data.number = business.proposeInvoiceNumber(today, Business.numbers(invoices));
        data.issueDate = today;
        data.dueDate = null;
        // A due date makes no sense, the terms say what happens with the amount (an invoice needs one of both).
        data.paymentTerms = I18n.t("manager.cancel.terms", e.number());
        data.note = I18n.t("manager.cancel.note", e.number(),
                e.issueDate() == null ? "" : e.issueDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                        .withLocale(I18n.getLocale())));
        new EInvoiceWizard().start(this, data, I18n.t("manager.cancel.name", e.number()));
    }

    /**
     * Writes a payment reminder for the invoice: the letter wizard, with the next level of the business as subject and
     * text, the customer as recipient and the invoice number as our reference. The letter is printed in the language of
     * the program, the language the texts of the levels were made in. The reminder is noted when the letter
     * is stored. After the last level, the last level is used again.
     */
    void remind(InvoiceFiles invoice) {
        InvoiceEntry e = invoice.data();
        InvoiceStatus s = status(e);
        if (s == null || business.reminderLevels.isEmpty())
            return;
        int level = Math.min(s.reminder() + 1, business.reminderLevels.size());
        ReminderLevel l = business.reminderLevels.get(level - 1);
        LocalDate today = LocalDate.now();
        Locale language = "de".equals(I18n.getLocale().getLanguage()) ? Locale.GERMAN : Locale.ENGLISH;
        LetterData letter = new LetterData();
        letter.language = language.getLanguage();
        letter.date = today;
        letter.ourReference = e.number();
        letter.subject = l.fill(l.subject(), e, s, level, today, language);
        letter.body = l.fill(l.text(), e, s, level, today, language);
        for (Party p : InvoiceData.loadParties(business.settingsFile(), Role.SELLER))
            if (Party.sameName(p.name, e.seller())) {
                letter.sender.copyFrom(p);
                break;
            }
        for (Party p : contacts)
            if (Contacts.invoicesOf(p, List.of(invoice)).size() == 1) {
                letter.recipient.copyFrom(p);
                break;
            }
        if (letter.recipient.name == null)
            letter.recipient.name = e.buyer();
        pendingReminders.put(e.number().trim(), level);
        new LetterWizard().start(this, letter);
    }

    /**
     * Removes the last payment reminder of the invoice, e.g. one that was noted by mistake. The letter stays.
     */
    void removeLastReminder(InvoiceFiles invoice) {
        List<Ledger.Reminder> sent = ledger.remindersOf(invoice.data().number());
        if (sent.isEmpty())
            return;
        Ledger.Reminder last = sent.get(sent.size() - 1);
        if (JOptionPane.showConfirmDialog(this, I18n.t("manager.reminder.removeConfirm", last.level(),
                        last.date().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(I18n.getLocale())),
                        invoice.data().number()),
                I18n.t("manager.remind"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION)
            return;
        Ledger l = readLedgerForChange();
        if (l != null && l.remove(last))
            saveLedger(l);
    }

    /**
     * The invoice XML of the file: the file itself, or the one in the PDF. Null if the PDF has none.
     */
    private static byte[] xmlOf(Path file) throws IOException {
        if (file.getFileName().toString().toLowerCase().endsWith(".xml"))
            return Files.readAllBytes(file);
        try (PDDocument document = Loader.loadPDF(file.toFile())) {
            return EInvoice.extractXml(document).orElse(null);
        }
    }

    /**
     * Reads the address book again. Contacts without customer number get one.
     */
    private void reloadContacts() {
        List<Party> list = new ArrayList<>();
        try {
            list = InvoiceData.loadParties(business.contactsFile());
            if (business.assignCustomerNumbers(list)) {
                InvoiceData.saveParties(business.contactsFile(), list);
                business.save();
            }
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("party.cannotRead", business.contactsFile(), e.getMessage()),
                    I18n.t("manager.app"), JOptionPane.WARNING_MESSAGE);
        }
        contacts = list;
        contactsView.setData(contacts, invoices, statuses);
    }

    private void reloadSettings() {
        settingsView.load(business, InvoiceData.loadParties(business.settingsFile(), Role.SELLER));
    }

    // ---------------------------------------------------------------- actions of the views

    void newInvoice() {
        if (business != null)
            new EInvoiceWizard().start(this);
    }

    void newLetter() {
        if (business != null)
            new LetterWizard().start(this);
    }

    void openInvoicesFolder() {
        try {
            Files.createDirectories(business.invoicesFolder());
        } catch (IOException e) {
            Log.exception(e);
        }
        InvoiceTable.openWithSystem(this, business.invoicesFolder());
    }

    void editContacts() {
        if (PartySettingsDialog.showDialog(this, business.contactsFile()))
            reloadContacts();
    }

    void editIdentities() {
        if (PartySettingsDialog.showDialog(this, business.settingsFile()))
            reloadSettings();
    }

    /**
     * Copies contacts the user chooses from the global presets of PDFixit into the address book.
     */
    void importContacts() {
        List<Party> chosen = PartyPicker.choose(this, I18n.t("manager.contacts.import"),
                I18n.t("manager.contacts.import.text"), InvoiceData.loadParties(InvoiceData.partiesFile(), Role.BUYER));
        if (chosen.isEmpty())
            return;
        List<Party> list = new ArrayList<>(contacts);
        Contacts.copy(chosen, list, true);
        business.assignCustomerNumbers(list);
        try {
            InvoiceData.saveParties(business.contactsFile(), list);
            business.save();
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("party.cannotSave", business.contactsFile(), e.getMessage()),
                    I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
        }
        reloadContacts();
    }

    /**
     * Copies contacts the user chooses into the global presets of PDFixit.
     */
    void exportContacts() {
        List<Party> chosen = PartyPicker.choose(this, I18n.t("manager.contacts.export"),
                I18n.t("manager.contacts.export.text"), contacts);
        if (chosen.isEmpty())
            return;
        Path file = InvoiceData.partiesFile();
        try {
            List<Party> global = InvoiceData.loadParties(file);
            Contacts.copy(chosen, global, false);
            InvoiceData.saveParties(file, global);
            JOptionPane.showMessageDialog(this, I18n.t("manager.contacts.exported", chosen.size()),
                    I18n.t("manager.contacts.export"), JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("party.cannotSave", file, e.getMessage()),
                    I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
        }
    }

    void saveSettings(SettingsView view) {
        if (!view.apply(business))
            return;
        try {
            business.save();
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("manager.saveFailed", business.settingsFile(), e.getMessage()),
                    I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
        }
        showBusiness();
        reloadSettings();
        showStatus();
    }

    // ---------------------------------------------------------------- WizardHost

    @Override
    public Window window() {
        return this;
    }

    /**
     * The identities of the business for the seller, its address book for the buyer.
     */
    @Override
    public Path partiesFile(Role role) {
        return role == Role.SELLER ? business.settingsFile() : business.contactsFile();
    }

    /**
     * The next invoice number, and the identity of the last invoice as seller.
     */
    @Override
    public void prepareInvoice(InvoiceData data) {
        LocalDate date = data.issueDate == null ? LocalDate.now() : data.issueDate;
        data.number = business.proposeInvoiceNumber(date, Business.numbers(invoices));
        if (business.lastSeller != null)
            for (Party p : InvoiceData.loadParties(business.settingsFile(), Role.SELLER))
                if (Party.sameName(p.name, business.lastSeller)) {
                    data.seller.copyFrom(p);
                    break;
                }
    }

    /**
     * Stores what a wizard made in the folder of the business: an invoice under its number in the folder of its year, a
     * letter where the user chooses (in the letter folder at first).
     */
    @Override
    public boolean openGenerated(byte[] pdf) {
        Component parent = activeWindow();
        InvoiceEntry entry;
        try {
            entry = InvoiceScan.readPdf(pdf);
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(parent, I18n.t("manager.storeFailed", e.getMessage()), I18n.t("manager.app"),
                    JOptionPane.ERROR_MESSAGE);
            return false;
        }
        if (entry == null)
            return storeLetterOrReminder(parent, pdf);
        if (entry.number() == null) {
            JOptionPane.showMessageDialog(parent, I18n.t("manager.noNumber"), I18n.t("manager.app"),
                    JOptionPane.WARNING_MESSAGE);
            return false;
        }
        try {
            // Read again: another program may have stored an invoice meanwhile.
            if (Business.numbers(business.readInvoices()).contains(entry.number().trim())) {
                JOptionPane.showMessageDialog(parent, I18n.t("manager.numberUsed", entry.number()),
                        I18n.t("manager.app"), JOptionPane.WARNING_MESSAGE);
                return false;
            }
            Path file = business.storeInvoice(pdf, entry);
            JOptionPane.showMessageDialog(parent, I18n.t("manager.invoiceStored", entry.number(), file),
                    I18n.t("manager.app"), JOptionPane.INFORMATION_MESSAGE);
        } catch (FileAlreadyExistsException e) {
            JOptionPane.showMessageDialog(parent, I18n.t("manager.fileExists", e.getMessage()), I18n.t("manager.app"),
                    JOptionPane.WARNING_MESSAGE);
            return false;
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(parent, I18n.t("manager.storeFailed", e.getMessage()), I18n.t("manager.app"),
                    JOptionPane.ERROR_MESSAGE);
            return false;
        }
        tabs.setSelectedComponent(invoicesView);
        reloadContacts();
        reloadInvoices();
        return true;
    }

    /**
     * Stores a letter. If it is a payment reminder that was started here, it is proposed under the name of the reminder
     * and noted once it is stored.
     */
    private boolean storeLetterOrReminder(Component parent, byte[] pdf) {
        LetterData letter = null;
        try {
            letter = LetterRenderer.read(pdf);
        } catch (IOException e) {
            Log.debug("Letter data can't be read: %s", e.getMessage());
        }
        String number = letter == null || letter.ourReference == null ? null : letter.ourReference.trim();
        Integer level = number == null ? null : pendingReminders.get(number);
        if (level == null)
            return storeLetter(parent, pdf, I18n.t("manager.letterFile", LocalDate.now().toString()));
        if (!storeLetter(parent, pdf, I18n.t("manager.reminderFile", level, InvoiceFiles.fileName(number))))
            return false;
        pendingReminders.remove(number);
        Ledger l = readLedgerForChange();
        if (l != null) {
            l.add(new Ledger.Reminder(number, letter.date != null ? letter.date : LocalDate.now(), level));
            saveLedger(l);
        }
        return true;
    }

    private boolean storeLetter(Component parent, byte[] pdf, String name) {
        Path folder = business.lettersFolder().resolve(String.valueOf(LocalDate.now().getYear()));
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            Log.exception(e);
        }
        JFileChooser fc = new JFileChooser(folder.toFile());
        fc.setDialogTitle(I18n.t("manager.storeLetter"));
        fc.setSelectedFile(new File(folder.toFile(), name + ".pdf"));
        while (true) {
            if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION)
                return false;
            File f = fc.getSelectedFile();
            if (!f.getName().toLowerCase().endsWith(".pdf"))
                f = new File(f.getParentFile(), f.getName() + ".pdf");
            if (f.exists() && JOptionPane.showConfirmDialog(parent, I18n.t("manager.replaceFile", f.getName()),
                    I18n.t("manager.storeLetter"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION)
                continue;
            try {
                SafeFile.write(f.toPath(), os -> os.write(pdf));
                return true;
            } catch (IOException e) {
                Log.exception(e);
                JOptionPane.showMessageDialog(parent, I18n.t("manager.storeFailed", e.getMessage()),
                        I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
                return false;
            }
        }
    }

    /**
     * Opens the PDF in a new PDF window of the program (the Invoice Manager runs in it, see {@link UI#openWindow}).
     */
    @Override
    public boolean openFile(Path file) {
        UI.openWindow(file);
        return true;
    }

    /**
     * The window in front, e.g. the dialog of a wizard, for messages.
     */
    private Component activeWindow() {
        Window w = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
        return w != null ? w : this;
    }
}
