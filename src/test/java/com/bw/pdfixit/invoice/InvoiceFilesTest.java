package com.bw.pdfixit.invoice;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Grouping the files of the invoice folder. The files don't exist, only their names count. All data is made up.
 */
class InvoiceFilesTest {

    private static final Path FOLDER = Path.of("business", "invoices");

    private static Path file(String name) {
        return FOLDER.resolve(name);
    }

    private static InvoiceEntry invoice(Path file, String number, String gross) {
        return new InvoiceEntry(file, number, "380", null, LocalDate.of(2026, 3, 1), null, "Lumi Handel GmbH",
                "Rako Bau", null, new BigDecimal("10"), new BigDecimal("1.90"), new BigDecimal(gross), "EUR", null);
    }

    @Test
    void pdfAndXmlAreOneInvoice() {
        Path pdf = file("2026/RE-1.pdf"), xml = file("2026/RE-1.xml"), other = file("2026/RE-2.pdf");
        Map<Path, InvoiceEntry> read = new LinkedHashMap<>();
        read.put(pdf, invoice(pdf, "RE-1", "11.90"));
        read.put(xml, invoice(xml, "RE-1", "11.90"));
        read.put(other, invoice(other, "RE-2", "5"));
        List<InvoiceFiles> invoices = InvoiceFiles.group(FOLDER, read, true);
        Assertions.assertEquals(2, invoices.size());
        InvoiceFiles first = invoices.get(0);
        Assertions.assertEquals(List.of(xml, pdf), first.files(), "the XML first: the data comes from it");
        Assertions.assertEquals(xml, first.data().file());
        Assertions.assertEquals(Set.of(pdf, xml), first.withData());
        Assertions.assertTrue(first.data().isReadable());
    }

    @Test
    void differentDataIsAnError() {
        Path pdf = file("2026/RE-1.pdf"), xml = file("2026/RE-1.xml");
        Map<Path, InvoiceEntry> read = new LinkedHashMap<>();
        read.put(pdf, invoice(pdf, "RE-1", "11.90"));
        read.put(xml, invoice(xml, "RE-1", "11.9"));
        Assertions.assertTrue(InvoiceFiles.group(FOLDER, read, true).get(0).data().isReadable(),
                "same amount, other scale");
        read.put(xml, invoice(xml, "RE-1", "12.90"));
        InvoiceFiles invoice = InvoiceFiles.group(FOLDER, read, true).get(0);
        Assertions.assertFalse(invoice.data().isReadable());
        Assertions.assertEquals("RE-1", invoice.data().number(), "the number stays, to find the invoice");
        Assertions.assertNull(invoice.data().gross(), "no amount: it isn't added up");
        Assertions.assertEquals(List.of(xml, pdf), invoice.files());
    }
}
