package com.bw.pdfixit.invoice;

import com.bw.pdfixit.I18n;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * One invoice and its files, e.g. the PDF and the XML, or a folder with the invoice and its attachments.
 *
 * @param data     The invoice data, from an XML file if there is one. An entry with an error for a file that is shown
 *                 alone because it can't be read or has no invoice data, and for an invoice whose files have
 *                 different data (issue date, gross amount or currency): it has only the number and the seller then,
 *                 and is left out like a file that can't be read.
 * @param files    The files, the one the data comes from first.
 * @param withData The files with invoice data: XML files and PDF files with XML.
 */
public record InvoiceFiles(InvoiceEntry data, List<Path> files, Set<Path> withData) {

    /**
     * Groups files to invoices.
     * <ul>
     * <li>Files with invoice data, the same seller and the same invoice number are one invoice.</li>
     * <li>A file without invoice data, e.g. a PDF without XML, belongs to the invoice of a file with the same name in
     * the same folder ({@code RE-1.pdf} to {@code RE-1.xml}). Else to the invoice whose number its name starts with
     * ({@code RE-1 Lieferschein.pdf}) or one of its folders has as name ({@code RE-1/Anlage.pdf}).</li>
     * <li>Files that can't be read and invoices without number are shown alone.</li>
     * <li>PDF and XML files without invoice data that belong to no invoice are shown alone if {@code withLoose} is set.
     * Other files that belong to no invoice are left out.</li>
     * </ul>
     *
     * @param folder    The folder that was read: only the folders below it count for the names.
     * @param read      The files, in order, with what {@link InvoiceScan#read} returned: null for a file without invoice
     *                  data.
     * @param withLoose True to show PDF and XML files without invoice data that belong to no invoice, e.g. in a folder
     *                  that has only invoices.
     * @return The invoices in the order of their first file.
     */
    public static List<InvoiceFiles> group(Path folder, Map<Path, InvoiceEntry> read, boolean withLoose) {
        Map<String, Group> byKey = new LinkedHashMap<>();
        List<Group> groups = new ArrayList<>();
        List<Path> loose = new ArrayList<>();
        for (Map.Entry<Path, InvoiceEntry> en : read.entrySet()) {
            InvoiceEntry e = en.getValue();
            if (e == null) {
                loose.add(en.getKey());
                continue;
            }
            String key = key(e);
            Group g = key == null ? null : byKey.get(key);
            if (g == null) {
                g = new Group(key == null ? null : e.number().trim());
                groups.add(g);
                if (key != null)
                    byKey.put(key, g);
            }
            g.dataFiles.add(en.getKey());
            g.entries.add(e);
        }
        if (!loose.isEmpty()) {
            // The invoices by the names of their files and by their numbers, as they are in file names.
            Map<String, Group> byName = new HashMap<>();
            Map<String, Group> byNumber = new HashMap<>();
            for (Group g : byKey.values()) {
                for (Path f : g.dataFiles)
                    byName.putIfAbsent(nameKey(f.getParent(), stem(f)), g);
                byNumber.putIfAbsent(fileName(g.number).toLowerCase(Locale.ROOT), g);
            }
            for (Path file : loose) {
                Group g = byName.get(nameKey(file.getParent(), stem(file)));
                if (g == null)
                    g = byNumberInName(folder, file, byNumber);
                if (g != null)
                    g.others.add(file);
                else if (withLoose && isInvoiceFormat(file)) {
                    g = new Group(null);
                    g.dataFiles.add(file);
                    g.entries.add(InvoiceEntry.unreadable(file, I18n.t("invoiceList.noInvoiceData")));
                    groups.add(g);
                }
            }
        }
        List<InvoiceFiles> result = new ArrayList<>();
        for (Group g : groups)
            result.add(g.toInvoice());
        return result;
    }

    /**
     * Seller and number of a readable entry, null if one is missing.
     */
    private static String key(InvoiceEntry e) {
        if (!e.isReadable() || e.number() == null || e.number().isBlank())
            return null;
        String seller = e.seller() == null ? "" : e.seller().trim().toLowerCase(Locale.ROOT);
        return seller + '\n' + e.number().trim();
    }

    private static String nameKey(Path folder, String stem) {
        return folder + "\n" + stem.toLowerCase(Locale.ROOT);
    }

    /**
     * The invoice whose number the name of the file or of one of its folders below the folder that was read starts
     * with. The longest number wins, so "RE-10" is not taken for "RE-1".
     */
    private static Group byNumberInName(Path folder, Path file, Map<String, Group> byNumber) {
        Group g = byNumberAtStart(stem(file), byNumber);
        for (Path dir = file.getParent(); g == null && dir != null && !dir.equals(folder) && dir.startsWith(folder);
             dir = dir.getParent())
            g = byNumberAtStart(dir.getFileName().toString(), byNumber);
        return g;
    }

    /**
     * The invoice with the longest number the name starts with, followed by nothing or by a character that is no letter
     * or digit.
     */
    private static Group byNumberAtStart(String name, Map<String, Group> byNumber) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (int end = lower.length(); end > 0; --end)
            if (end == lower.length() || !Character.isLetterOrDigit(lower.charAt(end))) {
                Group g = byNumber.get(lower.substring(0, end));
                if (g != null)
                    return g;
            }
        return null;
    }

    /**
     * The invoice number as it is used in file names: characters a file name can't have are replaced by "_".
     */
    public static String fileName(String number) {
        return number.trim().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
    }

    private static String stem(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /**
     * True for PDF and XML files.
     */
    public static boolean isInvoiceFormat(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".pdf") || name.endsWith(".xml");
    }

    private static boolean isXml(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".xml");
    }

    /**
     * True if the invoice has the file. Files are compared, not the data: a file belongs to the same invoice also
     * when the invoice got another file.
     */
    public boolean hasFile(Path file) {
        return files.contains(file);
    }

    /**
     * The files of one invoice while grouping.
     */
    private static final class Group {
        final String number;
        final List<Path> dataFiles = new ArrayList<>();
        final List<InvoiceEntry> entries = new ArrayList<>();
        final List<Path> others = new ArrayList<>();

        Group(String number) {
            this.number = number;
        }

        InvoiceFiles toInvoice() {
            int main = 0;
            for (int i = 0; i < dataFiles.size(); ++i)
                if (isXml(dataFiles.get(i))) {
                    main = i;
                    break;
                }
            InvoiceEntry data = entries.get(main);
            boolean differs = false;
            for (InvoiceEntry e : entries)
                if (!Objects.equals(e.issueDate(), data.issueDate()) || !Objects.equals(e.currency(), data.currency())
                        || (e.gross() == null ? data.gross() != null
                        : data.gross() == null || e.gross().compareTo(data.gross()) != 0))
                    differs = true;
            List<Path> files = new ArrayList<>();
            files.add(dataFiles.get(main));
            List<Path> rest = new ArrayList<>(dataFiles);
            rest.remove(main);
            rest.addAll(others);
            rest.sort(null);
            files.addAll(rest);
            Set<Path> withData = new HashSet<>();
            for (int i = 0; i < dataFiles.size(); ++i)
                if (entries.get(i).isReadable())
                    withData.add(dataFiles.get(i));
            if (differs)
                data = new InvoiceEntry(data.file(), data.number(), null, null, null, null, data.seller(), null, null,
                        null, null, null, null, I18n.t("invoiceList.differ"));
            return new InvoiceFiles(data, List.copyOf(files), Set.copyOf(withData));
        }
    }
}
