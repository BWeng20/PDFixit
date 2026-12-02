package com.bw.pdfixit.template;

import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.template.model.Crop;
import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Guide;
import com.bw.pdfixit.template.model.Label;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.LayoutField;
import com.bw.pdfixit.template.model.LayoutImage;
import com.bw.pdfixit.template.model.Rect;
import com.bw.pdfixit.template.model.Region;
import com.bw.pdfixit.template.model.TableStyle;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

class LayoutTest {

    private static Element fixed(Layout l, String id, boolean next) {
        for (Element e : l.fields)
            if (id.equals(e.id) && e.next == next)
                return e;
        Assertions.fail("No field " + id + (next ? " on the following pages" : ""));
        return null;
    }

    @Test
    void test_din5008FormB() {
        Layout l = Layout.din5008(Layout.Form.B);
        Element sender = fixed(l, "seller.address", false);
        Assertions.assertEquals(new Rect(25, 45, 80, 5), sender.rect);
        Assertions.assertTrue(sender.singleLine);
        Assertions.assertFalse(sender.isLabelShown());
        Assertions.assertEquals(new Rect(25, 62.7, 80, 27.3), fixed(l, "buyer.address", false).rect);
        Element number = fixed(l, "number", false);
        Assertions.assertEquals(125, number.rect.x());
        Assertions.assertEquals(50, number.rect.y());
        Assertions.assertEquals(Element.Align.RIGHT, number.align);
        Assertions.assertTrue(number.isLabelShown());
        fixed(l, "number", true);
        Assertions.assertFalse(fixed(l, "page", true).isLabelShown());
        Assertions.assertEquals(98.5, l.region(false).rect().y(), 1e-9);
        Assertions.assertEquals(265, l.region(false).rect().bottom(), 1e-9);
        Assertions.assertNotNull(l.region(true));
        Assertions.assertEquals(Layout.DEFAULT_PARTS, l.parts.stream().map(e -> e.id).toList());
        Assertions.assertNull(l.continuation);
        for (Element e : l.fields)
            Assertions.assertTrue(e.rect.isInside(210, 297), e.name());
        for (Region r : l.regions)
            Assertions.assertTrue(r.rect().isInside(210, 297));
    }

    @Test
    void test_din5008FormA() {
        Layout l = Layout.din5008(Layout.Form.A);
        Assertions.assertEquals(27, fixed(l, "seller.address", false).rect.y());
        Assertions.assertEquals(44.7, fixed(l, "buyer.address", false).rect.y(), 1e-9);
        Assertions.assertEquals(32, fixed(l, "number", false).rect.y());
        Assertions.assertEquals(80.5, l.region(false).rect().y(), 1e-9);
    }

    @Test
    void test_modern() throws Exception {
        Layout l = Layout.modern();
        // The unit and the VAT rate belong on an invoice.
        Assertions.assertEquals(List.of(Layout.Column.QUANTITY, Layout.Column.UNIT, Layout.Column.NAME,
                Layout.Column.PRICE, Layout.Column.VAT_PERCENT, Layout.Column.TOTAL), l.columns);
        Assertions.assertTrue(l.parts.stream().allMatch(e -> e.type == Element.Type.FIELD), "no closing text");
        // The numbers an invoice needs (there is no letterhead).
        for (String id : List.of("seller.name", "seller.address", "buyer.address", "number", "issueDate",
                "seller.vatId", "seller.taxId"))
            fixed(l, id, false);
        Assertions.assertTrue(l.parts.stream().anyMatch(e -> "deliveryDate".equals(e.id)));
        Assertions.assertArrayEquals(l.toJson(), Layout.fromJson(l.toJson()).toJson());

        byte[] page;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage(PDRectangle.A4));
            doc.save(os);
            page = os.toByteArray();
        }
        Assertions.assertEquals(List.of(), TemplateCheck.check(page, l));
        l.continuation = Layout.Continuation.BLANK;
        InvoiceData data = InvoiceRendererTest.sample();
        data.periodStart = LocalDate.of(2024, 9, 1);
        data.periodEnd = LocalDate.of(2024, 9, 30);
        data.seller.taxId = "123/456/78901";
        for (int i = 0; i < 40; ++i)
            data.lines.add(new InvoiceData.Line("Position " + i, BigDecimal.ONE, "C62", BigDecimal.TEN,
                    new BigDecimal("19")));
        for (Locale language : List.of(Locale.GERMAN, Locale.ENGLISH)) {
            InvoiceRenderer.Generated g = InvoiceRenderer.generate(page, l, data, language,
                    PdfStandardProfile.PDFA_3U, List.of());
            Assertions.assertEquals(List.of(), g.render().problems());
            Assertions.assertEquals(2, g.render().pageCount());
            Assertions.assertTrue(g.isValid(), () -> String.valueOf(g.validation()));
            // The service period is on one line.
            if (language == Locale.GERMAN) {
                String text = TemplateEngineTest.pageText(g.pdf(), 2);
                Assertions.assertTrue(text.contains("01.09.2024 \u2013 30.09.2024"), text);
                Assertions.assertEquals(1, TemplateEngineTest.count(text, "Leistungszeitraum"), text);
            }
        }
    }

    @Test
    void test_tableStyle() throws Exception {
        // The defaults are not written, so a layout without a style is not changed.
        Layout l = Layout.din5008(Layout.Form.B);
        String json = new String(l.toJson(), StandardCharsets.UTF_8);
        for (String key : List.of("lines\" :", "backgrounds", "overhang"))
            Assertions.assertFalse(json.contains("\"" + key), key);

        l.tableStyle.headerLine = 0;
        l.tableStyle.rowLine = 0.25f;
        l.tableStyle.endLine = 1.4f;
        l.tableStyle.totalsLine = 2;
        l.tableStyle.headerBackground = new Color(0x0a0b0c);
        l.tableStyle.rowBackground = new Color(0xf5f5f5);
        l.tableStyle.alternate = true;
        l.tableStyle.overhang = 3.5;
        TableStyle s = Layout.fromJson(l.toJson()).tableStyle;
        Assertions.assertEquals(0, s.headerLine);
        Assertions.assertEquals(0.25f, s.rowLine);
        Assertions.assertEquals(1.4f, s.endLine);
        Assertions.assertEquals(2, s.totalsLine);
        Assertions.assertEquals(new Color(0x0a0b0c), s.headerBackground);
        Assertions.assertEquals(new Color(0xf5f5f5), s.rowBackground);
        Assertions.assertTrue(s.alternate);
        Assertions.assertEquals(3.5, s.overhang);

        l.tableStyle.columnScale = 0.8;
        Assertions.assertEquals(0.8, Layout.fromJson(l.toJson()).tableStyle.columnScale);
        Assertions.assertEquals(1, s.columnScale);

        for (String table : List.of("\"columnScale\": 0.4", "\"columnScale\": 2.1", "\"lines\": {\"end\": -1}", "\"lines\": {\"rows\": 5}",
                "\"lines\": {\"header\": \"thick\"}", "\"backgrounds\": {\"rows\": \"grey\"}",
                "\"backgrounds\": {\"header\": \"#fff\"}", "\"overhang\": 21")) {
            byte[] bytes = ("{\"format\": \"pdfixit-layout\", \"table\": {" + table + "}}").getBytes(StandardCharsets.UTF_8);
            Assertions.assertThrows(Layout.LayoutException.class, () -> Layout.fromJson(bytes), table);
        }
    }

    @Test
    void test_mmToPoints() {
        Assertions.assertEquals(72, Rect.toPoints(25.4), 1e-9);
        Assertions.assertEquals(25.4, Rect.toMm(72), 1e-9);
        var r = new Rect(25.4, 0, 50.8, 25.4).toPoints();
        Assertions.assertEquals(72, r.getX(), 1e-9);
        Assertions.assertEquals(144, r.getWidth(), 1e-9);
        // PDF coordinates: origin at the bottom left.
        PDRectangle pdf = new Rect(25.4, 25.4, 25.4, 25.4).toPdf(PDRectangle.A4);
        Assertions.assertEquals(72, pdf.getLowerLeftX(), 1e-3);
        Assertions.assertEquals(PDRectangle.A4.getHeight() - 144, pdf.getLowerLeftY(), 1e-3);
        Assertions.assertEquals(72, pdf.getHeight(), 1e-3);
        // A shifted crop box.
        PDRectangle box = new PDRectangle(10, 20, 100, 200);
        PDRectangle shifted = new Rect(0, 0, 25.4, 25.4).toPdf(box);
        Assertions.assertEquals(10, shifted.getLowerLeftX(), 1e-3);
        Assertions.assertEquals(220 - 72, shifted.getLowerLeftY(), 1e-3);
    }

    @Test
    void test_guides() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        Assertions.assertFalse(new String(l.toJson(), StandardCharsets.UTF_8).contains("guides"));
        l.guides.add(new Guide(false, true, 25));
        l.guides.add(new Guide(false, false, 98.5));
        l.guides.add(new Guide(true, false, 20));
        Assertions.assertEquals(l.guides, Layout.fromJson(l.toJson()).guides);

        for (String guides : List.of("{}", "[{\"page\": 1}]", "[{\"x\": \"left\"}]", "[{\"page\": 3, \"x\": 1}]")) {
            byte[] json = ("{\"format\": \"pdfixit-layout\", \"guides\": " + guides + "}").getBytes(StandardCharsets.UTF_8);
            Assertions.assertThrows(Layout.LayoutException.class, () -> Layout.fromJson(json), guides);
        }
    }

    /**
     * A layout with every kind of element and option.
     */
    static Layout full(byte[] continuationPdf) throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        l.pageCount = 2;
        l.pageWidth = 210.0;
        l.pageHeight = 297.0;
        l.continuation = Layout.Continuation.PDF;
        l.continuationPdf = continuationPdf;
        l.fontName = "Tinos";
        l.fontSize = 9.5f;
        fixed(l, "issueDate", false).label = new Label(false);
        Element number = fixed(l, "number", false);
        number.label = new Label();
        number.label.text = "Rechnung Nr.";
        number.label.rect = new Rect(100, 50, 25, 5);
        number.bold = true;
        number.size = 11f;
        fixed(l, "buyer.address", false).label = new Label(true);
        Element iban = l.parts.get(Layout.DEFAULT_PARTS.indexOf("seller.iban"));
        iban.label = new Label();
        iban.label.text = "IBAN";
        iban.label.position = Label.Position.ABOVE;
        iban.label.dx = 3.25;
        l.parts.get(0).label = new Label();
        l.parts.get(0).label.text = "Hinweis";
        Element closing = new Element();
        closing.type = Element.Type.TEXT;
        closing.text.put("de", "Mit freundlichen Grüßen");
        closing.text.put("en", "Kind regards");
        l.parts.add(closing);
        Element signature = new Element();
        signature.type = Element.Type.IMAGE;
        signature.image = "signature";
        signature.width = 40.0;
        signature.align = Element.Align.CENTER;
        l.parts.add(signature);
        Element stamp = new Element();
        stamp.type = Element.Type.TEXT;
        stamp.text.put("", "Vielen Dank");
        stamp.next = true;
        stamp.rect = new Rect(25, 270, 60, 5);
        stamp.group = 2;
        l.fields.add(stamp);
        l.putImage("signature", new LayoutImage(LayoutImage.PNG, new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3}));
        l.columns.clear();
        l.columns.addAll(List.of(Layout.Column.POS, Layout.Column.NAME, Layout.Column.UNIT, Layout.Column.VAT_PERCENT,
                Layout.Column.TOTAL));
        l.tableHeader = false;
        l.alignValues = false;
        return l;
    }

    @Test
    void test_alignValuesAndGroups() throws Exception {
        // The defaults are not written.
        Layout l = Layout.din5008(Layout.Form.B);
        String text = new String(l.toJson(), StandardCharsets.UTF_8);
        Assertions.assertFalse(text.contains("alignValues"), text);
        Assertions.assertFalse(text.contains("group"), text);
        Assertions.assertTrue(Layout.fromJson(l.toJson()).alignValues);
        for (String group : new String[]{"0", "-1", "1.5", "\"a\""}) {
            String json = "{\"format\":\"pdfixit-layout\",\"fields\":[{\"id\":\"number\",\"page\":1,"
                    + "\"rect\":[10,10,50,5],\"group\":" + group + "}]}";
            Assertions.assertThrows(Layout.LayoutException.class,
                    () -> Layout.fromJson(json.getBytes(StandardCharsets.UTF_8)), group);
        }
    }

    @Test
    void test_spaceBefore() throws Exception {
        // The default is not written, 0 is.
        Layout l = Layout.din5008(Layout.Form.B);
        Assertions.assertFalse(new String(l.toJson(), StandardCharsets.UTF_8).contains("spaceBefore"));
        l.parts.get(0).spaceBefore = 0.0;
        l.parts.get(1).spaceBefore = 12.5;
        Layout read = Layout.fromJson(l.toJson());
        Assertions.assertEquals(0.0, read.parts.get(0).spaceBefore);
        Assertions.assertEquals(12.5, read.parts.get(1).spaceBefore);
        Assertions.assertNull(read.parts.get(2).spaceBefore);
    }

    @Test
    void test_textTemplates() throws Exception {
        Layout l = new Layout();
        Element text = new Element();
        text.type = Element.Type.TEXT;
        text.text.put("", "{number}");
        l.parts.add(text);
        Element field = Element.field("number");
        field.label = new Label();
        field.label.text = "Nr.";
        l.parts.add(field);
        // Off by default, so a text of an older layout stays as it is.
        Assertions.assertFalse(new String(l.toJson(), StandardCharsets.UTF_8).contains("template"));
        Assertions.assertFalse(Layout.fromJson(l.toJson()).parts.get(0).template);
        text.template = true;
        field.label.template = true;
        Layout read = Layout.fromJson(l.toJson());
        Assertions.assertTrue(read.parts.get(0).template);
        Assertions.assertTrue(read.parts.get(1).label.template);
        Assertions.assertEquals("Nr.", read.parts.get(1).label.text);
    }

    @Test
    void test_paymentCode() throws Exception {
        Layout l = new Layout();
        Assertions.assertFalse(l.has(LayoutField.PAYMENT_CODE));
        Element code = Element.field("paymentCode");
        l.parts.add(code);
        Assertions.assertTrue(l.has(LayoutField.PAYMENT_CODE));
        Assertions.assertTrue(code.isCode());
        // Never with a label.
        code.label = new Label(true);
        Assertions.assertFalse(code.isLabelShown());
        code.label = null;
        Assertions.assertNull(Layout.fromJson(l.toJson()).parts.get(0).width);
        code.width = 42.5;
        Assertions.assertEquals(42.5, Layout.fromJson(l.toJson()).parts.get(0).width);
    }

    @Test
    void test_foldMarks() throws Exception {
        // Off by default and not written then.
        Layout l = Layout.din5008(Layout.Form.A);
        Assertions.assertNull(l.foldMarks);
        Assertions.assertFalse(new String(l.toJson(), StandardCharsets.UTF_8).contains("foldMarks"));
        Assertions.assertNull(Layout.fromJson(l.toJson()).foldMarks);
        l.foldMarks = Layout.Form.A;
        l.foldMarkLength = 6.5;
        Layout read = Layout.fromJson(l.toJson());
        Assertions.assertEquals(Layout.Form.A, read.foldMarks);
        Assertions.assertEquals(6.5, read.foldMarkLength);
    }

    @Test
    void test_imageOptions() throws Exception {
        Layout l = new Layout();
        Element image = new Element();
        image.type = Element.Type.IMAGE;
        image.image = "logo";
        l.parts.add(image);
        // The defaults are not written.
        String text = new String(l.toJson(), StandardCharsets.UTF_8);
        for (String key : List.of("crop", "rotation", "opacity", "dpi"))
            Assertions.assertFalse(text.contains(key), text);
        Element read = Layout.fromJson(l.toJson()).parts.get(0);
        Assertions.assertNull(read.crop);
        Assertions.assertEquals(0, read.rotation);
        Assertions.assertEquals(100, read.opacity);
        Assertions.assertNull(read.dpi);

        image.crop = new Crop(10, 0, 33.33, 5.5);
        image.rotation = -12.5;
        image.opacity = 40;
        image.dpi = 300;
        read = Layout.fromJson(l.toJson()).parts.get(0);
        Assertions.assertEquals(image.crop, read.crop);
        Assertions.assertEquals(-12.5, read.rotation);
        Assertions.assertEquals(40, read.opacity);
        Assertions.assertEquals(300, read.dpi);

        // The editor works with -180 to 180 degrees.
        String json = "{\"format\": \"pdfixit-layout\", \"body\": {\"parts\": "
                + "[{\"type\": \"image\", \"image\": \"x\", \"rotation\": 270}]}}";
        Assertions.assertEquals(-90,
                Layout.fromJson(json.getBytes(StandardCharsets.UTF_8)).parts.get(0).rotation);
    }

    @Test
    void test_roundTrip() throws Exception {
        byte[] page = TemplateFile.firstPage(TestTemplates.continuationPdf());
        Layout l = full(page);
        byte[] json = l.toJson();
        String text = new String(json, StandardCharsets.UTF_8);
        Assertions.assertTrue(text.contains("\"continuationPdf\" : \"JVBER"), text);
        Assertions.assertTrue(text.contains("\"format\" : \"pdfixit-layout\""), text);
        // Whole numbers without decimals.
        Assertions.assertTrue(text.contains("[ 25, 45, 80, 5 ]"), text);
        // A field without options is written as its id.
        Assertions.assertTrue(text.contains("\"lines\""), text);

        Layout read = Layout.fromJson(json);
        Assertions.assertArrayEquals(json, read.toJson());
        Assertions.assertArrayEquals(page, read.continuationPdf);
        Assertions.assertEquals(Layout.Continuation.PDF, read.continuation);
        Assertions.assertFalse(read.alignValues);
        Assertions.assertEquals(2, read.fields.get(read.fields.size() - 1).group);
        Assertions.assertEquals("Tinos", read.fontName);
        Assertions.assertEquals(9.5f, read.fontSize);
        Assertions.assertEquals(2, read.pageCount);
        Assertions.assertFalse(fixed(read, "issueDate", false).isLabelShown());
        Assertions.assertTrue(fixed(read, "buyer.address", false).isLabelShown());
        Label moved = fixed(read, "number", false).label;
        Assertions.assertEquals("Rechnung Nr.", moved.text);
        Assertions.assertEquals(new Rect(100, 50, 25, 5), moved.rect);
        Element iban = read.parts.get(Layout.DEFAULT_PARTS.indexOf("seller.iban"));
        Assertions.assertEquals(Label.Position.ABOVE, iban.label.position);
        Assertions.assertEquals(3.25, iban.label.dx);
        Assertions.assertEquals("Hinweis", read.parts.get(0).label.text);
        Element closing = read.parts.get(read.parts.size() - 2);
        Assertions.assertEquals(Element.Type.TEXT, closing.type);
        Assertions.assertEquals("Mit freundlichen Grüßen", closing.text("de"));
        Assertions.assertEquals("Kind regards", closing.text("en"));
        // Unknown language: the first one.
        Assertions.assertEquals("Mit freundlichen Grüßen", closing.text("fr"));
        Element signature = read.parts.get(read.parts.size() - 1);
        Assertions.assertEquals(Element.Type.IMAGE, signature.type);
        Assertions.assertEquals(40.0, signature.width);
        Assertions.assertArrayEquals(l.images.get("signature").data(), read.images.get("signature").data());
        Element stamp = read.fields.get(read.fields.size() - 1);
        Assertions.assertTrue(stamp.next);
        Assertions.assertEquals("Vielen Dank", stamp.text("en"));
        Assertions.assertFalse(read.tableHeader);
        Assertions.assertEquals(l.columns, read.columns);
    }

    /**
     * A layout file written by hand, with all the short forms.
     */
    @Test
    void test_readsSketch() throws Exception {
        String json = """
                {
                  "format": "pdfixit-layout",
                  "version": 1,
                  "pageCount": 1,
                  "pageSize": [210, 297],
                  "continuation": "page1",
                  "font": { "name": "Arimo", "size": 10 },
                  "fields": [
                    { "id": "seller.address", "page": 1, "rect": [20, 45, 85, 5], "singleLine": true, "size": 7, "label": false },
                    { "id": "buyer.address",  "page": 1, "rect": [20, 50, 85, 40] },
                    { "id": "number",         "page": 1, "rect": [140, 90, 50, 5], "align": "right", "label": { "text": "Rechnung Nr.", "rect": [120, 90, 20, 5] } },
                    { "id": "issueDate",      "page": 1, "rect": [140, 96, 50, 5], "align": "right" },
                    { "id": "number",         "page": "next", "rect": [140, 20, 50, 5], "align": "right" },
                    { "id": "page",           "page": "next", "rect": [140, 26, 50, 5], "align": "right" }
                  ],
                  "body": {
                    "regions": [
                      { "page": 1,      "rect": [20, 110, 170, 150] },
                      { "page": "next", "rect": [20, 40, 170, 220] }
                    ],
                    "parts": ["note", "lines", "totals", "vatExemptionReason", "paymentTerms",
                              "seller.accountHolder",
                              { "id": "seller.iban", "label": { "text": "IBAN", "position": "left", "dx": 0 } },
                              "seller.bic",
                              { "type": "text", "text": { "de": "Mit freundlichen Grüßen", "en": "Kind regards" } },
                              { "type": "image", "image": "signature", "width": 40 }]
                  },
                  "images": { "signature": { "format": "png", "data": "%s" } },
                  "table": { "columns": ["pos", "name", "quantity", "price", "total"], "header": true }
                }
                """.formatted(Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}));
        Layout l = Layout.fromJson(json.getBytes(StandardCharsets.UTF_8));
        Assertions.assertEquals(Layout.Continuation.PAGE1, l.continuation);
        Assertions.assertEquals(6, l.fields.size());
        Assertions.assertEquals(10, l.parts.size());
        Assertions.assertEquals(new Rect(20, 110, 170, 150), l.region(false).rect());
        Assertions.assertEquals(new Rect(20, 40, 170, 220), l.region(true).rect());
        Assertions.assertEquals(7f, l.fields.get(0).size);
        Assertions.assertFalse(l.fields.get(0).isLabelShown());
        Assertions.assertEquals(new Rect(120, 90, 20, 5), l.fields.get(2).label.rect);
        Assertions.assertTrue(l.fields.get(4).next);
        Assertions.assertEquals(Label.Position.LEFT, l.parts.get(6).label.position);
        Assertions.assertArrayEquals(new byte[]{1, 2, 3}, l.images.get("signature").data());
    }

    private static void assertInvalid(String json) {
        Assertions.assertThrows(Layout.LayoutException.class,
                () -> Layout.fromJson(json.getBytes(StandardCharsets.UTF_8)), json);
    }

    @Test
    void test_invalid() {
        assertInvalid("not json");
        assertInvalid("{}");
        assertInvalid("{\"format\": \"other\"}");
        assertInvalid("[1, 2]");
        String head = "{\"format\": \"pdfixit-layout\", ";
        assertInvalid(head + "\"continuation\": \"page3\"}");
        assertInvalid(head + "\"paper\": \"b5\"}");
        for (String position : List.of("10", "[1]", "[1, 2, 3]", "[1, \"2\"]", "[0, 501]", "[-501, 0]"))
            assertInvalid(head + "\"paper\": \"a4\", \"paperPosition\": " + position + "}");
        assertInvalid(head + "\"nextPaper\": \"b5\"}");
        assertInvalid(head + "\"nextPaper\": \"a4\", \"nextPaperPosition\": [1]}");
        assertInvalid(head + "\"paper\": [210, 297]}");
        assertInvalid(head + "\"fields\": [{\"id\": \"number\", \"rect\": [1, 2, 3]}]}");
        assertInvalid(head + "\"fields\": [{\"id\": \"number\", \"rect\": [1, 2, -3, 4]}]}");
        assertInvalid(head + "\"fields\": [{\"id\": \"number\", \"rect\": [1, 2, \"3\", 4]}]}");
        assertInvalid(head + "\"fields\": [{\"id\": \"number\"}]}");
        assertInvalid(head + "\"fields\": [{\"id\": \"number\", \"page\": 2, \"rect\": [1, 2, 3, 4]}]}");
        assertInvalid(head + "\"fields\": [{\"id\": \"number\", \"align\": \"middle\", \"rect\": [1, 2, 3, 4]}]}");
        assertInvalid(head + "\"fields\": [{\"type\": \"circle\", \"rect\": [1, 2, 3, 4]}]}");
        assertInvalid(head + "\"body\": {\"parts\": [{\"id\": \"note\", \"rect\": [1, 2, 3, 4]}]}}");
        assertInvalid(head + "\"body\": {\"parts\": [{\"type\": \"text\"}]}}");
        for (String space : List.of("-1", "101", "\"3\"", "null"))
            assertInvalid(head + "\"body\": {\"parts\": [{\"id\": \"note\", \"spaceBefore\": " + space + "}]}}");
        for (String option : List.of("\"crop\": [1, 2, 3]", "\"crop\": [1, 2, 3, \"4\"]", "\"crop\": [-1, 0, 0, 0]",
                "\"crop\": [50, 0, 50, 0]", "\"crop\": [0, 100, 0, 0]", "\"rotation\": \"90\"", "\"rotation\": 361",
                "\"opacity\": 0", "\"opacity\": 0.5", "\"opacity\": 101", "\"opacity\": \"50\"",
                "\"dpi\": 49", "\"dpi\": 1201", "\"dpi\": 150.5", "\"dpi\": \"300\"", "\"dpi\": null"))
            assertInvalid(head + "\"body\": {\"parts\": [{\"type\": \"image\", \"image\": \"x\", " + option + "}]}}");
        for (String width : List.of("14", "101", "\"30\""))
            assertInvalid(head + "\"body\": {\"parts\": [{\"id\": \"paymentCode\", \"width\": " + width + "}]}}");
        for (String marks : List.of("true", "{}", "{\"form\": \"C\"}", "{\"form\": \"A\", \"length\": 0}",
                "{\"form\": \"A\", \"length\": 21}", "{\"form\": \"A\", \"length\": \"8\"}"))
            assertInvalid(head + "\"foldMarks\": " + marks + "}");
        assertInvalid(head + "\"table\": {\"columns\": [\"color\"]}}");
        assertInvalid(head + "\"images\": {\"x\": {\"format\": \"gif\", \"data\": \"AQID\"}}}");
        assertInvalid(head + "\"images\": {\"x\": {\"format\": \"png\", \"data\": \"!!!\"}}}");
        assertInvalid(head + "\"images\": {\"x\": {\"format\": \"png\", \"data\": \""
                + Base64.getEncoder().encodeToString(new byte[Layout.MAX_IMAGE_BYTES + 1]) + "\"}}}");
        Layout.LayoutException newer = Assertions.assertThrows(Layout.LayoutException.class,
                () -> Layout.fromJson((head + "\"version\": 2}").getBytes(StandardCharsets.UTF_8)));
        Assertions.assertTrue(newer.getMessage().contains("newer"), newer.getMessage());
    }

    @Test
    void test_minimalAndMarker() throws Exception {
        byte[] json = "{\"format\": \"pdfixit-layout\"}".getBytes(StandardCharsets.UTF_8);
        Assertions.assertTrue(Layout.isLayout(json));
        Assertions.assertFalse(Layout.isLayout("{\"a\": 1}".getBytes(StandardCharsets.UTF_8)));
        Assertions.assertFalse(Layout.isLayout("no json".getBytes(StandardCharsets.UTF_8)));
        Layout l = Layout.fromJson(json);
        Assertions.assertTrue(l.fields.isEmpty());
        Assertions.assertTrue(l.parts.isEmpty());
        Assertions.assertTrue(l.regions.isEmpty());
        Assertions.assertEquals("Arimo", l.fontName);
        Assertions.assertTrue(l.tableHeader);
    }

    @Test
    void test_putImageLimits() {
        Layout l = new Layout();
        Assertions.assertThrows(Layout.LayoutException.class,
                () -> l.putImage("big", new LayoutImage(LayoutImage.JPEG, new byte[Layout.MAX_IMAGE_BYTES + 1])));
        Assertions.assertThrows(Layout.LayoutException.class,
                () -> l.putImage("gif", new LayoutImage("gif", new byte[10])));
        Assertions.assertDoesNotThrow(() -> l.putImage("ok", new LayoutImage(LayoutImage.JPEG, new byte[Layout.MAX_IMAGE_BYTES])));
    }

    @Test
    void test_labelDefaults() {
        Assertions.assertTrue(Element.field("number").isLabelShown());
        Assertions.assertTrue(Element.field("lines").isLabelShown());
        Assertions.assertFalse(Element.field("seller.address").isLabelShown());
        Assertions.assertFalse(Element.field("page").isLabelShown());
        Element deleted = Element.field("number");
        deleted.label = new Label(false);
        Assertions.assertFalse(deleted.isLabelShown());
        Element text = new Element();
        text.type = Element.Type.TEXT;
        Assertions.assertFalse(text.isLabelShown());
        Assertions.assertEquals("", text.text("de"));
        Assertions.assertNull(Element.field("bankName").field());
    }

    @Test
    void test_fieldIds() {
        Assertions.assertEquals(LayoutField.SELLER_IBAN, LayoutField.of("seller.iban"));
        Assertions.assertNull(LayoutField.of("seller.bankName"));
        Assertions.assertEquals(LayoutField.Placement.FLOWING_ONLY, LayoutField.LINES.placement);
        Assertions.assertEquals(LayoutField.Placement.FIXED_ONLY, LayoutField.PAGE.placement);
        for (String id : Layout.DEFAULT_PARTS)
            Assertions.assertNotNull(LayoutField.of(id), id);
    }
}
