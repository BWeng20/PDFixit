package com.bw.pdfixit.letter;

import com.bw.pdfixit.DocumentTypes;
import com.bw.pdfixit.PdfaValidator;
import com.bw.pdfixit.ValidationResult;
import com.bw.pdfixit.template.Problem;
import com.bw.pdfixit.template.TestTemplates;
import com.bw.pdfixit.template.model.Layout;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Locale;

class LetterTest {

    @Test
    void test_generate() throws Exception {
        byte[] letterhead = TestTemplates.letterhead(false);
        LetterData d = SampleLetter.create(false);
        LetterRenderer.Generated g = LetterRenderer.generate(letterhead, DocumentTypes.LETTER.layout(Layout.Form.B), d,
                Locale.GERMAN);
        Assertions.assertNotNull(g.pdf(), g.render().problems().toString());
        Assertions.assertEquals(1, g.render().pageCount());
        ValidationResult v = PdfaValidator.validate(g.pdf());
        Assertions.assertTrue(v.isConform(), v.toString());

        LetterData read = LetterRenderer.read(g.pdf());
        Assertions.assertNotNull(read);
        Assertions.assertEquals(d.subject, read.subject);
        Assertions.assertEquals(d.body, read.body);
        Assertions.assertEquals(d.recipient.name, read.recipient.name);

        try (PDDocument doc = Loader.loadPDF(g.pdf())) {
            String text = new PDFTextStripper().getText(doc);
            Assertions.assertTrue(text.contains(d.recipient.name), text);
            Assertions.assertTrue(text.contains(d.closing), text);
            Assertions.assertEquals(d.subject, doc.getDocumentInformation().getTitle());
            Assertions.assertEquals(d.sender.name, doc.getDocumentInformation().getAuthor());
        }
        // A PDF without letter data.
        Assertions.assertNull(LetterRenderer.read(letterhead));
    }

    @Test
    void test_longLetter() throws Exception {
        LetterData d = SampleLetter.create(true);
        // The blank letterhead says where the following pages come from.
        LetterRenderer.Generated g = LetterRenderer.generate(TestTemplates.onePageLetterhead(),
                DocumentTypes.LETTER.blankLayout(), d, Locale.GERMAN);
        Assertions.assertNotNull(g.pdf(), g.render().problems().toString());
        Assertions.assertTrue(g.render().pageCount() >= 2, "pages: " + g.render().pageCount());
        Assertions.assertTrue(PdfaValidator.validate(g.pdf()).isConform());

        // A template that doesn't: the following pages are empty, with a note.
        Layout l = DocumentTypes.LETTER.layout(Layout.Form.B);
        l.continuation = null;
        g = LetterRenderer.generate(TestTemplates.onePageLetterhead(), l, d, Locale.GERMAN);
        Assertions.assertNotNull(g.pdf(), g.render().problems().toString());
        Assertions.assertTrue(g.render().pageCount() >= 2);
        Assertions.assertTrue(g.render().problems().stream().anyMatch(p -> p.severity() == Problem.Severity.INFO));
    }
}
