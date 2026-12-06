package com.bw.pdfixit.ui;

import com.bw.pdfixit.Attachments;
import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Log;
import com.bw.pdfixit.Preferences;
import com.bw.pdfixit.model.DocumentProxy;
import com.bw.pdfixit.toast.ToastType;
import com.bw.pdfixit.ui.invoicelist.InvoiceTable;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The files attached to the document that PDFixit doesn't show elsewhere, see {@link Attachments}: a list with name,
 * description and size, and buttons to open and save them. A double-click opens a file in the program the system has
 * for it; files that program would run are only saved.
 */
final class AttachmentsPanel extends JPanel {

    private final UI ui;
    private final List<Attachments.Attachment> attachments = new ArrayList<>();
    private DocumentProxy proxy;
    private final JLabel info = new JLabel(" ");
    private final JTable table;
    private final JButton open = new JButton(I18n.t("ui.attachments.open"));
    private final JButton save = new JButton(I18n.t("ui.attachments.save"));
    private final JButton saveAll = new JButton(I18n.t("ui.attachments.saveAll"));

    private final AbstractTableModel model = new AbstractTableModel() {
        @Override
        public int getRowCount() {
            return attachments.size();
        }

        @Override
        public int getColumnCount() {
            return 3;
        }

        @Override
        public String getColumnName(int column) {
            return I18n.t("ui.attachments.col." + column);
        }

        @Override
        public Object getValueAt(int row, int column) {
            Attachments.Attachment a = attachments.get(row);
            return switch (column) {
                case 0 -> a.page() > 0 ? I18n.t("ui.attachments.onPage", a.name(), a.page()) : a.name();
                case 1 -> a.description() == null ? "" : a.description();
                default -> a.size() < 0 ? "" : sizeText(a.size());
            };
        }
    };

    AttachmentsPanel(UI ui) {
        super(new BorderLayout(0, 5));
        this.ui = ui;
        setBorder(BoxBorder.create(I18n.t("ui.border.attachments")));

        table = new JTable(model) {
            @Override
            public String getToolTipText(MouseEvent e) {
                int row = rowAtPoint(e.getPoint());
                return row < 0 ? null : tooltip(attachments.get(convertRowIndexToModel(row)));
            }
        };
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setFillsViewportHeight(true);
        table.setAutoCreateRowSorter(true);
        DefaultTableCellRenderer right = new DefaultTableCellRenderer();
        right.setHorizontalAlignment(SwingConstants.RIGHT);
        table.getColumnModel().getColumn(2).setCellRenderer(right);
        table.getColumnModel().getColumn(0).setPreferredWidth(160);
        table.getColumnModel().getColumn(1).setPreferredWidth(140);
        table.getColumnModel().getColumn(2).setPreferredWidth(60);
        table.getSelectionModel().addListSelectionListener(e -> updateButtons());
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && table.rowAtPoint(e.getPoint()) >= 0)
                    openSelected();
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        int rowHeight = table.getRowHeight();
        scroll.setPreferredSize(new Dimension(360, rowHeight * 7 + table.getTableHeader().getPreferredSize().height + 4));

        // Gray and italic like other hints.
        LafStyle.font(info, "Panel.font", Font.ITALIC, 1f);
        LafStyle.foreground(info, "Label.disabledForeground");
        info.setBorder(BorderFactory.createEmptyBorder(0, 5, 0, 5));

        open.setToolTipText(I18n.t("ui.attachments.open.tip"));
        save.setToolTipText(I18n.t("ui.attachments.save.tip"));
        open.addActionListener(e -> openSelected());
        save.addActionListener(e -> saveSelected());
        saveAll.addActionListener(e -> saveAll());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(open);
        buttons.add(Box.createHorizontalStrut(5));
        buttons.add(save);
        buttons.add(Box.createHorizontalStrut(5));
        buttons.add(saveAll);

        JPanel inner = new JPanel(new BorderLayout(0, 5));
        inner.setOpaque(false);
        inner.setBorder(BorderFactory.createEmptyBorder(0, 5, 5, 5));
        inner.add(scroll, BorderLayout.CENTER);
        inner.add(buttons, BorderLayout.SOUTH);
        add(info, BorderLayout.NORTH);
        add(inner, BorderLayout.CENTER);
        setAttachments(null, List.of());
    }

    /**
     * Shows the attachments of this document.
     *
     * @param proxy The document they belong to, null if there is none.
     */
    void setAttachments(DocumentProxy proxy, List<Attachments.Attachment> list) {
        this.proxy = proxy;
        attachments.clear();
        attachments.addAll(list);
        model.fireTableDataChanged();
        if (proxy == null || proxy.getDocument() == null)
            info.setText(I18n.t("ui.attachments.noDocument"));
        else if (list.isEmpty())
            info.setText(I18n.t("ui.attachments.none"));
        else
            info.setText(I18n.t("ui.attachments.count", list.size()));
        info.setToolTipText(I18n.t("ui.attachments.notListed"));
        if (!list.isEmpty())
            table.setRowSelectionInterval(0, 0);
        updateButtons();
    }

    private void updateButtons() {
        int selected = table.getSelectedRowCount();
        open.setEnabled(selected == 1);
        save.setEnabled(selected > 0);
        saveAll.setEnabled(!attachments.isEmpty());
    }

    private List<Attachments.Attachment> selected() {
        List<Attachments.Attachment> result = new ArrayList<>();
        for (int row : table.getSelectedRows())
            result.add(attachments.get(table.convertRowIndexToModel(row)));
        return result;
    }

    private static String tooltip(Attachments.Attachment a) {
        StringBuilder sb = new StringBuilder("<html><b>").append(escape(a.name())).append("</b>");
        if (a.description() != null && !a.description().isBlank())
            sb.append("<br>").append(escape(a.description()));
        if (a.page() > 0)
            sb.append("<br>").append(escape(I18n.t("ui.attachments.page", a.page())));
        if (a.modified() != null)
            sb.append("<br>").append(escape(I18n.t("ui.attachments.modified",
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, I18n.getLocale())
                            .format(a.modified().getTime()))));
        if (a.size() >= 0)
            sb.append("<br>").append(escape(sizeText(a.size())));
        return sb.append("</html>").toString();
    }

    /**
     * Opens the selected file in the program the system has for it. A file that program would run is not opened, the
     * user can save it instead.
     */
    private void openSelected() {
        List<Attachments.Attachment> list = selected();
        if (list.size() != 1)
            return;
        Attachments.Attachment a = list.get(0);
        if (a.isExecutable()) {
            String[] options = {I18n.t("ui.attachments.save"), I18n.t("common.cancel")};
            int answer = JOptionPane.showOptionDialog(this, I18n.t("ui.attachments.executable", escape(a.name())),
                    I18n.t("ui.attachments.open"), JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null,
                    options, options[1]);
            if (answer == 0)
                saveSelected();
            return;
        }
        try {
            byte[] content = content(a);
            if (content == null)
                return;
            Path dir = Files.createTempDirectory("pdfixit-attachment-");
            Path file = dir.resolve(safeName(a.name()));
            Files.write(file, content);
            // Deleted in the reverse order: the file first, then its folder.
            dir.toFile().deleteOnExit();
            file.toFile().deleteOnExit();
            InvoiceTable.openWithSystem(this, file);
        } catch (IOException e) {
            failed(a, e);
        }
    }

    /**
     * Saves the selected files: one file under a name the user chooses, several into a folder.
     */
    private void saveSelected() {
        List<Attachments.Attachment> list = selected();
        if (list.size() == 1) {
            Attachments.Attachment a = list.get(0);
            JFileChooser chooser = chooser();
            chooser.setDialogTitle(I18n.t("ui.attachments.save"));
            chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), safeName(a.name())));
            if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION)
                return;
            Path file = chooser.getSelectedFile().toPath();
            remember(file.getParent());
            if (Files.exists(file) && !UI.askOverwrite(this, file))
                return;
            if (write(a, file))
                ui.toaster.toast(ToastType.SUCCESS, 5000, I18n.t("ui.attachments.saved", 1, escape(file.toString())));
        } else if (!list.isEmpty())
            saveInto(list);
    }

    private void saveAll() {
        saveInto(new ArrayList<>(attachments));
    }

    /**
     * Saves files into a folder the user chooses. Two attachments of the same name get different file names.
     */
    private void saveInto(List<Attachments.Attachment> list) {
        JFileChooser chooser = chooser();
        chooser.setDialogTitle(I18n.t("ui.attachments.saveAll"));
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION)
            return;
        Path dir = chooser.getSelectedFile().toPath();
        remember(dir);
        Set<String> used = new HashSet<>();
        int saved = 0;
        for (Attachments.Attachment a : list) {
            String name = unique(safeName(a.name()), used);
            Path file = dir.resolve(name);
            if (Files.exists(file) && !UI.askOverwrite(this, file))
                continue;
            if (!write(a, file))
                return;
            saved++;
        }
        if (saved > 0)
            ui.toaster.toast(ToastType.SUCCESS, 5000, I18n.t("ui.attachments.saved", saved, escape(dir.toString())));
    }

    private boolean write(Attachments.Attachment a, Path file) {
        try {
            byte[] content = content(a);
            if (content == null)
                return false;
            Files.write(file, content);
            return true;
        } catch (IOException e) {
            failed(a, e);
            return false;
        }
    }

    /**
     * @return The content of the file, read while the document isn't changed. Null if it isn't embedded (a message was
     * shown).
     */
    private byte[] content(Attachments.Attachment a) throws IOException {
        byte[] content;
        Object lock = proxy == null ? new Object() : proxy.getDocumentLock();
        synchronized (lock) {
            content = a.content();
        }
        if (content == null)
            failed(a, new IOException(I18n.t("ui.attachments.notEmbedded")));
        return content;
    }

    private void failed(Attachments.Attachment a, Exception e) {
        Log.debug("Attachment %s: %s", a.name(), e.getMessage());
        ui.toaster.toast(ToastType.ERROR, 10000, I18n.t("ui.attachments.failed", escape(a.name()),
                escape(e.getMessage() == null ? e.toString() : e.getMessage())));
    }

    private static JFileChooser chooser() {
        JFileChooser chooser = new JFileChooser();
        String lastDir = UI.getPref(Preferences.USER_PREF_LAST_PDF_DIR, null);
        if (lastDir != null)
            chooser.setCurrentDirectory(new File(lastDir));
        return chooser;
    }

    private static void remember(Path dir) {
        if (dir != null)
            Preferences.getInstance().set(Preferences.USER_PREF_LAST_PDF_DIR, dir.toString());
    }

    /**
     * @return The name without folders and without characters a file name can't have. The name comes from the PDF.
     */
    static String safeName(String name) {
        String s = name.replace('\\', '/');
        s = s.substring(s.lastIndexOf('/') + 1);
        s = s.replaceAll("[\\p{Cntrl}:*?\"<>|]", "_").trim();
        while (s.startsWith("."))
            s = s.substring(1);
        while (s.endsWith(".") || s.endsWith(" "))
            s = s.substring(0, s.length() - 1);
        return s.isEmpty() ? "attachment" : s;
    }

    private static String unique(String name, Set<String> used) {
        String result = name;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; !used.add(result.toLowerCase(Locale.ROOT)); i++)
            result = base + " (" + i + ")" + ext;
        return result;
    }

    private static String sizeText(long bytes) {
        if (bytes < 1024)
            return I18n.t("size.bytes", bytes);
        if (bytes < 1024 * 1024)
            return String.format("%.0f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
