package com.bw.pdfixit.letter;

import com.bw.pdfixit.template.DocumentContent;
import com.bw.pdfixit.template.DocumentType;

import java.util.Locale;

/**
 * The letter as a kind of document: its fields, layouts and settings are the resources in {@code /documents/letter/}.
 * The sender and the recipient have the ids of seller and buyer.
 */
public final class LetterDocument extends DocumentType {

    public static final String ID = "letter";

    public LetterDocument() {
        super(ID);
    }

    @Override
    public DocumentContent sample(boolean following, int items, Locale language) {
        return LetterRenderer.content(SampleLetter.create(following), language);
    }
}
