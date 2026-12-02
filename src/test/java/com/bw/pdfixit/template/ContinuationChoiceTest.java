package com.bw.pdfixit.template;

import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.template.model.Layout;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

/**
 * The answer to the continuation query is applied to the layout and remembered in the template file.
 */
class ContinuationChoiceTest {

    @TempDir
    Path tmp;

    @Test
    void test_apply() throws Exception {
        byte[] letterhead = TestTemplates.onePageLetterhead();
        Layout l = Layout.din5008(Layout.Form.B);
        ContinuationChoice.apply(l, Layout.Continuation.PAGE1, null, letterhead);
        Assertions.assertEquals(Layout.Continuation.PAGE1, l.continuation);
        Assertions.assertNull(l.continuationPdf);

        ContinuationChoice.apply(l, Layout.Continuation.PDF, TestTemplates.continuationPdf(), letterhead);
        Assertions.assertEquals(Layout.Continuation.PDF, l.continuation);
        // Only its first page is kept.
        try (PDDocument doc = Loader.loadPDF(l.continuationPdf)) {
            Assertions.assertEquals(1, doc.getNumberOfPages());
        }

        // Another choice drops the page.
        ContinuationChoice.apply(l, Layout.Continuation.BLANK, null, letterhead);
        Assertions.assertNull(l.continuationPdf);
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> ContinuationChoice.apply(l, Layout.Continuation.PDF, null, letterhead));
        Assertions.assertThrows(java.io.IOException.class,
                () -> ContinuationChoice.apply(l, Layout.Continuation.PDF, new byte[]{1, 2, 3}, letterhead));
    }

    /**
     * The page of the following pages is in the template file: the PDF it came from isn't needed any more.
     */
    @Test
    void test_rememberedInTheTemplate() throws Exception {
        Path file = tmp.resolve("Brief - Vorlage.pdf");
        byte[] letterhead = TestTemplates.onePageLetterhead();
        Layout l = Layout.din5008(Layout.Form.B);
        ContinuationChoice.applyAndRemember(l, Layout.Continuation.PDF, TestTemplates.continuationPdf(), letterhead,
                file, null);
        TemplateFile.Template read = TemplateFile.read(file, null);
        Assertions.assertEquals(Layout.Continuation.PDF, read.layout().continuation);
        Assertions.assertArrayEquals(l.continuationPdf, read.layout().continuationPdf);
        TemplateEngine.Result r = TemplateEngineTest.render(read.letterhead(), read.layout(),
                TemplateEngineTest.content(40), PdfStandardProfile.PDFA_3U);
        TemplateEngineTest.assertNoProblems(r);
        Assertions.assertTrue(r.pageCount() > 1);

        ContinuationChoice.applyAndRemember(l, Layout.Continuation.BLANK, null, letterhead, file, "geheim");
        Assertions.assertEquals(Layout.Continuation.BLANK, TemplateFile.read(file, "geheim").layout().continuation);
    }

    @Test
    void test_choiceAnswersTheQuery() throws Exception {
        byte[] onePage = TestTemplates.onePageLetterhead();
        Layout l = TemplateEngineTest.layout();
        Assertions.assertTrue(TemplateEngineTest.render(onePage, l, TemplateEngineTest.content(40),
                PdfStandardProfile.PDFA_3U).choiceNeeded());
        ContinuationChoice.apply(l, Layout.Continuation.PAGE1, null, onePage);
        TemplateEngine.Result r = TemplateEngineTest.render(onePage, l, TemplateEngineTest.content(40),
                PdfStandardProfile.PDFA_3U);
        TemplateEngineTest.assertNoProblems(r);
        Assertions.assertTrue(r.pageCount() > 1);
    }
}
