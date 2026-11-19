package com.bw.pdfixit.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoice.InvoiceEntry;
import com.bw.pdfixit.invoice.InvoiceStatus;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A level of payment reminders of a business, e.g. the payment reminder, the first and the last dunning letter. A
 * reminder is a letter: its subject and text are made from the texts of the level, see {@link #fill}.
 *
 * @param days         When the reminder of this level is due: days after the due date of the invoice (first level) or
 *                     after the reminder before (other levels).
 * @param deadlineDays The days the customer gets to pay, from the date of the reminder: {@code {deadline}}.
 * @param subject      The subject of the letter, with the fields of {@link #FIELDS}.
 * @param text         The text of the letter, with the same fields. The letter adds salutation and closing.
 */
public record ReminderLevel(int days, int deadlineDays, String subject, String text) {

    /**
     * The fields the texts of a level may contain, besides the fields of a letter (e.g. {@code {buyer.name}}).
     */
    public static final List<String> FIELDS = List.of("invoice", "invoiceDate", "dueDate", "gross", "paid", "open",
            "deadline", "level");

    private static final Pattern FIELD = Pattern.compile("\\{(\\w+)}");

    /**
     * The three levels a new business has, in the language of the program.
     */
    public static List<ReminderLevel> defaults() {
        return List.of(
                new ReminderLevel(7, 7, I18n.t("reminder.default.subject.1"), I18n.t("reminder.default.text.1")),
                new ReminderLevel(14, 7, I18n.t("reminder.default.subject.2"), I18n.t("reminder.default.text.2")),
                new ReminderLevel(14, 7, I18n.t("reminder.default.subject.3"), I18n.t("reminder.default.text.3")));
    }

    /**
     * Puts the values of the invoice into a text of a level. Fields of the letter are kept, values that could be taken
     * for fields of the letter (brackets) are written so they are printed as they are.
     *
     * @param level    The level, from 1.
     * @param today    The date of the reminder.
     * @param language The printed language: the format of dates and amounts.
     */
    public String fill(String template, InvoiceEntry invoice, InvoiceStatus status, int level, LocalDate today,
                       Locale language) {
        if (template == null)
            return null;
        DateTimeFormatter dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(language);
        NumberFormat amounts = NumberFormat.getNumberInstance(language);
        amounts.setMinimumFractionDigits(2);
        amounts.setMaximumFractionDigits(2);
        String currency = invoice.currency() == null ? "" : " " + invoice.currency();
        Map<String, String> values = Map.of(
                "invoice", invoice.number() == null ? "" : invoice.number(),
                "invoiceDate", invoice.issueDate() == null ? "" : dates.format(invoice.issueDate()),
                "dueDate", status.due() == null ? "" : dates.format(status.due()),
                "gross", amount(amounts, invoice.gross()) + currency,
                "paid", amount(amounts, status.paid()) + currency,
                "open", amount(amounts, status.open()) + currency,
                "deadline", dates.format(today.plusDays(deadlineDays)),
                "level", String.valueOf(level));
        Matcher m = FIELD.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String value = values.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(value == null ? m.group() : escape(value)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String amount(NumberFormat f, BigDecimal value) {
        return value == null ? "" : f.format(value);
    }

    /**
     * Brackets of a value doubled, so the letter prints them (see com.bw.pdfixit.template.TextTemplate).
     */
    private static String escape(String value) {
        return value.replace("{", "{{").replace("}", "}}").replace("[", "[[").replace("]", "]]");
    }
}
