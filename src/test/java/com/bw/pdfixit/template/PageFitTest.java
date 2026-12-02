package com.bw.pdfixit.template;

import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Guide;
import com.bw.pdfixit.template.model.Label;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.PageFormat;
import com.bw.pdfixit.template.model.PageSize;
import com.bw.pdfixit.template.model.Position;
import com.bw.pdfixit.template.model.Rect;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Letterheads on paper of another size, and their layouts.
 */
class PageFitTest {

    private static final Locale DE = Locale.GERMAN;

    @TempDir
    Path tmp;

    private static List<PageSize> allSizes() {
        List<PageSize> sizes = new ArrayList<>();
        for (PageFormat format : PageFormat.values())
            for (boolean landscape : new boolean[]{false, true})
                sizes.add(new PageSize(format, landscape));
        return sizes;
    }

    private static byte[] apply(byte[] pdf, PageSize paper, Position position) throws Exception {
        Layout l = new Layout();
        l.paper = paper;
        l.paperPosition = position;
        l.nextPaper = paper;
        l.nextPaperPosition = position;
        return PageFit.apply(pdf, l, false);
    }

    private static COSArray numbers(double... values) {
        COSArray a = new COSArray();
        for (double v : values)
            a.add(new COSFloat((float) v));
        return a;
    }

    /**
     * A page with a pattern of blue squares, a gradient from red to green, and something black beyond the visible
     * part. The visible part doesn't start at 0, 0.
     */
    private static byte[] patterns(int rotation) throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(0, 0, 500, 700));
            page.setCropBox(new PDRectangle(40, 60, 400, 550));
            page.setRotation(rotation);
            doc.addPage(page);

            COSStream tile = doc.getDocument().createCOSStream();
            tile.setItem(COSName.TYPE, COSName.PATTERN);
            tile.setItem(COSName.PATTERN_TYPE, COSInteger.ONE);
            tile.setItem(COSName.PAINT_TYPE, COSInteger.ONE);
            tile.setItem(COSName.TILING_TYPE, COSInteger.ONE);
            tile.setItem(COSName.BBOX, numbers(0, 0, 60, 60));
            tile.setItem(COSName.X_STEP, COSInteger.get(60));
            tile.setItem(COSName.Y_STEP, COSInteger.get(60));
            tile.setItem(COSName.RESOURCES, new COSDictionary());
            tile.setItem(COSName.MATRIX, numbers(1, 0, 0, 1, 13, 7));
            try (OutputStream os = tile.createOutputStream()) {
                os.write("0 0 1 rg 0 0 30 30 re f".getBytes(StandardCharsets.US_ASCII));
            }
            COSDictionary function = new COSDictionary();
            function.setItem(COSName.FUNCTION_TYPE, COSInteger.TWO);
            function.setItem(COSName.DOMAIN, numbers(0, 1));
            function.setItem(COSName.C0, numbers(1, 0, 0));
            function.setItem(COSName.C1, numbers(0, 1, 0));
            function.setItem(COSName.N, COSInteger.ONE);
            COSDictionary shading = new COSDictionary();
            shading.setItem(COSName.SHADING_TYPE, COSInteger.TWO);
            shading.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
            shading.setItem(COSName.COORDS, numbers(100, 0, 400, 0));
            shading.setItem(COSName.FUNCTION, function);
            COSDictionary gradient = new COSDictionary();
            gradient.setItem(COSName.PATTERN_TYPE, COSInteger.TWO);
            gradient.setItem(COSName.SHADING, shading);

            COSDictionary patterns = new COSDictionary();
            patterns.setItem(COSName.getPDFName("P1"), tile);
            patterns.setItem(COSName.getPDFName("P2"), gradient);
            PDResources resources = new PDResources();
            resources.getCOSObject().setItem(COSName.PATTERN, patterns);
            page.setResources(resources);
            PDStream content = new PDStream(doc);
            try (OutputStream os = content.createOutputStream()) {
                os.write(("/Pattern cs /P1 scn 100 350 300 200 re f /P2 scn 100 100 300 150 re f "
                        + "0 g 0 0 500 50 re f 450 0 50 700 re f").getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(content);
            ByteArrayOutputStream os = new ByteArrayOutputStream();
            doc.save(os);
            return os.toByteArray();
        }
    }

    private static BufferedImage image(byte[] pdf, int page, double dpi) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFRenderer(doc).renderImageWithDPI(page, (float) dpi);
        }
    }

    /**
     * The page on the paper looks like the original one, scaled and centered, or in its original size at a position.
     * Around it the paper is white, and what is beyond the paper is cut off.
     */
    private static void assertLooks(byte[] original, byte[] fitted, int page, PageSize paper, Position position,
                                    String what) throws Exception {
        double[] size;
        try (PDDocument doc = Loader.loadPDF(original)) {
            size = TemplateCheck.sizeMm(doc.getPage(page));
        }
        try (PDDocument doc = Loader.loadPDF(fitted)) {
            double[] now = TemplateCheck.sizeMm(doc.getPage(page));
            Assertions.assertEquals(paper.width(), now[0], 0.01, what);
            Assertions.assertEquals(paper.height(), now[1], 0.01, what);
            Assertions.assertEquals(doc.getPage(page).getMediaBox().toString(),
                    doc.getPage(page).getCropBox().toString(), what);
        }
        PageFit.Fit fit = PageFit.of(size[0], size[1], paper, position);
        // 4 pixels per mm of the paper.
        BufferedImage expected = new BufferedImage((int) Math.round(paper.width() * 4),
                (int) Math.round(paper.height() * 4), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = expected.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, expected.getWidth(), expected.getHeight());
        g.drawImage(image(original, page, 101.6 * fit.scale()), (int) Math.round(fit.x() * 4),
                (int) Math.round(fit.y() * 4), null);
        g.dispose();
        BufferedImage actual = image(fitted, page, 101.6);
        // Compared to content at a wrong place: pages with little or light content give smaller differences.
        double wrong = difference(expected, shifted(expected));
        Assertions.assertTrue(wrong > 25, what + ": the page has not enough content to compare: " + wrong);
        Assertions.assertTrue(difference(expected, actual) < wrong * 0.3,
                what + ": " + difference(expected, actual) + ", 3 mm away: " + wrong);
    }

    /**
     * 3 mm to the right.
     */
    private static BufferedImage shifted(BufferedImage img) {
        BufferedImage result = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = result.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.drawImage(img, 12, 0, null);
        g.dispose();
        return result;
    }

    /**
     * The biggest difference of the average brightness (0 to 255) of a color in squares of 2 mm. Single pixels can't
     * be compared: the edges of small letters depend on where they are.
     */
    private static double difference(BufferedImage a, BufferedImage b) {
        final int size = 8;
        double biggest = 0;
        for (int y = 0; y + size < Math.min(a.getHeight(), b.getHeight()); y += size)
            for (int x = 0; x + size < Math.min(a.getWidth(), b.getWidth()); x += size)
                for (int shift : new int[]{0, 8, 16}) {
                    int sum = 0;
                    for (int dy = 0; dy < size; ++dy)
                        for (int dx = 0; dx < size; ++dx)
                            sum += (a.getRGB(x + dx, y + dy) >> shift & 0xff) - (b.getRGB(x + dx, y + dy) >> shift & 0xff);
                    biggest = Math.max(biggest, Math.abs(sum) / (double) (size * size));
                }
        return biggest;
    }

    @Test
    void test_patternsAndRotation() throws Exception {
        for (int rotation : new int[]{0, 90, 180, 270}) {
            byte[] original = patterns(rotation);
            for (PageSize paper : List.of(PageSize.A4, new PageSize(PageFormat.A5, true),
                    new PageSize(PageFormat.A3, false)))
                assertLooks(original, apply(original, paper, null), 0, paper, null, paper + ", rotation " + rotation);
        }
    }

    /**
     * In the original size. The position is the one on the displayed page, also if the page is rotated.
     */
    @Test
    void test_placed() throws Exception {
        for (int rotation : new int[]{0, 90, 180, 270}) {
            byte[] original = patterns(rotation);
            for (PageSize paper : List.of(PageSize.A4, new PageSize(PageFormat.A3, true)))
                for (Position position : List.of(new Position(0, 0), new Position(12, 35), new Position(-20, 10),
                        new Position(paper.width() - 100, paper.height() - 90)))
                    assertLooks(original, apply(original, paper, position), 0, paper, position,
                            paper + ", rotation " + rotation + ", " + position);
        }
        byte[] letterhead = TestTemplates.letterhead(true);
        // On paper of the same size it can be moved, too.
        for (Position position : List.of(new Position(5, 12), new Position(-8, 0)))
            assertLooks(letterhead, apply(letterhead, PageSize.A4, position), 0, PageSize.A4, position, "moved");
    }

    @Test
    void test_cutOff() throws Exception {
        byte[] template = TestTemplates.letterhead(false);
        Layout l = Layout.din5008(Layout.Form.B);
        l.paperPosition = new Position(-50, -50);
        // Not used without a paper, and not written.
        Assertions.assertEquals(List.of(), TemplateCheck.check(template, l));
        Assertions.assertEquals(new PageFit.Fit(1, 0, 0), PageFit.of(210, 297, null, l.paperPosition));
        Assertions.assertNull(Layout.fromJson(l.toJson()).paperPosition);

        l.paper = new PageSize(PageFormat.A3, false);
        l.paperPosition = new Position(87, 123);
        Layout read = Layout.fromJson(l.toJson());
        Assertions.assertEquals(l.paperPosition, read.paperPosition);
        Assertions.assertFalse(isCutOff(template, l));
        l.paperPosition = new Position(88, 0);
        Assertions.assertTrue(isCutOff(template, l));
        l.paperPosition = new Position(0, -1);
        Assertions.assertTrue(isCutOff(template, l));
        // Scaled it always fits.
        l.paper = new PageSize(PageFormat.A5, true);
        Assertions.assertTrue(isCutOff(template, l));
        l.paperPosition = null;
        Assertions.assertFalse(isCutOff(template, l));
    }

    private static boolean isCutOff(byte[] template, Layout l) {
        return TemplateCheck.check(template, l).stream().anyMatch(p -> p.severity() == Problem.Severity.WARNING
                && p.message().contains("outside of the paper"));
    }

    /**
     * A layout that moves with its letterhead, on bigger paper: the sizes don't change, and the invoice is valid.
     */
    @Test
    void test_invoiceOnPlacedLetterhead() throws Exception {
        byte[] template = TestTemplates.letterhead(true);
        PageSize a3 = new PageSize(PageFormat.A3, false);
        Position position = new Position(40, 60);
        Layout l = Layout.din5008(Layout.Form.B);
        Rect number = OverlayTest.fixed(l, "number", false).rect;
        new PaperSetup(l, template, false).setPaper(a3, position, true);
        Assertions.assertEquals(new Rect(number.x() + 40, number.y() + 60, number.width(), number.height()),
                OverlayTest.fixed(l, "number", false).rect);
        Assertions.assertEquals(10, l.fontSize);
        Assertions.assertEquals(1, l.tableStyle.columnScale);
        Assertions.assertEquals(7f, OverlayTest.fixed(l, "seller.address", false).size);
        Assertions.assertFalse(TemplateCheck.hasErrors(TemplateCheck.check(template, l)));
        for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
            InvoiceRenderer.Generated g = InvoiceRenderer.generate(template, l, InvoiceRendererTest.sample(), DE, level,
                    List.of());
            Assertions.assertEquals(List.of(), g.render().problems(), level.toString());
            Assertions.assertTrue(g.isValid(), () -> level + ": " + g.validation().messages());
        }
    }

    @Test
    void test_letterhead() throws Exception {
        byte[] original = TestTemplates.letterhead(true);
        for (PageSize paper : allSizes()) {
            byte[] fitted = apply(original, paper, null);
            for (int page = 0; page < 2; ++page)
                assertLooks(original, fitted, page, paper, null, paper + ", page " + page);
        }
        // Nothing to do.
        Assertions.assertSame(original, apply(original, null, null));
        Assertions.assertEquals(new PageFit.Fit(1, 0, 0), PageFit.of(210, 297, PageSize.A4, null));
        Assertions.assertEquals(new PageFit.Fit(1, 0, 0), PageFit.of(123, 45, null, null));
        // 595 x 842 points are almost A4: the paper is exactly A4.
        double[] almost = {Rect.toMm(595), Rect.toMm(842)};
        Assertions.assertEquals(1, PageFit.of(almost[0], almost[1], PageSize.A4, null).scale(), 0.001);
        Assertions.assertNotEquals(new PageFit.Fit(1, 0, 0), PageFit.of(almost[0], almost[1], PageSize.A4, null));
    }

    /**
     * Links stay on their text.
     */
    @Test
    void test_links() throws Exception {
        byte[] original = TestTemplates.letterhead(false);
        PageSize a5 = new PageSize(PageFormat.A5, false);
        PageFit.Fit fit = PageFit.of(210, 297, a5, null);
        try (PDDocument before = Loader.loadPDF(original);
             PDDocument after = Loader.loadPDF(apply(original, a5, null))) {
            List<PDAnnotation> links = before.getPage(0).getAnnotations();
            Assertions.assertFalse(links.isEmpty());
            for (int i = 0; i < links.size(); ++i) {
                PDRectangle a = links.get(i).getRectangle();
                PDRectangle b = after.getPage(0).getAnnotations().get(i).getRectangle();
                Assertions.assertEquals(a.getWidth() * fit.scale(), b.getWidth(), 0.05);
                Assertions.assertEquals(Rect.toMm(a.getLowerLeftX()) * fit.scale() + fit.x(),
                        Rect.toMm(b.getLowerLeftX()), 0.05);
                Assertions.assertEquals(Rect.toMm(a.getLowerLeftY()) * fit.scale() + fit.y(),
                        Rect.toMm(b.getLowerLeftY()), 0.05);
            }
        }
    }

    private static InvoiceData sample(int items) {
        InvoiceData d = SampleInvoice.create(items);
        d.vatExemptionReason = null;
        d.seller.vatId = "DE123456789";
        d.buyer.vatId = "DE987654321";
        return d;
    }

    /**
     * A layout on other paper, scaled with its letterhead: the check and the engine use the new page, all pages have
     * its size, and the invoice is valid in every level and with every source of the following pages.
     */
    @Test
    void test_invoiceOnOtherPaper() throws Exception {
        byte[] template = TestTemplates.letterhead(true);
        byte[] other = TestTemplates.continuationPdf();
        for (PageSize paper : List.of(new PageSize(PageFormat.A5, false), new PageSize(PageFormat.LETTER, false),
                new PageSize(PageFormat.A3, false), new PageSize(PageFormat.A4, true))) {
            Layout l = Layout.din5008(Layout.Form.B);
            l.pageCount = 2;
            l.pageWidth = 210.0;
            l.pageHeight = 297.0;
            new PaperSetup(l, template, false).setPaper(paper, null, true);
            l = Layout.fromJson(l.toJson());
            Assertions.assertEquals(paper, l.paper);
            Assertions.assertEquals(paper, l.nextPaper);
            Assertions.assertEquals(List.of(), TemplateCheck.check(template, l).stream()
                    .filter(p -> p.severity() != Problem.Severity.INFO).toList(), paper.toString());
            for (Layout.Continuation source : Layout.Continuation.values()) {
                l.continuation = source;
                l.continuationPdf = other;
                TemplateEngine.Result r = TemplateEngine.render(template, l,
                        InvoiceRenderer.content(sample(45), DE), DE, PdfStandardProfile.PDFA_3U, List.of());
                Assertions.assertEquals(List.of(), r.problems(), paper + " " + source);
                Assertions.assertTrue(r.pageCount() > 1);
                try (PDDocument doc = Loader.loadPDF(r.pdf())) {
                    for (PDPage page : doc.getPages()) {
                        double[] size = TemplateCheck.sizeMm(page);
                        Assertions.assertEquals(paper.width(), size[0], 0.01, paper + " " + source);
                        Assertions.assertEquals(paper.height(), size[1], 0.01, paper + " " + source);
                    }
                }
            }
            l.continuation = Layout.Continuation.TEMPLATE;
            for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
                InvoiceRenderer.Generated g = InvoiceRenderer.generate(template, l, InvoiceRendererTest.sample(), DE,
                        level, List.of());
                Assertions.assertEquals(List.of(), g.render().problems(), paper + " " + level);
                Assertions.assertTrue(g.isValid(), () -> paper + " " + level + ": " + g.validation().messages());
            }
            // Positions outside of the new page are found.
            l.fields.add(Element.field("dueDate", false, new Rect(paper.width() - 5, 10, 20, 5)));
            Assertions.assertTrue(TemplateCheck.hasErrors(TemplateCheck.check(template, l)), paper.toString());
        }
    }

    /**
     * Everything stays at its place on the letterhead, also if the paper is changed several times.
     */
    @Test
    void test_scaleLayout() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        l.guides.add(new Guide(false, true, 100));
        l.fields.get(0).label = new Label();
        l.fields.get(0).label.rect = new Rect(10, 20, 30, 5);
        List<Rect> before = l.fields.stream().map(e -> e.rect).toList();
        PaperSetup setup = new PaperSetup(l, TestTemplates.letterhead(true), false);
        PageSize a5 = new PageSize(PageFormat.A5, true);
        double[] size = setup.templateSize(false);
        PageFit.Fit small = PageFit.of(size[0], size[1], a5, null);
        setup.setPaper(a5, null, true);
        for (int i = 0; i < before.size(); ++i) {
            Rect a = before.get(i), b = l.fields.get(i).rect;
            Assertions.assertEquals(a.x() * small.scale() + small.x(), b.x(), 0.01);
            Assertions.assertEquals(a.y() * small.scale() + small.y(), b.y(), 0.01);
            Assertions.assertEquals(a.width() * small.scale(), b.width(), 0.01);
        }
        Assertions.assertEquals(100 * small.scale() + small.x(), l.guides.get(0).position(), 0.01);
        Assertions.assertEquals(10 * small.scale() + small.x(), l.fields.get(0).label.rect.x(), 0.01);
        Assertions.assertEquals(Math.max(5, 10 * small.scale()), l.fontSize, 0.01);

        setup.setPaper(new PageSize(PageFormat.A3, false), null, true);
        setup.setPaper(null, null, true);
        for (int i = 0; i < before.size(); ++i) {
            Assertions.assertEquals(before.get(i).x(), l.fields.get(i).rect.x(), 0.05);
            Assertions.assertEquals(before.get(i).bottom(), l.fields.get(i).rect.bottom(), 0.05);
        }
    }
}
