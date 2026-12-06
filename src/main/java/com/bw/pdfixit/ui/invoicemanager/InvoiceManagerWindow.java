package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Log;
import com.bw.pdfixit.Preferences;
import com.bw.pdfixit.invoice.EInvoice;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceScan;
import com.bw.pdfixit.invoice.InvoiceStatus;
import com.bw.pdfixit.invoice.Party;
import com.bw.pdfixit.invoice.Role;
import com.bw.pdfixit.invoicemanager.BankStatement;
import com.bw.pdfixit.invoicemanager.Business;
import com.bw.pdfixit.invoicemanager.Contacts;
import com.bw.pdfixit.invoicemanager.CsvExport;
import com.bw.pdfixit.invoicemanager.Ledger;
import com.bw.pdfixit.invoicemanager.ReminderLevel;
import com.bw.pdfixit.letter.LetterData;
import com.bw.pdfixit.letter.LetterRenderer;
import com.bw.pdfixit.toast.ToastType;
import com.bw.pdfixit.toast.Toaster;
import com.bw.pdfixit.ui.LafStyle;
import com.bw.pdfixit.ui.UI;
import com.bw.pdfixit.ui.invoice.EInvoiceWizard;
import com.bw.pdfixit.ui.invoice.PartySettingsDialog;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;
import com.bw.pdfixit.ui.letter.LetterWizard;
import com.bw.pdfixit.ui.wizard.WizardHost;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;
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
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.temporal.ChronoUnit;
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
    private List<InvoiceFiles> received = List.of();
    private List<LettersView.Letter> letters = List.of();
    /**
     * What was read from the letters, by file, with the time the file was changed: a letter is read only once.
     */
    private final Map<Path, CachedLetter> letterCache = new HashMap<>();
    private List<Party> contacts = List.of();
    private Ledger ledger = new Ledger();
    private Map<Path, InvoiceStatus> statuses = Map.of();
    /**
     * The payment reminders whose letter is being written: the level by invoice number. A reminder is noted when its
     * letter is stored (see {@link #openGenerated}); the letter tells by its reference which one it is.
     */
    private final Map<String, Integer> pendingReminders = new HashMap<>();
    /**
     * The number of the recurring invoice whose next invoice is being written, null if none.
     */
    private String pendingRecurring;
    /**
     * The names of the businesses in the chooser, by folder.
     */
    private final Map<String, String> businessNames = new HashMap<>();
    /**
     * The {@link Business#signature()} when the files were read last: if it changes, they are read again.
     */
    private long signature;
    private boolean checking;
    private final Timer watch = new Timer(4000, e -> checkForChanges());
    private final Toaster toaster = new Toaster();

    private record CachedLetter(long modified, LettersView.Letter letter) {
    }

    private final JComboBox<String> chooser = new JComboBox<>();
    private boolean filling;
    private final JButton newInvoice = new JButton(I18n.t("manager.newInvoice"));
    private final JButton newLetter = new JButton(I18n.t("manager.newLetter"));
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final JTabbedPane tabs = new JTabbedPane(JTabbedPane.LEFT);
    private final OverviewView overviewView = new OverviewView(this);
    private final InvoicesView invoicesView = new InvoicesView(this);
    private final ReceivedView receivedView = new ReceivedView(this);
    private final LettersView lettersView = new LettersView(this);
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
                if (!canLeaveSettings())
                    return;
                release();
                // Only this window: PDF windows may still be open in the program.
                UI.windowClosed();
            }

            @Override
            public void windowActivated(WindowEvent e) {
                checkForChanges();
            }
        });

        JPanel content = new JPanel(new BorderLayout());
        content.add(createHeader(), BorderLayout.NORTH);
        tabs.addTab(I18n.t("manager.tab.overview"), overviewView);
        tabs.addTab(I18n.t("manager.tab.invoices"), invoicesView);
        tabs.addTab(I18n.t("manager.tab.received"), receivedView);
        tabs.addTab(I18n.t("manager.tab.letters"), lettersView);
        tabs.addTab(I18n.t("manager.tab.contacts"), contactsView);
        tabs.addTab(I18n.t("manager.tab.settings"), settingsView);
        center.add(createWelcome(), WELCOME);
        center.add(tabs, BUSINESS);
        content.add(center, BorderLayout.CENTER);
        setContentPane(content);
        setSize(1240, 800);
        setMinimumSize(new Dimension(900, 560));
        setLocationRelativeTo(null);
        toaster.attachFrame(this);
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "reload");
        getRootPane().getActionMap().put("reload", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                reloadAll();
            }
        });
        watch.start();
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
                    && (business == null || !business.folder().equals(Path.of(folder).toAbsolutePath().normalize()))) {
                if (canLeaveSettings())
                    open(Path.of(folder));
                else
                    fillChooser();
            }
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

    /**
     * The name of the business in the folder, as its settings have it; the folder name if they can't be read.
     */
    private String displayName(String folder) {
        return businessNames.computeIfAbsent(folder, f -> {
            try {
                return Business.open(Path.of(f)).name;
            } catch (Exception e) {
                Path p = Path.of(f);
                return p.getFileName() == null ? f : p.getFileName().toString();
            }
        });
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
        watch.stop();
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
        businessNames.put(m.folder().toString(), m.name);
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
        received = List.of();
        letters = List.of();
        letterCache.clear();
        contacts = List.of();
        ledger = new Ledger();
        statuses = Map.of();
        pendingReminders.clear();
        pendingRecurring = null;
        toaster.clear();
    }

    private void createBusiness() {
        if (!canLeaveSettings())
            return;
        Business m = BusinessWizard.run(this);
        if (m != null)
            open(m.folder());
    }

    private void chooseBusiness() {
        if (!canLeaveSettings())
            return;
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
     * What {@link #reloadInvoices} read.
     */
    private record Read(List<InvoiceFiles> invoices, List<InvoiceFiles> received, List<LettersView.Letter> letters,
                        long signature) {
    }

    /**
     * Reads the invoices, the received invoices and the letters again, in the background, and shows them.
     */
    void reloadInvoices() {
        if (business == null)
            return;
        final Business m = business;
        final int count = ++scan;
        final Map<Path, CachedLetter> cache = new HashMap<>(letterCache);
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new SwingWorker<Read, Void>() {
            @Override
            protected Read doInBackground() throws Exception {
                // Before the files are read: a change while they are read is found the next time.
                long sig = m.signature();
                return new Read(m.readInvoices(), m.readReceived(), readLetters(m, cache), sig);
            }

            @Override
            protected void done() {
                if (count != scan || m != business)
                    return;
                setCursor(Cursor.getDefaultCursor());
                try {
                    Read r = get();
                    invoices = r.invoices();
                    received = r.received();
                    letters = r.letters();
                    signature = r.signature();
                    letterCache.clear();
                    letterCache.putAll(cache);
                } catch (Exception e) {
                    Log.exception(e);
                    invoices = List.of();
                    received = List.of();
                    letters = List.of();
                }
                lettersView.setLetters(m.folder(), letters);
                showStatus();
            }
        }.execute();
    }

    /**
     * Reads the letters; those in the cache that weren't changed come from it. The cache is updated.
     */
    private static List<LettersView.Letter> readLetters(Business m, Map<Path, CachedLetter> cache) throws IOException {
        List<LettersView.Letter> result = new ArrayList<>();
        List<Path> files = m.letterFiles();
        cache.keySet().retainAll(files);
        for (Path f : files) {
            long modified = Files.getLastModifiedTime(f).toMillis();
            CachedLetter c = cache.get(f);
            if (c == null || c.modified() != modified) {
                LetterData d = null;
                try {
                    d = LetterRenderer.read(Files.readAllBytes(f));
                } catch (IOException e) {
                    Log.debug("Letter %s: %s", f, e.getMessage());
                }
                LocalDate date = d != null && d.date != null ? d.date
                        : LocalDate.ofInstant(Files.getLastModifiedTime(f).toInstant(), java.time.ZoneId.systemDefault());
                c = new CachedLetter(modified, new LettersView.Letter(f, date, d == null ? null : d.recipient.name,
                        d == null ? null : d.subject, d == null || d.ourReference == null ? null : d.ourReference.trim()));
                cache.put(f, c);
            }
            result.add(c.letter());
        }
        return result;
    }

    /**
     * Reads everything again: settings (unless they are being edited), payments, contacts and files.
     */
    private void reloadAll() {
        if (business == null)
            return;
        ledger = loadLedger();
        if (!settingsView.isChanged())
            reloadSettingsFromFile();
        reloadContacts();
        reloadInvoices();
    }

    /**
     * Looks in the background whether a file of the business was changed, e.g. by another program or in the folder, and
     * reads everything again if so.
     */
    private void checkForChanges() {
        if (business == null || checking || !isShowing())
            return;
        final Business m = business;
        final long known = signature;
        checking = true;
        new SwingWorker<Long, Void>() {
            @Override
            protected Long doInBackground() {
                return m.signature();
            }

            @Override
            protected void done() {
                checking = false;
                try {
                    if (m == business && get() != known && known == signature)
                        reloadAll();
                } catch (Exception e) {
                    Log.debug("Check for changes: %s", e.getMessage());
                }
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
        contactsView.setData(contacts, invoices, statuses, ledger, letters);
        int due = 0;
        for (Business.Recurring r : business.recurring)
            if (!r.next().isAfter(today))
                ++due;
        overviewView.setSummary(ledger.summary(invoices, statuses, today), due, business.recurring.size());
        receivedView.setInvoices(business.receivedFolder(), received, receivedStatus(today));
    }

    /**
     * The status of the received invoices: paid if the ledger says so, else open or overdue by the due date.
     */
    private Map<Path, InvoiceStatus> receivedStatus(LocalDate today) {
        Map<Path, InvoiceStatus> result = new HashMap<>();
        for (InvoiceFiles i : received) {
            InvoiceEntry e = i.data();
            if (!e.isReadable() || e.gross() == null)
                continue;
            LocalDate paidOn = ledger.settledOn(key(e.file()));
            InvoiceStatus.State state = e.isCreditNote() ? InvoiceStatus.State.CREDIT_NOTE
                    : paidOn != null ? InvoiceStatus.State.PAID
                    : e.dueDate() != null && e.dueDate().isBefore(today) ? InvoiceStatus.State.OVERDUE
                    : InvoiceStatus.State.OPEN;
            boolean open = state.isOpen();
            result.put(e.file(), new InvoiceStatus(state, paidOn != null ? e.gross() : BigDecimal.ZERO,
                    BigDecimal.ZERO, open ? e.gross() : BigDecimal.ZERO, e.dueDate(), 0, paidOn, false));
        }
        return result;
    }

    /**
     * A file of the business as the ledger names it: relative to the folder, with "/".
     */
    private String key(Path file) {
        return business.folder().relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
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
        letter.subject = l.fill(l.subject(), e, s, level, today, business.interestRate, language);
        letter.body = l.fill(l.text(), e, s, level, today, business.interestRate, language);
        for (Party p : InvoiceData.loadParties(business.settingsFile(), Role.SELLER))
            if (Party.sameName(p.name, e.seller())) {
                letter.sender.copyFrom(p);
                break;
            }
        Party customer = contactOf(invoice);
        if (customer != null)
            letter.recipient.copyFrom(customer);
        else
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
        contactsView.setData(contacts, invoices, statuses, ledger, letters);
    }

    private void reloadSettings() {
        settingsView.load(business, InvoiceData.loadParties(business.settingsFile(), Role.SELLER));
        settingsChanged(false);
    }

    /**
     * Reads the settings file again, e.g. after another program changed it, and shows it.
     */
    private void reloadSettingsFromFile() {
        try {
            Business fresh = Business.open(business.folder());
            business.name = fresh.name;
            business.invoicePattern = fresh.invoicePattern;
            business.lastInvoiceNumbers.clear();
            business.lastInvoiceNumbers.putAll(fresh.lastInvoiceNumbers);
            business.customerPattern = fresh.customerPattern;
            business.lastCustomerNumber = fresh.lastCustomerNumber;
            business.lastSeller = fresh.lastSeller;
            business.paymentDays = fresh.paymentDays;
            business.reminderLevels = fresh.reminderLevels;
            business.interestRate = fresh.interestRate;
            business.recurring.clear();
            business.recurring.addAll(fresh.recurring);
        } catch (IOException e) {
            Log.debug("Settings of %s: %s", business.folder(), e.getMessage());
        }
        showBusiness();
        reloadSettings();
    }

    // ---------------------------------------------------------------- actions of the views

    void newInvoice() {
        if (business != null)
            new EInvoiceWizard().start(this);
    }

    /**
     * A new invoice to the contact.
     */
    void newInvoice(Party contact) {
        if (business != null)
            new EInvoiceWizard().start(this, contact);
    }

    void newLetter() {
        if (business != null)
            new LetterWizard().start(this);
    }

    /**
     * A new letter to the contact, from the identity of the last invoice.
     */
    void newLetter(Party contact) {
        if (business == null)
            return;
        LetterData letter = new LetterData();
        letter.language = "de".equals(I18n.getLocale().getLanguage()) ? "de" : "en";
        letter.date = LocalDate.now();
        Party sender = lastSeller();
        if (sender != null)
            letter.sender.copyFrom(sender);
        letter.recipient.copyFrom(contact);
        new LetterWizard().start(this, letter);
    }

    /**
     * The identity of the last invoice, else the first one; null if there is none.
     */
    private Party lastSeller() {
        List<Party> sellers = InvoiceData.loadParties(business.settingsFile(), Role.SELLER);
        for (Party p : sellers)
            if (business.lastSeller != null && Party.sameName(p.name, business.lastSeller))
                return p;
        return sellers.isEmpty() ? null : sellers.get(0);
    }

    /**
     * The contact an invoice was written to, null if none fits.
     */
    private Party contactOf(InvoiceFiles invoice) {
        for (Party p : contacts)
            if (Contacts.invoicesOf(p, List.of(invoice)).size() == 1)
                return p;
        return null;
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

    /**
     * Saves the settings.
     *
     * @return False if a value is wrong or they couldn't be written; the user was told.
     */
    boolean saveSettings(SettingsView view) {
        if (!view.apply(business))
            return false;
        boolean saved = true;
        try {
            business.save();
            businessNames.put(business.folder().toString(), business.name);
            toast(ToastType.SUCCESS, I18n.t("manager.settings.saved"));
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("manager.saveFailed", business.settingsFile(), e.getMessage()),
                    I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
            saved = false;
        }
        showBusiness();
        fillChooser();
        reloadSettings();
        showStatus();
        return saved;
    }

    /**
     * Drops the changes of the settings: they are read from the file again.
     */
    void discardSettings() {
        if (business != null)
            reloadSettingsFromFile();
    }

    /**
     * Marks the tab of the settings while they have changes that aren't saved.
     */
    void settingsChanged(boolean changed) {
        int index = tabs.indexOfComponent(settingsView);
        if (index >= 0)
            tabs.setTitleAt(index, I18n.t("manager.tab.settings") + (changed ? " \u2022" : ""));
    }

    /**
     * Asks what to do with changes of the settings that aren't saved, before the business is closed or another one
     * is opened: save them, drop them, or stay.
     *
     * @return True if the business may be closed.
     */
    private boolean canLeaveSettings() {
        if (business == null || !settingsView.isChanged())
            return true;
        tabs.setSelectedComponent(settingsView);
        int answer = JOptionPane.showConfirmDialog(this, I18n.t("manager.settings.unsavedQuestion", business.name),
                I18n.t("manager.app"), JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (answer == JOptionPane.YES_OPTION)
            return saveSettings(settingsView);
        if (answer == JOptionPane.NO_OPTION) {
            reloadSettings();
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- more actions

    /**
     * Notes that the open amount of the invoice was paid today.
     */
    void markPaid(InvoiceFiles invoice) {
        InvoiceStatus s = status(invoice.data());
        if (s == null || s.open().signum() <= 0)
            return;
        if (addPayment(new Ledger.Payment(invoice.data().number(), LocalDate.now(), s.open(), null)))
            toast(ToastType.SUCCESS, I18n.t("manager.markPaid.done", escape(invoice.data().number()),
                    InvoiceTable.amountFormat().format(s.open())));
    }

    /**
     * Shows one invoice in the list of invoices.
     */
    void showInvoice(String number) {
        tabs.setSelectedComponent(invoicesView);
        invoicesView.showInvoice(number);
    }

    void showContacts() {
        tabs.setSelectedComponent(contactsView);
    }

    /**
     * True if the business has an invoice with the number.
     */
    boolean hasInvoice(String number) {
        return number != null && Business.numbers(invoices).contains(number.trim());
    }

    /**
     * The PDF of an invoice, the first file if it has none.
     */
    private static Path pdfOf(InvoiceFiles invoice) {
        for (Path f : invoice.files())
            if (f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pdf"))
                return f;
        return invoice.files().get(0);
    }

    /**
     * Writes an e-mail with the invoice: the mail program opens with the address of the customer, subject and text;
     * the PDF is put on the clipboard as a file, to be pasted as attachment (a mailto link can't attach it).
     */
    void email(InvoiceFiles invoice) {
        Party customer = contactOf(invoice);
        String number = invoice.data().number();
        sendMail(customer == null ? null : customer.email, I18n.t("manager.email.subject", number),
                I18n.t("manager.email.body", number), pdfOf(invoice));
    }

    /**
     * Writes an e-mail with the letter, see {@link #email}.
     */
    void emailLetter(LettersView.Letter letter) {
        String to = null;
        for (Party p : contacts)
            if (letter.recipient() != null && Party.sameName(p.name, letter.recipient()))
                to = p.email;
        String subject = letter.subject() == null ? letter.file().getFileName().toString() : letter.subject();
        sendMail(to, subject, I18n.t("manager.email.letterBody"), letter.file());
    }

    private void sendMail(String to, String subject, String body, Path file) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new FileSelection(file), null);
        } catch (IllegalStateException e) {
            Log.debug("Clipboard: %s", e.getMessage());
        }
        boolean opened = false;
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MAIL))
            try {
                Desktop.getDesktop().mail(new URI("mailto:" + (to == null ? "" : encode(to.trim())) + "?subject="
                        + encode(subject) + "&body=" + encode(body)));
                opened = true;
            } catch (Exception e) {
                Log.debug("Mail: %s", e.getMessage());
            }
        if (opened)
            toast(ToastType.INFO, I18n.t("manager.email.attach", escape(file.getFileName().toString())));
        else {
            JOptionPane.showMessageDialog(this, I18n.t("manager.email.noMail", file.getFileName()),
                    I18n.t("manager.email"), JOptionPane.INFORMATION_MESSAGE);
            showInFolder(file);
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * A file on the clipboard, as the file manager copies it.
     */
    private record FileSelection(Path file) implements Transferable {
        @Override
        public DataFlavor[] getTransferDataFlavors() {
            return new DataFlavor[]{DataFlavor.javaFileListFlavor};
        }

        @Override
        public boolean isDataFlavorSupported(DataFlavor flavor) {
            return DataFlavor.javaFileListFlavor.equals(flavor);
        }

        @Override
        public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
            if (!isDataFlavorSupported(flavor))
                throw new UnsupportedFlavorException(flavor);
            return List.of(file.toFile());
        }
    }

    /**
     * Shows the file in the file manager of the system, selected if it can; else opens its folder.
     */
    void showInFolder(Path file) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
                Desktop.getDesktop().browseFileDirectory(file.toFile());
                return;
            }
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
                new ProcessBuilder("explorer.exe", "/select," + file.toAbsolutePath()).start();
                return;
            }
        } catch (Exception e) {
            Log.debug("Show %s: %s", file, e.getMessage());
        }
        InvoiceTable.openWithSystem(this, file.getParent());
    }

    void openLettersFolder() {
        openFolder(business.lettersFolder());
    }

    void openReceivedFolder() {
        openFolder(business.receivedFolder());
    }

    private void openFolder(Path folder) {
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            Log.exception(e);
        }
        InvoiceTable.openWithSystem(this, folder);
    }

    /**
     * The invoice data of the invoice, null if it can't be read; the user was told.
     */
    private InvoiceData dataOf(InvoiceFiles invoice, String title) {
        try {
            byte[] xml = xmlOf(invoice.data().file());
            if (xml != null)
                return InvoiceData.fromXml(xml);
            JOptionPane.showMessageDialog(this, I18n.t("manager.cancel.noXml", invoice.data().file().getFileName()),
                    title, JOptionPane.WARNING_MESSAGE);
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("manager.copy.failed", invoice.data().number(), e.getMessage()),
                    title, JOptionPane.ERROR_MESSAGE);
        }
        return null;
    }

    /**
     * Starts a new invoice with the data of the invoice: the next number, today as date, the same days until it is
     * due; a service period moves by the months since the old invoice.
     */
    void copyInvoice(InvoiceFiles invoice) {
        InvoiceEntry e = invoice.data();
        InvoiceData data = dataOf(invoice, I18n.t("manager.copyInvoice"));
        if (data == null)
            return;
        LocalDate today = LocalDate.now();
        LocalDate oldDate = data.issueDate;
        String oldNumber = data.number;
        data.number = business.proposeInvoiceNumber(today, Business.numbers(invoices));
        data.issueDate = today;
        data.dueDate = oldDate != null && data.dueDate != null
                ? today.plusDays(ChronoUnit.DAYS.between(oldDate, data.dueDate)) : null;
        if (data.deliveryDate != null)
            data.deliveryDate = today;
        if (oldDate != null && (data.periodStart != null || data.periodEnd != null)) {
            long months = ChronoUnit.MONTHS.between(oldDate.withDayOfMonth(1), today.withDayOfMonth(1));
            data.periodStart = data.periodStart == null ? null : data.periodStart.plusMonths(months);
            data.periodEnd = data.periodEnd == null ? null : data.periodEnd.plusMonths(months);
        }
        data.precedingInvoice = null;
        if (data.paymentReference != null && data.paymentReference.equals(oldNumber))
            data.paymentReference = null;
        new EInvoiceWizard().start(this, data, I18n.t("manager.copy.name", e.number()));
    }

    /**
     * Asks how often the invoice is to be written again.
     */
    void repeat(InvoiceFiles invoice) {
        InvoiceEntry e = invoice.data();
        Business.Recurring now = business.recurringOf(e.number());
        int[] months = {0, 1, 3, 6, 12};
        String[] names = new String[months.length];
        int selected = 0;
        for (int i = 0; i < months.length; ++i) {
            names[i] = I18n.t("manager.repeat.months." + months[i]);
            if (now != null && now.months() == months[i])
                selected = i;
        }
        JComboBox<String> choice = new JComboBox<>(names);
        choice.setSelectedIndex(selected);
        if (JOptionPane.showConfirmDialog(this, new Object[]{I18n.t("manager.repeat.text", e.number()), choice},
                I18n.t("manager.repeat"), JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION)
            return;
        int m = months[choice.getSelectedIndex()];
        LocalDate next = null;
        if (m > 0) {
            LocalDate today = LocalDate.now();
            next = e.issueDate() == null ? today : e.issueDate();
            while (!next.isAfter(today))
                next = next.plusMonths(m);
        }
        business.setRecurring(e.number(), m, next);
        try {
            business.save();
        } catch (IOException x) {
            Log.exception(x);
            JOptionPane.showMessageDialog(this, I18n.t("manager.saveFailed", business.settingsFile(), x.getMessage()),
                    I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
        }
        showStatus();
        if (next != null)
            toast(ToastType.SUCCESS, I18n.t("manager.repeat.done", escape(e.number()),
                    next.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(I18n.getLocale()))));
    }

    boolean isRecurring(InvoiceEntry invoice) {
        return business != null && invoice.number() != null && business.recurringOf(invoice.number().trim()) != null;
    }

    /**
     * Starts the next invoice of the first recurring invoice that is due; it is noted when the invoice is stored.
     */
    void writeRecurring() {
        LocalDate today = LocalDate.now();
        for (Business.Recurring r : business.recurring) {
            if (r.next().isAfter(today))
                continue;
            for (InvoiceFiles i : invoices)
                if (i.data().number() != null && i.data().number().trim().equals(r.invoice())) {
                    pendingRecurring = r.invoice();
                    copyInvoice(i);
                    return;
                }
            JOptionPane.showMessageDialog(this, I18n.t("manager.repeat.missing", r.invoice()),
                    I18n.t("manager.repeat"), JOptionPane.WARNING_MESSAGE);
            return;
        }
    }

    /**
     * Writes the invoices as CSV file, e.g. for the tax advisor.
     *
     * @param shown    The invoices, null for those of this year.
     * @param statuses Their status, null for the one of all invoices.
     */
    void exportInvoices(List<InvoiceFiles> shown, Map<Path, InvoiceStatus> statuses) {
        List<InvoiceFiles> list = shown;
        int year = LocalDate.now().getYear();
        if (list == null) {
            list = new ArrayList<>();
            for (InvoiceFiles i : invoices)
                if (i.data().issueDate() != null && i.data().issueDate().getYear() == year)
                    list.add(i);
        }
        Path file = chooseCsv(I18n.t("manager.export.invoicesFile", shown == null ? String.valueOf(year)
                : LocalDate.now().toString()));
        if (file == null)
            return;
        CsvExport export = new CsvExport(I18n.getLocale());
        writeCsv(file, export.invoices(list, statuses == null ? this.statuses : statuses, ledger, business.folder()));
    }

    void exportPayments() {
        Path file = chooseCsv(I18n.t("manager.export.paymentsFile", LocalDate.now().toString()));
        if (file != null)
            writeCsv(file, new CsvExport(I18n.getLocale()).payments(ledger, invoices));
    }

    private Path chooseCsv(String name) {
        JFileChooser fc = new JFileChooser(business.folder().toFile());
        fc.setDialogTitle(I18n.t("manager.export"));
        fc.setSelectedFile(new File(business.folder().toFile(), InvoiceFiles.fileName(name) + ".csv"));
        fc.setFileFilter(new FileNameExtensionFilter("CSV", "csv"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION)
            return null;
        File f = fc.getSelectedFile();
        if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".csv"))
            f = new File(f.getParentFile(), f.getName() + ".csv");
        if (f.exists() && JOptionPane.showConfirmDialog(this, I18n.t("manager.replaceFile", f.getName()),
                I18n.t("manager.export"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION)
            return null;
        return f.toPath();
    }

    private void writeCsv(Path file, String csv) {
        try {
            CsvExport.write(file, csv);
            toast(ToastType.SUCCESS, I18n.t("manager.export.done", escape(file.getFileName().toString())));
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(this, I18n.t("manager.storeFailed", e.getMessage()), I18n.t("manager.export"),
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Reads bank statements (CAMT), finds the invoices the credits pay and notes the payments the user confirms.
     */
    void importBankStatement() {
        JFileChooser fc = new JFileChooser(Preferences.getInstance().getString(Preferences.USER_PREF_LAST_IMPORT_DIR, null));
        fc.setDialogTitle(I18n.t("manager.bank"));
        fc.setMultiSelectionEnabled(true);
        fc.setFileFilter(new FileNameExtensionFilter(I18n.t("manager.bank.files"), "xml", "sta", "mt940", "940", "txt"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION)
            return;
        List<BankStatement.Credit> credits = new ArrayList<>();
        for (File f : fc.getSelectedFiles())
            try {
                credits.addAll(BankStatement.read(Files.readAllBytes(f.toPath())));
                Preferences.getInstance().set(Preferences.USER_PREF_LAST_IMPORT_DIR, f.getParent());
            } catch (IOException e) {
                Log.debug("Bank statement %s: %s", f, e.getMessage());
                JOptionPane.showMessageDialog(this, I18n.t("manager.bank.unreadable", f.getName(), e.getMessage()),
                        I18n.t("manager.bank"), JOptionPane.WARNING_MESSAGE);
            }
        if (credits.isEmpty()) {
            if (fc.getSelectedFiles().length > 0)
                toast(ToastType.INFO, I18n.t("manager.bank.none"));
            return;
        }
        List<BankStatement.Match> chosen = BankImportDialog.choose(this,
                BankStatement.match(credits, invoices, statuses, ledger));
        if (chosen.isEmpty())
            return;
        Ledger l = readLedgerForChange();
        if (l == null)
            return;
        for (BankStatement.Match m : chosen) {
            BankStatement.Credit c = m.credit();
            l.add(new Ledger.Payment(m.invoice().data().number(), c.date(), c.amount(),
                    c.payer() == null ? I18n.t("manager.bank.note") : I18n.t("manager.bank.noteFrom", c.payer())));
        }
        if (saveLedger(l))
            toast(ToastType.SUCCESS, I18n.t("manager.bank.done", chosen.size()));
    }

    /**
     * Imports received invoices: checks them in the background, copies the e-invoices into the folder of the
     * business and reports what was found.
     *
     * @param files The files, null to choose them.
     */
    void importReceived(List<Path> files) {
        if (business == null)
            return;
        if (files == null) {
            JFileChooser fc = new JFileChooser(Preferences.getInstance().getString(Preferences.USER_PREF_LAST_IMPORT_DIR, null));
            fc.setDialogTitle(I18n.t("manager.received.import"));
            fc.setMultiSelectionEnabled(true);
            fc.setFileFilter(new FileNameExtensionFilter(I18n.t("manager.received.files"), "pdf", "xml"));
            if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION)
                return;
            files = new ArrayList<>();
            for (File f : fc.getSelectedFiles())
                files.add(f.toPath());
            if (!files.isEmpty())
                Preferences.getInstance().set(Preferences.USER_PREF_LAST_IMPORT_DIR, files.get(0).getParent().toString());
        }
        if (files.isEmpty())
            return;
        final List<Path> chosen = files;
        final Business m = business;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() {
                List<String> report = new ArrayList<>();
                for (Path f : chosen)
                    report.add(f.getFileName() + ": " + importOne(m, f));
                return report;
            }

            @Override
            protected void done() {
                setCursor(Cursor.getDefaultCursor());
                List<String> report;
                try {
                    report = get();
                } catch (Exception e) {
                    Log.exception(e);
                    report = List.of(String.valueOf(e.getMessage()));
                }
                tabs.setSelectedComponent(receivedView);
                reloadInvoices();
                JTextArea text = new JTextArea(String.join("\n\n", report), Math.min(20, 3 + report.size() * 3), 70);
                text.setEditable(false);
                text.setLineWrap(true);
                text.setWrapStyleWord(true);
                JOptionPane.showMessageDialog(InvoiceManagerWindow.this, new JScrollPane(text),
                        I18n.t("manager.received.import"), JOptionPane.INFORMATION_MESSAGE);
            }
        }.execute();
    }

    /**
     * Checks and copies one received invoice.
     *
     * @return What happened, for the report.
     */
    private static String importOne(Business m, Path file) {
        InvoiceEntry entry = InvoiceScan.read(file);
        if (entry == null)
            return I18n.t("manager.received.noInvoice");
        if (!entry.isReadable())
            return I18n.t("manager.received.unreadable", entry.error());
        try {
            for (InvoiceFiles i : m.readReceived())
                if (i.data().isReadable() && entry.number() != null && entry.number().equals(i.data().number())
                        && Party.sameName(entry.seller(), i.data().seller()))
                    return I18n.t("manager.received.known", entry.number());
            EInvoice.Validation v = EInvoice.validate(Files.readAllBytes(file), file.getFileName().toString());
            Path stored = m.storeReceived(file, entry);
            String result = I18n.t("manager.received.stored", entry.number(), entry.seller(),
                    m.folder().relativize(stored));
            if (v.valid())
                return result + "\n" + I18n.t("manager.received.valid");
            List<String> messages = v.messages().subList(0, Math.min(5, v.messages().size()));
            return result + "\n" + I18n.t("manager.received.findings", v.messages().size()) + "\n  "
                    + String.join("\n  ", messages);
        } catch (FileAlreadyExistsException e) {
            return I18n.t("manager.received.exists", e.getMessage());
        } catch (Exception e) {
            Log.exception(e);
            return I18n.t("manager.storeFailed", e.getMessage());
        }
    }

    /**
     * Notes a received invoice as paid today, or as not paid.
     */
    void settleReceived(InvoiceFiles invoice, boolean paid) {
        Ledger l = readLedgerForChange();
        if (l == null)
            return;
        l.settle(key(invoice.data().file()), paid ? LocalDate.now() : null);
        saveLedger(l);
    }

    /**
     * Writes all files of the business into a ZIP file the user chooses.
     */
    void backup() {
        Path parent = business.folder().getParent();
        JFileChooser fc = new JFileChooser(parent == null ? null : parent.toFile());
        fc.setDialogTitle(I18n.t("manager.settings.backup"));
        fc.setFileFilter(new FileNameExtensionFilter("ZIP", "zip"));
        String name = InvoiceFiles.fileName(business.name + " " + LocalDate.now()) + ".zip";
        fc.setSelectedFile(parent == null ? new File(name) : parent.resolve(name).toFile());
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION)
            return;
        File f = fc.getSelectedFile();
        if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".zip"))
            f = new File(f.getParentFile(), f.getName() + ".zip");
        if (f.exists() && JOptionPane.showConfirmDialog(this, I18n.t("manager.replaceFile", f.getName()),
                I18n.t("manager.settings.backup"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION)
            return;
        final Path zip = f.toPath();
        final Business m = business;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                m.backup(zip);
                return null;
            }

            @Override
            protected void done() {
                setCursor(Cursor.getDefaultCursor());
                try {
                    get();
                    toast(ToastType.SUCCESS, I18n.t("manager.settings.backup.done", escape(zip.toString())));
                } catch (Exception e) {
                    Log.exception(e);
                    JOptionPane.showMessageDialog(InvoiceManagerWindow.this, I18n.t("manager.storeFailed",
                            e.getCause() != null ? e.getCause().getMessage() : e.getMessage()),
                            I18n.t("manager.settings.backup"), JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    /**
     * Closes the business; the window shows the start page.
     */
    void closeBusinessByUser() {
        if (!canLeaveSettings())
            return;
        closeBusiness();
        fillChooser();
        showBusiness();
    }

    /**
     * Shows subject and text of a reminder level with the values of an invoice: the first overdue one, else the
     * latest invoice.
     */
    void previewReminder(ReminderLevel level, int number, BigDecimal interestRate) {
        InvoiceFiles sample = null;
        for (InvoiceFiles i : invoices) {
            InvoiceStatus s = status(i.data());
            if (s == null || s.state() == InvoiceStatus.State.CREDIT_NOTE)
                continue;
            if (s.state() == InvoiceStatus.State.OVERDUE) {
                sample = i;
                break;
            }
            if (sample == null || (i.data().issueDate() != null && sample.data().issueDate() != null
                    && i.data().issueDate().isAfter(sample.data().issueDate())))
                sample = i;
        }
        if (sample == null) {
            JOptionPane.showMessageDialog(this, I18n.t("manager.settings.reminder.preview.none"),
                    I18n.t("manager.settings.reminder.preview"), JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        LocalDate today = LocalDate.now();
        Locale language = "de".equals(I18n.getLocale().getLanguage()) ? Locale.GERMAN : Locale.ENGLISH;
        InvoiceStatus s = status(sample.data());
        String text = level.fill(level.subject(), sample.data(), s, number, today, interestRate, language) + "\n\n"
                + level.fill(level.text(), sample.data(), s, number, today, interestRate, language);
        JTextArea area = new JTextArea(text, 16, 64);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setCaretPosition(0);
        JOptionPane.showMessageDialog(this, new Object[]{I18n.t("manager.settings.reminder.preview.with",
                        sample.data().number()), new JScrollPane(area)}, I18n.t("manager.settings.reminder.preview"),
                JOptionPane.PLAIN_MESSAGE);
    }

    /**
     * Shows a message that goes away by itself. The text is HTML: escape values with {@link #escape}.
     */
    private void toast(ToastType type, String html) {
        toaster.toast(type, type == ToastType.ERROR ? 20000 : 6000, "<html>" + html + "</html>");
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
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
            if (pendingRecurring != null) {
                business.recurringWritten(pendingRecurring);
                pendingRecurring = null;
            }
            Path file = business.storeInvoice(pdf, entry);
            toast(ToastType.SUCCESS, I18n.t("manager.invoiceStored", escape(entry.number()),
                    escape(business.folder().relativize(file).toString())));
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
        if (!settingsView.isChanged())
            reloadSettings();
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
        LocalDate date = letter != null && letter.date != null ? letter.date : LocalDate.now();
        if (level == null) {
            String subject = letter == null || letter.subject == null || letter.subject.isBlank() ? null
                    : letter.subject.trim();
            String recipient = letter == null || letter.recipient.name == null ? null : letter.recipient.name.trim();
            String name = date + (recipient == null ? "" : " " + recipient) + (subject == null ? "" : " - " + subject);
            return storeLetter(parent, pdf, name.length() > 120 ? name.substring(0, 120).trim() : name, date);
        }
        if (!storeLetter(parent, pdf, I18n.t("manager.reminderFile", level, number), date))
            return false;
        pendingReminders.remove(number);
        Ledger l = readLedgerForChange();
        if (l != null) {
            l.add(new Ledger.Reminder(number, letter.date != null ? letter.date : LocalDate.now(), level));
            saveLedger(l);
        }
        return true;
    }

    /**
     * Stores a letter in the letter folder of its year, see {@link Business#storeLetter}, and shows it in the list.
     */
    private boolean storeLetter(Component parent, byte[] pdf, String name, LocalDate date) {
        try {
            Path file = business.storeLetter(pdf, name, date);
            toast(ToastType.SUCCESS, I18n.t("manager.letterStored",
                    escape(business.folder().relativize(file).toString())));
        } catch (IOException e) {
            Log.exception(e);
            JOptionPane.showMessageDialog(parent, I18n.t("manager.storeFailed", e.getMessage()),
                    I18n.t("manager.app"), JOptionPane.ERROR_MESSAGE);
            return false;
        }
        reloadInvoices();
        return true;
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
