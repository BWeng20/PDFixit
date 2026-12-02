package com.bw.pdfixit.template;

import com.bw.pdfixit.PdfStandard;
import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.PdfTagger;
import com.bw.pdfixit.QrCodes;
import com.bw.pdfixit.invoice.EInvoice;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.PaymentCode;
import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Label;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.LayoutImage;
import com.bw.pdfixit.template.model.Rect;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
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

    @Test
    void test_valuesInGerman() {
        InvoiceData d = sample();
        InvoiceContent c = InvoiceRenderer.content(d, DE);
        Map<String, String> v = c.values;
        Assertions.assertEquals("T-2024-17", v.get("number"));
        Assertions.assertEquals("01.10.2024", v.get("issueDate"));
        Assertions.assertEquals("30.09.2024", v.get("deliveryDate"));
        Assertions.assertEquals("15.10.2024", v.get("dueDate"));
        Assertions.assertEquals("04011000-12345-34", v.get("buyerReference"));
        Assertions.assertEquals("DE71 3933 6053 0432 7394 89", v.get("seller.iban"));
        Assertions.assertEquals("COBADEFFXXX", v.get("seller.bic"));
        Assertions.assertEquals("Deutschland", v.get("seller.country"));
        Assertions.assertEquals("Kelomi Testfirma GmbH\nRasoweg 12\n12345 Vizostadt", v.get("seller.address"));
        Assertions.assertEquals("Banuke Testfirma AG\nLunweg 3\n54321 Mitestadt", v.get("buyer.address"));
        Assertions.assertNull(v.get("periodStart"), "empty values are left out");

        Assertions.assertEquals(2, c.lines.size());
        Map<Layout.Column, String> row = c.lines.get(0);
        Assertions.assertEquals("1", row.get(Layout.Column.POS));
        Assertions.assertEquals("Beratung", row.get(Layout.Column.NAME));
        Assertions.assertEquals("8", row.get(Layout.Column.QUANTITY));
        Assertions.assertEquals("Std.", row.get(Layout.Column.UNIT));
        Assertions.assertEquals("95,00 €", row.get(Layout.Column.PRICE));
        Assertions.assertEquals("19 %", row.get(Layout.Column.VAT_PERCENT));
        Assertions.assertEquals("760,00 €", row.get(Layout.Column.TOTAL));
        Assertions.assertEquals("12,50 €", c.lines.get(1).get(Layout.Column.PRICE));

        List<InvoiceContent.TotalsRow> t = c.totals;
        Assertions.assertEquals(List.of(
                new InvoiceContent.TotalsRow("Nettobetrag", "785,00 €", false),
                new InvoiceContent.TotalsRow("USt. 19 %", "144,40 €", false),
                new InvoiceContent.TotalsRow("USt. 7 %", "1,75 €", false),
                new InvoiceContent.TotalsRow("Gesamtbetrag", "931,15 €", true)), t);
    }

    @Test
    void test_valuesInEnglish() {
        InvoiceContent c = InvoiceRenderer.content(sample(), Locale.ENGLISH);
        Assertions.assertEquals("Oct 1, 2024", c.values.get("issueDate"));
        Assertions.assertEquals("€760.00", c.lines.get(0).get(Layout.Column.TOTAL));
        Assertions.assertEquals("19%", c.lines.get(0).get(Layout.Column.VAT_PERCENT));
        Assertions.assertEquals("h", c.lines.get(0).get(Layout.Column.UNIT));
        Assertions.assertEquals("Germany", c.values.get("seller.country"));
        Assertions.assertEquals("Total amount", c.totals.get(c.totals.size() - 1).caption());
    }

    /**
     * The service period in one field. Start and end stay as fields of their own.
     */
    @Test
    void test_period() {
        InvoiceData d = sample();
        Assertions.assertNull(InvoiceRenderer.content(d, DE).values.get("period"));
        d.periodStart = LocalDate.of(2026, 2, 1);
        Assertions.assertEquals("ab 01.02.2026", InvoiceRenderer.content(d, DE).values.get("period"));
        Assertions.assertEquals("from Feb 1, 2026", InvoiceRenderer.content(d, Locale.ENGLISH).values.get("period"));
        d.periodEnd = LocalDate.of(2026, 2, 28);
        Map<String, String> v = InvoiceRenderer.content(d, DE).values;
        Assertions.assertEquals("01.02.2026 \u2013 28.02.2026", v.get("period"));
        Assertions.assertEquals("01.02.2026", v.get("periodStart"));
        Assertions.assertEquals("28.02.2026", v.get("periodEnd"));
        d.periodStart = null;
        Assertions.assertEquals("bis 28.02.2026", InvoiceRenderer.content(d, DE).values.get("period"));
        Assertions.assertEquals("until Feb 28, 2026", InvoiceRenderer.content(d, Locale.ENGLISH).values.get("period"));
        // One day.
        d.periodStart = d.periodEnd;
        Assertions.assertEquals("28.02.2026", InvoiceRenderer.content(d, DE).values.get("period"));

        d.profile = InvoiceData.PROFILE_MINIMUM;
        Assertions.assertNull(InvoiceRenderer.content(d, DE).values.get("period"));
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
     * Fields in the texts and labels of the layout, in the printed language.
     */
    @Test
    void test_fieldsInTexts() throws Exception {
        InvoiceData d = sample();
        d.buyer.customerId = "KD-12";
        Layout l = Layout.din5008(Layout.Form.B);
        l.parts.add(template("Bitte {due}[ bis {dueDate}] zahlen[, Zeitraum {period}].",
                "Please pay {due}[ until {dueDate}][, period {period}]."));
        l.parts.add(template("[Zeitraum {period}]", "[Period {period}]"));
        Element fixed = template("Kunde {buyer.customerId}, {issueDate:MMMM yyyy}", "Customer {issueDate:MMMM yyyy}");
        fixed.rect = new Rect(25, 100, 100, 5);
        l.fields.add(fixed);
        Element plain = template("{number} [x]", "{number} [x]");
        plain.template = false;
        l.parts.add(plain);
        Element note = l.parts.stream().filter(e -> "note".equals(e.id)).findFirst().orElseThrow();
        note.label = new Label();
        note.label.text = "Hinweis zu {number}";
        note.label.template = true;

        byte[] template = TestTemplates.letterhead(false);
        InvoiceRenderer.Generated g = InvoiceRenderer.generate(template, l, d, DE, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertEquals(List.of(), g.render().problems());
        Assertions.assertTrue(g.isValid());
        String text = TemplateEngineTest.pageText(g.pdf(), 1).replace('\u00a0', ' ');
        for (String expected : List.of("Bitte 931,15 € bis 15.10.2024 zahlen.", "Kunde KD-12, Oktober 2024",
                "{number} [x]", "Hinweis zu T-2024-17"))
            Assertions.assertTrue(text.contains(expected), expected + " in\n" + text);
        Assertions.assertFalse(text.contains("Zeitraum"), text);

        g = InvoiceRenderer.generate(template, l, d, Locale.ENGLISH, PdfStandardProfile.PDFA_3U, List.of());
        text = TemplateEngineTest.pageText(g.pdf(), 1);
        Assertions.assertTrue(text.contains("Please pay €931.15 until Oct 15, 2024."), text);
        Assertions.assertTrue(text.contains("Customer October 2024"), text);

        // An error stops the invoice, and is reported once.
        l.parts.add(template("{numer}", "{numer}"));
        g = InvoiceRenderer.generate(template, l, d, DE, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertNull(g.pdf());
        Assertions.assertEquals(1, g.render().problems().size(), g.render().problems().toString());
        Assertions.assertTrue(has(g, Problem.Severity.ERROR, "numer"));
    }

    /**
     * Line breaks in the texts of an invoice: in the XML, after reading it, and on the page.
     */
    @Test
    void test_lineBreaks() throws Exception {
        InvoiceData d = sample();
        d.note = "Hinweis eins\nHinweis zwei";
        d.paymentTerms = null;
        d.seller.termsTemplate = "Zahlbar bis {dueDate:dd.MM.yyyy}[\nKunde {buyer.customerId}]\nVielen Dank";
        d.lines.get(0).name = "Beratung\nvor Ort\n\nam Montag";
        d.lines.get(1).vatPercent = BigDecimal.ZERO;
        d.vatExemptionReason = "Grund eins\nGrund zwei";
        InvoiceData read = InvoiceData.fromXml(d.toXml());
        Assertions.assertEquals(d.note, read.note);
        Assertions.assertEquals("Zahlbar bis 15.10.2024\nVielen Dank", read.paymentTerms);
        Assertions.assertEquals(d.lines.get(0).name, read.lines.get(0).name);
        Assertions.assertEquals(d.vatExemptionReason, read.vatExemptionReason);
        // Also after saving it again.
        Assertions.assertEquals(d.note, InvoiceData.fromXml(read.toXml()).note);

        for (InvoiceData data : List.of(d, read)) {
            InvoiceRenderer.Generated g = InvoiceRenderer.generate(TestTemplates.letterhead(false),
                    Layout.din5008(Layout.Form.B), data, DE, PdfStandardProfile.PDFA_3U, List.of());
            Assertions.assertEquals(List.of(), g.render().problems());
            Assertions.assertTrue(g.isValid(), () -> g.validation().messages().toString());
            List<String> lines = TemplateEngineTest.pageText(g.pdf(), 1).lines().map(String::trim).toList();
            for (String line : List.of("Hinweis eins", "Hinweis zwei", "Zahlbar bis 15.10.2024", "Vielen Dank",
                    "vor Ort", "am Montag", "Grund eins", "Grund zwei"))
                Assertions.assertTrue(lines.contains(line), line + " in " + lines);
        }
        d.buyer.customerId = "KD-12";
        Assertions.assertEquals("Zahlbar bis 15.10.2024\nKunde KD-12\nVielen Dank",
                InvoiceData.fromXml(d.toXml()).paymentTerms);
    }

    /**
     * The texts of the seller's templates are printed as they are in the XML.
     */
    @Test
    void test_sellerTemplates() {
        InvoiceData d = sample();
        d.note = null;
        d.paymentTerms = " ";
        d.buyer.customerId = "KD-12";
        d.seller.noteTemplate = "Für {buyer.name}";
        d.seller.termsTemplate = "Zahlbar bis {dueDate:dd.MM.yyyy}, {due}";
        d.seller.referenceTemplate = "RE {number}";
        Map<String, String> v = InvoiceRenderer.content(d, Locale.ENGLISH).values;
        Assertions.assertEquals("Für Banuke Testfirma AG", v.get("note"));
        Assertions.assertEquals("Zahlbar bis 15.10.2024, 931.15 EUR", v.get("paymentTerms"));
        Assertions.assertEquals("RE T-2024-17", v.get("paymentReference"));
        Assertions.assertTrue(v.get("paymentCode").endsWith("\nRE T-2024-17"), v.get("paymentCode"));
        Assertions.assertEquals("KD-12", v.get("buyer.customerId"));
        Assertions.assertEquals("€931.15", v.get("due"));
    }

    @Test
    void test_priceWithMoreDecimalsAndOtherCurrency() {
        InvoiceData d = sample();
        d.lines.get(1).price = new BigDecimal("0.1250");
        d.currency = "CHF";
        InvoiceContent c = InvoiceRenderer.content(d, DE);
        String price = c.lines.get(1).get(Layout.Column.PRICE);
        Assertions.assertTrue(price.startsWith("0,125") && price.contains("CHF"), price);
    }

    @Test
    void test_countryOnlyAbroad() {
        InvoiceData d = sample();
        d.buyer.country = "AT";
        InvoiceContent c = InvoiceRenderer.content(d, DE);
        Assertions.assertTrue(c.values.get("buyer.address").endsWith("\nÖsterreich"), c.values.get("buyer.address"));
        Assertions.assertTrue(c.values.get("seller.address").endsWith("\nDeutschland"));
    }

    /**
     * A field of its own, the address stays as it is.
     */
    @Test
    void test_state() {
        InvoiceData d = sample();
        String address = InvoiceRenderer.content(d, DE).values.get("seller.address");
        Assertions.assertNull(InvoiceRenderer.content(d, DE).values.get("seller.state"));
        d.seller.state = "Bayern";
        d.buyer.state = " Tirol ";
        Map<String, String> v = InvoiceRenderer.content(d, DE).values;
        Assertions.assertEquals("Bayern", v.get("seller.state"));
        Assertions.assertEquals("Tirol", v.get("buyer.state"));
        Assertions.assertEquals(address, v.get("seller.address"));

        d.profile = InvoiceData.PROFILE_MINIMUM;
        v = InvoiceRenderer.content(d, DE).values;
        Assertions.assertNull(v.get("seller.state"));
        Assertions.assertNull(v.get("buyer.state"));
    }

    @Test
    void test_profiles() {
        InvoiceData d = sample();
        d.profile = InvoiceData.PROFILE_BASIC;
        Map<String, String> v = InvoiceRenderer.content(d, DE).values;
        for (String id : List.of("seller.contactName", "seller.phone", "seller.accountHolder", "seller.bic"))
            Assertions.assertNull(v.get(id), id);
        Assertions.assertNotNull(v.get("seller.iban"));

        d.profile = InvoiceData.PROFILE_MINIMUM;
        InvoiceContent minimum = InvoiceRenderer.content(d, DE);
        for (String id : List.of("seller.street", "buyer.street", "note", "paymentTerms", "dueDate", "deliveryDate",
                "seller.iban", "seller.email"))
            Assertions.assertNull(minimum.values.get(id), id);
        Assertions.assertEquals("Kelomi Testfirma GmbH", minimum.values.get("seller.address"));
        Assertions.assertEquals("T-2024-17", minimum.values.get("number"));
        Assertions.assertTrue(minimum.lines.isEmpty());

        d = sample();
        d.profile = InvoiceData.PROFILE_BASIC_WL;
        // Switching to a profile without items: the net amounts per rate follow from the items.
        InvoiceContent wl = InvoiceRenderer.content(d, DE);
        Assertions.assertEquals(2, wl.lines.size());
        Assertions.assertEquals("Leistungen zu 19 % USt.", wl.lines.get(0).get(Layout.Column.NAME));
        Assertions.assertEquals("760,00 €", wl.lines.get(0).get(Layout.Column.TOTAL));
        Assertions.assertEquals("785,00 €", wl.totals.get(0).amount());
        Assertions.assertEquals("931,15 €", wl.totals.get(wl.totals.size() - 1).amount());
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
        List<InvoiceContent.TotalsRow> rows = InvoiceRenderer.content(read, DE).totals;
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

    @Test
    void test_generateStopsOnErrors() throws Exception {
        InvoiceData d = sample();
        d.number = "A-VERY-LONG-INVOICE-NUMBER-THAT-DOES-NOT-FIT-2024-0000017";
        InvoiceRenderer.Generated g = InvoiceRenderer.generate(TestTemplates.letterhead(false),
                TemplateEngineTest.layout(), d, DE, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertNull(g.pdf());
        Assertions.assertNull(g.validation());
        Assertions.assertFalse(g.isValid());
        Assertions.assertTrue(g.render().problems().stream().anyMatch(p -> "number".equals(p.element())));

        // A long invoice on a one-page template without a choice.
        d = sample();
        for (int i = 0; i < 60; ++i)
            d.lines.add(new InvoiceData.Line("Position", BigDecimal.ONE, "C62", BigDecimal.TEN, new BigDecimal("19")));
        g = InvoiceRenderer.generate(TestTemplates.onePageLetterhead(), TemplateEngineTest.layout(), d, DE,
                PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertTrue(g.render().choiceNeeded());
        Assertions.assertNull(g.pdf());
    }

    /**
     * A layout with a fixed payment code (right aligned in a wide region) and one in the body.
     */
    private static Layout layoutWithCodes() {
        Layout l = Layout.din5008(Layout.Form.B);
        Element fixed = Element.field("paymentCode", false, new Rect(120, 225, 70, 35));
        fixed.align = Element.Align.RIGHT;
        l.fields.add(fixed);
        Element flowing = Element.field("paymentCode");
        flowing.width = 25.0;
        l.parts.add(flowing);
        l.parts.add(Element.field("paymentReference"));
        return l;
    }

    private static boolean has(InvoiceRenderer.Generated g, Problem.Severity severity, String text) {
        return g.render().problems().stream().anyMatch(p -> p.severity() == severity && p.message().contains(text));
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

    /**
     * On a coloured background of the template the code has its own white one.
     */
    @Test
    void test_paymentCodeOnBackground() throws Exception {
        byte[] template;
        try (PDDocument doc = Loader.loadPDF(TestTemplates.letterhead(false))) {
            try (PDPageContentStream cs = new PDPageContentStream(doc, doc.getPage(0),
                    PDPageContentStream.AppendMode.PREPEND, true, true)) {
                cs.setNonStrokingColor(0.2f);
                cs.addRect(0, 0, 595, 300);
                cs.fill();
            }
            ByteArrayOutputStream os = new ByteArrayOutputStream();
            doc.save(os);
            template = os.toByteArray();
        }
        InvoiceRenderer.Generated g = InvoiceRenderer.generate(template, layoutWithCodes(), sample(), DE,
                PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertFalse(has(g, Problem.Severity.WARNING, "can't be read"), g.render().problems().toString());
    }

    @Test
    void test_paymentCodeWarnings() throws Exception {
        InvoiceData d = sample();
        Layout l = Layout.din5008(Layout.Form.B);
        l.fields.add(Element.field("paymentCode", false, new Rect(150, 225, 35, 35)));
        byte[] template = TestTemplates.letterhead(false);

        // Something covers it.
        Element cover = new Element();
        cover.type = Element.Type.IMAGE;
        cover.image = "stamp";
        cover.rect = new Rect(150, 225, 30, 20);
        l.putImage("stamp", new LayoutImage(LayoutImage.JPEG, TestTemplates.stampJpeg()));
        l.fields.add(cover);
        InvoiceRenderer.Generated g = InvoiceRenderer.generate(template, l, d, DE, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertTrue(has(g, Problem.Severity.WARNING, "can't be read"), g.render().problems().toString());
        Assertions.assertTrue(g.isValid());
        l.fields.remove(cover);

        // The template has a code with another account.
        InvoiceData other = sample();
        other.seller.iban = "FR1420041010050500013M02606";
        Layout foreign = new Layout();
        foreign.fields.add(Element.field("paymentCode", false, new Rect(100, 225, 35, 35)));
        byte[] withCode = TemplateEngine.render(template, foreign, InvoiceRenderer.content(other, DE), DE,
                PdfStandardProfile.PDFA_3U, List.of()).pdf();
        g = InvoiceRenderer.generate(withCode, l, d, DE, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertTrue(has(g, Problem.Severity.WARNING, "another payment QR code"),
                g.render().problems().toString());
        Assertions.assertFalse(has(g, Problem.Severity.WARNING, "can't be read"));

        // The reference of the code is not printed as text.
        d.paymentReference = "Kunde 12";
        g = InvoiceRenderer.generate(template, l, d, DE, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertTrue(has(g, Problem.Severity.WARNING, "Kunde 12"), g.render().problems().toString());

        // Too small.
        l.fields.set(l.fields.size() - 1, Element.field("paymentCode", false, new Rect(150, 225, 35, 10)));
        g = InvoiceRenderer.generate(template, l, d, DE, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertTrue(has(g, Problem.Severity.WARNING, "too small"), g.render().problems().toString());
    }

    /**
     * An invoice that can't have a code is printed without it. A value that is too long is an error.
     */
    @Test
    void test_noPaymentCode() throws Exception {
        InvoiceData d = sample();
        d.documentCode = InvoiceData.TYPE_CREDIT_NOTE;
        InvoiceContent c = InvoiceRenderer.content(d, DE);
        Assertions.assertNull(c.values.get("paymentCode"));
        byte[] template = TestTemplates.letterhead(false);
        InvoiceRenderer.Generated g = InvoiceRenderer.generate(template, layoutWithCodes(), d, DE,
                PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertTrue(has(g, Problem.Severity.WARNING, "credit note"), g.render().problems().toString());
        Assertions.assertEquals(1, g.render().problems().size(), g.render().problems().toString());
        try (PDDocument doc = Loader.loadPDF(g.pdf())) {
            Assertions.assertEquals(List.of(), QrCodes.find(doc, 0));
        }
        // Nobody asked for a code.
        g = InvoiceRenderer.generate(template, Layout.din5008(Layout.Form.B), d, DE, PdfStandardProfile.PDFA_3U,
                List.of());
        Assertions.assertEquals(List.of(), g.render().problems());

        d = sample();
        d.paymentReference = "x".repeat(141);
        g = InvoiceRenderer.generate(template, layoutWithCodes(), d, DE, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertNull(g.pdf());
        Assertions.assertTrue(has(g, Problem.Severity.ERROR, "141"), g.render().problems().toString());
    }

    /**
     * The preview of the layout editor shows a code.
     */
    @Test
    void test_sampleHasPaymentCode() {
        Assertions.assertNotNull(InvoiceRenderer.content(SampleInvoice.create(3), DE).values.get("paymentCode"));
    }

    @Test
    void test_ibanBlocks() {
        Assertions.assertEquals("DE71 3933 6053 0432 7394 89", InvoiceRenderer.iban("de71 3933 60530432739489"));
        Assertions.assertEquals("AT61 1904 3002 3457 3201", InvoiceRenderer.iban("AT611904300234573201"));
    }

    @Test
    void test_title() {
        InvoiceData d = sample();
        Assertions.assertEquals("Rechnung T-2024-17", InvoiceRenderer.title(d, DE));
        d.documentCode = InvoiceData.TYPE_CREDIT_NOTE;
        Assertions.assertEquals("Credit note T-2024-17", InvoiceRenderer.title(d, Locale.ENGLISH));
        d.documentCode = "326";
        Assertions.assertEquals("Rechnung T-2024-17", InvoiceRenderer.title(d, DE));
    }
}
