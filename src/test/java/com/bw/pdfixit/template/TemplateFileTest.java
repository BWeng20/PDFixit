package com.bw.pdfixit.template;

import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.LayoutImage;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A template file: the letterhead and the layout in one PDF, the watermark, the password, and that nothing of it gets
 * into an invoice.
 */
class TemplateFileTest {

    @TempDir
    Path tmp;

    private static Layout layout() throws Exception {
        Layout l = Layout.din5008(Layout.Form.B);
        l.fontName = "Tinos";
        l.continuation = Layout.Continuation.PDF;
        l.continuationPdf = TemplateFile.firstPage(TestTemplates.continuationPdf());
        l.putImage("signature", new LayoutImage(LayoutImage.PNG, TestTemplates.signaturePng()));
        return l;
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private static List<String> annotations(byte[] pdf, String password) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf, password == null ? "" : password)) {
            return doc.getPage(0).getAnnotations().stream()
                    .map(a -> a.getCOSObject().getNameAsString(COSName.SUBTYPE)).toList();
        }
    }

    private static Map<String, PDComplexFileSpecification> attachments(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDDocumentNameDictionary names = doc.getDocumentCatalog().getNames();
            if (names == null || names.getEmbeddedFiles() == null)
                return Map.of();
            return names.getEmbeddedFiles().getNames();
        }
    }

    /**
     * The letterhead comes back as it was written, with the layout; the file itself has the layout and the watermark.
     */
    @Test
    void test_roundTrip() throws Exception {
        Path file = tmp.resolve("Brief - Vorlage.pdf");
        byte[] letterhead = TestTemplates.letterhead(false);
        Layout layout = layout();
        TemplateFile.write(file, letterhead, layout, null);
        Assertions.assertTrue(TemplateFile.isTemplate(file));

        byte[] stored = Files.readAllBytes(file);
        // The letterhead has a link in its footer.
        Assertions.assertEquals(List.of("Link", "Watermark"), annotations(stored, null));
        Assertions.assertTrue(attachments(stored).containsKey(TemplateFile.LAYOUT_FILE));

        TemplateFile.Template read = TemplateFile.read(file, null);
        Assertions.assertArrayEquals(layout.toJson(), read.layout().toJson());
        Assertions.assertEquals(text(letterhead), text(read.letterhead()));
        Assertions.assertEquals(List.of("Link"), annotations(read.letterhead(), null));
        Assertions.assertTrue(attachments(read.letterhead()).isEmpty());

        // Saved again: still one watermark and one layout.
        TemplateFile.write(file, read.letterhead(), read.layout(), null);
        Assertions.assertEquals(List.of("Link", "Watermark"), annotations(Files.readAllBytes(file), null));
        Assertions.assertEquals(1, attachments(Files.readAllBytes(file)).size());
        Assertions.assertArrayEquals(layout.toJson(), TemplateFile.read(file, null).layout().toJson());
    }

    /**
     * A viewer shows the watermark on page 1: the page looks different from the letterhead.
     */
    @Test
    void test_watermarkIsShown() throws Exception {
        Path file = tmp.resolve("t.pdf");
        byte[] letterhead = BlankTemplate.letterhead();
        TemplateFile.write(file, letterhead, Layout.din5008(Layout.Form.B), null);
        BufferedImage template, empty;
        try (PDDocument doc = Loader.loadPDF(file.toFile())) {
            template = new PDFRenderer(doc).renderImageWithDPI(0, 20);
        }
        try (PDDocument doc = Loader.loadPDF(letterhead)) {
            empty = new PDFRenderer(doc).renderImageWithDPI(0, 20);
        }
        // The middle of the page is on the diagonal.
        int x = template.getWidth() / 2, y = template.getHeight() / 2;
        Assertions.assertEquals(0xffffff, empty.getRGB(x, y) & 0xffffff);
        int colored = 0;
        for (int dy = -8; dy <= 8; ++dy)
            for (int dx = -8; dx <= 8; ++dx)
                if ((template.getRGB(x + dx, y + dy) & 0xffffff) != 0xffffff)
                    ++colored;
        Assertions.assertTrue(colored > 10, "" + colored);
        // The page without letterhead is still recognized as empty.
        Assertions.assertTrue(BlankTemplate.isEmpty(TemplateFile.read(file, null).letterhead()));
        Assertions.assertFalse(BlankTemplate.isEmpty(TestTemplates.letterhead(false)));
    }

    @Test
    void test_notATemplate() throws Exception {
        Path plain = tmp.resolve("Briefbogen.pdf");
        Files.write(plain, TestTemplates.letterhead(false));
        Assertions.assertThrows(TemplateFile.NotATemplateException.class, () -> TemplateFile.read(plain, null));
        Assertions.assertFalse(TemplateFile.isTemplate(plain));
        Path garbage = tmp.resolve("x.pdf");
        Files.writeString(garbage, "no pdf");
        Assertions.assertFalse(TemplateFile.isTemplate(garbage));
        Assertions.assertFalse(TemplateFile.isTemplate(tmp.resolve("missing.pdf")));
        // Its pages can become the letterhead of a new template; the file is not changed.
        byte[] before = Files.readAllBytes(plain);
        Assertions.assertEquals(text(before), text(TemplateFile.letterhead(before, null)));
        Assertions.assertArrayEquals(before, Files.readAllBytes(plain));
    }

    /**
     * With a password everything is encrypted, also the layout with its pictures. The letterhead that is read has none.
     */
    @Test
    void test_password() throws Exception {
        Path file = tmp.resolve("geheim.pdf");
        TemplateFile.write(file, TestTemplates.letterhead(false), layout(), "Geheim 1");
        Assertions.assertTrue(TemplateFile.isTemplate(file));
        Assertions.assertThrows(InvalidPasswordException.class, () -> TemplateFile.read(file, null));
        Assertions.assertThrows(InvalidPasswordException.class, () -> TemplateFile.read(file, "geheim 1"));
        try (PDDocument doc = Loader.loadPDF(file.toFile(), "Geheim 1")) {
            Assertions.assertTrue(doc.isEncrypted());
            Assertions.assertEquals(256, doc.getEncryption().getLength());
        }
        TemplateFile.Template read = TemplateFile.read(file, "Geheim 1");
        Assertions.assertEquals("Tinos", read.layout().fontName);
        try (PDDocument doc = Loader.loadPDF(read.letterhead())) {
            Assertions.assertFalse(doc.isEncrypted());
        }
        // Saved without password: open again.
        TemplateFile.write(file, read.letterhead(), read.layout(), null);
        Assertions.assertEquals("Tinos", TemplateFile.read(file, null).layout().fontName);
    }

    /**
     * Attachments and annotations of the letterhead itself are kept.
     */
    @Test
    void test_ownPartsOfTheLetterheadAreKept() throws Exception {
        byte[] letterhead;
        try (PDDocument doc = Loader.loadPDF(TestTemplates.letterhead(false))) {
            PDEmbeddedFile ef = new PDEmbeddedFile(doc, new ByteArrayInputStream(new byte[]{1, 2, 3}));
            PDComplexFileSpecification spec = new PDComplexFileSpecification();
            spec.setFile("own.bin");
            spec.setEmbeddedFile(ef);
            PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
            tree.setNames(Map.of("own.bin", spec));
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(tree);
            doc.getDocumentCatalog().setNames(names);
            PDAnnotationLink link = new PDAnnotationLink();
            link.setRectangle(new PDRectangle(10, 10, 50, 20));
            doc.getPage(0).getAnnotations().add(link);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            letterhead = out.toByteArray();
        }
        Path file = tmp.resolve("t.pdf");
        TemplateFile.write(file, letterhead, Layout.din5008(Layout.Form.B), null);
        byte[] stored = Files.readAllBytes(file);
        Assertions.assertEquals(List.of("Link", "Link", "Watermark"), annotations(stored, null));
        Assertions.assertEquals(List.of("own.bin", TemplateFile.LAYOUT_FILE),
                attachments(stored).keySet().stream().sorted().toList());
        byte[] read = TemplateFile.read(file, null).letterhead();
        Assertions.assertEquals(List.of("Link", "Link"), annotations(read, null));
        Assertions.assertEquals(List.of("own.bin"), List.copyOf(attachments(read).keySet()));
    }

    /**
     * Even if the file itself is given to the engine, the invoice has neither the layout nor the watermark.
     */
    @Test
    void test_nothingOfTheTemplateInTheInvoice() throws Exception {
        Path file = tmp.resolve("t.pdf");
        TemplateFile.write(file, TestTemplates.letterhead(false), Layout.din5008(Layout.Form.B), null);
        TemplateEngine.Result r = TemplateEngine.render(Files.readAllBytes(file), Layout.din5008(Layout.Form.B),
                new InvoiceContent(), Locale.GERMAN, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertNotNull(r.pdf());
        Assertions.assertFalse(new String(r.pdf(), StandardCharsets.ISO_8859_1).contains(TemplateFile.LAYOUT_FILE));
        try (PDDocument doc = Loader.loadPDF(r.pdf())) {
            for (PDPage page : doc.getPages())
                for (PDAnnotation a : page.getAnnotations())
                    Assertions.assertNotEquals("Watermark", a.getCOSObject().getNameAsString(COSName.SUBTYPE));
        }
    }

    @Test
    void test_firstPage() throws Exception {
        byte[] two = TestTemplates.letterhead(false);
        try (PDDocument doc = Loader.loadPDF(TemplateFile.firstPage(two))) {
            Assertions.assertEquals(1, doc.getNumberOfPages());
        }
        Assertions.assertThrows(java.io.IOException.class, () -> TemplateFile.firstPage(new byte[]{1}));
    }
}
