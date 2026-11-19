package com.bw.pdfixit.ui.wizard;

import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.Role;

import java.awt.Window;
import java.nio.file.Path;

/**
 * The window a wizard runs in, and what it gives the wizard: the main window of PDFixit or the one of the Invoice Manager. The
 * wizards only use this, so they work in both.
 */
public interface WizardHost {

    /**
     * The window the dialogs of the wizard belong to.
     */
    Window window();

    /**
     * The presets offered for a role, in the format of {@link InvoiceData#partiesFile()}. PDFixit has one file for
     * both, a business its identities for the seller and its address book for the buyer.
     */
    Path partiesFile(Role role);

    /**
     * Fills in what the host knows about a new invoice, e.g. the next invoice number of a business.
     */
    void prepareInvoice(InvoiceData data);

    /**
     * Takes a document the wizard made.
     *
     * @return False if the user declined, e.g. to replace the open document, or it couldn't be stored. The wizard then
     * stays open.
     */
    boolean openGenerated(byte[] pdf);

    /**
     * Opens an existing PDF.
     *
     * @return False if it wasn't opened.
     */
    boolean openFile(Path file);
}
