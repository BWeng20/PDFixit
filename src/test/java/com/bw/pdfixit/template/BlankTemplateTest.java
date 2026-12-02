package com.bw.pdfixit.template;

import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.PageFormat;
import com.bw.pdfixit.template.model.PageSize;
import com.bw.pdfixit.template.model.Rect;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The generated empty template: it is created with its layout, and gives valid invoices.
 */
class BlankTemplateTest {

    @TempDir
    Path tmp;

    private Path create() throws Exception {
        Path file = tmp.resolve("templates").resolve("blank.pdf");
        BlankTemplate.create(file);
        return file;
    }

    @Test
    void test_createdWithoutFindings() throws Exception {
        Path file = create();
        TemplateFile.Template opened = TemplateFile.read(file, null);
        try (PDDocument doc = Loader.loadPDF(opened.letterhead())) {
            Assertions.assertEquals(1, doc.getNumberOfPages());
            Assertions.assertEquals("", new PDFTextStripper().getText(doc).trim());
        }
        Assertions.assertTrue(BlankTemplate.isEmpty(opened.letterhead()));
        Assertions.assertEquals(List.of(), TemplateCheck.check(opened.letterhead(), opened.layout()));
    }

    private static List<PageSize> allPages() {
        List<PageSize> pages = new ArrayList<>();
        for (PageFormat format : PageFormat.values())
            for (boolean landscape : new boolean[]{false, true})
                pages.add(new PageSize(format, landscape));
        return pages;
    }

    /**
     * There is one file for all sizes. The layout to start with is the one of older versions, with its paper.
     */
    @Test
    void test_file() {
        for (PageSize page : allPages())
            Assertions.assertEquals(page, PageSize.ofKey(page.key()));
        Assertions.assertEquals("blank.pdf", BlankTemplate.file().getFileName().toString());
        Assertions.assertTrue(BlankTemplate.isBlank(BlankTemplate.file()));
        Assertions.assertFalse(BlankTemplate.isBlank(tmp.resolve("blank.pdf")));
        Assertions.assertNull(PageSize.ofKey(null));
        Assertions.assertNull(PageSize.ofKey("b5"));

        Layout a4 = BlankTemplate.layout(PageSize.A4);
        Assertions.assertEquals(PageSize.A4, a4.paper);
        a4.paper = null;
        a4.nextPaper = null;
        Assertions.assertArrayEquals(BlankTemplate.layout().toJson(), a4.toJson());
        Assertions.assertEquals(PageSize.A4, BlankTemplate.paper(a4));
    }

    /**
     * The real size of each page (a landscape page is not rotated), and a layout that fits: on the page, nothing on
     * top of something else, and valid invoices with few and many items, without any problem.
     */
    @Test
    void test_everyPage() throws Exception {
        byte[] template = Files.readAllBytes(create());
        for (PageSize page : allPages()) {
            Layout layout = BlankTemplate.layout(page);
            Assertions.assertEquals(page, BlankTemplate.paper(layout));
            Assertions.assertEquals(List.of(), TemplateCheck.check(template, layout), page.toString());
            assertNothingOverlaps(layout, page);

            for (int items : new int[]{1, 4, 12, 45}) {
                String what = page + ", " + items + " items";
                InvoiceData data = SampleInvoice.create(items);
                data.seller.iban = "DE71393360530432739489";
                data.seller.vatId = "DE123456789";
                data.buyer.vatId = "DE987654321";
                data.vatExemptionReason = null;
                for (Locale language : List.of(Locale.GERMAN, Locale.ENGLISH)) {
                    TemplateEngine.Result r = TemplateEngine.render(template, layout,
                            InvoiceRenderer.content(data, language), language, PdfStandardProfile.PDFA_3U, List.of());
                    Assertions.assertEquals(List.of(), r.problems(), what);
                    Assertions.assertFalse(r.choiceNeeded(), what);
                    try (PDDocument doc = Loader.loadPDF(r.pdf())) {
                        for (PDPage p : doc.getPages()) {
                            Assertions.assertEquals(page.width(), Rect.toMm(p.getMediaBox().getWidth()), 0.01, what);
                            Assertions.assertEquals(page.height(), Rect.toMm(p.getMediaBox().getHeight()), 0.01, what);
                            Assertions.assertEquals(0, p.getRotation(), what);
                        }
                    }
                }
            }
            InvoiceRenderer.Generated g = InvoiceRenderer.generate(template, layout,
                    InvoiceRendererTest.sample(), Locale.GERMAN, PdfStandardProfile.PDFA_3U, List.of());
            Assertions.assertEquals(List.of(), g.render().problems(), page.toString());
            Assertions.assertTrue(g.isValid(), () -> page + ": " + g.validation().messages());
        }
        // The sizes themselves.
        Assertions.assertEquals(210, new PageSize(PageFormat.A5, true).width());
        Assertions.assertEquals(148, new PageSize(PageFormat.A5, true).height());
        Assertions.assertEquals(612, Rect.toPoints(PageFormat.LETTER.width), 0.001);
        Assertions.assertEquals(792, Rect.toPoints(PageFormat.LETTER.height), 0.001);
        Assertions.assertEquals(1008, Rect.toPoints(PageFormat.LEGAL.height), 0.001);
    }

    static void assertNothingOverlaps(Layout l, PageSize page) {
        for (boolean next : new boolean[]{false, true}) {
            List<Rect> rects = new ArrayList<>(List.of(l.region(next).rect()));
            l.fields.stream().filter(e -> e.next == next).forEach(e -> rects.add(e.rect));
            for (int i = 0; i < rects.size(); ++i)
                for (int k = 0; k < i; ++k) {
                    Rect a = rects.get(i), b = rects.get(k);
                    boolean overlap = Math.min(a.right(), b.right()) - Math.max(a.x(), b.x()) > 0.02
                            && Math.min(a.bottom(), b.bottom()) - Math.max(a.y(), b.y()) > 0.02;
                    Assertions.assertFalse(overlap, page + ": " + a + " and " + b);
                }
        }
    }

    @Test
    void test_editedLayoutIsKept() throws Exception {
        Path file = create();
        Layout edited = BlankTemplate.layout();
        edited.fontName = "Tinos";
        TemplateFile.write(file, TemplateFile.read(file, null).letterhead(), edited, null);
        byte[] pdf = Files.readAllBytes(file);

        create();
        Assertions.assertEquals("Tinos", TemplateFile.read(file, null).layout().fontName);
        Assertions.assertArrayEquals(pdf, Files.readAllBytes(file));

        // A deleted template is made again, with the layout to start with.
        Files.delete(file);
        create();
        Assertions.assertEquals("Arimo", TemplateFile.read(file, null).layout().fontName);
    }

    @Test
    void test_validInvoiceWithSellerData() throws Exception {
        Path file = create();
        TemplateFile.Template opened = TemplateFile.read(file, null);
        Layout layout = opened.layout();
        InvoiceData data = InvoiceRendererTest.sample();
        data.seller.taxId = "123/456/78901";
        for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
            InvoiceRenderer.Generated g = InvoiceRenderer.generate(opened.letterhead(), layout, data,
                    Locale.GERMAN, level, List.of());
            Assertions.assertEquals(List.of(), g.render().problems());
            Assertions.assertTrue(g.isValid(), () -> level + ": " + g.validation().messages());
            try (PDDocument doc = Loader.loadPDF(g.pdf())) {
                String text = new PDFTextStripper().getText(doc);
                for (String s : List.of("Kelomi Testfirma GmbH", "Rasoweg 12", "DE123456789", "123/456/78901",
                        "billing@example.com", "+49 123 456789", "Quala Frelun"))
                    Assertions.assertTrue(text.contains(s), s + " is missing in:\n" + text);
            }
        }
    }

    @Test
    void test_longInvoiceNeedsNoChoice() throws Exception {
        Path file = create();
        TemplateFile.Template opened = TemplateFile.read(file, null);
        Layout layout = opened.layout();
        InvoiceData data = InvoiceRendererTest.sample();
        for (int i = 0; i < 60; ++i)
            data.lines.add(new InvoiceData.Line("Position " + i, BigDecimal.ONE, "C62", BigDecimal.TEN,
                    new BigDecimal("19")));
        InvoiceRenderer.Generated g = InvoiceRenderer.generate(opened.letterhead(), layout, data, Locale.GERMAN,
                PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertFalse(g.render().choiceNeeded());
        Assertions.assertTrue(g.render().pageCount() > 1);
        Assertions.assertTrue(g.isValid(), () -> String.valueOf(g.validation()));
    }
}
