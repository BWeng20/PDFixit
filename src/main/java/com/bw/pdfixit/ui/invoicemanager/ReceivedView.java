package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoice.InvoiceFiles;
import com.bw.pdfixit.invoice.InvoiceStatus;
import com.bw.pdfixit.invoice.InvoiceStatus.State;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.TransferHandler;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.ActionEvent;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The invoices the business received: imported from files (also by dropping them here), checked, and kept in the
 * folder of the business. The user notes when one was paid.
 */
final class ReceivedView extends JPanel {

    private final InvoiceManagerWindow window;
    private final InvoiceTable table;
    private final JLabel totals = new JLabel(" ");
    private Map<Path, InvoiceStatus> statuses = Map.of();
    private final Action paid;
    private final Action unpaid;

    ReceivedView(InvoiceManagerWindow window) {
        super(new BorderLayout(0, 8));
        this.window = window;
        setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        table = new InvoiceTable(window, InvoiceTable.NUMBER, InvoiceTable.DATE, InvoiceTable.DUE, InvoiceTable.SELLER,
                InvoiceTable.GROSS, InvoiceTable.OPEN, InvoiceTable.STATUS, InvoiceTable.CURRENCY, InvoiceTable.TYPE,
                InvoiceTable.FILES, InvoiceTable.NOTE);
        table.setColumnName(InvoiceTable.SELLER, I18n.t("manager.col.supplier"));
        paid = new AbstractAction(I18n.t("manager.received.paid")) {
            @Override
            public void actionPerformed(ActionEvent e) {
                InvoiceFiles i = table.selectedInvoice();
                if (i != null)
                    window.settleReceived(i, true);
            }
        };
        unpaid = new AbstractAction(I18n.t("manager.received.unpaid")) {
            @Override
            public void actionPerformed(ActionEvent e) {
                InvoiceFiles i = table.selectedInvoice();
                if (i != null)
                    window.settleReceived(i, false);
            }
        };
        JMenuItem show = new JMenuItem(I18n.t("manager.showInFolder"));
        show.addActionListener(e -> {
            InvoiceFiles i = table.selectedInvoice();
            if (i != null)
                window.showInFolder(i.files().get(0));
        });
        table.addMenuItems(new JMenuItem(paid), new JMenuItem(unpaid), show);

        JButton importFiles = new JButton(I18n.t("manager.received.import"));
        importFiles.setToolTipText(I18n.t("manager.received.import.tip"));
        importFiles.addActionListener(e -> window.importReceived(null));
        JButton folder = new JButton(I18n.t("manager.openFolder"));
        folder.addActionListener(e -> window.openReceivedFolder());
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        left.add(importFiles);
        left.add(new JButton(paid));
        left.add(new JButton(unpaid));
        JPanel right = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        right.add(folder);
        JPanel top = new JPanel(new BorderLayout());
        top.add(left, BorderLayout.CENTER);
        top.add(right, BorderLayout.EAST);
        add(top, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(table);
        TransferHandler drop = new TransferHandler() {
            @Override
            public boolean canImport(TransferSupport support) {
                return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }

            @Override
            public boolean importData(TransferSupport support) {
                try {
                    List<?> files = (List<?>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    List<Path> paths = new ArrayList<>();
                    for (Object f : files)
                        if (f instanceof File file && file.isFile())
                            paths.add(file.toPath());
                    // After the drop is finished: the import shows messages.
                    javax.swing.SwingUtilities.invokeLater(() -> window.importReceived(paths));
                    return !paths.isEmpty();
                } catch (Exception e) {
                    return false;
                }
            }
        };
        table.setTransferHandler(drop);
        scroll.setTransferHandler(drop);
        add(scroll, BorderLayout.CENTER);
        JLabel hint = new JLabel(I18n.t("manager.received.hint"));
        JPanel bottom = new JPanel(new BorderLayout(12, 0));
        bottom.add(totals, BorderLayout.CENTER);
        bottom.add(hint, BorderLayout.EAST);
        add(bottom, BorderLayout.SOUTH);
        table.getSelectionModel().addListSelectionListener(e -> updateActions());
        updateActions();
    }

    /**
     * @param statuses Open, overdue or paid, see {@link InvoiceManagerWindow}.
     */
    void setInvoices(Path folder, List<InvoiceFiles> invoices, Map<Path, InvoiceStatus> statuses) {
        this.statuses = statuses;
        table.setFolder(folder);
        table.setStatuses(statuses);
        table.setInvoices(invoices);
        totals.setText(InvoicesView.totals(invoices, statuses));
        updateActions();
    }

    private void updateActions() {
        InvoiceFiles i = table.selectedInvoice();
        InvoiceStatus s = i == null ? null : statuses.get(i.data().file());
        paid.setEnabled(s != null && s.state() != State.PAID);
        unpaid.setEnabled(s != null && s.state() == State.PAID);
    }
}
