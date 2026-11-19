package com.bw.pdfixit.invoicemanager;

import com.bw.pdfixit.ui.InstanceLink;

import java.util.List;

/**
 * Start of PDFixit Invoice Manager by its launcher (PDFixit-Invoices.exe). If the program runs already (the Invoice Manager or a PDF
 * window), it opens the window of the Invoice Manager or brings it to the front, and this start ends; else {@link InvoiceManagerApp}
 * starts.<br>
 * Keep this class small: it must not refer to more than {@link InstanceLink} and {@link InvoiceManagerApp}, so a start that
 * hands over loads nothing else of the program.
 */
public final class InvoiceManagerLauncher {

    private InvoiceManagerLauncher() {
    }

    public static void main(String[] args) {
        if (InstanceLink.handOverOrListen(InstanceLink.APP_INVOICE_MANAGER, List.of()))
            System.exit(0);
        InvoiceManagerApp.main(args);
    }
}
