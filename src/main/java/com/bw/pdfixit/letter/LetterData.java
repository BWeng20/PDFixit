package com.bw.pdfixit.letter;

import com.bw.pdfixit.invoice.Party;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * A letter: sender, recipient, the information block (references, date) and the text with subject, salutation, closing
 * and signer. Text values are null or blank if not set.<br>
 * The subject, the salutation, the text and the closing may contain fields ({@link com.bw.pdfixit.template.TextTemplate}),
 * e.g. the name of the recipient.<br>
 * A generated letter carries its data as attachment ({@link #FILE}), so it can be opened and changed again.
 */
public class LetterData {

    /**
     * The name of the attachment in the PDF of a letter.
     */
    public static final String FILE = "pdfixit-letter.json";

    /**
     * The value of "format", it tells the data of a letter from other JSON files.
     */
    static final String FORMAT = "pdfixit-letter";

    /**
     * The version this program writes and reads.
     */
    static final int VERSION = 1;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .setDefaultPropertyInclusion(JsonInclude.Value.construct(JsonInclude.Include.NON_EMPTY, JsonInclude.Include.NON_EMPTY));

    public Party sender = new Party();
    public Party recipient = new Party();
    public LocalDate date;
    public String yourReference;
    public String ourReference;
    public String subject;
    public String salutation;
    public String body;
    public String closing;
    public String signer;

    /**
     * The printed language ("de" or "en").
     */
    public String language = "de";

    /**
     * The file name of the template the letter was written with, null for the empty page. Only the name: the folder
     * would tell the recipient about the computer of the sender.
     */
    public String template;

    /**
     * Thrown if the data of a letter can't be read.
     */
    public static class LetterException extends IOException {
        public LetterException(String message) {
            super(message);
        }
    }

    /**
     * The data as JSON. Of the parties only what belongs to the letter: not the settings of a preset (its label, the
     * payment defaults and the text templates of a seller).
     */
    public byte[] toJson() {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("format", FORMAT);
        root.put("version", VERSION);
        root.put("language", language);
        put(root, "template", template);
        if (date != null)
            root.put("date", date.toString());
        put(root, "yourReference", yourReference);
        put(root, "ourReference", ourReference);
        put(root, "subject", subject);
        put(root, "salutation", salutation);
        put(root, "body", body);
        put(root, "closing", closing);
        put(root, "signer", signer);
        root.set("sender", party(sender));
        root.set("recipient", party(recipient));
        try {
            return MAPPER.writeValueAsBytes(root);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void put(ObjectNode root, String key, String value) {
        if (value != null && !value.isEmpty())
            root.put(key, value);
    }

    private static JsonNode party(Party p) {
        Party copy = p.copy();
        copy.label = null;
        copy.paymentTerms = null;
        copy.paymentDays = null;
        copy.referenceTemplate = null;
        copy.termsTemplate = null;
        copy.noteTemplate = null;
        ObjectNode node = MAPPER.valueToTree(copy);
        node.remove("asSeller");
        node.remove("asBuyer");
        return node;
    }

    /**
     * Reads the data of a letter.
     *
     * @throws LetterException If it is no letter or not valid.
     */
    public static LetterData fromJson(byte[] json) throws LetterException {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (IOException e) {
            throw new LetterException(e.getMessage());
        }
        if (root == null || !root.isObject() || !FORMAT.equals(root.path("format").asText(null)))
            throw new LetterException("no " + FORMAT);
        if (root.path("version").asInt(VERSION) > VERSION)
            throw new LetterException("version " + root.path("version").asInt());
        LetterData d = new LetterData();
        d.language = root.path("language").asText(d.language);
        d.template = text(root, "template");
        if (root.hasNonNull("date")) {
            try {
                d.date = LocalDate.parse(root.get("date").asText());
            } catch (DateTimeParseException e) {
                throw new LetterException("date " + root.get("date"));
            }
        }
        d.yourReference = text(root, "yourReference");
        d.ourReference = text(root, "ourReference");
        d.subject = text(root, "subject");
        d.salutation = text(root, "salutation");
        d.body = text(root, "body");
        d.closing = text(root, "closing");
        d.signer = text(root, "signer");
        try {
            if (root.get("sender") instanceof ObjectNode s)
                d.sender = MAPPER.treeToValue(s, Party.class);
            if (root.get("recipient") instanceof ObjectNode r)
                d.recipient = MAPPER.treeToValue(r, Party.class);
        } catch (IOException | IllegalArgumentException e) {
            throw new LetterException(e.getMessage());
        }
        return d;
    }

    private static String text(JsonNode root, String key) {
        return root.hasNonNull(key) ? root.get(key).asText() : null;
    }
}
