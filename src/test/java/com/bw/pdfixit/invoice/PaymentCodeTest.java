package com.bw.pdfixit.invoice;

import com.bw.pdfixit.QrCodes;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

class PaymentCodeTest {

    /**
     * The examples of EPC069-12 version 3.1, section 2.3.
     */
    private static final String EXAMPLE_1 = "BCD\n001\n1\nSCT\nBHBLDEHHXXX\nFranz Mustermänn\n"
            + "DE71110220330123456789\nEUR12.3\nGDDS\nRF18539007547034";
    private static final String EXAMPLE_2 = "BCD\n002\n2\nSCT\n\nFrançois D'Alsace S.A.\n"
            + "FR1420041010050500013M02606\nEUR12.3\n\n\nClient:Marie Louise La Lune";

    private static PaymentCode code(InvoiceData d) {
        PaymentCode.Result r = PaymentCode.of(d);
        Assertions.assertNotNull(r.code(), r.reason());
        Assertions.assertNull(r.reason());
        Assertions.assertNull(r.code().problem());
        return r.code();
    }

    private static void assertNone(InvoiceData d, boolean error, String reason) {
        PaymentCode.Result r = PaymentCode.of(d);
        Assertions.assertNull(r.code(), reason);
        Assertions.assertTrue(r.reason().contains(reason), r.reason());
        Assertions.assertEquals(error, r.error(), r.reason());
    }

    @Test
    void test_examplesOfTheGuideline() {
        // As long as the guideline says: the form of the examples is right.
        Assertions.assertEquals(95, EXAMPLE_1.length());
        Assertions.assertEquals(96, EXAMPLE_1.getBytes(StandardCharsets.UTF_8).length);
        Assertions.assertEquals(103, EXAMPLE_2.getBytes(StandardCharsets.ISO_8859_1).length);
        // Version 6, 41 modules.
        Assertions.assertEquals(41, QrCodes.create(EXAMPLE_1).length);

        PaymentCode one = PaymentCode.parse(EXAMPLE_1);
        Assertions.assertEquals(new PaymentCode("001", "BHBLDEHHXXX", "Franz Mustermänn",
                "DE71110220330123456789", new BigDecimal("12.3"), "GDDS", "RF18539007547034", "", ""), one);
        Assertions.assertNull(one.problem());
        Assertions.assertEquals(EXAMPLE_1, one.payload());
        Assertions.assertTrue(PaymentCode.isCreditorReference(one.reference()));

        PaymentCode two = PaymentCode.parse(EXAMPLE_2.replace("\n", "\r\n"));
        Assertions.assertEquals("Client:Marie Louise La Lune", two.text());
        Assertions.assertEquals("", two.bic());
        Assertions.assertNull(two.problem());
        Assertions.assertEquals(StandardCharsets.ISO_8859_1, PaymentCode.charset(EXAMPLE_2));
    }

    @Test
    void test_ofInvoice() {
        InvoiceData d = InvoiceDataTest.sample();
        // Without a reference: the invoice number. The total is 931.15.
        Assertions.assertEquals("BCD\n002\n1\nSCT\n\nKelomi Testfirma GmbH\nDE71393360530432739489\nEUR931.15\n\n\n"
                + "T-2024-17", code(d).payload());
        d.paymentReference = " ";
        Assertions.assertEquals("T-2024-17", code(d).text());

        // A line break would start the next value.
        d.paymentReference = " Kunde 12\n Rechnung\t7 ";
        d.seller.bic = "cobadeff xxx";
        d.seller.accountHolder = "Kelomi\r\nBank";
        PaymentCode c = code(d);
        Assertions.assertEquals("Kunde 12 Rechnung 7", c.text());
        Assertions.assertEquals("COBADEFFXXX", c.bic());
        Assertions.assertEquals("Kelomi Bank", c.name());
        Assertions.assertEquals(c, PaymentCode.parse(c.payload()));

        // Only a valid creditor reference is a structured one.
        d.paymentReference = "RF18 5390 0754 7034";
        Assertions.assertEquals("RF18539007547034", code(d).reference());
        Assertions.assertEquals("", code(d).text());
        d.paymentReference = "RF19 5390 0754 7034";
        Assertions.assertEquals("", code(d).reference());
        Assertions.assertEquals("RF19 5390 0754 7034", code(d).text());

        // Without account holder (BASIC has none, either): the seller.
        d.profile = InvoiceData.PROFILE_BASIC;
        Assertions.assertEquals("Kelomi Testfirma GmbH", code(d).name());
        Assertions.assertEquals("", code(d).bic());
    }

    /**
     * The amount due, not the total: something may be paid already.
     */
    @Test
    void test_prepaidAmount() throws Exception {
        String xml = new String(InvoiceDataTest.sample().toXml(), StandardCharsets.UTF_8);
        Assertions.assertTrue(xml.contains("<ram:DuePayableAmount>931.15</ram:DuePayableAmount>"), xml);
        InvoiceData d = InvoiceData.fromXml(xml.replace("<ram:DuePayableAmount>931.15</ram:DuePayableAmount>",
                "<ram:TotalPrepaidAmount>900.00</ram:TotalPrepaidAmount><ram:DuePayableAmount>31.15</ram:DuePayableAmount>")
                .getBytes(StandardCharsets.UTF_8));
        Assertions.assertEquals(new BigDecimal("31.15"), code(d).amount());
    }

    @Test
    void test_noCode() throws Exception {
        InvoiceData d = InvoiceDataTest.sample();
        d.documentCode = InvoiceData.TYPE_CREDIT_NOTE;
        assertNone(d, false, "credit note");

        d = InvoiceDataTest.sample();
        d.currency = "CHF";
        assertNone(d, false, "CHF");

        d = InvoiceDataTest.sample();
        d.profile = InvoiceData.PROFILE_MINIMUM;
        assertNone(d, false, "profile");

        d = InvoiceDataTest.sample();
        d.seller.iban = null;
        assertNone(d, false, "IBAN is missing");
        d.seller.iban = "DE72 3933 6053 0432 7394 89";
        assertNone(d, false, "not valid");

        // Outside the European Economic Area.
        d.seller.iban = "CH93 0076 2011 6238 5295 7";
        assertNone(d, false, "BIC is missing");
        d.seller.bic = "POFICHBEXXX";
        Assertions.assertEquals("POFICHBEXXX", code(d).bic());
        d.seller.bic = "POFI";
        assertNone(d, false, "BIC POFI");

        d = InvoiceDataTest.sample();
        d.lines.forEach(l -> l.price = BigDecimal.ZERO);
        assertNone(d, false, "0.00");

        // A direct debit.
        String xml = new String(InvoiceDataTest.sample().toXml(), StandardCharsets.UTF_8);
        Assertions.assertTrue(xml.contains("<ram:TypeCode>58</ram:TypeCode>"), xml);
        assertNone(InvoiceData.fromXml(xml.replace("<ram:TypeCode>58</ram:TypeCode>", "<ram:TypeCode>59</ram:TypeCode>")
                .getBytes(StandardCharsets.UTF_8)), false, "59");
    }

    /**
     * Never cut off. The limits are for characters, the one of the whole text is for bytes.
     */
    @Test
    void test_tooLong() {
        InvoiceData d = InvoiceDataTest.sample();
        d.paymentReference = "x".repeat(140);
        Assertions.assertEquals(140, code(d).text().length());
        d.paymentReference = "x".repeat(141);
        assertNone(d, true, "141 characters");

        d = InvoiceDataTest.sample();
        d.seller.accountHolder = "x".repeat(71);
        assertNone(d, true, "71 characters");

        // 140 characters are 280 bytes: 347 with the rest.
        d = InvoiceDataTest.sample();
        d.seller.accountHolder = "Kelomi";
        d.paymentReference = "ä".repeat(140);
        assertNone(d, true, "bytes");
        int other = code(withReference(d, "x")).payload().length() - 1;
        int umlauts = (331 - other) / 2;
        String longest = "ä".repeat(umlauts) + "x".repeat((331 - other) % 2);
        PaymentCode c = code(withReference(d, longest));
        Assertions.assertEquals(331, c.payload().getBytes(StandardCharsets.UTF_8).length);
        // Version 13.
        Assertions.assertEquals(69, QrCodes.create(c.payload()).length);
        assertNone(withReference(d, longest + "x"), true, "332 bytes");
    }

    private static InvoiceData withReference(InvoiceData d, String reference) {
        d.paymentReference = reference;
        return d;
    }

    @Test
    void test_broken() {
        Assertions.assertFalse(PaymentCode.isPaymentCode("https://example.com"));
        Assertions.assertFalse(PaymentCode.isPaymentCode("BCD"));
        Assertions.assertNull(PaymentCode.charset("BCD\n002"));
        Assertions.assertNull(PaymentCode.charset("https://example.com\n\n1"));
        for (String broken : List.of("BCD\n002\n1\nSCT", EXAMPLE_1.replace("SCT", "XXX"),
                EXAMPLE_1.replace("\n001\n", "\n003\n"), EXAMPLE_1.replace("\n001\n1\n", "\n001\n9\n"),
                EXAMPLE_1.replace("EUR12.3", "USD12.3"), EXAMPLE_1.replace("EUR12.3", "EUR-12"),
                EXAMPLE_1.replace("EUR12.3", "EUR1,50"), EXAMPLE_1 + "\n\n\n\n"))
            Assertions.assertThrows(IllegalArgumentException.class, () -> PaymentCode.parse(broken), broken);

        // The form is right, the values are not.
        for (String wrong : List.of(EXAMPLE_1.replace("DE71", "DE72"), EXAMPLE_1.replace("BHBLDEHHXXX", ""),
                EXAMPLE_1.replace("EUR12.3", "EUR0"), EXAMPLE_1 + "\nAlso a text",
                EXAMPLE_1.replace("GDDS", "GOODS")))
            Assertions.assertNotNull(PaymentCode.parse(wrong).problem(), wrong);
    }

    @Test
    void test_compare() throws Exception {
        InvoiceData d = InvoiceData.fromXml(InvoiceDataTest.sample().toXml());
        PaymentCode code = code(d);
        PaymentCode.Comparison c = code.compare(d);
        Assertions.assertEquals(List.of("IBAN", "Amount"), c.equal());
        Assertions.assertEquals(List.of(), c.different());
        Assertions.assertEquals(List.of(), c.missing());

        // Another account, another amount.
        PaymentCode forged = PaymentCode.parse(code.payload().replace("DE71393360530432739489",
                "FR1420041010050500013M02606").replace("931.15", "9311.5"));
        Assertions.assertNull(forged.problem());
        c = forged.compare(d);
        Assertions.assertEquals(List.of(), c.equal());
        Assertions.assertEquals(2, c.different().size(), c.toString());
        Assertions.assertTrue(c.different().get(0).contains("FR1420041010050500013M02606"), c.toString());
        Assertions.assertTrue(c.different().get(1).contains("9311.50 EUR") && c.different().get(1).contains("931.15 EUR"),
                c.toString());

        // The XML is in another currency.
        d.currency = "CHF";
        Assertions.assertEquals(1, code.compare(d).different().size());
        d.currency = null;
        Assertions.assertEquals(List.of("Amount"), code.compare(d).missing());

        // The reference is compared if the XML has one, a structured one also without its blanks.
        d = InvoiceDataTest.sample();
        d.paymentReference = "RF18 5390 0754 7034";
        d = InvoiceData.fromXml(d.toXml());
        Assertions.assertTrue(code(d).compare(d).equal().contains("Payment reference"));
        Assertions.assertEquals(1, code.compare(d).different().size());

        // Nothing is calculated: the amount as it is in the XML.
        String xml = new String(d.toXml(), StandardCharsets.UTF_8)
                .replace("<ram:DuePayableAmount>931.15<", "<ram:DuePayableAmount>1.00<");
        Assertions.assertEquals(new BigDecimal("1.00"),
                InvoiceData.fromXml(xml.getBytes(StandardCharsets.UTF_8)).xmlDue());
    }
}
