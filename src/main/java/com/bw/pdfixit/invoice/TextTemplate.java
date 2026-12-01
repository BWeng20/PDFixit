package com.bw.pdfixit.invoice;

import com.bw.pdfixit.I18n;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A text with fields of the invoice:
 * <ul>
 * <li><code>{number}</code> is the value of a field, empty if it has none</li>
 * <li><code>{issueDate:MM/yyyy}</code> is a date (or the service period, or the amount due) in a format</li>
 * <li><code>[, Ref. {buyerReference}]</code> is left out if one of its fields is empty; it can't be nested</li>
 * <li><code>{{ }} [[ ]]</code> are the brackets themselves</li>
 * </ul>
 * Values are put in as they are, brackets in them have no meaning. Only formats that can't give a wrong value are
 * allowed: e.g. not <code>YYYY</code> (the year of the week, another one around New Year) and not <code>0,00</code>
 * (a comma groups digits, it is never the decimal separator in a format).
 */
public final class TextTemplate {

    /**
     * The fields that are a date.
     */
    public static final Set<String> DATES = Set.of("issueDate", "deliveryDate", "dueDate", "periodStart", "periodEnd");

    /**
     * The service period, its format is used for both dates.
     */
    public static final String PERIOD = "period";

    /**
     * The amount due.
     */
    public static final String DUE = "due";

    /**
     * The formats for the amount due.
     */
    public static final List<String> AMOUNT_FORMATS = List.of("0.00", "#,##0.00");

    private static final Set<String> DATE_PARTS = Set.of("d", "dd", "M", "MM", "MMM", "MMMM", "yy", "yyyy");

    /**
     * The same letter once or several times.
     */
    private static final Pattern LETTERS = Pattern.compile("([A-Za-z])\\1*");

    /**
     * A text or a field.
     *
     * @param option The number of the optional part it is in, 0 if it is in none.
     * @param text   The text, null for a field.
     * @param field  The id of the field, null for a text.
     * @param format The format of the field, null for the default.
     */
    private record Part(int option, String text, String field, String format) {
    }

    private final List<Part> parts = new ArrayList<>();

    private TextTemplate() {
    }

    /**
     * Reads a template.
     *
     * @param fields The ids of the fields that can be used.
     * @throws IllegalArgumentException If there is an error in it, with a readable message.
     */
    public static TextTemplate parse(String template, Collection<String> fields) {
        TextTemplate t = new TextTemplate();
        StringBuilder text = new StringBuilder();
        int options = 0;
        boolean optional = false;
        boolean hasField = false;
        for (int i = 0; i < template.length(); ++i) {
            char c = template.charAt(i);
            if ("{}[]".indexOf(c) < 0) {
                text.append(c);
                continue;
            }
            if (i + 1 < template.length() && template.charAt(i + 1) == c) {
                text.append(c);
                ++i;
                continue;
            }
            t.addText(optional ? options : 0, text);
            switch (c) {
                case '{' -> {
                    int end = template.indexOf('}', i);
                    if (end < 0)
                        throw bracket("{");
                    t.parts.add(field(optional ? options : 0, template.substring(i + 1, end), fields));
                    hasField = true;
                    i = end;
                }
                case '[' -> {
                    if (optional)
                        throw new IllegalArgumentException(I18n.t("template.text.nested"));
                    optional = true;
                    hasField = false;
                    ++options;
                }
                case ']' -> {
                    if (!optional)
                        throw bracket("]");
                    if (!hasField)
                        throw new IllegalArgumentException(I18n.t("template.text.noField"));
                    optional = false;
                }
                default -> throw bracket("}");
            }
        }
        if (optional)
            throw bracket("[");
        t.addText(0, text);
        return t;
    }

    private void addText(int option, StringBuilder text) {
        if (text.length() > 0)
            parts.add(new Part(option, text.toString(), null, null));
        text.setLength(0);
    }

    /**
     * Reads the inside of a pair of braces: "id" or "id:format".
     */
    private static Part field(int option, String inside, Collection<String> fields) {
        int colon = inside.indexOf(':');
        String id = (colon < 0 ? inside : inside.substring(0, colon)).trim();
        if (!fields.contains(id))
            throw new IllegalArgumentException(I18n.t("template.text.unknownField", id));
        if (colon < 0)
            return new Part(option, null, id, null);
        String format = inside.substring(colon + 1).trim();
        if (DATES.contains(id) || PERIOD.equals(id)) {
            if (!isDateFormat(format))
                throw new IllegalArgumentException(I18n.t("template.text.dateFormat", format));
        } else if (DUE.equals(id)) {
            if (!AMOUNT_FORMATS.contains(format))
                throw new IllegalArgumentException(I18n.t("template.text.amountFormat", format,
                        String.join(", ", AMOUNT_FORMATS)));
        } else {
            throw new IllegalArgumentException(I18n.t("template.text.noFormat", id));
        }
        return new Part(option, null, id, format);
    }

    private static boolean isDateFormat(String format) {
        // These have a meaning in a pattern of Java.
        if (format.matches(".*['\\[\\]{}#].*"))
            return false;
        Matcher m = LETTERS.matcher(format);
        boolean any = false;
        while (m.find()) {
            if (!DATE_PARTS.contains(m.group()))
                return false;
            any = true;
        }
        return any;
    }

    private static IllegalArgumentException bracket(String bracket) {
        return new IllegalArgumentException(I18n.t("template.text.bracket", bracket, bracket + bracket));
    }

    /**
     * Fills in the values.
     *
     * @param values The values by the id of the field, as they are printed without a format.
     * @param dates  The dates of {@link #DATES}, for a field with a format.
     * @param due    The amount due, for a field with a format. May be null.
     * @param locale The language of the names of months, and for the form of an amount with a format.
     */
    public String fill(Map<String, String> values, Map<String, LocalDate> dates, BigDecimal due, Locale locale) {
        List<String> texts = new ArrayList<>();
        Set<Integer> leftOut = new HashSet<>();
        for (Part p : parts) {
            String value = p.text != null ? p.text : value(p, values, dates, due, locale);
            if (p.field != null && value.isBlank())
                leftOut.add(p.option);
            texts.add(value);
        }
        // What is not in an optional part is always printed.
        leftOut.remove(0);
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < parts.size(); ++i)
            if (!leftOut.contains(parts.get(i).option))
                result.append(texts.get(i));
        return result.toString();
    }

    private static String value(Part p, Map<String, String> values, Map<String, LocalDate> dates, BigDecimal due,
                                Locale locale) {
        if (p.format == null) {
            String value = values.get(p.field);
            return value == null ? "" : value;
        }
        if (DUE.equals(p.field)) {
            if (due == null)
                return "";
            DecimalFormat f = new DecimalFormat(p.format, DecimalFormatSymbols.getInstance(locale));
            f.setRoundingMode(RoundingMode.HALF_UP);
            return f.format(due);
        }
        DateTimeFormatter f = DateTimeFormatter.ofPattern(p.format, locale);
        if (PERIOD.equals(p.field))
            return period(format(f, dates.get("periodStart")), format(f, dates.get("periodEnd")), locale);
        return format(f, dates.get(p.field));
    }

    private static String format(DateTimeFormatter f, LocalDate date) {
        return date == null ? "" : f.format(date);
    }

    /**
     * A period, only its start ("from ...") or its end ("until ...") if the other one is empty, or only one of them if
     * they are the same (a day, or a month if only months are printed).
     */
    public static String period(String start, String end, Locale locale) {
        if (end.isEmpty())
            return start.isEmpty() ? "" : I18n.t(locale, "print.period.from", start);
        if (start.isEmpty())
            return I18n.t(locale, "print.period.until", end);
        return start.equals(end) ? start : I18n.t(locale, "print.period", start, end);
    }
}
