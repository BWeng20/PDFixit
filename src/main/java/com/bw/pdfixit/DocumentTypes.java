package com.bw.pdfixit;

import com.bw.pdfixit.invoice.InvoiceDocument;
import com.bw.pdfixit.letter.LetterDocument;
import com.bw.pdfixit.template.BlankTemplate;
import com.bw.pdfixit.template.DocumentType;
import com.bw.pdfixit.template.model.Layout;

import java.nio.file.Path;
import java.util.List;

/**
 * The kinds of documents the program prints with templates. A new kind is added here.
 */
public final class DocumentTypes {

    public static final InvoiceDocument INVOICE = new InvoiceDocument();
    public static final LetterDocument LETTER = new LetterDocument();

    /**
     * In the order of the menus.
     */
    public static final List<DocumentType> ALL = List.of(INVOICE, LETTER);

    private DocumentTypes() {
    }

    /**
     * The kind of document of an id.
     *
     * @return The kind, null if there is none of that id.
     */
    public static DocumentType of(String id) {
        for (DocumentType t : ALL)
            if (t.id.equals(id))
                return t;
        return null;
    }

    /**
     * The kind of document a layout is made for. Layouts are only read for kinds that have fields, so there is one.
     */
    public static DocumentType of(Layout layout) {
        DocumentType t = of(layout.document);
        if (t == null)
            throw new IllegalArgumentException("No kind of document " + layout.document);
        return t;
    }

    /**
     * Checks if a file is the generated template for a page without letterhead of any kind.
     */
    public static boolean isBlank(Path file) {
        for (DocumentType t : ALL)
            if (BlankTemplate.isBlank(t, file))
                return true;
        return false;
    }
}
