package com.bw.pdfixit.invoicemanager;

import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceStatus;
import com.bw.pdfixit.invoice.InvoiceStatus.State;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Payments and the status of invoices. All data is made up.
 */
class LedgerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 6, 15);
    private static final Path FOLDER = Path.of("invoices");
    /**
     * Level 1 seven days after the due date, level 2 fourteen days after level 1.
     */
    private static final List<ReminderLevel> LEVELS = List.of(
            new ReminderLevel(7, 7, BigDecimal.ZERO, "Reminder {invoice}", "Open: {open}"),
            new ReminderLevel(14, 10, BigDecimal.ZERO, "Dunning {level}", "Pay by {deadline}"));

    @TempDir
    Path dir;

    /**
     * An invoice of 119.00 EUR.
     */
    private static InvoiceFiles invoice(String number, LocalDate issued, LocalDate due) {
        return entry(number, "380", null, issued, due, "119.00");
    }

    private static InvoiceFiles entry(String number, String code, String preceding, LocalDate issued, LocalDate due,
                                      String gross) {
        Path file = FOLDER.resolve(number + ".pdf");
        InvoiceEntry e = new InvoiceEntry(file, number, code, preceding, issued, due, "Lumi Handel GmbH", "Rako Bau",
                "K-0001", null, null, new BigDecimal(gross), "EUR", null);
        return new InvoiceFiles(e, List.of(file), Set.of(file));
    }

    private static Ledger.Payment payment(String invoice, String amount, LocalDate date) {
        return new Ledger.Payment(invoice, date, new BigDecimal(amount), null);
    }

    private static State state(Map<Path, InvoiceStatus> status, InvoiceFiles i) {
        return status.get(i.data().file()).state();
    }

    @Test
    void statusFromPaymentsAndDates() {
        InvoiceFiles open = invoice("RE-1", TODAY.minusDays(3), TODAY.plusDays(10));
        InvoiceFiles partly = invoice("RE-2", TODAY.minusDays(3), TODAY.plusDays(10));
        InvoiceFiles paid = invoice("RE-3", TODAY.minusDays(30), TODAY.minusDays(5));
        InvoiceFiles overdue = invoice("RE-4", TODAY.minusDays(30), TODAY.minusDays(1));
        InvoiceFiles dueToday = invoice("RE-5", TODAY.minusDays(30), TODAY);
        Ledger ledger = new Ledger();
        ledger.add(payment("RE-2", "19.00", TODAY));
        ledger.add(payment("RE-3", "100.00", TODAY.minusDays(10)));
        ledger.add(payment("RE-3", "19.00", TODAY.minusDays(9)));
        ledger.add(payment("RE-4", "100.00", TODAY));

        Map<Path, InvoiceStatus> status = ledger.status(List.of(open, partly, paid, overdue, dueToday), 14, LEVELS, TODAY);
        Assertions.assertEquals(State.OPEN, state(status, open));
        Assertions.assertEquals(State.PARTLY_PAID, state(status, partly));
        Assertions.assertEquals(0, new BigDecimal("100.00").compareTo(status.get(partly.data().file()).open()));
        Assertions.assertEquals(State.PAID, state(status, paid));
        Assertions.assertEquals(State.OVERDUE, state(status, overdue), "also when paid in part");
        Assertions.assertEquals(0, new BigDecimal("19.00").compareTo(status.get(overdue.data().file()).open()));
        Assertions.assertEquals(State.OPEN, state(status, dueToday), "due today is not overdue yet");
    }

    @Test
    void reminderIsDueAfterTheDaysOfTheNextLevel() {
        InvoiceFiles i = invoice("RE-1", TODAY.minusDays(30), TODAY.minusDays(7));
        InvoiceFiles notYet = invoice("RE-2", TODAY.minusDays(30), TODAY.minusDays(6));
        Ledger ledger = new Ledger();
        InvoiceStatus s = ledger.status(List.of(i, notYet), 14, LEVELS, TODAY).get(i.data().file());
        Assertions.assertTrue(s.remind(), "7 days after the due date");
        Assertions.assertEquals(0, s.reminder());
        Assertions.assertFalse(ledger.status(List.of(notYet), 14, LEVELS, TODAY).get(notYet.data().file()).remind());

        ledger.add(new Ledger.Reminder(" RE-1 ", TODAY.minusDays(13), 1));
        s = ledger.status(List.of(i), 14, LEVELS, TODAY).get(i.data().file());
        Assertions.assertEquals(1, s.reminder());
        Assertions.assertEquals(TODAY.minusDays(13), s.reminded());
        Assertions.assertFalse(s.remind(), "level 2 is due 14 days after level 1");
        Assertions.assertTrue(ledger.status(List.of(i), 14, LEVELS, TODAY.plusDays(1)).get(i.data().file()).remind());

        ledger.add(new Ledger.Reminder("RE-1", TODAY, 2));
        s = ledger.status(List.of(i), 14, LEVELS, TODAY.plusDays(100)).get(i.data().file());
        Assertions.assertEquals(2, s.reminder());
        Assertions.assertFalse(s.remind(), "no level after the last");

        ledger.add(payment("RE-1", "119.00", TODAY));
        s = ledger.status(List.of(i), 14, LEVELS, TODAY).get(i.data().file());
        Assertions.assertEquals(State.PAID, s.state());
        Assertions.assertFalse(s.remind(), "a paid invoice isn't reminded");
    }
}
