package com.bw.pdfixit.ui.invoicelist;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.ui.wizard.Wizard;
import com.bw.pdfixit.ui.wizard.WizardHost;

/**
 * The invoice overview: the e-invoices of a folder in a table, with filter and totals, see {@link InvoiceListDialog}.
 */
public final class InvoiceListWizard implements Wizard {

    @Override
    public String title() {
        return I18n.t("wizard.invoiceList.title");
    }

    @Override
    public String description() {
        return I18n.t("wizard.invoiceList.description");
    }

    @Override
    public String icon() {
        return "svg/card-invoice-list";
    }

    @Override
    public void start(WizardHost host) {
        InvoiceListDialog.show(host);
    }
}
