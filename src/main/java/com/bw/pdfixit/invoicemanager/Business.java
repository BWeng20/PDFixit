package com.bw.pdfixit.invoicemanager;

import com.bw.pdfixit.Log;
import com.bw.pdfixit.SafeFile;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceScan;
import com.bw.pdfixit.invoice.Party;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A business whose documents are kept in one folder.
 * <pre>
 * business.json   the settings, and the own identities (sellers) as "parties", in the format of
 *                 {@link InvoiceData#partiesFile()}
 * contacts.json   the address book, in the same format
 * ledger.json     the payments, see {@link Ledger}
 * invoices/2026/  the issued invoices, never changed: per invoice the PDF, also the XML or a folder with attachments
 * letters/        the letters
 * templates/      the templates of the business
 * .lock           while the business is open in a program
 * .invoice-cache.json  what was read from the invoices, see {@link InvoiceCache}
 * </pre>
 * The invoices are the truth: what can be read from them (numbers, amounts, buyers) isn't stored again, only kept in
 * the cache.
 */
public final class Business {

    public static final String SETTINGS_FILE = "business.json";
    public static final String CONTACTS_FILE = "contacts.json";
    public static final String LEDGER_FILE = "ledger.json";
    public static final String LOCK_FILE = ".lock";
    public static final String CACHE_FILE = ".invoice-cache.json";
    public static final int DEFAULT_PAYMENT_DAYS = 14;
    public static final String DEFAULT_INVOICE_PATTERN = "RE-{YYYY}-{NNNN}";
    public static final String DEFAULT_CUSTOMER_PATTERN = "K-{NNNN}";

    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    /**
     * The counter of a number pattern: as many digits as there are N, e.g. {NNNN} gives 0007.
     */
    private static final Pattern COUNTER = Pattern.compile("\\{(N+)}");

    private final Path folder;

    public String name;
    /**
     * The pattern of the invoice numbers, see {@link #format}.
     */
    public String invoicePattern = DEFAULT_INVOICE_PATTERN;
    /**
     * The last invoice number given, per year. If the pattern has no year, there is only the key 0: the numbers
     * don't start again each year.
     */
    public final TreeMap<Integer, Integer> lastInvoiceNumbers = new TreeMap<>();
    /**
     * The pattern of the customer numbers, see {@link #format}. They never start again.
     */
    public String customerPattern = DEFAULT_CUSTOMER_PATTERN;
    public int lastCustomerNumber;
    /**
     * The name of the identity (seller) of the last invoice, null at first.
     */
    public String lastSeller;
    /**
     * For invoices without due date: the days after the issue date until they are due.
     */
    public int paymentDays = DEFAULT_PAYMENT_DAYS;
    /**
     * The levels of payment reminders, see {@link ReminderLevel}. A business without them in its settings has
     * {@link ReminderLevel#defaults()}.
     */
    public List<ReminderLevel> reminderLevels = ReminderLevel.defaults();

    /**
     * A business in this folder. Nothing is read or written, see {@link #open} and {@link #create}.
     */
    public Business(Path folder) {
        this.folder = folder.toAbsolutePath().normalize();
    }

    // ---------------------------------------------------------------- files

    public Path folder() {
        return folder;
    }

    /**
     * The settings, also the own identities (the presets of the sellers).
     */
    public Path settingsFile() {
        return folder.resolve(SETTINGS_FILE);
    }

    /**
     * The address book (the presets of the buyers).
     */
    public Path contactsFile() {
        return folder.resolve(CONTACTS_FILE);
    }

    /**
     * The payments, see {@link Ledger}.
     */
    public Path ledgerFile() {
        return folder.resolve(LEDGER_FILE);
    }

    public Ledger loadLedger() throws IOException {
        return Ledger.load(ledgerFile());
    }

    public Path invoicesFolder() {
        return folder.resolve("invoices");
    }

    public Path lettersFolder() {
        return folder.resolve("letters");
    }

    public Path templatesFolder() {
        return folder.resolve("templates");
    }

    /**
     * Where an invoice is stored: in the folder of the year of its date, named after its number.
     * Characters that can't be in a file name are replaced by "_".
     */
    public Path invoiceFile(String number, LocalDate date) {
        return invoicesFolder().resolve(String.valueOf(date.getYear()))
                .resolve(InvoiceFiles.fileName(number) + ".pdf");
    }

    /**
     * True if the folder has the settings of a business.
     */
    public static boolean isBusiness(Path folder) {
        return Files.isRegularFile(folder.resolve(SETTINGS_FILE));
    }

    // ---------------------------------------------------------------- reading and writing

    /**
     * Reads the settings of the business in the folder.
     *
     * @throws IOException If the folder is no business or the settings can't be read.
     */
    public static Business open(Path folder) throws IOException {
        Business m = new Business(folder);
        if (!isBusiness(folder))
            throw new IOException("No " + SETTINGS_FILE + " in " + m.folder);
        JsonNode root = MAPPER.readTree(m.settingsFile().toFile());
        if (root == null || !root.isObject())
            throw new IOException("Not a business folder: " + m.settingsFile());
        m.name = text(root.get("name"));
        if (m.name == null)
            m.name = m.folder.getFileName() == null ? m.folder.toString() : m.folder.getFileName().toString();
        m.lastSeller = text(root.get("lastSeller"));
        if (root.path("paymentDays").canConvertToInt() && root.path("paymentDays").asInt() >= 0)
            m.paymentDays = root.path("paymentDays").asInt();
        List<ReminderLevel> levels = new ArrayList<>();
        for (JsonNode l : root.path("reminderLevels")) {
            String subject = text(l.get("subject"));
            String text = l.hasNonNull("text") ? l.get("text").asText() : null;
            if (subject != null && text != null)
                levels.add(new ReminderLevel(Math.max(0, l.path("days").asInt(14)),
                        Math.max(0, l.path("deadlineDays").asInt(7)), subject, text));
        }
        if (!levels.isEmpty())
            m.reminderLevels = List.copyOf(levels);
        JsonNode invoices = root.path("invoiceNumbers");
        String pattern = text(invoices.get("pattern"));
        if (isValidPattern(pattern))
            m.invoicePattern = pattern;
        for (Map.Entry<String, JsonNode> e : invoices.path("last").properties()) {
            if (e.getKey().matches("\\d{1,4}") && e.getValue().canConvertToInt())
                m.lastInvoiceNumbers.put(Integer.valueOf(e.getKey()), e.getValue().asInt());
        }
        JsonNode customers = root.path("customerNumbers");
        pattern = text(customers.get("pattern"));
        if (isValidPattern(pattern))
            m.customerPattern = pattern;
        m.lastCustomerNumber = customers.path("last").asInt(0);
        return m;
    }

    private static String text(JsonNode n) {
        return n == null || !n.isTextual() || n.asText().isBlank() ? null : n.asText().trim();
    }

    /**
     * Writes the settings. Other content of the file, e.g. the identities, is kept.
     */
    public void save() throws IOException {
        Path file = settingsFile();
        ObjectNode root = null;
        if (Files.exists(file) && MAPPER.readTree(file.toFile()) instanceof ObjectNode o)
            root = o;
        if (root == null)
            root = MAPPER.createObjectNode();
        root.put("name", name);
        if (lastSeller == null)
            root.remove("lastSeller");
        else
            root.put("lastSeller", lastSeller);
        root.put("paymentDays", paymentDays);
        ArrayNode levels = root.putArray("reminderLevels");
        for (ReminderLevel l : reminderLevels) {
            ObjectNode n = levels.addObject();
            n.put("days", l.days());
            n.put("deadlineDays", l.deadlineDays());
            n.put("subject", l.subject());
            n.put("text", l.text());
        }
        ObjectNode invoices = root.putObject("invoiceNumbers");
        invoices.put("pattern", invoicePattern);
        ObjectNode last = invoices.putObject("last");
        for (Map.Entry<Integer, Integer> e : lastInvoiceNumbers.entrySet())
            last.put(String.valueOf(e.getKey()), e.getValue());
        ObjectNode customers = root.putObject("customerNumbers");
        customers.put("pattern", customerPattern);
        customers.put("last", lastCustomerNumber);
        final ObjectNode content = root;
        SafeFile.write(file, os -> MAPPER.writeValue(os, content));
    }

    /**
     * Makes the folders and files of a new business, with its first identity.
     *
     * @param identity The seller. It is stored as preset of a seller only.
     * @throws IOException If the folder is a business already, or writing failed.
     */
    public void create(Party identity) throws IOException {
        if (isBusiness(folder))
            throw new IOException("Already a business folder: " + folder);
        Files.createDirectories(invoicesFolder());
        Files.createDirectories(lettersFolder());
        Files.createDirectories(templatesFolder());
        save();
        Party seller = identity.copy();
        seller.asSeller = true;
        seller.asBuyer = false;
        InvoiceData.saveParties(settingsFile(), List.of(seller));
        if (!Files.exists(contactsFile()))
            InvoiceData.saveParties(contactsFile(), List.of());
    }

    // ---------------------------------------------------------------- invoices

    /**
     * The invoices in the invoice folder, with all their files, see {@link InvoiceFiles#group}. Hidden files and
     * files whose name starts with "~" (e.g. lock files of office programs) are left out.<br>
     * Only files that are new or changed since the last time are read, the others come from the cache.
     */
    public synchronized List<InvoiceFiles> readInvoices() throws IOException {
        Path folder = invoicesFolder();
        Map<Path, InvoiceEntry> read = new LinkedHashMap<>();
        InvoiceCache cache = InvoiceCache.load(folder().resolve(CACHE_FILE));
        InvoiceCache next = new InvoiceCache();
        boolean changed = false;
        if (Files.isDirectory(folder))
            for (Path file : allFiles(folder)) {
                if (!InvoiceFiles.isInvoiceFormat(file)) {
                    read.put(file, null);
                    continue;
                }
                String key = folder.relativize(file).toString().replace('\\', '/');
                BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
                long size = attrs.size(), modified = attrs.lastModifiedTime().toMillis();
                InvoiceCache.Read cached = cache.find(key, size, modified);
                InvoiceEntry entry;
                if (cached != null)
                    entry = withFile(cached.entry(), file);
                else {
                    entry = InvoiceScan.read(file);
                    changed = true;
                }
                next.put(key, size, modified, entry);
                read.put(file, entry);
            }
        if (changed || next.size() != cache.size())
            next.save(folder().resolve(CACHE_FILE));
        return InvoiceFiles.group(folder, read, true);
    }

    private static InvoiceEntry withFile(InvoiceEntry e, Path file) {
        return e == null ? null : new InvoiceEntry(file, e.number(), e.documentCode(), e.preceding(), e.issueDate(),
                e.dueDate(), e.seller(), e.buyer(), e.buyerId(), e.net(), e.tax(), e.gross(), e.currency(), e.error());
    }

    /**
     * All files in the folder and its subfolders, sorted by path. Folders that can't be read are skipped.
     */
    private static List<Path> allFiles(Path folder) throws IOException {
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return dir.equals(folder) || !isHidden(dir) ? FileVisitResult.CONTINUE : FileVisitResult.SKIP_SUBTREE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile() && !isHidden(file))
                    files.add(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                Log.debug("Skipped %s: %s", file, e.getMessage());
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(null);
        return files;
    }

    private static boolean isHidden(Path file) {
        String name = file.getFileName().toString();
        return name.startsWith(".") || name.startsWith("~");
    }

    /**
     * The invoice numbers there are, also those of invoices whose files differ.
     */
    public static Set<String> numbers(List<InvoiceFiles> invoices) {
        Set<String> numbers = new HashSet<>();
        for (InvoiceFiles i : invoices)
            if (i.data().number() != null)
                numbers.add(i.data().number().trim());
        return numbers;
    }

    /**
     * Stores an invoice that was generated for the business, see {@link #invoiceFile}, and notes its number and seller.
     * The caller checks before that the number is not used.
     *
     * @param pdf     The invoice.
     * @param invoice Its data, see {@link InvoiceScan#readPdf}. It must have a number.
     * @return The file.
     * @throws java.nio.file.FileAlreadyExistsException If there is a file of that name.
     */
    public Path storeInvoice(byte[] pdf, InvoiceEntry invoice) throws IOException {
        LocalDate date = invoice.issueDate() == null ? LocalDate.now() : invoice.issueDate();
        Path file = invoiceFile(invoice.number(), date);
        if (Files.exists(file))
            throw new FileAlreadyExistsException(file.toString());
        Files.createDirectories(file.getParent());
        SafeFile.write(file, os -> os.write(pdf));
        invoiceSaved(invoice.number(), date);
        if (invoice.seller() != null)
            lastSeller = invoice.seller();
        save();
        return file;
    }

    // ---------------------------------------------------------------- numbers

    /**
     * True if the pattern has a counter, e.g. {NNNN}.
     */
    public static boolean isValidPattern(String pattern) {
        return pattern != null && COUNTER.matcher(pattern).find();
    }

    private static boolean hasYear(String pattern) {
        return pattern.contains("{YYYY}") || pattern.contains("{YY}");
    }

    /**
     * A number made from a pattern: {YYYY} is the year, {YY} its last two digits, {N...} the counter with as many
     * digits as there are N (more if it is larger). Everything else stays as it is.
     */
    public static String format(String pattern, int year, int counter) {
        String s = pattern.replace("{YYYY}", String.format("%04d", year))
                .replace("{YY}", String.format("%02d", year % 100));
        Matcher m = COUNTER.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find())
            m.appendReplacement(sb, Matcher.quoteReplacement(String.format("%0" + m.group(1).length() + "d", counter)));
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * The counter of a number made from the pattern for this year, null if the number doesn't fit the pattern.
     */
    static Integer counterOf(String pattern, int year, String number) {
        String s = pattern.replace("{YYYY}", String.format("%04d", year))
                .replace("{YY}", String.format("%02d", year % 100));
        Matcher m = COUNTER.matcher(s);
        StringBuilder regex = new StringBuilder();
        int end = 0;
        while (m.find()) {
            regex.append(Pattern.quote(s.substring(end, m.start()))).append("(\\d+)");
            end = m.end();
        }
        regex.append(Pattern.quote(s.substring(end)));
        Matcher n = Pattern.compile(regex.toString()).matcher(number == null ? "" : number.trim());
        if (!n.matches() || n.groupCount() == 0)
            return null;
        try {
            return Integer.valueOf(n.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private int yearKey(LocalDate date) {
        return hasYear(invoicePattern) ? date.getYear() : 0;
    }

    /**
     * The number for the next invoice. It is only used up by {@link #invoiceSaved}.
     *
     * @param date The date of the invoice, it gives the year.
     * @param used The numbers of the invoices there are, they are skipped.
     */
    public String proposeInvoiceNumber(LocalDate date, Set<String> used) {
        int n = lastInvoiceNumbers.getOrDefault(yearKey(date), 0);
        String number;
        do {
            ++n;
            number = format(invoicePattern, date.getYear(), n);
        } while (used.contains(number));
        return number;
    }

    /**
     * Notes that an invoice was saved: if its number fits the pattern and is higher than the last one of its year, the
     * next proposals come after it. Other numbers (the user typed one of his own) change nothing.
     *
     * @return True if the settings changed, they must be saved then.
     */
    public boolean invoiceSaved(String number, LocalDate date) {
        Integer counter = counterOf(invoicePattern, date.getYear(), number);
        int key = yearKey(date);
        if (counter == null || counter <= lastInvoiceNumbers.getOrDefault(key, 0))
            return false;
        lastInvoiceNumbers.put(key, counter);
        return true;
    }

    /**
     * The counter the next invoice number gets in this year, e.g. to show it in the settings.
     */
    public int nextInvoiceCounter(int year) {
        return lastInvoiceNumbers.getOrDefault(hasYear(invoicePattern) ? year : 0, 0) + 1;
    }

    /**
     * Sets the counter the next invoice number gets in this year.
     */
    public void setNextInvoiceCounter(int year, int next) {
        lastInvoiceNumbers.put(hasYear(invoicePattern) ? year : 0, Math.max(0, next - 1));
    }

    /**
     * Gives the contacts that are offered as buyers and have no customer number a new one. Numbers that are there
     * already are skipped.
     *
     * @return True if a contact got a number: the contacts and the settings must be saved then.
     */
    public boolean assignCustomerNumbers(List<Party> contacts) {
        Set<String> used = new HashSet<>();
        for (Party p : contacts)
            if (p.customerId != null && !p.customerId.isBlank())
                used.add(p.customerId.trim());
        int year = LocalDate.now().getYear();
        boolean changed = false;
        for (Party p : contacts) {
            if (!p.asBuyer || (p.customerId != null && !p.customerId.isBlank()) || p.name == null || p.name.isBlank())
                continue;
            String id;
            do {
                ++lastCustomerNumber;
                id = format(customerPattern, year, lastCustomerNumber);
            } while (used.contains(id));
            p.customerId = id;
            used.add(id);
            changed = true;
        }
        return changed;
    }

    // ---------------------------------------------------------------- lock

    /**
     * Who has the business open, if it isn't this program: the content of the lock file. Null if there is none, or it is
     * the one of this program. A program that crashed leaves its lock behind, so the user decides.
     */
    public String lockOwner() {
        Path file = folder.resolve(LOCK_FILE);
        if (!Files.exists(file))
            return null;
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8).trim();
            return text.lines().findFirst().orElse("").equals(lockId()) ? null : text;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Marks the business as open by this program.
     */
    public void lock() throws IOException {
        String text = lockId() + "\n" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + "\n";
        Files.writeString(folder.resolve(LOCK_FILE), text, StandardCharsets.UTF_8);
    }

    /**
     * Removes the mark of this program, the one of another program stays.
     */
    public void unlock() {
        Path file = folder.resolve(LOCK_FILE);
        try {
            if (Files.exists(file) && Files.readString(file, StandardCharsets.UTF_8).lines().findFirst().orElse("").equals(lockId()))
                Files.delete(file);
        } catch (IOException e) {
            // Left behind, the next program asks.
        }
    }

    /**
     * User, computer and process of this program.
     */
    static String lockId() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            host = "?";
        }
        return System.getProperty("user.name") + "@" + host + " (" + ProcessHandle.current().pid() + ")";
    }
}
