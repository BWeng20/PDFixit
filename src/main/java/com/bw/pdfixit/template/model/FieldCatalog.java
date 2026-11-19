package com.bw.pdfixit.template.model;

import com.bw.pdfixit.I18n;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The fields of a kind of document, in groups: read from the resource {@code /documents/<document>/fields.json}. Example:
 * <pre>
 * {"groups": [
 *   {"id": "document", "fields": [
 *     {"id": "number"},
 *     {"id": "issueDate", "format": "date"},
 *     {"id": "lines", "kind": "table", "placement": "flowing", "style": "table"}]},
 *   {"id": "sender", "prefix": true, "fields": [
 *     {"id": "sender.name", "shortName": true}]}]}
 * </pre>
 * A field has the attributes of {@link FieldDef}; left out are: kind "line", placement "any", label true, inTexts
 * true for "line" and "block", format "text", keepWithPrevious none ({@code true} is "*"), the others false or none.
 * With "prefix" the editor shows the name of the group in front of the names of its fields.<br>
 * The labels that are printed are the messages {@code print.<document>.label.<id>}, else
 * {@code print.label.<id>}; the name of a group is {@code layoutEditor.group.<group>}.
 */
public final class FieldCatalog {

    /**
     * A group of fields in the menus of the editor.
     *
     * @param prefix True if the names of its fields start with the name of the group.
     */
    public record Group(String id, boolean prefix, List<String> fields) {
    }

    private static final Map<String, FieldCatalog> LOADED = new HashMap<>();

    /**
     * The id of the kind of document.
     */
    public final String document;
    private final Map<String, FieldDef> fields = new LinkedHashMap<>();
    private final List<Group> groups = new ArrayList<>();

    private FieldCatalog(String document) {
        this.document = document;
    }

    /**
     * The fields of a kind of document.
     *
     * @throws IllegalArgumentException If there is no catalog for it or it can't be read: an error of the program.
     */
    public static synchronized FieldCatalog of(String document) {
        FieldCatalog c = LOADED.get(document);
        if (c == null) {
            c = load(document);
            LOADED.put(document, c);
        }
        return c;
    }

    /**
     * True if there is a catalog for a kind of document.
     */
    public static boolean exists(String document) {
        return document != null && document.matches("[a-z]+")
                && FieldCatalog.class.getResource("/documents/" + document + "/fields.json") != null;
    }

    private static FieldCatalog load(String document) {
        if (!exists(document))
            throw new IllegalArgumentException("No fields of the document \"" + document + "\"");
        try (InputStream in = FieldCatalog.class.getResourceAsStream("/documents/" + document + "/fields.json")) {
            JsonNode root = new ObjectMapper().readTree(in);
            FieldCatalog c = new FieldCatalog(document);
            for (JsonNode g : root.path("groups")) {
                String group = g.path("id").asText();
                List<String> ids = new ArrayList<>();
                for (JsonNode f : g.path("fields")) {
                    FieldDef def = field(f, group);
                    if (c.fields.put(def.id, def) != null)
                        throw new IllegalArgumentException(document + ": field " + def.id + " twice");
                    ids.add(def.id);
                }
                c.groups.add(new Group(group, g.path("prefix").asBoolean(false), List.copyOf(ids)));
            }
            return c;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final Set<String> ATTRIBUTES = Set.of("id", "kind", "placement", "label", "inTexts", "format",
            "keepWithPrevious", "keepFollowing", "shortName", "joinable", "style");

    private static FieldDef field(JsonNode f, String group) {
        for (Iterator<String> names = f.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!ATTRIBUTES.contains(name))
                throw new IllegalArgumentException("Unknown attribute " + name + " of field " + f.path("id"));
        }
        String id = f.path("id").asText();
        if (id.isEmpty())
            throw new IllegalArgumentException("Field without id in group " + group);
        FieldDef.Kind kind = FieldDef.Kind.valueOf(f.path("kind").asText("line").toUpperCase(Locale.ROOT));
        FieldDef.Placement placement = switch (f.path("placement").asText("any")) {
            case "any" -> FieldDef.Placement.ANY;
            case "fixed" -> FieldDef.Placement.FIXED_ONLY;
            case "flowing" -> FieldDef.Placement.FLOWING_ONLY;
            default -> throw new IllegalArgumentException("Placement of " + id + ": " + f.path("placement"));
        };
        boolean text = kind == FieldDef.Kind.LINE || kind == FieldDef.Kind.BLOCK;
        JsonNode keep = f.path("keepWithPrevious");
        String keepWith = keep.isBoolean() ? (keep.asBoolean() ? "*" : null) : keep.isTextual() ? keep.asText() : null;
        return new FieldDef(id, kind, placement, f.path("label").asBoolean(true), f.path("inTexts").asBoolean(text),
                FieldDef.Format.valueOf(f.path("format").asText("text").toUpperCase(Locale.ROOT)), keepWith,
                f.path("keepFollowing").asBoolean(false), f.path("shortName").asBoolean(false),
                f.path("joinable").asBoolean(false),
                FieldDef.Style.valueOf(f.path("style").asText("none").toUpperCase(Locale.ROOT)), group);
    }

    /**
     * The field of an id.
     *
     * @return The field, null if the document has none of that id.
     */
    public FieldDef field(String id) {
        return id == null ? null : fields.get(id);
    }

    /**
     * All fields, in the order of the groups.
     */
    public List<FieldDef> fields() {
        return List.copyOf(fields.values());
    }

    public List<Group> groups() {
        return Collections.unmodifiableList(groups);
    }

    /**
     * The fields that can be used in texts, with their format, see {@code TextTemplate}.
     */
    public Map<String, FieldDef.Format> textFields() {
        Map<String, FieldDef.Format> m = new LinkedHashMap<>();
        for (FieldDef f : fields.values())
            if (f.inTexts)
                m.put(f.id, f.format);
        return m;
    }

    /**
     * The label that is printed in front of a value.
     *
     * @return The text, {@code [print.label.<id>]} if there is none.
     */
    public String label(String id, Locale language) {
        String own = I18n.t(language, "print." + document + ".label." + id);
        return own.startsWith("[") ? I18n.t(language, "print.label." + id) : own;
    }

    /**
     * A readable name of a field in the language of the program, e.g. "Verkäufer: Straße". The id if it has no label.
     */
    public String name(String id) {
        String label = label(id, I18n.getLocale());
        if (label.startsWith("["))
            return id;
        FieldDef f = field(id);
        if (f == null || f.shortName)
            return label;
        for (Group g : groups)
            if (g.id().equals(f.group) && g.prefix())
                return I18n.t("layoutEditor.group." + g.id()) + ": " + label;
        return label;
    }
}
