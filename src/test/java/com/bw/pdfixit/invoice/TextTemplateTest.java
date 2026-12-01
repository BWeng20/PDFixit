package com.bw.pdfixit.invoice;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

class TextTemplateTest {

    private static final Set<String> FIELDS = Set.of("number", "buyerReference", "buyer.name", "issueDate", "period",
            "periodStart", "periodEnd", "due");

    private final Map<String, String> values = new HashMap<>(Map.of("number", "T-17", "buyer.name", "Banuke",
            "issueDate", "printed date", "due", "printed amount"));
    private final Map<String, LocalDate> dates = new HashMap<>(Map.of("issueDate", LocalDate.of(2025, 12, 30)));
    private BigDecimal due = new BigDecimal("1931.15");

    private String fill(String template, Locale locale) {
        return TextTemplate.parse(template, FIELDS).fill(values, dates, due, locale);
    }

    private String fill(String template) {
        return fill(template, Locale.GERMAN);
    }

    @Test
    void test_fields() {
        Assertions.assertEquals("", fill(""));
        Assertions.assertEquals("Only text: 5 %, a\nb", fill("Only text: 5 %, a\nb"));
        Assertions.assertEquals("Rechnung T-17", fill("Rechnung {number}"));
        Assertions.assertEquals("T-17Banuke", fill("{number}{ buyer.name }"));
        Assertions.assertEquals("Ref. ", fill("Ref. {buyerReference}"));
        // Without a format: as it is printed.
        Assertions.assertEquals("printed date, printed amount", fill("{issueDate}, {due}"));
    }

    /**
     * Brackets in a value have no meaning.
     */
    @Test
    void test_valuesAreNoTemplates() {
        values.put("buyer.name", "{number} [x] }} $1 \\");
        Assertions.assertEquals("T-17 {number} [x] }} $1 \\", fill("{number}[ {buyer.name}]"));
    }

    @Test
    void test_optionalParts() {
        String template = "Rechnung {number}[, Ref. {buyerReference}][ ({buyer.name})]";
        Assertions.assertEquals("Rechnung T-17 (Banuke)", fill(template));
        values.put("buyerReference", "4711");
        Assertions.assertEquals("Rechnung T-17, Ref. 4711 (Banuke)", fill(template));
        // All of its fields are needed.
        Assertions.assertEquals("T-17 Banuke 4711", fill("[{number} {buyer.name} {buyerReference}]"));
        values.put("buyerReference", " ");
        Assertions.assertEquals("", fill("[{number} {buyer.name} {buyerReference}]"));
        values.remove("number");
        Assertions.assertEquals("No. , ", fill("No. {number}, [x{number}]"));
    }

    @Test
    void test_brackets() {
        Assertions.assertEquals("{number} [x]", fill("{{number}} [[x]]"));
        Assertions.assertEquals("{T-17} [T-17]", fill("{{{number}}} [[{number}]]"));
    }

    @Test
    void test_dateFormats() {
        Assertions.assertEquals("30.12.2025", fill("{issueDate:dd.MM.yyyy}"));
        Assertions.assertEquals("12/25", fill("{issueDate:MM/yy}"));
        Assertions.assertEquals("30. Dezember 2025", fill("{issueDate: d. MMMM yyyy }"));
        Assertions.assertEquals("December 2025", fill("{issueDate:MMMM yyyy}", Locale.ENGLISH));
        Assertions.assertEquals("2025", fill("{issueDate:yyyy}"));
        // A format needs a date.
        dates.clear();
        Assertions.assertEquals("x", fill("x[ vom {issueDate:yyyy}]"));
    }

    @Test
    void test_periodFormats() {
        Assertions.assertEquals("", fill("{period:MM/yyyy}"));
        dates.put("periodStart", LocalDate.of(2026, 2, 1));
        Assertions.assertEquals("ab 02/2026", fill("{period:MM/yyyy}"));
        dates.put("periodEnd", LocalDate.of(2026, 3, 31));
        Assertions.assertEquals("02/2026 – 03/2026", fill("{period:MM/yyyy}"));
        Assertions.assertEquals("2026", fill("{period:yyyy}"));
        // The same month only once.
        dates.put("periodEnd", LocalDate.of(2026, 2, 28));
        Assertions.assertEquals("Februar 2026", fill("{period:MMMM yyyy}"));
        dates.remove("periodStart");
        Assertions.assertEquals("until February 2026", fill("{period:MMMM yyyy}", Locale.ENGLISH));
    }

    /**
     * The separators of the language; the cents are always there.
     */
    @Test
    void test_amountFormats() {
        Assertions.assertEquals("1931,15", fill("{due:0.00}"));
        Assertions.assertEquals("1.931,15", fill("{due:#,##0.00}"));
        Assertions.assertEquals("1,931.15", fill("{due:#,##0.00}", Locale.ENGLISH));
        due = null;
        Assertions.assertEquals("", fill("[{due:0.00}]"));
    }

    @Test
    void test_errors() {
        for (String wrong : List.of("{numer}", "{}", "{Number}", "{number", "number}", "[{number}", "{number}]",
                "[a]", "[]", "[{number} [{buyer.name}] ]", "{buyer.name:x}", "{number:}",
                // The year of the week: 2026 for 2025-12-30. The day of the year. Minutes. German letters.
                "{issueDate:YYYY}", "{issueDate:DD.MM.yyyy}", "{issueDate:dd.mm.yyyy}", "{issueDate:TT.MM.JJJJ}",
                "{issueDate:}", "{issueDate:.}", "{issueDate:ddd}", "{issueDate:yyy}", "{issueDate:MMMMM}",
                "{issueDate:yyyy'x'}", "{issueDate:[yyyy]}", "{issueDate:yyyy#}", "{period:HH}",
                // A comma is no decimal separator: 9.31 for 931.15. Without cents. A percentage.
                "{due:0,00}", "{due:#.##0,00}", "{due:0}", "{due:0.00%}", "{due:}")) {
            IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class,
                    () -> TextTemplate.parse(wrong, FIELDS), wrong);
            Assertions.assertFalse(e.getMessage().startsWith("["), e.getMessage());
        }
        Assertions.assertTrue(Assertions.assertThrows(IllegalArgumentException.class,
                () -> TextTemplate.parse("{numer}", FIELDS)).getMessage().contains("numer"));
        // The text tells what to write for a bracket.
        Assertions.assertTrue(Assertions.assertThrows(IllegalArgumentException.class,
                () -> TextTemplate.parse("a } b", FIELDS)).getMessage().contains("}}"));
    }
}
