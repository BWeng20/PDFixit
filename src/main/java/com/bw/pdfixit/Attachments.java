package com.bw.pdfixit;

import com.bw.pdfixit.invoice.EInvoice;
import com.bw.pdfixit.letter.LetterData;
import com.bw.pdfixit.template.TemplateFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.common.filespecification.PDFileSpecification;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The files attached to a PDF that PDFixit doesn't show elsewhere: not the invoice data (see {@link EInvoice}) and not
 * the data PDFixit attaches to its letters and templates. Attachments of the document and those of file attachment
 * annotations on the pages are listed.
 */
public final class Attachments {

    /**
     * File types a system program would run, not show: they are only saved, never opened from a PDF.
     */
    private static final Set<String> EXECUTABLE = Set.of("exe", "com", "bat", "cmd", "msi", "msp", "ps1", "psm1", "vbs",
            "vbe", "js", "jse", "wsf", "wsh", "scr", "pif", "lnk", "url", "hta", "jar", "cpl", "reg", "dll", "msc", "inf",
            "sh", "bash", "command", "app", "deb", "rpm", "appimage", "py", "pyw", "pl", "rb", "chm", "application",
            "appref-ms", "settingcontent-ms", "library-ms", "iso", "img", "vhd", "vhdx");

    /**
     * An attached file.
     *
     * @param name        Its file name.
     * @param description The description, null if it has none.
     * @param size        The size in bytes, -1 if unknown.
     * @param modified    When it was changed, null if unknown.
     * @param page        The page of its annotation, 0 for an attachment of the document.
     * @param spec        Where the file is in the document.
     */
    public record Attachment(String name, String description, long size, Calendar modified, int page,
                             PDComplexFileSpecification spec) {

        /**
         * @return The content, null if the file isn't embedded.
         */
        public byte[] content() throws IOException {
            PDEmbeddedFile file = embedded(spec);
            return file == null ? null : file.toByteArray();
        }

        /**
         * @return True if a system program would run the file instead of showing it.
         */
        public boolean isExecutable() {
            int dot = name.lastIndexOf('.');
            return dot >= 0 && EXECUTABLE.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT).trim());
        }
    }

    private Attachments() {
    }

    /**
     * @return The attachments of the document and of its pages that PDFixit doesn't show elsewhere, in document order.
     * The caller holds the lock of the document.
     */
    public static List<Attachment> list(PDDocument document) throws IOException {
        List<Attachment> result = new ArrayList<>();
        PDDocumentNameDictionary names = document.getDocumentCatalog().getNames();
        if (names != null)
            collect(names.getEmbeddedFiles(), result);
        int pageNb = 0;
        for (PDPage page : document.getPages()) {
            pageNb++;
            for (PDAnnotation annotation : page.getAnnotations()) {
                if (annotation instanceof PDAnnotationFileAttachment fa) {
                    PDFileSpecification file = fa.getFile();
                    if (file instanceof PDComplexFileSpecification spec && embedded(spec) != null)
                        add(spec, pageNb, result);
                }
            }
        }
        return result;
    }

    private static void collect(PDNameTreeNode<PDComplexFileSpecification> node, List<Attachment> result)
            throws IOException {
        if (node == null)
            return;
        Map<String, PDComplexFileSpecification> entries = node.getNames();
        if (entries != null) {
            for (PDComplexFileSpecification spec : entries.values())
                add(spec, 0, result);
        }
        List<PDNameTreeNode<PDComplexFileSpecification>> kids = node.getKids();
        if (kids != null) {
            for (PDNameTreeNode<PDComplexFileSpecification> kid : kids)
                collect(kid, result);
        }
    }

    private static void add(PDComplexFileSpecification spec, int page, List<Attachment> result) {
        if (spec == null)
            return;
        String name = spec.getFilename();
        if (name == null || name.isBlank())
            name = "attachment";
        if (page == 0 && isKnown(name))
            return;
        PDEmbeddedFile file = embedded(spec);
        long size = -1;
        Calendar modified = null;
        if (file != null) {
            size = file.getSize();
            if (size < 0)
                size = file.getCOSObject().getLength();
            try {
                modified = file.getModDate();
            } catch (IOException e) {
                // A broken date: shown as unknown.
            }
        }
        result.add(new Attachment(name, spec.getFileDescription(), size, modified, page, spec));
    }

    /**
     * @return True for files PDFixit shows elsewhere: the invoice data and the data of its letters and templates.
     */
    private static boolean isKnown(String name) {
        return EInvoice.isInvoiceName(name) || name.equals(LetterData.FILE) || name.equals(TemplateFile.LAYOUT_FILE);
    }

    private static PDEmbeddedFile embedded(PDComplexFileSpecification spec) {
        PDEmbeddedFile file = spec.getEmbeddedFileUnicode();
        if (file == null)
            file = spec.getEmbeddedFile();
        if (file == null)
            file = spec.getEmbeddedFileUnix();
        if (file == null)
            file = spec.getEmbeddedFileMac();
        if (file == null)
            file = spec.getEmbeddedFileDos();
        return file;
    }
}
