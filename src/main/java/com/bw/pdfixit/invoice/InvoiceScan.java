package com.bw.pdfixit.invoice;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.Log;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.w3c.dom.Element;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.bw.pdfixit.invoice.CiiXml.children;
import static com.bw.pdfixit.invoice.CiiXml.find;
import static com.bw.pdfixit.invoice.CiiXml.text;

/**
 * Finds the e-invoices in a directory and reads the data of the invoice list ({@link InvoiceEntry}).<br>
 * Read are hybrid invoices (PDF with ZUGFeRD 1, ZUGFeRD 2 / Factur-X or XRechnung CII XML) and pure XML invoices
 * (CII or UBL, e.g. XRechnung).
 */
public final class InvoiceScan {

    private static final String UBL_INVOICE = "urn:oasis:names:specification:ubl:schema:xsd:Invoice-2";
    private static final String UBL_CREDIT_NOTE = "urn:oasis:names:specification:ubl:schema:xsd:CreditNote-2";
    private static final String ZUGFERD_1 = "urn:ferd:CrossIndustryDocument:invoice:1p0";

    private InvoiceScan() {
    }

    /**
     * The files that can be e-invoices (*.pdf, *.xml), sorted by path. Folders that can't be read are skipped.
     *
     * @param directory  The directory to search.
     * @param subfolders True to search the subfolders, too.
     */
    public static List<Path> files(Path directory, boolean subfolders) throws IOException {
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(directory, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return subfolders || dir.equals(directory) ? FileVisitResult.CONTINUE : FileVisitResult.SKIP_SUBTREE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile() && (isPdf(file) || isXml(file)))
                    files.add(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                Log.debug("Skipped %s: %s", file, e.getMessage());
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(null);
        return files;
    }

    private static boolean isPdf(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pdf");
    }

    private static boolean isXml(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".xml");
    }

    /**
     * Reads the invoice data of a file.
     *
     * @return The entry, with an error if the file can't be read. Null if the file is no e-invoice: a PDF without
     * invoice XML or an XML file that is no invoice.
     */
    public static InvoiceEntry read(Path file) {
        try {
            if (!isPdf(file))
                return fromXml(file, Files.readAllBytes(file));
            byte[] xml;
            try (PDDocument document = Loader.loadPDF(file.toFile())) {
                Optional<byte[]> attached = EInvoice.extractXml(document);
                if (attached.isEmpty())
                    return null;
                xml = attached.get();
            }
            InvoiceEntry entry = fromXml(file, xml);
            return entry != null ? entry : InvoiceEntry.unreadable(file, I18n.t("invoiceScan.unknownXml"));
        } catch (InvalidPasswordException e) {
            return InvoiceEntry.unreadable(file, I18n.t("invoiceScan.password"));
        } catch (Exception e) {
            // PDFBox also throws runtime exceptions for damaged files.
            Log.debug("Failed to read %s: %s", file, e.getMessage());
            return InvoiceEntry.unreadable(file, I18n.t("invoiceScan.unreadable", String.valueOf(e.getMessage())));
        }
    }

    /**
     * Reads the invoice data of a PDF in memory, e.g. one that was just generated.
     *
     * @return The entry, without file. Null if the PDF has no invoice XML or an XML that is no invoice.
     * @throws IOException If the PDF or the XML can't be read.
     */
    public static InvoiceEntry readPdf(byte[] pdf) throws IOException {
        byte[] xml;
        try (PDDocument document = Loader.loadPDF(pdf)) {
            Optional<byte[]> attached = EInvoice.extractXml(document);
            if (attached.isEmpty())
                return null;
            xml = attached.get();
        }
        return fromXml(null, xml);
    }

    /**
     * Reads the invoice data from the XML.
     *
     * @return The entry or null if the XML is no invoice.
     * @throws IOException If the XML can't be parsed.
     */
    static InvoiceEntry fromXml(Path file, byte[] xml) throws IOException {
        Element root = CiiXml.parseXml(xml).getDocumentElement();
        String ns = root.getNamespaceURI();
        String name = root.getLocalName();
        if (CiiXml.RSM.equals(ns) && CiiXml.ROOT.equals(name)) {
            Element trade = find(root, "SupplyChainTradeTransaction");
            Element settlement = find(trade, "ApplicableHeaderTradeSettlement");
            return fromCii(file, find(root, "ExchangedDocument"), find(trade, "ApplicableHeaderTradeAgreement"),
                    settlement, find(settlement, "SpecifiedTradeSettlementHeaderMonetarySummation"));
        }
        if (ZUGFERD_1.equals(ns) && "CrossIndustryDocument".equals(name)) {
            Element trade = find(root, "SpecifiedSupplyChainTradeTransaction");
            Element settlement = find(trade, "ApplicableSupplyChainTradeSettlement");
            return fromCii(file, find(root, "HeaderExchangedDocument"), find(trade, "ApplicableSupplyChainTradeAgreement"),
                    settlement, find(settlement, "SpecifiedTradeSettlementMonetarySummation"));
        }
        if (UBL_INVOICE.equals(ns) && "Invoice".equals(name))
            return fromUbl(file, root, text(root, "InvoiceTypeCode"));
        if (UBL_CREDIT_NOTE.equals(ns) && "CreditNote".equals(name)) {
            String code = text(root, "CreditNoteTypeCode");
            return fromUbl(file, root, code != null ? code : InvoiceData.TYPE_CREDIT_NOTE);
        }
        return null;
    }

    /**
     * CII, the elements of ZUGFeRD 1 have other names but the same content.
     */
    private static InvoiceEntry fromCii(Path file, Element document, Element agreement, Element settlement, Element sums) {
        String currency = text(settlement, "InvoiceCurrencyCode");
        Element buyer = find(agreement, "BuyerTradeParty");
        String buyerId = text(buyer, "ID");
        return entry(file, text(document, "ID"), text(document, "TypeCode"),
                text(settlement, "InvoiceReferencedDocument", "IssuerAssignedID"),
                ciiDate(find(document, "IssueDateTime", "DateTimeString")),
                ciiDate(find(settlement, "SpecifiedTradePaymentTerms", "DueDateDateTime", "DateTimeString")),
                text(agreement, "SellerTradeParty", "Name"), text(buyer, "Name"),
                buyerId != null ? buyerId : text(buyer, "GlobalID"),
                text(sums, "TaxBasisTotalAmount"), inCurrency(children(sums, "TaxTotalAmount"), currency),
                text(sums, "GrandTotalAmount"), currency);
    }

    private static LocalDate ciiDate(Element date) {
        return date == null ? null
                : InvoiceData.parseDate(date.getTextContent(), date.hasAttribute("format") ? date.getAttribute("format").trim() : null);
    }

    private static InvoiceEntry fromUbl(Path file, Element root, String documentCode) {
        String currency = text(root, "DocumentCurrencyCode");
        Element totals = find(root, "LegalMonetaryTotal");
        List<Element> taxAmounts = new ArrayList<>();
        for (Element taxTotal : children(root, "TaxTotal")) {
            Element amount = find(taxTotal, "TaxAmount");
            if (amount != null)
                taxAmounts.add(amount);
        }
        // An invoice has the due date in the header, a credit note in the payment means.
        String dueDate = text(root, "DueDate");
        if (dueDate == null)
            dueDate = text(root, "PaymentMeans", "PaymentDueDate");
        Element buyer = find(root, "AccountingCustomerParty", "Party");
        return entry(file, text(root, "ID"), documentCode,
                text(root, "BillingReference", "InvoiceDocumentReference", "ID"),
                InvoiceData.parseDate(text(root, "IssueDate"), null), InvoiceData.parseDate(dueDate, null),
                ublPartyName(find(root, "AccountingSupplierParty", "Party")), ublPartyName(buyer),
                text(buyer, "PartyIdentification", "ID"),
                text(totals, "TaxExclusiveAmount"), inCurrency(taxAmounts, currency), text(totals, "TaxInclusiveAmount"),
                currency);
    }

    /**
     * The legal name (BT-27 / BT-44), or the trading name if the legal name is missing.
     */
    private static String ublPartyName(Element party) {
        String legal = text(party, "PartyLegalEntity", "RegistrationName");
        return legal != null ? legal : text(party, "PartyName", "Name");
    }

    /**
     * The VAT total in the invoice currency (BT-110). A second one in the VAT accounting currency (BT-111) is ignored.
     */
    private static String inCurrency(List<Element> amounts, String currency) {
        for (Element amount : amounts) {
            if (currency != null && currency.equals(amount.getAttribute("currencyID").trim()))
                return text(amount);
        }
        return amounts.isEmpty() ? null : text(amounts.get(0));
    }

    private static InvoiceEntry entry(Path file, String number, String documentCode, String preceding,
                                      LocalDate issueDate, LocalDate dueDate, String seller, String buyer,
                                      String buyerId, String net, String tax, String gross, String currency) {
        boolean creditNote = documentCode != null && InvoiceEntry.CREDIT_NOTE_CODES.contains(documentCode);
        return new InvoiceEntry(file, number, documentCode, preceding, issueDate, dueDate, seller, buyer, buyerId,
                signed(net, creditNote), signed(tax, creditNote), signed(gross, creditNote), currency, null);
    }

    private static BigDecimal signed(String amount, boolean creditNote) {
        BigDecimal d = InvoiceTotals.decimal(amount);
        return d != null && creditNote ? d.negate() : d;
    }
}
