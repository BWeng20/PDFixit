package com.bw.pdfixit.ui.letter;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.letter.LetterData;
import com.bw.pdfixit.ui.wizard.Wizard;
import com.bw.pdfixit.ui.wizard.WizardHost;

/**
 * A letter on a letter template, after DIN 5008, with a preview: see {@link LetterDialog}.
 */
public final class LetterWizard implements Wizard {

    @Override
    public String title() {
        return I18n.t("wizard.letter.title");
    }

    @Override
    public String description() {
        return I18n.t("wizard.letter.description");
    }

    @Override
    public String icon() {
        return "svg/card-letter";
    }

    @Override
    public void start(WizardHost host) {
        LetterDialog.show(host);
    }

    /**
     * Starts with a letter that is written already in part, e.g. a payment reminder. Values that are null keep the
     * defaults.
     */
    public void start(WizardHost host, LetterData data) {
        LetterDialog.show(host, data);
    }
}
