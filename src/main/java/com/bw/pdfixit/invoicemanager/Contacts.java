package com.bw.pdfixit.invoicemanager;

import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.Party;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Operations on address books (lists of parties in the format of
 * {@link com.bw.pdfixit.invoice.InvoiceData#partiesFile()}) that don't need a user interface.
 */
public final class Contacts {

    private Contacts() {
    }

    /**
     * Copies parties into an address book, e.g. from the global presets into the one of a business. An entry with the
     * same name and label is updated, the others are added. Nothing is copied automatically, the user chooses.
     *
     * @param selected          The parties to copy.
     * @param target            The address book, changed.
     * @param ownCustomerNumbers True if the target gives the customer numbers itself (a business): an updated entry keeps
     *                          its number, an added one gets none (it gets the next one of the business).
     * @return The number of added entries.
     */
    public static int copy(List<Party> selected, List<Party> target, boolean ownCustomerNumbers) {
        int added = 0;
        for (Party p : selected) {
            Party existing = null;
            for (Party t : target)
                if (t.sameIdentity(p)) {
                    existing = t;
                    break;
                }
            if (existing != null) {
                String customerId = existing.customerId;
                existing.copyFrom(p);
                if (ownCustomerNumbers)
                    existing.customerId = customerId;
            } else {
                Party c = p.copy();
                if (ownCustomerNumbers)
                    c.customerId = null;
                target.add(c);
                ++added;
            }
        }
        return added;
    }

    /**
     * The invoices to a contact. If both have a customer number (the contact's one and the buyer identifier of the
     * invoice, BT-46) they must be the same, else the names must be the same (ignoring case).
     */
    public static List<InvoiceFiles> invoicesOf(Party contact, List<InvoiceFiles> invoices) {
        List<InvoiceFiles> result = new ArrayList<>();
        for (InvoiceFiles i : invoices)
            if (i.data().isReadable() && belongsTo(contact, i.data()))
                result.add(i);
        return result;
    }

    static boolean belongsTo(Party contact, InvoiceEntry e) {
        String id = norm(contact.customerId);
        String buyerId = norm(e.buyerId());
        if (!id.isEmpty() && !buyerId.isEmpty())
            return id.equals(buyerId);
        return Party.sameName(contact.name, e.buyer());
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
