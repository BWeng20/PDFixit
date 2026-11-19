package com.bw.pdfixit.template;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.template.model.FieldDef;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A text with fields of a document:
 * <ul>
 * <li><code>{number}</code> is the value of a field, empty if it has none</li>
 * <li><code>{issueDate:MM/yyyy}</code> is a date (or a period, or an amount) in a format, see {@link FieldDef.Format}</li>
 * <li><code>[, Ref. {buyerReference}]</code> is left out if one of its fields is empty; it can't be nested</li>
 * <li><code>{{ }} [[ ]]</code> are the brackets themselves</li>
 * </ul>
 * Values are put in as they are, brackets in them have no meaning. Only formats that can't give a wrong value are
 * allowed: e.g. not <code>YYYY</code> (the year of the week, another one around New Year) and not <code>0,00</code>
 * (a comma groups digits, it is never the decimal separator in a format).
 */
public final class TextTemplate {

    /**
     * The formats of an amount.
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
     * @param kind   What the value of the field is.
     */
    private record Part(int option, String text, String field, String format, FieldDef.Format kind) {
    }

    private final List<Part> parts = new ArrayList<>();

    private TextTemplate() {
    }

    /**
     * Reads a template.
     *
     * @param fields The fields that can be used, with their format, see
     *               {@link com.bw.pdfixit.template.model.FieldCatalog#textFields()}.
     * @throws IllegalArgumentException If there is an error in it, with a readable message.
     */
    public static TextTemplate parse(String template, Map<String, FieldDef.Format> fields) {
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
            parts.add(new Part(option, text.toString(), null, null, null));
        text.setLength(0);
    }

    /**
     * Reads the inside of a pair of braces: "id" or "id:format".
     */
    private static Part field(int option, String inside, Map<String, FieldDef.Format> fields) {
        int colon = inside.indexOf(':');
        String id = (colon < 0 ? inside : inside.substring(0, colon)).trim();
        FieldDef.Format kind = fields.get(id);
        if (kind == null)
            throw new IllegalArgumentException(I18n.t("template.text.unknownField", id));
        if (colon < 0)
            return new Part(option, null, id, null, kind);
        String format = inside.substring(colon + 1).trim();
        switch (kind) {
            case DATE, PERIOD -> {
                if (!isDateFormat(format))
                    throw new IllegalArgumentException(I18n.t("template.text.dateFormat", format));
            }
            case AMOUNT -> {
                if (!AMOUNT_FORMATS.contains(format))
                    throw new IllegalArgumentException(I18n.t("template.text.amountFormat", format,
                            String.join(", ", AMOUNT_FORMATS)));
            }
            case TEXT -> throw new IllegalArgumentException(I18n.t("template.text.noFormat", id));
        }
        return new Part(option, null, id, format, kind);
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
     * @param dates   The dates by the id of the field, for a field with a format: a date, or the start and end of a
     *                period ({@code <id>Start}, {@code <id>End}).
     * @param amounts The amounts by the id of the field, for a field with a format.
     * @param locale  The language of the names of months, and for the form of an amount with a format.
     */
    public String fill(Map<String, String> values, Map<String, LocalDate> dates, Map<String, BigDecimal> amounts,
                       Locale locale) {
        List<String> texts = new ArrayList<>();
        Set<Integer> leftOut = new HashSet<>();
        for (Part p : parts) {
            String value = p.text != null ? p.text : value(p, values, dates, amounts, locale);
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

    private static String value(Part p, Map<String, String> values, Map<String, LocalDate> dates,
                                Map<String, BigDecimal> amounts, Locale locale) {
        if (p.format == null) {
            String value = values.get(p.field);
            return value == null ? "" : value;
        }
        if (p.kind == FieldDef.Format.AMOUNT) {
            BigDecimal amount = amounts.get(p.field);
            if (amount == null)
                return "";
            DecimalFormat f = new DecimalFormat(p.format, DecimalFormatSymbols.getInstance(locale));
            f.setRoundingMode(RoundingMode.HALF_UP);
            return f.format(amount);
        }
        DateTimeFormatter f = DateTimeFormatter.ofPattern(p.format, locale);
        if (p.kind == FieldDef.Format.PERIOD)
            return period(format(f, dates.get(p.field + "Start")), format(f, dates.get(p.field + "End")), locale);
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
