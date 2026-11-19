package com.bw.pdfixit.ui.invoice;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.ui.LafStyle;

import javax.swing.JLabel;

/**
 * Due date, payment terms and payment reference; the bank account is part of the seller. The tab "Payment" of the {@link InvoiceEditor}.
 */
class PaymentPanel extends FormPanel {

    PaymentPanel(InvoiceFields fields) {
        super(true);
        compactRow(I18n.t("invoice.dueDate"), fields.dueDate());
        row(I18n.t("invoice.paymentTerms"), fields.paymentTerms());
        row(I18n.t("paymentCode.text"), fields.paymentReference());
        JLabel hint = new JLabel(I18n.t("editor.bankHint"));
        LafStyle.foreground(hint, "Label.disabledForeground");
        row("", hint);
    }
}
