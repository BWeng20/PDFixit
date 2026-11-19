package com.bw.pdfixit.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.ui.InstanceLink;
import com.bw.pdfixit.ui.UI;
import com.bw.pdfixit.ui.invoicemanager.InvoiceManagerWindow;

import javax.swing.SwingUtilities;
import java.awt.Frame;
import java.awt.Rectangle;
import java.nio.file.Path;

/**
 * PDFixit Invoice Manager: invoices, letters and contacts of businesses, each in a folder of its own. An app of its own with a
 * launcher of its own ({@link InvoiceManagerLauncher}), but it runs in one program with the PDF windows of PDFixit: if one of
 * them is open, a start of the Invoice Manager opens its window there. It uses the same settings, wizards and templates.
 */
public final class InvoiceManagerApp {

    /**
     * The window, null until it is made, disposed when it was closed (only used on the event dispatch thread).
     */
    private static InvoiceManagerWindow window;

    private InvoiceManagerApp() {
    }

    public static void main(String[] args) {
        I18n.init();
        SwingUtilities.invokeLater(() -> {
            open();
            // Requests of other starts that came while the program was starting.
            InstanceLink.ready();
        });
    }

    /**
     * Another start of the Invoice Manager, see {@link InstanceLink}: the window comes to the front, or it is made if it isn't
     * open (e.g. only PDF windows are). On the event dispatch thread.
     */
    public static void openFromOtherStart() {
        if (window == null || !window.isDisplayable()) {
            open();
            return;
        }
        if ((window.getExtendedState() & Frame.ICONIFIED) != 0)
            window.setExtendedState(window.getExtendedState() & ~Frame.ICONIFIED);
        window.toFront();
        window.requestFocus();
    }

    /**
     * Makes the window anew if it is open, e.g. after the language was changed: with the business, the tab, the place and
     * the size it had. On the event dispatch thread.
     */
    public static void restart() {
        if (window == null || !window.isDisplayable())
            return;
        InvoiceManagerWindow old = window;
        Path folder = old.folder();
        int tab = old.selectedTab();
        Rectangle bounds = old.getBounds();
        int state = old.getExtendedState();
        // Still open for the program: not counted as closed.
        old.release();
        window = new InvoiceManagerWindow();
        window.setBounds(bounds);
        window.setExtendedState(state);
        window.setVisible(true);
        if (folder != null)
            window.open(folder);
        window.selectTab(tab);
    }

    private static void open() {
        UI.setupLookAndFeel();
        UI.windowOpened();
        window = new InvoiceManagerWindow();
        window.setVisible(true);
        window.openLast();
    }
}
