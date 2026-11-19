package com.bw.pdfixit.invoice;

import com.bw.pdfixit.DocumentTypes;
import com.bw.pdfixit.PdfStandard;
import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.PdfTagger;
import com.bw.pdfixit.QrCodes;
import com.bw.pdfixit.template.DocumentContent;
import com.bw.pdfixit.template.TemplateEngineTest;
import com.bw.pdfixit.template.TemplatePreparer;
import com.bw.pdfixit.template.TestTemplates;
import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.Rect;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class InvoiceRendererTest {

    private static final Locale DE = Locale.GERMAN;

    /**
     * A complete invoice with made-up data.
     */
    public static InvoiceData sample() {
        InvoiceData d = new InvoiceData();
        d.number = "T-2024-17";
        d.issueDate = LocalDate.of(2024, 10, 1);
        d.deliveryDate = LocalDate.of(2024, 9, 30);
        d.dueDate = LocalDate.of(2024, 10, 15);
        d.paymentTerms = "Zahlbar innerhalb von 14 Tagen ohne Abzug.";
        d.note = "Leistungen gemäß Vertrag vom 01.09.2024.";
        d.buyerReference = "04011000-12345-34";
        d.seller.name = "Kelomi Testfirma GmbH";
        d.seller.street = "Rasoweg 12";
        d.seller.zip = "12345";
        d.seller.city = "Vizostadt";
        d.seller.country = "DE";
        d.seller.vatId = "DE123456789";
        d.seller.email = "billing@example.com";
        d.seller.contactName = "Quala Frelun";
        d.seller.phone = "+49 123 456789";
        d.seller.iban = "DE71393360530432739489";
        d.seller.bic = "COBADEFFXXX";
        d.seller.accountHolder = "Kelomi Testfirma GmbH";
        d.buyer.name = "Banuke Testfirma AG";
        d.buyer.street = "Lunweg 3";
        d.buyer.zip = "54321";
        d.buyer.city = "Mitestadt";
        d.buyer.country = "DE";
        d.buyer.email = "invoices@example.org";
        d.lines.add(new InvoiceData.Line("Beratung", new BigDecimal("8"), "HUR", new BigDecimal("95.00"), new BigDecimal("19")));
        d.lines.add(new InvoiceData.Line("Fachbuch", new BigDecimal("2"), "C62", new BigDecimal("12.50"), new BigDecimal("7")));
        return d;
    }

    private static Element template(String german, String english) {
        Element e = new Element();
        e.type = Element.Type.TEXT;
        e.text.put("de", german);
        e.text.put("en", english);
        e.template = true;
        return e;
    }

    /**
     * The printed totals are the totals of the XML.
     */
    @Test
    void test_totalsEqualTheXml() throws Exception {
        InvoiceData d = sample();
        InvoiceData read = InvoiceData.fromXml(d.toXml());
        InvoiceData.Totals xml = read.totals();
        InvoiceRenderer.Formats f = new InvoiceRenderer.Formats(DE, "EUR");
        List<Sums.Row> rows = sums(InvoiceRenderer.content(read, DE));
        Assertions.assertEquals(f.money(xml.net()), rows.get(0).amount());
        Assertions.assertEquals(f.money(xml.gross()), rows.get(rows.size() - 1).amount());
        BigDecimal vat = BigDecimal.ZERO;
        for (InvoiceData.VatBreakdown b : read.vatBreakdown())
            vat = vat.add(b.tax());
        Assertions.assertEquals(0, vat.compareTo(xml.vat()));
    }

    // ---------------------------------------------------------------------------------------------- generate

    /**
     * The e-invoice from a synthetic letterhead, in every level: valid (PDF/A-3 and EN 16931, no messages), the
     * chosen level, the document information of the program, the totals of the XML visible on the page.
     */
    @Test
    void test_generateInEveryLevel() throws Exception {
        InvoiceData d = sample();
        for (int items : new int[]{2, 60})
            for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
                String what = items + " items, " + level;
                InvoiceData data = sample();
                for (int i = 2; i < items; ++i)
                    data.lines.add(new InvoiceData.Line("Position " + (i + 1), BigDecimal.ONE, "C62",
                            new BigDecimal("10.00"), new BigDecimal("19")));
                InvoiceRenderer.Generated g = InvoiceRenderer.generate(TestTemplates.letterhead(true),
                        TemplateEngineTest.layout(), data, DE, level, List.of());
                Assertions.assertTrue(g.render().problems().isEmpty(), what + ": " + g.render().problems());
                Assertions.assertTrue(g.isValid(), what + ": " + g.validation().messages());
                Assertions.assertTrue(g.validation().messages().isEmpty(), what + ": " + g.validation().messages());
                Assertions.assertEquals(items > 2, g.render().pageCount() > 1, what);
                try (PDDocument doc = Loader.loadPDF(g.pdf())) {
                    Assertions.assertEquals(level, PdfStandard.profile(doc), what);
                    Assertions.assertEquals(level == PdfStandardProfile.PDFA_3A, PdfTagger.isTagged(doc), what);
                    var info = doc.getDocumentInformation();
                    Assertions.assertTrue(info.getProducer().startsWith("PDFixit "), info.getProducer());
                    Assertions.assertEquals(info.getProducer(), info.getCreator());
                    Assertions.assertEquals("Rechnung T-2024-17", info.getTitle());
                    Assertions.assertEquals("Kelomi Testfirma GmbH", info.getAuthor());
                    // The attached XML is the invoice, its total is printed.
                    byte[] xml = EInvoice.extractXml(doc).orElseThrow();
                    Assertions.assertTrue(new String(xml, StandardCharsets.UTF_8).contains("T-2024-17"));
                    String gross = new InvoiceRenderer.Formats(DE, "EUR").money(InvoiceData.fromXml(xml).totals().gross());
                    String last = TemplateEngineTest.pageText(g.pdf(), doc.getNumberOfPages());
                    Assertions.assertTrue(last.contains(gross), what + ": " + gross + " in\n" + last);
                }
            }
        Assertions.assertNotNull(d);
    }

    /**
     * A layout with a fixed payment code (right aligned in a wide region) and one in the body.
     */
    private static Layout layoutWithCodes() {
        Layout l = DocumentTypes.INVOICE.layout(Layout.Form.B);
        Element fixed = Element.field("paymentCode", false, new Rect(120, 225, 70, 35));
        fixed.align = Element.Align.RIGHT;
        l.fields.add(fixed);
        Element flowing = Element.field("paymentCode");
        flowing.width = 25.0;
        l.parts.add(flowing);
        l.parts.add(Element.field("paymentReference"));
        return l;
    }

    /**
     * Valid, and both codes can be read in the finished invoice.
     */
    @Test
    void test_paymentCodeInEveryLevel() throws Exception {
        InvoiceData d = sample();
        d.paymentReference = "Kunde 12, Müller";
        String expected = PaymentCode.of(d).code().payload();
        for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
            InvoiceRenderer.Generated g = InvoiceRenderer.generate(TestTemplates.letterhead(true), layoutWithCodes(), d,
                    DE, level, List.of());
            Assertions.assertEquals(List.of(), g.render().problems(), level.toString());
            Assertions.assertTrue(g.isValid(), level + ": " + g.validation().messages());
            try (PDDocument doc = Loader.loadPDF(g.pdf())) {
                List<QrCodes.Found> found = QrCodes.find(doc, 0);
                Assertions.assertEquals(List.of(expected, expected), found.stream().map(QrCodes.Found::text).toList());
                // In the square of 35 mm at the right of the region, without the free space around it.
                double mm = Rect.toPoints(1);
                Assertions.assertTrue(found.stream().anyMatch(f -> new Rectangle2D.Double(155 * mm, 225 * mm, 35 * mm,
                        35 * mm).contains(f.area()) && f.area().getWidth() > 25 * mm), found.toString());
            }
            Assertions.assertTrue(TemplateEngineTest.pageText(g.pdf(), 1).contains("Kunde 12, Müller"));
        }
    }

    static List<Map<ItemsTable.Column, String>> rows(DocumentContent c) {
        return ((ItemsTable) c.blocks.get("lines")).rows();
    }

    static List<Sums.Row> sums(DocumentContent c) {
        return ((Sums) c.blocks.get("totals")).rows();
    }
}
