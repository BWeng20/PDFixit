package com.bw.pdfixit.letter;

import com.bw.pdfixit.AboutInfo;
import com.bw.pdfixit.BuildVersion;
import com.bw.pdfixit.DocumentInformation;
import com.bw.pdfixit.I18n;
import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.fonts.ImportedFont;
import com.bw.pdfixit.fonts.ImportedFonts;
import com.bw.pdfixit.invoice.InvoiceRenderer;
import com.bw.pdfixit.template.DocumentContent;
import com.bw.pdfixit.template.Problem;
import com.bw.pdfixit.template.TemplateEngine;
import com.bw.pdfixit.template.TextTemplate;
import com.bw.pdfixit.template.model.FieldCatalog;
import com.bw.pdfixit.template.model.FieldDef;
import com.bw.pdfixit.template.model.Layout;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns a letter into what the engine prints ({@link DocumentContent}) and generates the PDF: the pages from the
 * template ({@link TemplateEngine}), PDF/A-3u, with the data of the letter attached ({@link LetterData#FILE}).
 */
public final class LetterRenderer {

    /**
     * The level of a letter. It is PDF/A-3 because of the attached data.
     */
    public static final PdfStandardProfile LEVEL = PdfStandardProfile.PDFA_3U;

    private LetterRenderer() {
    }

    /**
     * The texts that may contain fields.
     */
    private static final List<String> TEMPLATE_TEXTS = List.of("subject", "salutation", "body", "closing");

    /**
     * What the engine prints for a letter. A text with an error in its fields is printed as it is, see
     * {@link #check}.
     *
     * @param language The printed language.
     */
    public static DocumentContent content(LetterData d, Locale language) {
        DocumentContent c = new DocumentContent();
        InvoiceRenderer.putParties(c, d.sender, d.recipient, language);
        if (d.date != null) {
            c.values.put("date",
                    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(language).format(d.date));
            c.dates.put("date", d.date);
        }
        put(c, "yourReference", d.yourReference);
        put(c, "ourReference", d.ourReference);
        put(c, "signer", d.signer);
        // The texts last: their fields are the values above.
        Map<String, String> texts = texts(d);
        Map<String, FieldDef.Format> fields = FieldCatalog.of(LetterDocument.ID).textFields();
        for (String id : TEMPLATE_TEXTS) {
            String text = texts.get(id);
            if (text == null || text.isBlank())
                continue;
            try {
                text = TextTemplate.parse(text, fields).fill(c.values, c.dates, c.amounts, language);
            } catch (IllegalArgumentException e) {
                // Printed as it is, the check tells.
            }
            put(c, id, text);
        }
        return c;
    }

    private static Map<String, String> texts(LetterData d) {
        Map<String, String> texts = new HashMap<>();
        texts.put("subject", d.subject);
        texts.put("salutation", d.salutation);
        texts.put("body", d.body);
        texts.put("closing", d.closing);
        return texts;
    }

    private static void put(DocumentContent c, String id, String value) {
        if (value != null && !value.isBlank())
            c.values.put(id, value.strip());
    }

    /**
     * What is wrong with the letter: errors in the fields of its texts, and a recipient without name.
     *
     * @return The messages, empty if there is nothing.
     */
    public static List<String> check(LetterData d) {
        List<String> problems = new ArrayList<>();
        if (d.recipient.name == null || d.recipient.name.isBlank())
            problems.add(I18n.t("letter.check.recipient"));
        Map<String, String> texts = texts(d);
        Map<String, FieldDef.Format> fields = FieldCatalog.of(LetterDocument.ID).textFields();
        for (String id : TEMPLATE_TEXTS) {
            String text = texts.get(id);
            if (text == null)
                continue;
            try {
                TextTemplate.parse(text, fields);
            } catch (IllegalArgumentException e) {
                problems.add(I18n.t("letter.check.fields", I18n.t("letter." + id), e.getMessage()));
            }
        }
        return problems;
    }

    /**
     * Makes the pages of a letter with the imported fonts of the user, see {@link #render(byte[], Layout, LetterData,
     * Locale, List)}.
     */
    public static TemplateEngine.Result render(byte[] letterhead, Layout layout, LetterData data, Locale language)
            throws IOException {
        return render(letterhead, layout, data, language, ImportedFonts.fonts());
    }

    /**
     * Makes the pages of a letter (without the attached data, e.g. for a preview). If the letter needs a following
     * page and the template doesn't say where it comes from, it is an empty page.
     */
    public static TemplateEngine.Result render(byte[] letterhead, Layout layout, LetterData data, Locale language,
                                               List<ImportedFont> fonts) throws IOException {
        DocumentContent content = content(data, language);
        TemplateEngine.Result r = TemplateEngine.render(letterhead, layout, content, language, LEVEL, fonts);
        if (!r.choiceNeeded())
            return r;
        Layout blank = Layout.fromJson(layout.toJson());
        blank.continuation = Layout.Continuation.BLANK;
        r = TemplateEngine.render(letterhead, blank, content, language, LEVEL, fonts);
        List<Problem> problems = new ArrayList<>(r.problems());
        problems.add(new Problem(Problem.Severity.INFO, I18n.t("letter.blankFollowing"), null));
        return new TemplateEngine.Result(r.pdf(), r.pageCount(), problems, false, r.placements(), r.pictures());
    }

    /**
     * The generated letter.
     *
     * @param pdf    The letter, null if the engine reported errors.
     * @param render The result of the engine.
     */
    public record Generated(byte[] pdf, TemplateEngine.Result render) {
    }

    /**
     * Generates a letter: the pages, the document information (title is the subject, author the sender) and the data
     * attached.
     */
    public static Generated generate(byte[] letterhead, Layout layout, LetterData data, Locale language)
            throws IOException {
        TemplateEngine.Result r = render(letterhead, layout, data, language);
        if (r.hasErrors() || r.pdf() == null)
            return new Generated(null, r);
        return new Generated(finish(r.pdf(), data, language), r);
    }

    /**
     * Writes the document information and attaches the data to the pages of a letter.
     */
    static byte[] finish(byte[] pdf, LetterData data, Locale language) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String program = AboutInfo.NAME + " " + BuildVersion.VERSION;
            String subject = content(data, language).values.get("subject");
            String title = subject != null ? subject.replace('\n', ' ') : I18n.t(language, "letter.title");
            DocumentInformation.apply(doc, new DocumentInformation.Values(title, data.sender.name, null, null,
                    program, program));
            attach(doc, data.toJson());
            ByteArrayOutputStream os = new ByteArrayOutputStream(pdf.length + 8192);
            doc.save(os);
            return os.toByteArray();
        }
    }

    /**
     * Attaches the data as an associated file of the document, as PDF/A-3 demands: listed in /AF of the catalog, with
     * the relationship "Source" (the letter is made from it) and its MIME type.
     */
    private static void attach(PDDocument doc, byte[] json) throws IOException {
        PDEmbeddedFile file = new PDEmbeddedFile(doc, new ByteArrayInputStream(json), COSName.FLATE_DECODE);
        file.setSubtype("application/json");
        file.setSize(json.length);
        file.setModDate(Calendar.getInstance());
        PDComplexFileSpecification spec = new PDComplexFileSpecification();
        spec.setFile(LetterData.FILE);
        spec.setFileUnicode(LetterData.FILE);
        spec.setFileDescription("Letter data");
        spec.setEmbeddedFile(file);
        spec.setEmbeddedFileUnicode(file);
        spec.getCOSObject().setName("AFRelationship", "Source");

        PDDocumentNameDictionary names = doc.getDocumentCatalog().getNames();
        if (names == null) {
            names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            doc.getDocumentCatalog().setNames(names);
        }
        Map<String, PDComplexFileSpecification> files = new HashMap<>();
        if (names.getEmbeddedFiles() != null)
            collect(names.getEmbeddedFiles(), files);
        files.put(LetterData.FILE, spec);
        PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
        tree.setNames(files);
        names.setEmbeddedFiles(tree);

        COSName af = COSName.getPDFName("AF");
        COSArray list = doc.getDocumentCatalog().getCOSObject().getCOSArray(af);
        if (list == null) {
            list = new COSArray();
            doc.getDocumentCatalog().getCOSObject().setItem(af, list);
        }
        list.add(spec);
    }

    private static void collect(PDNameTreeNode<PDComplexFileSpecification> node,
                                Map<String, PDComplexFileSpecification> files) throws IOException {
        if (node.getNames() != null)
            files.putAll(node.getNames());
        if (node.getKids() != null)
            for (PDNameTreeNode<PDComplexFileSpecification> kid : node.getKids())
                collect(kid, files);
    }

    /**
     * Reads the data of a letter that this program generated.
     *
     * @return The data, null if the PDF has none.
     * @throws IOException If the PDF can't be read, or the data is damaged ({@link LetterData.LetterException}).
     */
    public static LetterData read(byte[] pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDDocumentNameDictionary names = doc.getDocumentCatalog().getNames();
            if (names == null || names.getEmbeddedFiles() == null)
                return null;
            Map<String, PDComplexFileSpecification> files = new HashMap<>();
            collect(names.getEmbeddedFiles(), files);
            PDComplexFileSpecification spec = files.get(LetterData.FILE);
            PDEmbeddedFile file = spec == null ? null : spec.getEmbeddedFile();
            return file == null ? null : LetterData.fromJson(file.toByteArray());
        }
    }
}
