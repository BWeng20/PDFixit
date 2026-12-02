package com.bw.pdfixit.template;

import java.util.LinkedHashMap;
import java.awt.image.IndexColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.ComponentColorModel;
import java.awt.image.ColorModel;
import java.awt.color.ColorSpace;
import java.awt.Transparency;
import javax.imageio.ImageIO;
import java.util.Random;
import java.awt.Graphics2D;
import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.PdfTagger;
import com.bw.pdfixit.PdfaValidator;
import com.bw.pdfixit.Redactor;
import com.bw.pdfixit.ValidationResult;
import com.bw.pdfixit.fonts.ImportedFont;
import com.bw.pdfixit.fonts.PdfFonts;
import com.bw.pdfixit.template.model.Crop;
import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Label;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.LayoutField;
import com.bw.pdfixit.template.model.LayoutImage;
import com.bw.pdfixit.template.model.Rect;
import com.bw.pdfixit.template.model.Region;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripperByArea;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

class OverlayTest {

    @TempDir
    Path tmp;

    private static final Locale DE = Locale.GERMAN;

    static Map<String, String> values() {
        Map<String, String> v = new HashMap<>();
        v.put("number", "T-2024-17");
        v.put("issueDate", "01.10.2024");
        v.put("deliveryDate", "30.09.2024");
        v.put("buyerReference", "04011000-12345-34");
        v.put("seller.address", "Kelomi Testfirma GmbH\nRasoweg 12\n12345 Vizostadt");
        v.put("buyer.address", "Banuke Testfirma AG\nz. Hd. Łucja Żółć\nLunweg 3\n54321 Mitestadt");
        return v;
    }

    /**
     * The result of drawing the fixed elements over a prepared template.
     */
    record Result(byte[] pdf, List<Problem> problems) {
    }

    static Result draw(byte[] template, Layout layout, Locale language, Map<String, String> values,
                       PdfStandardProfile level, List<ImportedFont> fonts) throws Exception {
        try (var prepared = TemplatePreparer.prepare(template, null, level)) {
            PDDocument doc = prepared.document();
            Overlay overlay = new Overlay(doc, layout, language, fonts);
            int n = doc.getNumberOfPages();
            for (int i = 0; i < n; ++i)
                overlay.drawFixed(doc.getPage(i), i > 0, values, i + 1, n);
            if (level == PdfStandardProfile.PDFA_3A)
                PdfTagger.tagPages(doc);
            ByteArrayOutputStream os = new ByteArrayOutputStream();
            doc.save(os);
            return new Result(os.toByteArray(), overlay.problems());
        }
    }

    static Result draw(Layout layout, Locale language, Map<String, String> values) throws Exception {
        return draw(TestTemplates.letterhead(false), layout, language, values, PdfStandardProfile.PDFA_3U, List.of());
    }

    static Element fixed(Layout l, String id, boolean next) {
        return l.fields.stream().filter(e -> id.equals(e.id) && e.next == next).findFirst().orElseThrow();
    }

    /**
     * The text inside a rectangle of the layout.
     */
    static String textIn(byte[] pdf, int page, Rect r) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFTextStripperByArea stripper = new PDFTextStripperByArea();
            Rectangle2D p = r.toPoints();
            stripper.addRegion("r", new Rectangle2D.Double(p.getX() - 0.5, p.getY() - 0.5, p.getWidth() + 1,
                    p.getHeight() + 1));
            stripper.extractRegions(doc.getPage(page - 1));
            return stripper.getTextForRegion("r");
        }
    }

    /**
     * Where a text is on a page, in points from the top left corner (the box of the glyphs, about).
     */
    static Rectangle2D find(byte[] pdf, int page, String text) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            for (Redactor.Region r : Redactor.findText(doc, Pattern.compile(Pattern.quote(text))))
                if (r.pageNb == page) {
                    PDPage p = doc.getPage(page - 1);
                    Rectangle2D view = Redactor.pageToView(r.area, p.getCropBox(), p.getRotation());
                    // findText adds a point around the glyphs.
                    return new Rectangle2D.Double(view.getX() + 1, view.getY() + 1, view.getWidth() - 2,
                            view.getHeight() - 2);
                }
        }
        return null;
    }

    static List<Problem> errors(Result r) {
        return r.problems().stream().filter(p -> p.severity() == Problem.Severity.ERROR).toList();
    }

    static void assertError(Result r, String element, int page, String text) {
        List<Problem> errors = errors(r);
        Assertions.assertEquals(1, errors.size(), errors.toString());
        Assertions.assertEquals(element, errors.get(0).element(), errors.toString());
        Assertions.assertEquals(page, errors.get(0).page(), errors.toString());
        Assertions.assertTrue(errors.get(0).message().contains(text), errors.get(0).message());
    }

    @Test
    void test_fieldSeveralTimes() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        String number = values().get("number");
        Element again = Element.field("number", false, new Rect(25, 200, 70, 5));
        l.fields.add(again);
        Result r = draw(l, DE, values());
        Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
        Assertions.assertTrue(textIn(r.pdf(), 1, fixed(l, "number", false).rect).contains(number));
        Assertions.assertTrue(textIn(r.pdf(), 1, again.rect).contains(number));

        // Only the second one is too narrow, the problem refers to it.
        again.rect = new Rect(25, 200, 5, 5);
        again.label = new Label(false);
        r = draw(l, DE, values());
        Assertions.assertEquals(1, errors(r).size(), r.problems().toString());
        Assertions.assertSame(again, errors(r).get(0).source());
    }

    @Test
    void test_fieldsInTheirRegions() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        Result r = draw(l, DE, values());
        Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());

        String number = textIn(r.pdf(), 1, fixed(l, "number", false).rect);
        Assertions.assertTrue(number.contains("Rechnungsnummer") && number.contains("T-2024-17"), number);
        // Right aligned: the value ends at the right edge of the region.
        Rectangle2D value = find(r.pdf(), 1, "T-2024-17");
        Assertions.assertEquals(Rect.toPoints(200), value.getMaxX(), 1);
        // The label starts at the left edge.
        Assertions.assertEquals(Rect.toPoints(125), find(r.pdf(), 1, "Rechnungsnummer").getX(), 1);
        Assertions.assertTrue(textIn(r.pdf(), 1, fixed(l, "issueDate", false).rect).contains("01.10.2024"));

        // The return address on one line, no label.
        String sender = textIn(r.pdf(), 1, fixed(l, "seller.address", false).rect);
        Assertions.assertTrue(sender.contains("Kelomi Testfirma GmbH · Rasoweg 12 · 12345 Vizostadt"), sender);
        Assertions.assertFalse(sender.contains("Absender"), sender);
        // The buyer line by line, no label.
        String buyer = textIn(r.pdf(), 1, fixed(l, "buyer.address", false).rect);
        Assertions.assertTrue(buyer.contains("Banuke Testfirma AG") && buyer.contains("z. Hd. Łucja Żółć")
                && buyer.contains("54321 Mitestadt"), buyer);
        Assertions.assertFalse(buyer.contains("Empfänger"), buyer);
        Assertions.assertEquals(Rect.toPoints(25), find(r.pdf(), 1, "Lunweg 3").getX(), 1);

        // The following page: number and page.
        Assertions.assertTrue(textIn(r.pdf(), 2, fixed(l, "number", true).rect).contains("T-2024-17"));
        Assertions.assertTrue(textIn(r.pdf(), 2, fixed(l, "page", true).rect).contains("Seite 2 von 2"));
        Assertions.assertNull(find(r.pdf(), 1, "Seite 1 von"), "page is only on the following pages");
        assertNoTextOutside(r.pdf(), l);
    }

    /**
     * Every word of the result is a word of the template or lies inside a region of the layout.
     */
    static void assertNoTextOutside(byte[] pdf, Layout l) throws Exception {
        List<Redactor.Region> template;
        try (PDDocument doc = Loader.loadPDF(TestTemplates.letterhead(false))) {
            template = Redactor.findText(doc, Pattern.compile("\\S+"));
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            for (Redactor.Region word : Redactor.findText(doc, Pattern.compile("\\S+"))) {
                if (template.stream().anyMatch(t -> t.pageNb == word.pageNb && t.area.intersects(word.area)))
                    continue;
                boolean next = word.pageNb > 1;
                double cx = word.area.getCenterX(), cy = word.area.getCenterY();
                boolean inside = false;
                for (Element e : l.fields)
                    if (e.next == next && (e.rect.toPoints().contains(cx, cy)
                            || e.label != null && e.label.rect != null && e.label.rect.toPoints().contains(cx, cy)))
                        inside = true;
                Assertions.assertTrue(inside, "text outside the regions on page " + word.pageNb + " at " + word.area);
            }
        }
    }

    @Test
    void test_labelsInEnglish() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        Result r = draw(l, Locale.ENGLISH, values());
        Assertions.assertTrue(textIn(r.pdf(), 1, fixed(l, "number", false).rect).contains("Invoice number"));
        Assertions.assertTrue(textIn(r.pdf(), 1, fixed(l, "issueDate", false).rect).contains("Invoice date"));
        Assertions.assertTrue(textIn(r.pdf(), 2, fixed(l, "page", true).rect).contains("Page 2 of 2"));
        // A language without translation prints English.
        r = draw(l, Locale.FRENCH, values());
        Assertions.assertTrue(textIn(r.pdf(), 1, fixed(l, "number", false).rect).contains("Invoice number"));
    }

    @Test
    void test_everyFieldHasDefaultLabels() {
        for (LayoutField f : LayoutField.values()) {
            String de = Overlay.defaultLabel(f.id, DE);
            String en = Overlay.defaultLabel(f.id, Locale.ENGLISH);
            Assertions.assertFalse(de.startsWith("["), f.id);
            Assertions.assertFalse(en.startsWith("["), f.id);
        }
    }

    @Test
    void test_labelOptions() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        fixed(l, "number", false).label = new Label();
        fixed(l, "number", false).label.text = "Rechnung Nr.";
        fixed(l, "issueDate", false).label = new Label(false);
        fixed(l, "buyer.address", false).label = new Label(true);
        Result r = draw(l, DE, values());
        Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
        String number = textIn(r.pdf(), 1, fixed(l, "number", false).rect);
        Assertions.assertTrue(number.contains("Rechnung Nr.") && !number.contains("Rechnungsnummer"), number);
        String date = textIn(r.pdf(), 1, fixed(l, "issueDate", false).rect);
        Assertions.assertTrue(date.contains("01.10.2024") && !date.contains("Rechnungsdatum"), date);
        // A block gets its label on a line of its own above the value.
        Rectangle2D label = find(r.pdf(), 1, "Empfänger");
        Rectangle2D first = find(r.pdf(), 1, "Banuke Testfirma AG");
        Assertions.assertTrue(label.getMaxY() <= first.getY() + 1, label + " " + first);
        Assertions.assertEquals(label.getX(), first.getX(), 1);
    }

    @Test
    void test_emptyValueHasNoLabel() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        Map<String, String> v = values();
        v.remove("deliveryDate");
        v.put("buyerReference", "  ");
        Result r = draw(l, DE, v);
        Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
        Assertions.assertEquals("", textIn(r.pdf(), 1, fixed(l, "deliveryDate", false).rect).trim());
        Assertions.assertEquals("", textIn(r.pdf(), 1, fixed(l, "buyerReference", false).rect).trim());
    }

    @Test
    void test_valuesInAColumn() throws Exception {
        // The footer of this layout has the bank details.
        Layout l = Layout.modern();
        Map<String, String> v = values();
        v.put("seller.iban", "DE71 3933 3333 3333 3333 33");
        v.put("seller.bic", "COBADEFFXXX");
        v.put("seller.vatId", "DE123456789");
        // IBAN and BIC stand one below the other: both values start behind "IBAN".
        Result r = draw(l, DE, v);
        Assertions.assertTrue(errors(r).isEmpty(), r.problems().toString());
        double iban = find(r.pdf(), 1, "DE71 3933").getX();
        double bic = find(r.pdf(), 1, "COBADEFFXXX").getX();
        Assertions.assertEquals(iban, bic, 0.3);
        Assertions.assertTrue(find(r.pdf(), 1, "BIC").getMaxX() + 5 < bic);
        // Without a value the field still counts: the column stays where it is.
        v.remove("seller.iban");
        Assertions.assertEquals(bic, find(draw(l, DE, v).pdf(), 1, "COBADEFFXXX").getX(), 0.3);
        v.put("seller.iban", "DE71 3933 3333 3333 3333 33");

        // Switched off, each value starts right behind its own label.
        l.alignValues = false;
        r = draw(l, DE, v);
        Assertions.assertTrue(find(r.pdf(), 1, "COBADEFFXXX").getX() < find(r.pdf(), 1, "DE71 3933").getX() - 2);
        l.alignValues = true;

        // A field that is moved away, or whose value is right-aligned, is on its own.
        Element bicField = fixed(l, "seller.bic", false);
        bicField.rect = new Rect(bicField.rect.x() + 1, bicField.rect.y(), bicField.rect.width(), bicField.rect.height());
        r = draw(l, DE, v);
        Assertions.assertTrue(find(r.pdf(), 1, "COBADEFFXXX").getX() < find(r.pdf(), 1, "DE71 3933").getX() - 2);
        bicField.rect = new Rect(bicField.rect.x() - 1, bicField.rect.y() + 10, bicField.rect.width(),
                bicField.rect.height());
        r = draw(l, DE, v);
        Assertions.assertTrue(find(r.pdf(), 1, "COBADEFFXXX").getX() < find(r.pdf(), 1, "DE71 3933").getX() - 2);
    }

    @Test
    void test_labelsToTexts() throws Exception {
        Layout l = Layout.modern();
        Map<String, String> v = values();
        v.put("seller.iban", "DE71 3933 3333 3333 3333 33");
        v.put("seller.bic", "COBADEFFXXX");
        byte[] before = draw(l, DE, v).pdf();
        Element iban = fixed(l, "seller.iban", false);
        Element bic = fixed(l, "seller.bic", false);
        int count = l.fields.size();

        // IBAN and BIC are a column: both are turned, so that their values stay aligned.
        List<Element> texts = Overlay.labelsToTexts(l, iban);
        Assertions.assertEquals(2, texts.size());
        Assertions.assertEquals(count + 2, l.fields.size());
        Assertions.assertEquals(l.fields.indexOf(iban) - 1, l.fields.indexOf(texts.get(0)));
        Assertions.assertEquals("IBAN", texts.get(0).text("de"));
        Assertions.assertEquals("BIC", texts.get(1).text("en"));
        Assertions.assertFalse(iban.isLabelShown());
        Assertions.assertFalse(bic.isLabelShown());
        Assertions.assertNotNull(iban.group);
        for (Element e : List.of(bic, texts.get(0), texts.get(1)))
            Assertions.assertEquals(iban.group, e.group);
        Assertions.assertEquals(iban.rect.x(), bic.rect.x());
        Assertions.assertEquals(texts.get(0).rect.x() + texts.get(0).rect.width(), iban.rect.x(), 1e-9);

        // Printed as before.
        Result r = draw(l, DE, v);
        Assertions.assertTrue(errors(r).isEmpty(), r.problems().toString());
        for (String text : new String[]{"IBAN", "BIC", "DE71 3933", "COBADEFFXXX"})
            Assertions.assertEquals(find(before, 1, text).getX(), find(r.pdf(), 1, text).getX(), 0.5, text);
        // No label left to turn.
        Assertions.assertTrue(Overlay.labelsToTexts(l, iban).isEmpty());
        // The layout is still valid.
        Layout read = Layout.fromJson(l.toJson());
        Assertions.assertEquals(iban.group, fixed(read, "seller.iban", false).group);

        // A label of its own place keeps it; one above the value gets the first line.
        l = Layout.din5008(Layout.Form.B);
        Element number = fixed(l, "number", false);
        number.label = new Label();
        number.label.text = "Nr.";
        number.label.rect = new Rect(120, 50, 20, 5);
        Rect numberRect = number.rect;
        Element text = Overlay.labelsToTexts(l, number).get(0);
        Assertions.assertEquals(new Rect(120, 50, 20, 5), text.rect);
        Assertions.assertEquals(numberRect, number.rect);
        Assertions.assertEquals("Nr.", text.text("de"));

        Element address = fixed(l, "buyer.address", false);
        address.label = new Label(true);
        before = draw(l, DE, values()).pdf();
        Rect addressRect = address.rect;
        text = Overlay.labelsToTexts(l, address).get(0);
        Assertions.assertEquals(addressRect.y(), text.rect.y());
        Assertions.assertEquals(addressRect.y() + addressRect.height(), address.rect.y() + address.rect.height(), 1e-9);
        r = draw(l, DE, values());
        Assertions.assertTrue(errors(r).isEmpty(), r.problems().toString());
        for (String t : new String[]{"Banuke", "Lunweg"})
            Assertions.assertEquals(find(before, 1, t).getY(), find(r.pdf(), 1, t).getY(), 0.5, t);
    }

    @Test
    void test_movedLabel() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        Element number = fixed(l, "number", false);
        number.label = new Label();
        number.label.rect = new Rect(90, 50, 34, 5);
        Result r = draw(l, DE, values());
        Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
        Assertions.assertEquals(Rect.toPoints(90), find(r.pdf(), 1, "Rechnungsnummer").getX(), 1);
        Assertions.assertFalse(textIn(r.pdf(), 1, number.rect).contains("Rechnungsnummer"));
        Assertions.assertEquals(Rect.toPoints(200), find(r.pdf(), 1, "T-2024-17").getMaxX(), 1);
        assertNoTextOutside(r.pdf(), l);

        number.label.rect = new Rect(90, 50, 15, 5);
        assertError(draw(l, DE, values()), "number", 1, "label");
    }

    /**
     * The default layout without the number on the following pages, so that a problem of the number is reported
     * once.
     */
    static Layout numberOnce() {
        Layout l = Layout.din5008(Layout.Form.B);
        l.fields.remove(fixed(l, "number", true));
        return l;
    }

    @Test
    void test_valueTooWide() throws Exception {
        Layout l = numberOnce();
        Map<String, String> v = values();
        v.put("number", "A-VERY-LONG-INVOICE-NUMBER-2024-0000017");
        assertError(draw(l, DE, v), "number", 1, "too wide");
        // The value alone would fit, but not with its label.
        v.put("number", "2024-0000000017-ABCDEF");
        assertError(draw(l, DE, v), "number", 1, "too wide");
        fixed(l, "number", false).label = new Label(false);
        Assertions.assertTrue(draw(l, DE, v).problems().isEmpty());
        // On a following page: reported with its page.
        v.put("number", "A-VERY-LONG-INVOICE-NUMBER-2024-0000017");
        l = Layout.din5008(Layout.Form.B);
        l.fields.remove(fixed(l, "number", false));
        assertError(draw(l, DE, v), "number", 2, "too wide");
    }

    @Test
    void test_blockTooHigh() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        Map<String, String> v = values();
        // 27.3 mm hold 6 lines of 10 pt.
        v.put("buyer.address", "1\n2\n3\n4\n5\n6");
        Assertions.assertTrue(draw(l, DE, v).problems().isEmpty());
        v.put("buyer.address", "1\n2\n3\n4\n5\n6\n7");
        assertError(draw(l, DE, v), "buyer.address", 1, "needs 7 lines");
        // With the label one line less.
        v.put("buyer.address", "1\n2\n3\n4\n5\n6");
        fixed(l, "buyer.address", false).label = new Label(true);
        assertError(draw(l, DE, v), "buyer.address", 1, "needs 7 lines");
        // A one-line field with a font too high for its region.
        l = numberOnce();
        fixed(l, "number", false).size = 14f;
        fixed(l, "number", false).label = new Label(false);
        assertError(draw(l, DE, values()), "number", 1, "too high");
    }

    @Test
    void test_blockWraps() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        Element text = new Element();
        text.type = Element.Type.TEXT;
        text.rect = new Rect(25, 200, 60, 40);
        text.text.put("de", "Wir danken für Ihren Auftrag und freuen uns auf die weitere Zusammenarbeit mit Ihnen.");
        text.text.put("en", "Thank you");
        text.align = Element.Align.CENTER;
        l.fields.add(text);
        Result r = draw(l, DE, values());
        Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
        String inside = textIn(r.pdf(), 1, text.rect);
        Assertions.assertTrue(inside.contains("Wir danken") && inside.contains("Zusammenarbeit"), inside);
        Assertions.assertTrue(inside.strip().lines().count() >= 2, inside);
        assertNoTextOutside(r.pdf(), l);
        // Centered.
        Rectangle2D first = find(r.pdf(), 1, "Wir danken");
        double center = Rect.toPoints(25 + 30);
        Assertions.assertTrue(first.getX() > Rect.toPoints(25) + 2, first.toString());
        Assertions.assertTrue(Math.abs(center - first.getCenterX()) < Rect.toPoints(30), first.toString());
        Assertions.assertTrue(textIn(draw(l, Locale.ENGLISH, values()).pdf(), 1, text.rect).contains("Thank you"));

        text.rect = new Rect(25, 200, 60, 8);
        assertError(draw(l, DE, values()), "text", 1, "lines");
    }

    @Test
    void test_unknownAndMisplacedFields() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        l.fields.add(Element.field("bankName", false, new Rect(25, 270, 50, 5)));
        assertError(draw(l, DE, values()), "bankName", 0, "Unknown");
        l = Layout.din5008(Layout.Form.B);
        l.fields.add(Element.field("lines", true, new Rect(25, 100, 165, 50)));
        assertError(draw(l, DE, values()), "lines", 0, "body");
    }

    @Test
    void test_missingGlyph() throws Exception {
        Layout l = numberOnce();
        Map<String, String> v = values();
        v.put("number", "T-17 漢");
        Result r = draw(l, DE, v);
        assertError(r, "number", 1, "U+6F22");
        Assertions.assertTrue(textIn(r.pdf(), 1, fixed(l, "number", false).rect).contains("T-17"));
    }

    @Test
    void test_unknownFont() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        l.fontName = "Comic Neue";
        Result r = draw(l, DE, values());
        assertError(r, null, 0, "Comic Neue");
        // Drawn anyway (with Arimo), so a preview shows it.
        Assertions.assertTrue(textIn(r.pdf(), 1, fixed(l, "number", false).rect).contains("T-2024-17"));
    }

    @Test
    void test_bundledAndImportedFonts() throws Exception {
        Path ttf = tmp.resolve("Hausschrift.ttf");
        try (InputStream is = getClass().getResourceAsStream("/fonts/Tinos-Regular.ttf")) {
            Files.copy(is, ttf);
        }
        List<ImportedFont> imported = List.of(new ImportedFont("Hausschrift", ttf));
        for (String font : List.of("Arimo", "Tinos", "Hausschrift")) {
            Layout l = Layout.din5008(Layout.Form.B);
            l.fontName = font;
            fixed(l, "number", false).bold = true;
            Result r = draw(TestTemplates.letterhead(false), l, DE, values(), PdfStandardProfile.PDFA_3U, imported);
            Assertions.assertTrue(r.problems().isEmpty(), font + ": " + r.problems());
            try (PDDocument doc = Loader.loadPDF(r.pdf())) {
                List<String> names = PdfFonts.list(doc).stream().map(PdfFonts.FontInfo::name).toList();
                String expected = font.equals("Hausschrift") ? "Tinos" : font;
                Assertions.assertTrue(names.stream().anyMatch(n -> n.contains(expected)), names.toString());
                if (!font.equals("Hausschrift"))
                    Assertions.assertTrue(names.stream().anyMatch(n -> n.contains(expected + "-Bold")), names.toString());
                Assertions.assertTrue(PdfFonts.list(doc).stream().allMatch(PdfFonts.FontInfo::embedded));
            }
            ValidationResult v = PdfaValidator.validate(r.pdf());
            Assertions.assertTrue(v.isConform(), font + ": " + v);
        }
    }

    /**
     * Fixed text and pictures with the fields, over a tagged template, in every level: valid PDF/A.
     */
    @Test
    void test_validInEveryLevel() throws Exception {
        Layout l = layoutWithPictures();
        for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
            Result r = draw(TestTemplates.letterhead(true), l, DE, values(), level, List.of());
            Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
            ValidationResult v = PdfaValidator.validate(r.pdf());
            Assertions.assertTrue(v.isConform(), level + ": " + v);
        }
    }

    static Layout layoutWithPictures() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        l.putImage("signature", new LayoutImage(LayoutImage.PNG, TestTemplates.signaturePng()));
        l.putImage("stamp", new LayoutImage(LayoutImage.JPEG, TestTemplates.stampJpeg()));
        for (boolean next : new boolean[]{false, true}) {
            Element signature = new Element();
            signature.type = Element.Type.IMAGE;
            signature.image = "signature";
            signature.next = next;
            signature.rect = new Rect(25, 240, 50, 30);
            signature.align = Element.Align.RIGHT;
            l.fields.add(signature);
        }
        Element stamp = new Element();
        stamp.type = Element.Type.IMAGE;
        stamp.image = "stamp";
        stamp.rect = new Rect(140, 240, 30, 20);
        l.fields.add(stamp);
        Element text = new Element();
        text.type = Element.Type.TEXT;
        text.text.put("", "Mit freundlichen Grüßen");
        text.rect = new Rect(25, 230, 80, 5);
        l.fields.add(text);
        return l;
    }

    /**
     * The signature on both pages is one image object, in an ICCBased colour space; it keeps its aspect ratio.
     */
    @Test
    void test_picturesEmbeddedOnce() throws Exception {
        Result r = draw(layoutWithPictures(), DE, values());
        Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
        Set<COSBase> objects = new HashSet<>();
        int uses = 0;
        try (PDDocument doc = Loader.loadPDF(r.pdf())) {
            for (PDPage page : doc.getPages()) {
                var xobjects = page.getResources().getCOSObject().getCOSDictionary(COSName.XOBJECT);
                for (COSName name : page.getResources().getXObjectNames()) {
                    // The signature (the logo of the template is DeviceRGB, allowed with its sRGB intent).
                    if (!(page.getResources().getXObject(name) instanceof PDImageXObject image)
                            || image.getWidth() != 200 || image.getHeight() != 80)
                        continue;
                    ++uses;
                    COSBase raw = xobjects.getItem(name);
                    objects.add(raw instanceof COSObject o ? o.getObject() : raw);
                    Assertions.assertInstanceOf(PDICCBased.class, image.getColorSpace());
                }
            }
        }
        Assertions.assertEquals(2, uses);
        Assertions.assertEquals(1, objects.size());
    }

    /**
     * A layout with nothing but a picture of four colours (see {@link TestTemplates#quarters}) on page 1.
     */
    private static Layout quarters(String format, int imageType, Rect rect) throws Exception {
        Layout l = new Layout();
        l.putImage("quarters", new LayoutImage(format, TestTemplates.quarters(format, imageType)));
        Element e = new Element();
        e.type = Element.Type.IMAGE;
        e.image = "quarters";
        e.rect = rect;
        l.fields.add(e);
        return l;
    }

    /**
     * Checks the colour at a position in mm, with a tolerance for JPEG.
     */
    private static void assertColor(BufferedImage page, double x, double y, int red, int green, int blue) {
        // Rendered with 10 pixels per mm.
        Color c = new Color(page.getRGB((int) Math.round(x * 10), (int) Math.round(y * 10)));
        Assertions.assertTrue(Math.abs(c.getRed() - red) <= 12 && Math.abs(c.getGreen() - green) <= 12
                && Math.abs(c.getBlue() - blue) <= 12, x + ", " + y + ": " + c);
    }

    private static BufferedImage page1(Layout l) throws Exception {
        Result r = draw(l, DE, values());
        Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
        try (PDDocument doc = Loader.loadPDF(r.pdf())) {
            return new PDFRenderer(doc).renderImageWithDPI(0, 254);
        }
    }

    /**
     * Clockwise, as large as possible in the rectangle, at its upper left corner.
     */
    @Test
    void test_rotatedPicture() throws Exception {
        Layout l = quarters("png", BufferedImage.TYPE_INT_RGB, new Rect(30, 120, 40, 40));
        Element e = l.fields.get(0);
        // 40 x 20 mm.
        BufferedImage page = page1(l);
        assertColor(page, 35, 125, 255, 0, 0);
        assertColor(page, 65, 125, 0, 255, 0);
        assertColor(page, 35, 135, 0, 0, 255);
        assertColor(page, 65, 135, 0, 0, 0);
        assertColor(page, 35, 145, 255, 255, 255);
        // 20 x 40 mm: blue and red above black and green.
        e.rotation = 90;
        page = page1(l);
        assertColor(page, 35, 125, 0, 0, 255);
        assertColor(page, 45, 125, 255, 0, 0);
        assertColor(page, 35, 155, 0, 0, 0);
        assertColor(page, 45, 155, 0, 255, 0);
        assertColor(page, 55, 125, 255, 255, 255);
        // The box around the picture is 40 x 40 mm (a side is 40 / (2 + 1) * sqrt(2) mm long), its corners are free.
        e.rotation = 45;
        page = page1(l);
        assertColor(page, 32, 122, 255, 255, 255);
        assertColor(page, 68, 122, 255, 255, 255);
        assertColor(page, 43.3, 124, 255, 0, 0);
        assertColor(page, 56.7, 156, 0, 0, 0);
    }

    @Test
    void test_opacity() throws Exception {
        Layout l = quarters("png", BufferedImage.TYPE_INT_RGB, new Rect(30, 120, 40, 20));
        l.fields.get(0).opacity = 40;
        // The text after the picture is opaque.
        Element text = new Element();
        text.type = Element.Type.TEXT;
        text.text.put("", "\u2014\u2014\u2014");
        text.size = 36f;
        text.rect = new Rect(30, 150, 100, 20);
        l.fields.add(text);
        BufferedImage page = page1(l);
        assertColor(page, 35, 125, 255, 153, 153);
        assertColor(page, 65, 135, 153, 153, 153);
        int darkest = 255;
        for (int y = 1500; y < 1700; ++y)
            darkest = Math.min(darkest, page.getRGB(400, y) & 0xff);
        Assertions.assertEquals(0, darkest);
    }

    /**
     * Only the part that is left is in the PDF, whatever the format.
     */
    @Test
    void test_croppedPicture() throws Exception {
        for (String format : List.of("png", "jpeg")) {
            Layout l = quarters(format, BufferedImage.TYPE_INT_RGB, new Rect(30, 120, 40, 20));
            Element e = l.fields.get(0);
            // The green quarter.
            e.crop = new Crop(50, 0, 0, 50);
            BufferedImage page = page1(l);
            for (int x : new int[]{36, 50, 68})
                for (int y : new int[]{122, 138})
                    assertColor(page, x, y, 0, 255, 0);
            try (PDDocument doc = Loader.loadPDF(draw(l, DE, values()).pdf())) {
                List<String> sizes = new ArrayList<>();
                for (COSObject o : doc.getDocument().getObjectsByType(COSName.XOBJECT))
                    if (o.getObject() instanceof COSStream s && s.getInt(COSName.WIDTH) > 0)
                        sizes.add(s.getInt(COSName.WIDTH) + "x" + s.getInt(COSName.HEIGHT));
                Assertions.assertTrue(sizes.contains("100x50"), format + " " + sizes);
                Assertions.assertFalse(sizes.contains("200x100"), format + " " + sizes);
            }
            // Cropped, then turned: 10 x 20 mm.
            e.rotation = -90;
            page = page1(l);
            assertColor(page, 32, 138, 0, 255, 0);
            assertColor(page, 42, 130, 255, 255, 255);
        }
    }

    /**
     * A gray JPEG stays gray and keeps its brightness.
     */
    @Test
    void test_croppedGrayJpeg() throws Exception {
        Layout l = quarters("jpeg", BufferedImage.TYPE_BYTE_GRAY, new Rect(30, 120, 40, 20));
        BufferedImage whole = page1(l);
        Color red = new Color(whole.getRGB(350, 1250));
        l.fields.get(0).crop = new Crop(0, 0, 50, 50);
        assertColor(page1(l), 50, 130, red.getRed(), red.getGreen(), red.getBlue());
    }

    /**
     * A PNG file with two gray halves, 400 x 200 pixels.
     *
     * @param img  The picture to fill.
     * @param dark The value of the left half.
     * @param max  The value of white, also used for the transparency.
     */
    private static byte[] grayPng(BufferedImage img, int dark, int bright, int max) throws Exception {
        for (int y = 0; y < img.getHeight(); ++y)
            for (int x = 0; x < img.getWidth(); ++x) {
                img.getRaster().setSample(x, y, 0, x < img.getWidth() / 2 ? dark : bright);
                if (img.getColorModel().hasAlpha())
                    img.getRaster().setSample(x, y, 1, max);
            }
        ByteArrayOutputStream os = new ByteArrayOutputStream();
        Assertions.assertTrue(ImageIO.write(img, "png", os));
        return os.toByteArray();
    }

    private static BufferedImage grayWithAlpha(int dataType) {
        ColorModel model = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), true, false,
                Transparency.TRANSLUCENT, dataType);
        return new BufferedImage(model, model.createCompatibleWritableRaster(400, 200), false, null);
    }

    private static BufferedImage grayPalette(int bits) {
        byte[] values = new byte[1 << bits];
        for (int i = 0; i < values.length; ++i)
            values[i] = (byte) (i * 255 / (values.length - 1));
        return new BufferedImage(400, 200, BufferedImage.TYPE_BYTE_BINARY,
                new IndexColorModel(bits, values.length, values, values, values));
    }

    /**
     * The gray values of a PNG are in the PDF as they are: PDFBox would make them brighter, see
     * {@link Overlay#grayToRgb}. Whole, cropped and reduced, for all kinds of gray PNGs.
     */
    @Test
    void test_grayPngKeepsItsBrightness() throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("8 bits", grayPng(new BufferedImage(400, 200, BufferedImage.TYPE_BYTE_GRAY), 60, 200, 255));
        files.put("16 bits", grayPng(new BufferedImage(400, 200, BufferedImage.TYPE_USHORT_GRAY), 60 * 257, 200 * 257,
                65535));
        files.put("8 bits, alpha", grayPng(grayWithAlpha(DataBuffer.TYPE_BYTE), 60, 200, 255));
        files.put("16 bits, alpha", grayPng(grayWithAlpha(DataBuffer.TYPE_USHORT), 60 * 257, 200 * 257, 65535));
        // 4 * 17 and 12 * 17, 1 * 85 and 2 * 85.
        files.put("4 bits", grayPng(grayPalette(4), 4, 12, 15));
        files.put("2 bits", grayPng(grayPalette(2), 1, 2, 3));
        List<String> wrong = new ArrayList<>();
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            int dark = file.getKey().equals("4 bits") ? 68 : file.getKey().equals("2 bits") ? 85 : 60;
            int bright = file.getKey().equals("4 bits") ? 204 : file.getKey().equals("2 bits") ? 170 : 200;
            // Color type 0 or 4: the file is really a gray one.
            Assertions.assertTrue(file.getValue()[25] == 0 || file.getValue()[25] == 4, file.getKey());
            for (String change : List.of("whole", "cropped", "reduced")) {
                Layout l = new Layout();
                l.putImage("gray", new LayoutImage("png", file.getValue()));
                // 40 x 20 mm.
                Element e = picture("gray", new Rect(30, 120, 40, 20), change.equals("reduced") ? 60 : null);
                if (change.equals("cropped"))
                    e.crop = new Crop(10, 10, 10, 10);
                l.fields.add(e);
                BufferedImage page = page1(l);
                int left = page.getRGB(350, 1300) & 0xffffff, right = page.getRGB(650, 1300) & 0xffffff;
                if (Math.abs((left & 0xff) - dark) > 2 || Math.abs((right & 0xff) - bright) > 2
                        || left != (left & 0xff) * 0x10101 || right != (right & 0xff) * 0x10101)
                    wrong.add(file.getKey() + ", " + change + ": " + Integer.toHexString(left) + ", "
                            + Integer.toHexString(right) + " instead of " + dark + ", " + bright);
            }
        }
        Assertions.assertEquals(List.of(), wrong);
    }

    /**
     * The transparency is kept, with 8 and with 16 bits. Other pictures are not changed.
     */
    @Test
    void test_grayToRgb() {
        for (int type : new int[]{DataBuffer.TYPE_BYTE, DataBuffer.TYPE_USHORT}) {
            int scale = type == DataBuffer.TYPE_BYTE ? 1 : 257;
            BufferedImage img = grayWithAlpha(type);
            int[][] pixels = {{0, 255}, {60, 128}, {200, 0}, {255, 1}};
            for (int x = 0; x < pixels.length; ++x) {
                img.getRaster().setSample(x + 10, 20, 0, pixels[x][0] * scale);
                img.getRaster().setSample(x + 10, 20, 1, pixels[x][1] * scale);
            }
            // Also a part of a picture, as if it was cropped.
            BufferedImage rgb = Overlay.grayToRgb(img.getSubimage(10, 20, 4, 1));
            Assertions.assertEquals(BufferedImage.TYPE_INT_ARGB, rgb.getType());
            for (int x = 0; x < pixels.length; ++x)
                Assertions.assertEquals(pixels[x][1] << 24 | pixels[x][0] * 0x10101, rgb.getRGB(x, 0), type + " " + x);
        }
        Assertions.assertEquals(BufferedImage.TYPE_INT_RGB,
                Overlay.grayToRgb(new BufferedImage(5, 5, BufferedImage.TYPE_USHORT_GRAY)).getType());
        for (int type : new int[]{BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_4BYTE_ABGR,
                BufferedImage.TYPE_BYTE_BINARY, BufferedImage.TYPE_BYTE_INDEXED}) {
            BufferedImage img = new BufferedImage(5, 5, type);
            Assertions.assertSame(img, Overlay.grayToRgb(img));
        }
    }

    /**
     * Also valid with the colour of the document in every level.
     */
    @Test
    void test_grayPngValidInEveryLevel() throws Exception {
        Layout l = new Layout();
        l.putImage("gray", new LayoutImage("png",
                grayPng(new BufferedImage(400, 200, BufferedImage.TYPE_USHORT_GRAY), 15420, 51400, 65535)));
        l.fields.add(picture("gray", new Rect(30, 120, 40, 20), 100));
        l.putImage("alpha", new LayoutImage("png", grayPng(grayWithAlpha(DataBuffer.TYPE_BYTE), 60, 200, 128)));
        l.fields.add(picture("alpha", new Rect(30, 150, 40, 20), null));
        for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
            Result r = draw(TestTemplates.letterhead(true), l, DE, values(), level, List.of());
            Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
            ValidationResult v = PdfaValidator.validate(r.pdf());
            Assertions.assertTrue(v.isConform(), level + ": " + v);
        }
    }

    /**
     * The same picture, cropped in different ways.
     */
    @Test
    void test_cropsAreDifferentPictures() throws Exception {
        Layout l = quarters("png", BufferedImage.TYPE_INT_RGB, new Rect(30, 120, 40, 20));
        l.fields.get(0).crop = new Crop(0, 0, 50, 50);
        Element blue = new Element();
        blue.type = Element.Type.IMAGE;
        blue.image = "quarters";
        blue.crop = new Crop(0, 50, 50, 0);
        blue.rect = new Rect(80, 120, 40, 20);
        l.fields.add(blue);
        BufferedImage page = page1(l);
        assertColor(page, 50, 130, 255, 0, 0);
        assertColor(page, 100, 130, 0, 0, 255);
    }

    /**
     * A picture that gets much smaller if it is reduced, e.g. a photo. The left half is dark, the right one bright.
     */
    private static byte[] noisy(String format, int imageType, int width, int height) throws Exception {
        BufferedImage img = new BufferedImage(width, height, imageType);
        Random random = new Random(1);
        for (int y = 0; y < height; ++y)
            for (int x = 0; x < width; ++x) {
                int v = (x < width / 2 ? 50 : 190) + random.nextInt(20);
                // Not with setRGB: it converts the values of a gray picture.
                for (int band = 0; band < img.getRaster().getNumBands(); ++band)
                    img.getRaster().setSample(x, y, band, band == 3 ? 255 : v);
            }
        ByteArrayOutputStream os = new ByteArrayOutputStream();
        Assertions.assertTrue(ImageIO.write(img, format, os));
        return os.toByteArray();
    }

    private static Element picture(String name, Rect rect, Integer dpi) {
        Element e = new Element();
        e.type = Element.Type.IMAGE;
        e.image = name;
        e.rect = rect;
        e.dpi = dpi;
        return e;
    }

    private static List<PictureSize> pictures(Layout l) throws Exception {
        TemplateEngine.Result r = TemplateEngine.render(TestTemplates.letterhead(true), l, new InvoiceContent(), DE,
                PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertEquals(List.of(), r.problems());
        // The sizes are those of the pictures in the PDF.
        try (PDDocument doc = Loader.loadPDF(r.pdf())) {
            for (PictureSize p : r.pictures()) {
                boolean found = false;
                for (COSObject o : doc.getDocument().getObjectsByType(COSName.XOBJECT))
                    found |= o.getObject() instanceof COSStream s && s.getInt(COSName.WIDTH) == p.embeddedWidth()
                            && s.getInt(COSName.HEIGHT) == p.embeddedHeight() && s.getLength() <= p.embeddedBytes();
                Assertions.assertTrue(found, p.toString());
            }
        }
        return r.pictures();
    }

    /**
     * To the resolution at the printed size, at the same place and with the same colours, never bigger.
     */
    @Test
    void test_reducedPicture() throws Exception {
        for (String format : List.of("png", "jpeg"))
            for (int type : new int[]{BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_BYTE_GRAY}) {
                String what = format + " " + type;
                Layout l = new Layout();
                l.putImage("photo", new LayoutImage(format, noisy(format, type, 1001, 500)));
                // 50.8 x 25.4 mm (2 x 1 inches).
                Element e = picture("photo", new Rect(30, 120, 50.8, 40), null);
                l.fields.add(e);
                PictureSize original = pictures(l).get(0);
                Assertions.assertEquals(1001, original.embeddedWidth(), what);
                Assertions.assertEquals(original.bytes(), original.embeddedBytes(), what);
                BufferedImage before = page1(l);

                e.dpi = 100;
                PictureSize reduced = pictures(l).get(0);
                Assertions.assertEquals(1001, reduced.width(), what);
                Assertions.assertEquals(original.bytes(), reduced.bytes(), what);
                Assertions.assertEquals(200, reduced.embeddedWidth(), what);
                Assertions.assertEquals(100, reduced.embeddedHeight(), what);
                Assertions.assertTrue(reduced.embeddedBytes() < original.bytes() / 5, what + " " + reduced);
                BufferedImage after = page1(l);
                for (double x : new double[]{32, 50, 62, 78})
                    for (double y : new double[]{122, 143}) {
                        int gray = before.getRGB((int) (x * 10), (int) (y * 10)) & 0xff;
                        // The halves differ, so a moved picture is found.
                        Assertions.assertTrue(x < 55 ? gray < 100 : gray > 180 && gray < 220, what + ": " + gray);
                        int now = after.getRGB((int) (x * 10), (int) (y * 10)) & 0xff;
                        Assertions.assertEquals(gray, now, 20, what + " at " + x + ", " + y);
                    }
                // The edges are where they were.
                assertColor(after, 29.8, 130, 255, 255, 255);
                assertColor(after, 81, 130, 255, 255, 255);
                Assertions.assertTrue((after.getRGB(302, 1300) & 0xff) < 100, what);
                Assertions.assertTrue((after.getRGB(806, 1300) & 0xff) < 230, what);

                // It has only about 500 dpi.
                e.dpi = 600;
                Assertions.assertEquals(1001, pictures(l).get(0).embeddedWidth(), what);
                // Turned it is printed smaller in its rectangle: 20 mm wide.
                e.dpi = 100;
                e.rect = new Rect(30, 120, 20, 20);
                e.rotation = 90;
                Assertions.assertEquals(79, pictures(l).get(0).embeddedWidth(), 1, what);
                // Half of the pixels are cut off: the rest is printed with the width of 20 mm, 40 mm high at most.
                e.rotation = 0;
                e.crop = new Crop(50, 0, 0, 0);
                PictureSize cropped = pictures(l).get(0);
                Assertions.assertEquals(500, cropped.width(), 1, what);
                Assertions.assertEquals(79, cropped.embeddedWidth(), 1, what);
            }
    }

    /**
     * In the body by its width. Elements with the same picture share it: the one that needs most pixels decides.
     */
    @Test
    void test_sharedPictureIsReducedOnce() throws Exception {
        Layout l = new Layout();
        l.regions.add(new Region(false, new Rect(25, 100, 165, 150)));
        l.putImage("photo", new LayoutImage("png", noisy("png", BufferedImage.TYPE_INT_RGB, 1000, 500)));
        Element body = picture("photo", null, 100);
        body.width = 25.4;
        l.parts.add(body);
        Assertions.assertEquals(100, pictures(l).get(0).embeddedWidth());
        l.fields.add(picture("photo", new Rect(30, 20, 25.4, 25.4), 150));
        Assertions.assertEquals(1, pictures(l).size());
        Assertions.assertEquals(150, pictures(l).get(0).embeddedWidth());
        l.fields.add(picture("photo", new Rect(60, 20, 10, 10), null));
        Assertions.assertEquals(1000, pictures(l).get(0).embeddedWidth());
        // Another part of it is another picture.
        l.fields.get(1).crop = new Crop(0, 0, 50, 0);
        Assertions.assertEquals(2, pictures(l).size());
    }

    /**
     * A drawing with two colours would get bigger: the edges get other colours.
     */
    @Test
    void test_pictureIsNeverReducedToABiggerOne() throws Exception {
        BufferedImage img = new BufferedImage(1000, 1000, BufferedImage.TYPE_BYTE_BINARY);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 1000, 1000);
        g.setColor(Color.BLACK);
        for (int i = 0; i < 12; ++i)
            g.fillOval(i * 80, i * 70, 90, 110);
        g.dispose();
        ByteArrayOutputStream os = new ByteArrayOutputStream();
        ImageIO.write(img, "png", os);
        Layout l = new Layout();
        l.putImage("logo", new LayoutImage("png", os.toByteArray()));
        l.fields.add(picture("logo", new Rect(30, 120, 50.8, 50.8), 400));
        PictureSize size = pictures(l).get(0);
        Assertions.assertEquals(1000, size.embeddedWidth());
        Assertions.assertEquals(size.bytes(), size.embeddedBytes());
    }

    /**
     * Transparent pixels don't change the colour of the edges, whatever colour they have, and the inside is opaque.
     */
    @Test
    void test_scaledTransparency() {
        for (int hidden : new int[]{0x00ffffff, 0x00000000, 0x0000ff00}) {
            BufferedImage img = new BufferedImage(403, 301, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < 301; ++y)
                for (int x = 0; x < 403; ++x)
                    img.setRGB(x, y, x < 201 ? 0xffc02040 : hidden);
            BufferedImage small = Overlay.scaled(img, 61, 46);
            Assertions.assertEquals(61, small.getWidth());
            Assertions.assertEquals(46, small.getHeight());
            for (int x = 0; x < 61; ++x) {
                Color c = new Color(small.getRGB(x, 20), true);
                if (x < 28)
                    Assertions.assertEquals(new Color(0xc0, 0x20, 0x40), c, "" + x);
                else if (x > 33)
                    Assertions.assertEquals(0, c.getAlpha(), "" + x);
                else if (c.getAlpha() > 30)
                    Assertions.assertTrue(Math.abs(c.getRed() - 0xc0) < 12 && Math.abs(c.getGreen() - 0x20) < 12
                            && Math.abs(c.getBlue() - 0x40) < 12, x + ": " + c);
            }
            for (int[] corner : new int[][]{{0, 0}, {0, 45}})
                Assertions.assertEquals(0xffc02040, small.getRGB(corner[0], corner[1]));
        }
        // Never less than a pixel, and only one direction has to shrink.
        BufferedImage line = Overlay.scaled(new BufferedImage(1000, 1, BufferedImage.TYPE_INT_RGB), 10, 1);
        Assertions.assertEquals(10, line.getWidth());
        Assertions.assertEquals(1, line.getHeight());
    }

    @Test
    void test_changedPicturesAndFoldMarksValidInEveryLevel() throws Exception {
        Layout l = layoutWithPictures();
        l.foldMarks = Layout.Form.B;
        for (Element e : l.fields)
            if (e.type == Element.Type.IMAGE) {
                e.crop = new Crop(10, 5, 20, 15);
                e.rotation = 30;
                e.opacity = 50;
                e.dpi = 60;
            }
        l.putImage("photo", new LayoutImage("png", noisy("png", BufferedImage.TYPE_INT_ARGB, 400, 300)));
        l.fields.add(picture("photo", new Rect(30, 200, 40, 30), 72));
        for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
            Result r = draw(TestTemplates.letterhead(true), l, DE, values(), level, List.of());
            Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
            ValidationResult v = PdfaValidator.validate(r.pdf());
            Assertions.assertTrue(v.isConform(), level + ": " + v);
        }
    }

    /**
     * True if something dark is within half a millimetre above or below a position (in mm).
     */
    private static boolean isLine(BufferedImage page, double x, double y) {
        // Rendered with 10 pixels per mm.
        for (int py = (int) Math.round(y * 10) - 5; py <= y * 10 + 5; ++py)
            if ((page.getRGB((int) Math.round(x * 10), py) & 0xff) < 160)
                return true;
        return false;
    }

    /**
     * From the left edge of the displayed page, also if the page is rotated; only on page 1 and only those of the
     * form.
     */
    @Test
    void test_foldMarks() throws Exception {
        for (int rotation : new int[]{0, 90, 180, 270})
            for (Layout.Form form : Layout.Form.values()) {
                String what = form + ", rotation " + rotation;
                Layout l = new Layout();
                l.foldMarks = form;
                l.foldMarkLength = 12;
                byte[] blank;
                try (PDDocument doc = new PDDocument()) {
                    for (int i = 0; i < 2; ++i) {
                        // The displayed page is A4, its crop box doesn't start at 0, 0.
                        PDRectangle a4 = PDRectangle.A4;
                        boolean turned = rotation == 90 || rotation == 270;
                        float w = turned ? a4.getHeight() : a4.getWidth();
                        float h = turned ? a4.getWidth() : a4.getHeight();
                        PDPage page = new PDPage(new PDRectangle(0, 0, w + 60, h + 60));
                        page.setCropBox(new PDRectangle(20, 30, w, h));
                        page.setRotation(rotation);
                        doc.addPage(page);
                    }
                    ByteArrayOutputStream os = new ByteArrayOutputStream();
                    doc.save(os);
                    blank = os.toByteArray();
                }
                Result r = draw(blank, l, DE, values(), PdfStandardProfile.PDFA_3U, List.of());
                Assertions.assertTrue(r.problems().isEmpty(), r.problems().toString());
                try (PDDocument doc = Loader.loadPDF(r.pdf())) {
                    PDFRenderer renderer = new PDFRenderer(doc);
                    BufferedImage first = renderer.renderImageWithDPI(0, 254);
                    BufferedImage second = renderer.renderImageWithDPI(1, 254);
                    for (double y : new double[]{87, 105, 192, 210}) {
                        boolean expected = y == form.upperFold || y == form.lowerFold;
                        Assertions.assertEquals(expected, isLine(first, 0.2, y), what + ": " + y);
                        Assertions.assertEquals(expected, isLine(first, 11.7, y), what + ": " + y);
                        Assertions.assertFalse(isLine(first, 12.4, y), what + ": " + y);
                        Assertions.assertFalse(isLine(second, 5, y), what + ": " + y);
                    }
                }
            }
    }

    @Test
    void test_missingPicture() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        Element image = new Element();
        image.type = Element.Type.IMAGE;
        image.image = "logo";
        image.rect = new Rect(25, 240, 50, 30);
        l.fields.add(image);
        assertError(draw(l, DE, values()), "image logo", 0, "missing");
        l.putImage("logo", new LayoutImage(LayoutImage.PNG, new byte[]{1, 2, 3}));
        assertError(draw(l, DE, values()), "image logo", 1, "can't be used");
    }

    /**
     * A print shop letterhead with a CMYK output intent: valid, because pictures use ICCBased sRGB. Needs a CMYK
     * profile on the machine.
     */
    @Test
    void test_cmykTemplate() throws Exception {
        Path profile = TestTemplates.cmykProfile();
        Assumptions.assumeTrue(profile != null, "No CMYK profile on this machine.");
        byte[] template = TestTemplates.cmykLetterhead(profile);
        for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
            Result r = draw(template, layoutWithPictures(), DE, values(), level, List.of());
            ValidationResult v = PdfaValidator.validate(r.pdf());
            Assertions.assertTrue(v.isConform(), level + ": " + v);
        }
    }

    /**
     * The layout is on the displayed page, also if the page is rotated.
     */
    @Test
    void test_rotatedPage() throws Exception {
        for (int rotation : new int[]{90, 180, 270}) {
            Layout l = Layout.din5008(Layout.Form.B);
            Element number = fixed(l, "number", false);
            number.rect = new Rect(25, 20, 80, 5);
            number.align = Element.Align.LEFT;
            Result r = draw(TestTemplates.rotated(rotation), l, DE, values(), PdfStandardProfile.PDFA_3U, List.of());
            Assertions.assertTrue(r.problems().isEmpty(), rotation + ": " + r.problems());
            Rectangle2D value = find(r.pdf(), 1, "T-2024-17");
            Rectangle2D label = find(r.pdf(), 1, "Rechnungsnummer");
            Assertions.assertNotNull(value, String.valueOf(rotation));
            Rectangle2D region = number.rect.toPoints();
            Assertions.assertEquals(region.getX(), label.getX(), 1.5, rotation + ": " + label);
            Assertions.assertTrue(label.getMaxX() < value.getX(), rotation + ": " + label + " " + value);
            Assertions.assertTrue(region.contains(value.getCenterX(), value.getCenterY()), rotation + ": " + value);
            // The check uses the same coordinates: the region is inside the page and free of template text.
            Assertions.assertTrue(TemplateCheck.check(TestTemplates.rotated(rotation), l).stream()
                    .noneMatch(p -> "number".equals(p.element())), rotation + "");
        }
    }
}
