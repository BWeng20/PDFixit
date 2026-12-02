package com.bw.pdfixit.template;

import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.LayoutImage;
import com.bw.pdfixit.template.model.PageFormat;
import com.bw.pdfixit.template.model.PageSize;
import com.bw.pdfixit.template.model.Position;
import com.bw.pdfixit.template.model.Rect;
import com.bw.pdfixit.template.model.Region;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The paper of a layout: there is one arrangement, all elements are taken along, and the following pages have a paper of
 * their own only if they are made from a page of their own.
 */
class PaperSetupTest {

    private static final PageSize A5 = new PageSize(PageFormat.A5, false);
    private static final PageSize A3 = new PageSize(PageFormat.A3, false);
    private static final PageSize LETTER = new PageSize(PageFormat.LETTER, false);

    @TempDir
    Path tmp;

    private static InvoiceData sample(int items) {
        InvoiceData d = SampleInvoice.create(items);
        d.vatExemptionReason = null;
        d.seller.vatId = "DE123456789";
        d.buyer.vatId = "DE987654321";
        return d;
    }

    private static List<PageSize> allSizes() {
        List<PageSize> sizes = new ArrayList<>();
        for (PageFormat format : PageFormat.values())
            for (boolean landscape : new boolean[]{false, true})
                sizes.add(new PageSize(format, landscape));
        return sizes;
    }

    private static List<Rect> rects(Layout l, boolean next) {
        List<Rect> rects = new ArrayList<>();
        l.fields.stream().filter(e -> e.next == next).forEach(e -> rects.add(e.rect));
        if (l.region(next) != null)
            rects.add(l.region(next).rect());
        return rects;
    }

    private static void assertInside(Layout l, boolean next, PageSize size, String what) {
        List<Rect> rects = rects(l, next);
        Assertions.assertFalse(rects.isEmpty(), what);
        for (Rect r : rects)
            Assertions.assertTrue(r.isInside(size.width(), size.height()), what + ": " + r);
    }

    private static void assertNear(List<Rect> expected, List<Rect> actual, double tolerance) {
        Assertions.assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); ++i) {
            String what = expected.get(i) + " and " + actual.get(i);
            Assertions.assertEquals(expected.get(i).x(), actual.get(i).x(), tolerance, what);
            Assertions.assertEquals(expected.get(i).y(), actual.get(i).y(), tolerance, what);
            Assertions.assertEquals(expected.get(i).right(), actual.get(i).right(), tolerance, what);
            Assertions.assertEquals(expected.get(i).bottom(), actual.get(i).bottom(), tolerance, what);
        }
    }

    /**
     * Generates an invoice with several pages and checks their sizes.
     */
    private static TemplateEngine.Result render(byte[] template, Layout l, PageSize first, PageSize next, String what)
            throws Exception {
        TemplateEngine.Result r = TemplateEngine.render(template, l, InvoiceRenderer.content(sample(45), Locale.GERMAN),
                Locale.GERMAN, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertTrue(r.pageCount() > 1, what);
        try (PDDocument doc = Loader.loadPDF(r.pdf())) {
            for (int i = 0; i < doc.getNumberOfPages(); ++i) {
                double[] size = TemplateCheck.sizeMm(doc.getPage(i));
                PageSize expected = i == 0 ? first : next;
                Assertions.assertEquals(expected.width(), size[0], 0.2, what + ", page " + (i + 1));
                Assertions.assertEquals(expected.height(), size[1], 0.2, what + ", page " + (i + 1));
            }
        }
        return r;
    }

    private static byte[] emptyPdf(PageSize size) throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            document.addPage(new PDPage(new PDRectangle((float) Rect.toPoints(size.width()),
                    (float) Rect.toPoints(size.height()))));
            document.save(os);
            return os.toByteArray();
        }
    }

    /**
     * Page 1 again and an empty page always have the paper of page 1, without a setting of their own. Nothing about them
     * is in the file.
     */
    @Test
    void test_followingPagesFromPage1() throws Exception {
        byte[] template = TestTemplates.onePageLetterhead();
        for (Layout.Continuation source : new Layout.Continuation[]{null, Layout.Continuation.PAGE1,
                Layout.Continuation.BLANK}) {
            Layout l = Layout.din5008(Layout.Form.B);
            l.continuation = source;
            PaperSetup setup = new PaperSetup(l, template, false);
            Assertions.assertFalse(setup.isSeparate());
            Assertions.assertThrows(IllegalStateException.class, () -> setup.setNextPaper(A5, null));
            List<Rect> before = rects(l, true);
            setup.setPaper(A5, null, false);
            Assertions.assertEquals(A5, setup.paper(true));
            Assertions.assertFalse(new String(l.toJson(), "UTF-8").contains("nextPaper"));
            assertInside(l, false, A5, "page 1");
            assertInside(l, true, A5, "following pages");
            Assertions.assertNotEquals(before, rects(l, true));
            if (source != null)
                render(template, l, A5, A5, source.toString());
        }
    }

    /**
     * Page 2 of the template and another PDF have their own paper. The other pages don't change: neither the positions,
     * nor the size of their text, nor a body region that was derived from page 1.
     */
    @Test
    void test_separateFollowingPages() throws Exception {
        byte[] template = TestTemplates.letterhead(true);
        Path pdf = tmp.resolve("next.pdf");
        Files.write(pdf, TestTemplates.continuationPdf());
        for (Layout.Continuation source : new Layout.Continuation[]{null, Layout.Continuation.TEMPLATE,
                Layout.Continuation.PDF}) {
            for (boolean derived : new boolean[]{false, true}) {
                String what = source + ", derived " + derived;
                Layout l = Layout.din5008(Layout.Form.B);
                l.continuation = source;
                l.continuationPdf = source == Layout.Continuation.PDF ? TestTemplates.continuationPdf() : null;
                l.regions.removeIf(r -> r.next() && derived);
                Rect body = TemplateEngine.nextRegion(l, source);
                PaperSetup setup = new PaperSetup(l, template, false);
                Assertions.assertTrue(setup.isSeparate(), what);
                List<Rect> first = rects(l, false);
                List<Rect> next = l.fields.stream().filter(e -> e.next).map(e -> e.rect).toList();

                // Only page 1.
                setup.setPaper(A3, null, false);
                Assertions.assertEquals(A3, setup.paper(false), what);
                Assertions.assertNull(setup.paper(true), what);
                Assertions.assertEquals(next, l.fields.stream().filter(e -> e.next).map(e -> e.rect).toList(), what);
                Assertions.assertEquals(body, TemplateEngine.nextRegion(l, source), what);
                Assertions.assertTrue(l.fontSize > 12, what);
                for (Element e : l.fields)
                    if (e.next)
                        Assertions.assertTrue(e.size != null && e.size <= 10, what);
                l = reload(l);
                Assertions.assertEquals(A3, l.paper, what);
                Assertions.assertNull(l.nextPaper, what);
                render(template, l, A3, PageSize.A4, what);

                // Only the following pages.
                setup = new PaperSetup(l, template, false);
                List<Rect> big = rects(l, false);
                float size = l.fontSize;
                setup.setNextPaper(LETTER, null);
                Assertions.assertEquals(big, rects(l, false), what);
                Assertions.assertEquals(size, l.fontSize, what);
                assertInside(l, true, LETTER, what);
                l = reload(l);
                Assertions.assertEquals(A3, l.paper, what);
                Assertions.assertEquals(LETTER, l.nextPaper, what);
                render(template, l, A3, LETTER, what);

                // Both again.
                setup = new PaperSetup(l, template, false);
                Assertions.assertFalse(setup.isNext(null, null));
                setup.setPaper(null, null, true);
                Assertions.assertTrue(setup.isNext(null, null));
                assertNear(first, rects(l, false), 0.1);
                Assertions.assertEquals(10, l.fontSize, 0.05, what);
                Assertions.assertFalse(new String(l.toJson(), "UTF-8").contains("aper\""), what);
                render(template, l, PageSize.A4, PageSize.A4, what);
            }
        }
    }

    private static Layout reload(Layout l) throws Exception {
        return Layout.fromJson(l.toJson());
    }

    /**
     * Each page follows its own letterhead: page 2 of the template may have another size than page 1.
     */
    @Test
    void test_positionsOfTheFollowingPages() throws Exception {
        byte[] template = TestTemplates.letterhead(true);
        Layout l = Layout.din5008(Layout.Form.B);
        PaperSetup setup = new PaperSetup(l, template, false);
        Position position = new Position(87, 123);
        List<Rect> first = rects(l, false), next = rects(l, true);
        setup.setPaper(A3, new Position(0, 0), true);
        Assertions.assertEquals(first, rects(l, false));
        setup.setNextPaper(A3, position);
        Assertions.assertEquals(first, rects(l, false));
        assertNear(next.stream().map(r -> new Rect(r.x() + 87, r.y() + 123, r.width(), r.height())).toList(),
                rects(l, true), 0.02);
        Layout read = reload(l);
        Assertions.assertEquals(new Position(0, 0), read.paperPosition);
        Assertions.assertEquals(position, read.nextPaperPosition);
        Assertions.assertEquals(A3, read.nextPaper);
        render(template, read, A3, A3, "placed");
    }

    /**
     * If the source of the following pages changes, they may get another size. Their elements are taken along, and there
     * is nothing left of a paper they had before.
     */
    @Test
    void test_otherSourceOfTheFollowingPages() throws Exception {
        byte[] template = TestTemplates.letterhead(true);
        Layout l = Layout.din5008(Layout.Form.B);
        PaperSetup setup = new PaperSetup(l, template, false);
        List<Rect> first = rects(l, false);
        setup.setNextPaper(A5, null);
        assertInside(l, true, A5, "A5");

        setup.setContinuation(Layout.Continuation.BLANK, null);
        Assertions.assertFalse(setup.isSeparate());
        Assertions.assertNull(l.nextPaper);
        Assertions.assertNull(setup.paper(true));
        Assertions.assertEquals(first, rects(l, false));
        Assertions.assertTrue(rects(l, true).stream().anyMatch(r -> r.right() > 180), rects(l, true).toString());
        setup.setContinuation(Layout.Continuation.TEMPLATE, null);
        Assertions.assertNull(l.nextPaper);

        // A PDF of another size.
        List<Rect> a4 = rects(l, true);
        setup.setContinuation(Layout.Continuation.PDF, emptyPdf(A5));
        Assertions.assertNotNull(l.continuationPdf);
        assertInside(l, true, A5, "A5 PDF");
        Assertions.assertEquals(first, rects(l, false));
        Assertions.assertFalse(TemplateCheck.hasErrors(TemplateCheck.check(template, l)));
        Assertions.assertNotEquals(a4, rects(l, true));
        setup.setContinuation(Layout.Continuation.PAGE1, null);
        Assertions.assertNull(l.continuationPdf);
    }

    /**
     * The elements of a letterhead that is cut off are fitted to the page, and back. On a page of the same size they
     * stay where they are, so a letterhead can be moved below them.
     */
    @Test
    void test_cutOffLetterhead() throws Exception {
        byte[] template = TestTemplates.letterhead(false);
        for (PageSize size : List.of(A5, new PageSize(PageFormat.A5, true), new PageSize(PageFormat.A4, true))) {
            Layout l = Layout.din5008(Layout.Form.B);
            PaperSetup setup = new PaperSetup(l, template, false);
            setup.setPaper(size, new Position(0, 0), true);
            assertInside(l, false, size, size.key());
            assertInside(l, true, size, size.key());
            Assertions.assertFalse(TemplateCheck.hasErrors(TemplateCheck.check(template, l)), size.key());
            // Scaled on the same paper: they were not at their place on the letterhead before.
            List<Rect> fitted = rects(l, false);
            setup.setPaper(size, null, true);
            Assertions.assertEquals(fitted, rects(l, false));
        }
        Layout l = Layout.din5008(Layout.Form.B);
        PaperSetup setup = new PaperSetup(l, template, false);
        List<Rect> before = rects(l, false);
        setup.setPaper(PageSize.A4, new Position(12, 0), true);
        Assertions.assertEquals(before, rects(l, false));
        setup.setPaper(PageSize.A4, new Position(-60, 5), true);
        setup.setPaper(null, null, true);
        Assertions.assertEquals(before, rects(l, false));
    }

    /**
     * An element beside the letterhead would leave a smaller page.
     */
    @Test
    void test_elementBesideTheLetterhead() throws Exception {
        byte[] template = TestTemplates.letterhead(false);
        Layout l = Layout.din5008(Layout.Form.B);
        PaperSetup setup = new PaperSetup(l, template, false);
        setup.setPaper(A3, new Position(0, 0), true);
        l.fields.add(Element.field("dueDate", false, new Rect(240, 380, 40, 5)));
        setup.setPaper(A5, null, true);
        assertInside(l, false, A5, "beside");
    }

    /**
     * The one layout of the generated empty page, on every paper and from each one to each other one: nothing is lost or
     * on top of something else, and an invoice has no problem.
     */
    @Test
    void test_blankPage() throws Exception {
        Path file = tmp.resolve("blank.pdf");
        BlankTemplate.create(file);
        byte[] template = TemplateFile.read(file, null).letterhead();
        for (PageSize from : allSizes())
            for (PageSize to : allSizes()) {
                String what = from.key() + " to " + to.key();
                Layout l = BlankTemplate.layout(from);
                l.parts.add(Element.field("paymentCode"));
                Element logo = new Element();
                logo.type = Element.Type.IMAGE;
                logo.image = "logo";
                logo.rect = new Rect(from.width() - 40, 4, 30, 10);
                l.putImage("logo", new LayoutImage(LayoutImage.PNG, TestTemplates.signaturePng()));
                l.fields.add(logo);
                int elements = l.fields.size();
                PaperSetup setup = new PaperSetup(l, template, true);
                Assertions.assertFalse(setup.isSeparate());
                Assertions.assertEquals(from, setup.paper(false));
                setup.setPaper(to, null, false);
                l = reload(l);
                Assertions.assertEquals(to, BlankTemplate.paper(l), what);
                Assertions.assertEquals(to, l.nextPaper, what);
                Assertions.assertEquals(elements, l.fields.size(), what);
                Assertions.assertEquals(List.of(), TemplateCheck.check(template, l), what);
                BlankTemplateTest.assertNothingOverlaps(l, to);
                for (Region region : l.regions)
                    Assertions.assertTrue(region.rect().height() > 40, what + ": " + region);
                Assertions.assertEquals(List.of(), render(template, l, to, to, what).problems(), what);
                // The logo is still at the right.
                Rect now = l.fields.get(l.fields.size() - 1).rect;
                Assertions.assertTrue(now.x() > to.width() / 2, what + ": " + now);
                Assertions.assertTrue(l.fontSize >= 5 && l.fontSize <= 36, what);
                for (Element e : l.fields)
                    Assertions.assertTrue(e.size == null || e.size >= 5 && e.size <= 36, what);
            }
    }

    /**
     * The empty page with a PDF for the following pages: they have their own paper.
     */
    @Test
    void test_blankPageWithPdf() throws Exception {
        Path file = tmp.resolve("blank.pdf");
        BlankTemplate.create(file);
        byte[] template = TemplateFile.read(file, null).letterhead();
        byte[] pdf = TestTemplates.continuationPdf();
        // A layout of an older version has no paper: A4.
        Layout l = BlankTemplate.layout();
        Assertions.assertNull(l.paper);
        PaperSetup setup = new PaperSetup(l, template, true);
        Assertions.assertEquals(PageSize.A4, setup.paper(false));
        setup.setContinuation(Layout.Continuation.PDF, pdf);
        Assertions.assertTrue(setup.isSeparate());
        List<Rect> next = rects(l, true);
        setup.setPaper(LETTER, null, false);
        Assertions.assertEquals(next, rects(l, true));
        render(template, reload(l), LETTER, PageSize.A4, "only page 1");
        setup.setPaper(LETTER, null, true);
        Assertions.assertEquals(LETTER, setup.paper(true));
        assertInside(l, true, LETTER, "both");
        render(template, reload(l), LETTER, LETTER, "both");
    }

    /**
     * A preset for A4 is fitted to the paper that is set, for page 1 and for the following pages.
     */
    @Test
    void test_preset() throws Exception {
        byte[] template = TestTemplates.letterhead(true);
        Layout l = Layout.din5008(Layout.Form.B);
        PaperSetup setup = new PaperSetup(l, template, false);
        Layout same = Layout.din5008(Layout.Form.A);
        setup.fit(same, PageSize.A4);
        Assertions.assertArrayEquals(Layout.din5008(Layout.Form.A).toJson(), same.toJson());

        setup.setPaper(A5, null, false);
        setup.setNextPaper(A3, new Position(50, 60));
        Layout preset = Layout.din5008(Layout.Form.B);
        setup.fit(preset, PageSize.A4);
        assertNear(rects(l, false), rects(preset, false), 0.02);
        assertNear(rects(l, true), rects(preset, true), 0.02);
        Assertions.assertEquals(l.fontSize, preset.fontSize, 0.01);
    }
}
