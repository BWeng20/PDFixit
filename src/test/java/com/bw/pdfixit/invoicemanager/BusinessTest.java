package com.bw.pdfixit.invoicemanager;

import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.Party;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * The folder, the settings and the numbers of a business. All data is made up.
 */
class BusinessTest {

    @TempDir
    Path dir;

    private static final LocalDate DAY_2026 = LocalDate.of(2026, 5, 4);

    private static Party seller() {
        Party p = new Party();
        p.name = "Lumi Handel GmbH";
        p.city = "Musterstadt";
        p.iban = "DE02120300000000202051";
        return p;
    }

    @Test
    void proposesTheNextFreeNumber() {
        Business m = new Business(dir);
        Assertions.assertEquals("RE-2026-0001", m.proposeInvoiceNumber(DAY_2026, Set.of()));
        Assertions.assertEquals("RE-2026-0003", m.proposeInvoiceNumber(DAY_2026, Set.of("RE-2026-0001", "RE-2026-0002")));
        m.lastInvoiceNumbers.put(2026, 41);
        Assertions.assertEquals("RE-2026-0042", m.proposeInvoiceNumber(DAY_2026, Set.of()));
        Assertions.assertEquals("RE-2027-0001", m.proposeInvoiceNumber(LocalDate.of(2027, 1, 2), Set.of()),
                "with a year in the pattern the counter starts again");
    }

    @Test
    void createsAndOpens() throws Exception {
        Path folder = dir.resolve("Lumi");
        Business m = new Business(folder);
        m.name = "Lumi Handel";
        m.invoicePattern = "L{YY}-{NNN}";
        m.setNextInvoiceCounter(2026, 8);
        m.lastCustomerNumber = 20;
        m.create(seller());

        Assertions.assertTrue(Business.isBusiness(folder));
        Assertions.assertTrue(Files.isDirectory(m.invoicesFolder()));
        Assertions.assertTrue(Files.isDirectory(m.lettersFolder()));
        Assertions.assertTrue(Files.isDirectory(m.templatesFolder()));
        Assertions.assertTrue(Files.exists(m.contactsFile()));
        List<Party> identities = InvoiceData.loadParties(m.settingsFile());
        Assertions.assertEquals(1, identities.size());
        Assertions.assertEquals("Lumi Handel GmbH", identities.get(0).name);
        Assertions.assertTrue(identities.get(0).asSeller);
        Assertions.assertFalse(identities.get(0).asBuyer, "an identity is no buyer");

        Business o = Business.open(folder);
        Assertions.assertEquals("Lumi Handel", o.name);
        Assertions.assertEquals("L{YY}-{NNN}", o.invoicePattern);
        Assertions.assertEquals("L26-008", o.proposeInvoiceNumber(DAY_2026, Set.of()));
        Assertions.assertEquals(20, o.lastCustomerNumber);

        Assertions.assertThrows(IOException.class, () -> new Business(folder).create(seller()), "already a business");
    }

    @Test
    void lock() throws Exception {
        Business m = new Business(dir);
        Assertions.assertNull(m.lockOwner());
        m.lock();
        Assertions.assertNull(m.lockOwner(), "the own lock");
        m.unlock();
        Assertions.assertFalse(Files.exists(dir.resolve(Business.LOCK_FILE)));

        Files.writeString(dir.resolve(Business.LOCK_FILE), "someone@elsewhere (1)\n2026-01-01 10:00\n", StandardCharsets.UTF_8);
        Assertions.assertTrue(m.lockOwner().startsWith("someone@elsewhere"));
        m.unlock();
        Assertions.assertTrue(Files.exists(dir.resolve(Business.LOCK_FILE)), "the lock of another program stays");
        m.lock();
        Assertions.assertNull(m.lockOwner(), "taken over");
    }
}
