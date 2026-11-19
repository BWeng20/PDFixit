package com.bw.pdfixit.invoicemanager;

import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.Party;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Copying contacts between address books, and the invoices of a contact. All data is made up.
 */
class ContactsTest {

    private static Party party(String name, String label, String customerId, String city) {
        Party p = new Party();
        p.name = name;
        p.label = label;
        p.customerId = customerId;
        p.city = city;
        return p;
    }

    private static InvoiceFiles files(InvoiceEntry e) {
        return new InvoiceFiles(e, List.of(e.file()), Set.of(e.file()));
    }

    private static InvoiceFiles invoice(String number, String buyer, String buyerId) {
        return files(new InvoiceEntry(Path.of(number + ".xml"), number, "380", null, LocalDate.of(2026, 3, 1), null,
                "Lumi Handel GmbH", buyer, buyerId, new BigDecimal("10"), new BigDecimal("1.90"),
                new BigDecimal("11.90"), "EUR", null));
    }

    @Test
    void copyUpdatesAndAdds() {
        List<Party> target = new ArrayList<>(List.of(party("Rako Bau", null, "K-0001", "Alt")));
        int added = Contacts.copy(List.of(party("rako bau", null, "G-77", "Neu"), party("Nura Laden", "Nord", "G-78", "X")),
                target, true);
        Assertions.assertEquals(1, added);
        Assertions.assertEquals(2, target.size());
        Assertions.assertEquals("Neu", target.get(0).city, "updated");
        Assertions.assertEquals("K-0001", target.get(0).customerId, "the business keeps its number");
        Assertions.assertEquals("Nord", target.get(1).label);
        Assertions.assertNull(target.get(1).customerId, "gets the next number of the business");
    }
}
