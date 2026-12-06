package com.bw.pdfixit.ui.invoice;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.invoice.Party;
import com.bw.pdfixit.ui.wizard.Wizard;
import com.bw.pdfixit.ui.wizard.WizardHost;

/**
 * The E-Invoice wizard: a new invoice on a letterhead template or on an empty page, an invoice attached to an existing
 * PDF, or an invoice from an XML file; seller, buyer, items, payment, template and review in seven steps. The steps
 * are made by {@link InvoiceWizardSession}.
 */
public final class EInvoiceWizard implements Wizard {

    @Override
    public String title() {
        return I18n.t("wizard.invoice.title");
    }

    @Override
    public String description() {
        return I18n.t("wizard.invoice.description");
    }

    @Override
    public String icon() {
        return "svg/card-invoice";
    }

    @Override
    public void start(WizardHost host) {
        new InvoiceWizardSession(host).run(host.window());
    }

    /**
     * Starts with the given data instead of a new invoice, e.g. a cancellation invoice.
     *
     * @param data What {@link InvoiceData#fromXml} read, with the changes of the caller.
     * @param name What the data is, shown in the first step.
     */
    public void start(WizardHost host, InvoiceData data, String name) {
        new InvoiceWizardSession(host, data, name).run(host.window());
    }

    /**
     * Starts a new invoice to the buyer.
     */
    public void start(WizardHost host, Party buyer) {
        new InvoiceWizardSession(host, buyer).run(host.window());
    }
}
