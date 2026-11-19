package com.bw.pdfixit.template;

import com.bw.pdfixit.template.model.Layout;

import java.io.IOException;
import java.nio.file.Path;

/**
 * The answer to the question "The document needs more than one page, the template has one": where do the following
 * pages come from. No UI involved, the dialog belongs to the wizard.
 */
public final class ContinuationChoice {

    private ContinuationChoice() {
    }

    /**
     * Sets the source of the following pages in the layout (in memory).
     *
     * @param source     {@link Layout.Continuation#PAGE1}, {@link Layout.Continuation#BLANK} or
     *                   {@link Layout.Continuation#PDF}.
     * @param pdf        The PDF whose first page is used, only for {@link Layout.Continuation#PDF}.
     * @param letterhead The pages of the template, see {@link TemplateFile.Template#letterhead()}.
     */
    public static void apply(Layout layout, Layout.Continuation source, byte[] pdf, byte[] letterhead)
            throws IOException {
        if (source == Layout.Continuation.PDF && pdf == null)
            throw new IllegalArgumentException("A PDF is needed");
        new PaperSetup(layout, letterhead, BlankTemplate.isEmpty(letterhead)).setContinuation(source, pdf);
    }

    /**
     * Sets the source and stores it in the template file, so the question is not asked again.
     *
     * @param file     The template file.
     * @param password The password of the template, null if it has none.
     */
    public static void applyAndRemember(Layout layout, Layout.Continuation source, byte[] pdf, byte[] letterhead,
                                        Path file, String password) throws IOException {
        apply(layout, source, pdf, letterhead);
        TemplateFile.write(file, letterhead, layout, password);
    }
}
