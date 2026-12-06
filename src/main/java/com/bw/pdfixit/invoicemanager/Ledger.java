package com.bw.pdfixit.invoicemanager;

import com.bw.pdfixit.SafeFile;
import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceStatus;
import com.bw.pdfixit.invoice.InvoiceStatus.State;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the invoices of a business don't say: the payments and the payment reminders that were sent. The status of the
 * invoices (open, paid, overdue, cancelled, reminded) is calculated from the invoices and these, see {@link #status};
 * it isn't stored.<br>
 * The file has both as lists, and the received invoices that were paid, by their file in the folder of the business:
 * <pre>
 * { "payments": [ { "invoice": "RE-2026-0001", "date": "2026-12-01", "amount": "119.00", "note": "..." } ],
 *   "reminders": [ { "invoice": "RE-2026-0001", "date": "2026-12-10", "level": 1 } ],
 *   "settled": [ { "file": "received/2026/Lumi RE-77.pdf", "date": "2026-12-03" } ] }
 * </pre>
 */
public final class Ledger {

    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    /**
     * A payment of an invoice.
     *
     * @param invoice The invoice number.
     * @param date    When it was paid.
     * @param amount  The amount, in the currency of the invoice.
     * @param note    A text of the user, may be null.
     */
    public record Payment(String invoice, LocalDate date, BigDecimal amount, String note) {
    }

    /**
     * A payment reminder that was sent.
     *
     * @param invoice The invoice number.
     * @param date    The date of the reminder.
     * @param level   Its level, from 1, see {@link ReminderLevel}.
     */
    public record Reminder(String invoice, LocalDate date, int level) {
    }

    /**
     * A received invoice that was paid.
     *
     * @param file The file of the invoice, relative to the folder of the business, with "/".
     * @param date When it was paid.
     */
    public record Settled(String file, LocalDate date) {
    }

    /**
     * What was invoiced to a customer.
     *
     * @param customer The name of the buyer.
     * @param currency The currency, "" if the invoices have none.
     * @param net      The net amounts, less the credit notes.
     */
    public record CustomerSum(String customer, String currency, BigDecimal net) {
    }

    /**
     * The numbers of the overview of a business. The sums are per currency; the key of invoices without currency is "".
     *
     * @param open        Invoices with an amount still to be paid, also the overdue ones.
     * @param openSums    What is still to be paid on them.
     * @param overdue     Invoices whose due date is past.
     * @param overdueSums What is still to be paid on them.
     * @param paidMonth   The payments of this month.
     * @param paidYear    The payments of this year.
     * @param nextDue     The open invoice that is due next and not overdue, null if there is none.
     * @param nextDueDate Its due date.
     * @param remind      The invoices whose next payment reminder is due.
     * @param invoicedMonth The net amounts invoiced this month, less the credit notes.
     * @param invoicedYear  The same for this year.
     * @param invoicedLastYear The same for last year.
     * @param customers   What was invoiced to the customers this year, the largest first.
     */
    public record Summary(int open, Map<String, BigDecimal> openSums, int overdue, Map<String, BigDecimal> overdueSums,
                          Map<String, BigDecimal> paidMonth, Map<String, BigDecimal> paidYear, InvoiceFiles nextDue,
                          LocalDate nextDueDate, int remind, Map<String, BigDecimal> invoicedMonth,
                          Map<String, BigDecimal> invoicedYear, Map<String, BigDecimal> invoicedLastYear,
                          List<CustomerSum> customers) {
    }

    private final List<Payment> payments = new ArrayList<>();
    private final List<Reminder> reminders = new ArrayList<>();
    private final List<Settled> settled = new ArrayList<>();

    /**
     * Reads the payments. A file that isn't there is an empty ledger.
     *
     * @throws IOException If the file can't be read.
     */
    public static Ledger load(Path file) throws IOException {
        Ledger ledger = new Ledger();
        if (!Files.exists(file))
            return ledger;
        JsonNode root = MAPPER.readTree(file.toFile());
        if (root == null)
            return ledger;
        for (JsonNode p : root.path("payments")) {
            String invoice = text(p.get("invoice"));
            BigDecimal amount = decimal(text(p.get("amount")));
            LocalDate date = date(text(p.get("date")));
            if (invoice != null && amount != null && date != null)
                ledger.payments.add(new Payment(invoice, date, amount, text(p.get("note"))));
        }
        for (JsonNode r : root.path("reminders")) {
            String invoice = text(r.get("invoice"));
            LocalDate date = date(text(r.get("date")));
            int level = r.path("level").asInt(0);
            if (invoice != null && date != null && level > 0)
                ledger.reminders.add(new Reminder(invoice, date, level));
        }
        for (JsonNode r : root.path("settled")) {
            String settledFile = text(r.get("file"));
            LocalDate date = date(text(r.get("date")));
            if (settledFile != null && date != null)
                ledger.settled.add(new Settled(settledFile, date));
        }
        return ledger;
    }

    private static String text(JsonNode n) {
        return n == null || n.isNull() || n.asText().isBlank() ? null : n.asText().trim();
    }

    private static BigDecimal decimal(String s) {
        try {
            return s == null ? null : new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate date(String s) {
        try {
            return s == null ? null : LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public void save(Path file) throws IOException {
        ObjectNode root = MAPPER.createObjectNode();
        ArrayNode list = root.putArray("payments");
        for (Payment p : payments) {
            ObjectNode n = list.addObject();
            n.put("invoice", p.invoice());
            n.put("date", p.date().toString());
            n.put("amount", p.amount().toPlainString());
            if (p.note() != null && !p.note().isBlank())
                n.put("note", p.note());
        }
        ArrayNode sent = root.putArray("reminders");
        for (Reminder r : reminders) {
            ObjectNode n = sent.addObject();
            n.put("invoice", r.invoice());
            n.put("date", r.date().toString());
            n.put("level", r.level());
        }
        ArrayNode paid = root.putArray("settled");
        for (Settled r : settled) {
            ObjectNode n = paid.addObject();
            n.put("file", r.file());
            n.put("date", r.date().toString());
        }
        SafeFile.write(file, os -> MAPPER.writeValue(os, root));
    }

    public List<Payment> payments() {
        return List.copyOf(payments);
    }

    /**
     * The payments of an invoice, oldest first.
     */
    public List<Payment> paymentsOf(String invoice) {
        List<Payment> result = new ArrayList<>();
        for (Payment p : payments)
            if (p.invoice().equals(invoice.trim()))
                result.add(p);
        result.sort((a, b) -> a.date().compareTo(b.date()));
        return result;
    }

    public void add(Payment payment) {
        payments.add(new Payment(payment.invoice().trim(), payment.date(), payment.amount(), payment.note()));
    }

    public boolean remove(Payment payment) {
        return payments.remove(payment);
    }

    public List<Reminder> reminders() {
        return List.copyOf(reminders);
    }

    /**
     * The payment reminders of an invoice, oldest first.
     */
    public List<Reminder> remindersOf(String invoice) {
        List<Reminder> result = new ArrayList<>();
        for (Reminder r : reminders)
            if (r.invoice().equals(invoice.trim()))
                result.add(r);
        result.sort((a, b) -> a.date().compareTo(b.date()));
        return result;
    }

    public void add(Reminder reminder) {
        reminders.add(new Reminder(reminder.invoice().trim(), reminder.date(), reminder.level()));
    }

    public boolean remove(Reminder reminder) {
        return reminders.remove(reminder);
    }

    /**
     * When the received invoice was paid, null if it isn't.
     *
     * @param file Relative to the folder of the business, see {@link Settled}.
     */
    public LocalDate settledOn(String file) {
        for (Settled r : settled)
            if (r.file().equals(file))
                return r.date();
        return null;
    }

    /**
     * Notes a received invoice as paid on the date, or as not paid if the date is null.
     */
    public void settle(String file, LocalDate date) {
        settled.removeIf(r -> r.file().equals(file));
        if (date != null)
            settled.add(new Settled(file, date));
    }

    // ---------------------------------------------------------------- status

    /**
     * The status of the invoices that can be read, by the file their data comes from. Invoices that can't be read
     * (also those whose files differ) and invoices without gross amount have none.
     *
     * @param paymentDays For invoices without due date: the days after the issue date until it is due.
     * @param levels      The levels of payment reminders: when the next one is due.
     * @param today       The day overdue is measured on.
     */
    public Map<Path, InvoiceStatus> status(List<InvoiceFiles> invoices, int paymentDays, List<ReminderLevel> levels,
                                           LocalDate today) {
        Map<String, BigDecimal> paid = new HashMap<>();
        for (Payment p : payments)
            paid.merge(p.invoice(), p.amount(), BigDecimal::add);
        // The last reminder per invoice: the highest level, the latest date.
        Map<String, Reminder> last = new HashMap<>();
        for (Reminder r : reminders)
            last.merge(r.invoice(), r, (a, b) -> b.level() > a.level()
                    || (b.level() == a.level() && b.date().isAfter(a.date())) ? b : a);
        // The credit notes per invoice they refer to; their amounts are negative.
        Map<String, BigDecimal> credited = new HashMap<>();
        for (InvoiceFiles i : invoices) {
            InvoiceEntry e = i.data();
            if (e.isReadable() && isCredit(e) && e.preceding() != null && e.gross() != null)
                credited.merge(e.preceding().trim(), e.gross().abs(), BigDecimal::add);
        }
        Map<Path, InvoiceStatus> result = new HashMap<>();
        for (InvoiceFiles i : invoices) {
            InvoiceEntry e = i.data();
            if (!e.isReadable() || e.gross() == null || e.number() == null)
                continue;
            String number = e.number().trim();
            BigDecimal p = paid.getOrDefault(number, BigDecimal.ZERO);
            BigDecimal c = credited.getOrDefault(number, BigDecimal.ZERO);
            LocalDate due = e.dueDate() != null ? e.dueDate()
                    : e.issueDate() != null ? e.issueDate().plusDays(paymentDays) : null;
            Reminder r = last.get(number);
            int reminder = r == null ? 0 : r.level();
            LocalDate reminded = r == null ? null : r.date();
            if (isCredit(e)) {
                result.put(e.file(), new InvoiceStatus(State.CREDIT_NOTE, p, c, BigDecimal.ZERO, due, reminder,
                        reminded, false));
                continue;
            }
            BigDecimal open = e.gross().subtract(p).subtract(c);
            State state;
            if (c.signum() > 0 && c.compareTo(e.gross()) >= 0)
                state = State.CANCELLED;
            else if (open.signum() <= 0)
                state = State.PAID;
            else if (due != null && due.isBefore(today))
                state = State.OVERDUE;
            else if (p.signum() > 0 || c.signum() > 0)
                state = State.PARTLY_PAID;
            else
                state = State.OPEN;
            boolean remind = false;
            if (state == State.OVERDUE && reminder < levels.size()) {
                LocalDate from = reminded != null ? reminded : due;
                remind = from != null && !from.plusDays(levels.get(reminder).days()).isAfter(today);
            }
            result.put(e.file(), new InvoiceStatus(state, p, c, open.signum() > 0 ? open : BigDecimal.ZERO, due,
                    reminder, reminded, remind));
        }
        return result;
    }

    private static boolean isCredit(InvoiceEntry e) {
        return e.isCreditNote() || (e.gross() != null && e.gross().signum() < 0);
    }

    /**
     * The numbers of the overview.
     *
     * @param status What {@link #status} returned for the invoices.
     */
    public Summary summary(List<InvoiceFiles> invoices, Map<Path, InvoiceStatus> status, LocalDate today) {
        int open = 0, overdue = 0, remind = 0;
        Map<String, BigDecimal> openSums = new TreeMap<>(), overdueSums = new TreeMap<>();
        Map<String, String> currencies = new HashMap<>();
        InvoiceFiles nextDue = null;
        LocalDate nextDueDate = null;
        for (InvoiceFiles i : invoices) {
            InvoiceEntry e = i.data();
            if (e.number() != null && e.isReadable())
                currencies.putIfAbsent(e.number().trim(), currency(e));
            InvoiceStatus s = status.get(e.file());
            if (s == null || !s.state().isOpen())
                continue;
            ++open;
            if (s.remind())
                ++remind;
            openSums.merge(currency(e), s.open(), BigDecimal::add);
            if (s.state() == State.OVERDUE) {
                ++overdue;
                overdueSums.merge(currency(e), s.open(), BigDecimal::add);
            } else if (s.due() != null && (nextDueDate == null || s.due().isBefore(nextDueDate))) {
                nextDue = i;
                nextDueDate = s.due();
            }
        }
        Map<String, BigDecimal> invoicedMonth = new TreeMap<>(), invoicedYear = new TreeMap<>(),
                invoicedLastYear = new TreeMap<>();
        Map<List<String>, BigDecimal> byCustomer = new HashMap<>();
        for (InvoiceFiles i : invoices) {
            InvoiceEntry e = i.data();
            if (!e.isReadable() || e.issueDate() == null || e.net() == null)
                continue;
            BigDecimal net = isCredit(e) ? e.net().abs().negate() : e.net();
            int year = e.issueDate().getYear();
            if (year == today.getYear() - 1)
                invoicedLastYear.merge(currency(e), net, BigDecimal::add);
            if (year != today.getYear())
                continue;
            invoicedYear.merge(currency(e), net, BigDecimal::add);
            if (e.issueDate().getMonth() == today.getMonth())
                invoicedMonth.merge(currency(e), net, BigDecimal::add);
            byCustomer.merge(List.of(e.buyer() == null ? "" : e.buyer().trim(), currency(e)), net, BigDecimal::add);
        }
        List<CustomerSum> customers = new ArrayList<>();
        for (Map.Entry<List<String>, BigDecimal> c : byCustomer.entrySet())
            customers.add(new CustomerSum(c.getKey().get(0), c.getKey().get(1), c.getValue()));
        customers.sort((a, b) -> b.net().compareTo(a.net()));
        Map<String, BigDecimal> paidMonth = new TreeMap<>(), paidYear = new TreeMap<>();
        for (Payment p : payments) {
            if (p.date().getYear() != today.getYear())
                continue;
            String currency = currencies.getOrDefault(p.invoice(), "");
            paidYear.merge(currency, p.amount(), BigDecimal::add);
            if (p.date().getMonth() == today.getMonth())
                paidMonth.merge(currency, p.amount(), BigDecimal::add);
        }
        return new Summary(open, openSums, overdue, overdueSums, paidMonth, paidYear, nextDue, nextDueDate, remind,
                invoicedMonth, invoicedYear, invoicedLastYear, customers);
    }

    private static String currency(InvoiceEntry e) {
        return e.currency() == null ? "" : e.currency().trim().toUpperCase();
    }
}
