package com.bw.pdfixit.template.model;

import com.bw.pdfixit.I18n;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.awt.Color;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Where the fields of an invoice go on the pages of a template: the layout file, a JSON beside the template PDF.<br>
 * All lengths are millimetres from the top left corner of the page, as in DIN 5008. The template itself is a plain
 * letterhead; the engine writes on top of its pages.
 */
public class Layout {

    /**
     * The value of "format", it tells a layout file from other JSON files.
     */
    public static final String FORMAT = "pdfixit-layout";

    /**
     * The version this program writes and reads.
     */
    public static final int VERSION = 1;

    /**
     * The maximum size of a picture (e.g. a signature) stored in the layout.
     */
    public static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;

    /**
     * The source of the following pages (the second and later pages of an invoice).
     */
    public enum Continuation {
        /**
         * Page 2 of the template.
         */
        TEMPLATE("template"),
        /**
         * Page 1 of the template again; only fields on the following pages are drawn.
         */
        PAGE1("page1"),
        /**
         * The first page of another PDF, see {@link #continuationPdf}.
         */
        PDF("pdf"),
        /**
         * An empty page of the size of the template.
         */
        BLANK("blank");

        public final String json;

        Continuation(String json) {
            this.json = json;
        }
    }

    /**
     * The columns of the table of items.
     */
    public enum Column {
        POS("pos"), NAME("name"), QUANTITY("quantity"), UNIT("unit"), PRICE("price"), VAT_PERCENT("vatPercent"),
        TOTAL("total");

        public final String json;

        Column(String json) {
            this.json = json;
        }
    }

    /**
     * The two forms of DIN 5008: A with a small letterhead (address field from 27 mm), B with a large one (from 45 mm).
     */
    public enum Form {
        A(87, 192), B(105, 210);

        /**
         * The fold marks in mm from the top of the page.
         */
        public final double upperFold, lowerFold;

        Form(double upperFold, double lowerFold) {
            this.upperFold = upperFold;
            this.lowerFold = lowerFold;
        }
    }

    /**
     * The limits of {@link #foldMarkLength} in mm. The address field of DIN 5008 starts 20 mm from the left.
     */
    public static final double MIN_FOLD_MARK = 1, MAX_FOLD_MARK = 20;

    /**
     * The number of pages of the template the layout was made for, null if unknown. Used to detect a template that was
     * replaced by another file.
     */
    public Integer pageCount;

    /**
     * The size of the first page of the template in mm, null if unknown.
     */
    public Double pageWidth, pageHeight;

    /**
     * The size of the printed page 1, null for the size of the template. The page of the template is put on this
     * paper, see {@link com.bw.pdfixit.template.PageFit PageFit} and {@link #paperPosition}; all positions of the
     * layout are on the paper. Change it with {@link com.bw.pdfixit.template.PaperSetup PaperSetup}, which takes the
     * elements along.
     */
    public PageSize paper;

    /**
     * Where the page of the template is placed on the {@link #paper} in its original size. Null to scale it to fit. Not
     * used without a paper.
     */
    public Position paperPosition;

    /**
     * As {@link #paper}, for the following pages if they are made from a page of their own (page 2 of the template or
     * another PDF). Otherwise it is not used: they have the paper of page 1. In the file it is only written if it
     * differs from the one of page 1.
     */
    public PageSize nextPaper;

    /**
     * As {@link #paperPosition}, for {@link #nextPaper}.
     */
    public Position nextPaperPosition;

    /**
     * The value of "nextPaper" in the file for the size of the template.
     */
    private static final String TEMPLATE_PAPER = "template";

    /**
     * Null if not chosen yet: then page 2 of the template is used if it has one, otherwise the user is asked.
     */
    public Continuation continuation;

    /**
     * The page of {@link Continuation#PDF}: a PDF with that one page, stored in the layout.
     */
    public byte[] continuationPdf;

    public String fontName = "Arimo";
    public float fontSize = 10;

    /**
     * The fixed elements: fields and free elements with a rectangle.
     */
    public final List<Element> fields = new ArrayList<>();

    /**
     * The body regions, at most one for the first page and one for the following pages.
     */
    public final List<Region> regions = new ArrayList<>();

    /**
     * The guides of the layout editor, they are not printed.
     */
    public final List<Guide> guides = new ArrayList<>();

    /**
     * The flowing elements in their order.
     */
    public final List<Element> parts = new ArrayList<>();

    /**
     * The columns of the table. By default all: the unit and the VAT rate belong on an invoice (§ 14 UStG).
     */
    public final List<Column> columns = new ArrayList<>(List.of(Column.values()));

    /**
     * False to switch off the header row of the table.
     */
    public boolean tableHeader = true;

    /**
     * True to align the values of single-line fields that stand one below the other with their labels in front: they
     * start behind the widest label, as in a table. For the fixed fields of a column and for consecutive parts of the
     * body.
     */
    public boolean alignValues = true;

    /**
     * The lines and backgrounds of the table and the totals.
     */
    public TableStyle tableStyle = new TableStyle();

    /**
     * The form whose fold marks are printed on the first page, null for none.
     */
    public Form foldMarks;

    /**
     * The length of the fold marks from the left edge of the page, in mm. Most printers can't print the first 4 to
     * 5 mm.
     */
    public double foldMarkLength = 8;

    /**
     * The pictures of the image elements by name.
     */
    public final Map<String, LayoutImage> images = new LinkedHashMap<>();

    /**
     * The default parts of the body.
     */
    public static final List<String> DEFAULT_PARTS = List.of("note", "lines", "totals", "vatExemptionReason",
            "paymentTerms", "seller.accountHolder", "seller.iban", "seller.bic");

    /**
     * Thrown if a layout file can't be read.
     */
    public static class LayoutException extends IOException {
        public LayoutException(String message) {
            super(message);
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    // ---------------------------------------------------------------------------------------------- DIN 5008

    /**
     * The layout of DIN 5008 for A4: the return address and the address of the buyer in the address field, number and
     * dates in the information block on the right, the body below. On the following pages number and page at the top
     * right, the body below.
     */
    public static Layout din5008(Form form) {
        Layout l = new Layout();
        // The address field starts 20 mm from the left with 5 mm inner margin; the additional zone (return address)
        // is 17.7 mm high, the address zone 27.3 mm.
        double field = form == Form.A ? 27 : 45;
        Element sender = Element.field("seller.address", false, new Rect(25, field, 80, 5));
        sender.singleLine = true;
        sender.size = 7f;
        l.fields.add(sender);
        l.fields.add(Element.field("buyer.address", false, new Rect(25, field + 17.7, 80, 27.3)));
        // The information block: 125 mm from the left, 75 mm wide.
        double info = form == Form.A ? 32 : 50;
        String[] infoFields = {"number", "issueDate", "deliveryDate", "buyerReference"};
        for (int i = 0; i < infoFields.length; ++i)
            l.fields.add(rightAligned(Element.field(infoFields[i], false, new Rect(125, info + i * 5, 75, 5))));
        l.fields.add(rightAligned(Element.field("number", true, new Rect(125, 20, 75, 5))));
        l.fields.add(rightAligned(Element.field("page", true, new Rect(125, 25, 75, 5))));
        // The text starts two lines below the address field; 25 mm left and 20 mm right margin; above the footer.
        double body = field + 45 + 8.5;
        l.regions.add(new Region(false, new Rect(25, body, 165, 265 - body)));
        l.regions.add(new Region(true, new Rect(25, 35, 165, 230)));
        for (String id : DEFAULT_PARTS)
            l.parts.add(Element.field(id));
        return l;
    }

    private static Element rightAligned(Element e) {
        e.align = Element.Align.RIGHT;
        return e;
    }

    // ---------------------------------------------------------------------------------------------- modern invoice

    /**
     * The layout "modern invoice" for A4, for a page without a letterhead: everything is printed by the program. The
     * sender is at the top right, the recipient at the left, date and number below the sender, then a heading and the
     * items (without their position) on a light background. Bank account, tax numbers and contact are in the footer;
     * the place left of them (15 to 47 mm, from 263 mm) is free.
     */
    public static Layout modern() {
        Layout l = new Layout();
        l.fields.add(bold(value("seller.name", 140, 19.9, 65, 5, 10)));
        l.fields.add(value("seller.street", 140, 23.9, 65, 5, 10));
        l.fields.add(value("seller.zip", 140, 27.9, 11, 5, 10));
        l.fields.add(value("seller.city", 151, 27.9, 54, 5, 10));
        l.fields.add(labelled(value("seller.phone", 140, 35.9, 65, 5, 10)));
        l.fields.add(value("seller.email", 140, 40.2, 65, 5, 9));
        Element sender = value("seller.address", 26, 50.2, 85, 3, 6);
        sender.singleLine = true;
        l.fields.add(sender);
        l.fields.add(value("buyer.address", 26, 54.9, 85, 25, 10));

        l.fields.add(bold(text("Datum", "Date", new Rect(131, 74.9, 25, 5), 10)));
        l.fields.add(bold(text("Rechnungs-Nr.", "Invoice no.", new Rect(131, 79.9, 26, 5), 10)));
        l.fields.add(rightAligned(value("issueDate", 157, 74.9, 37, 5, 10)));
        l.fields.add(rightAligned(value("number", 157, 79.9, 37, 5, 10)));
        l.fields.add(rightAligned(value("page", 157, 84.9, 37, 5, 10)));
        l.fields.add(bold(text("Ihre Rechnung", "Your invoice", new Rect(26, 104, 100, 7), 14)));

        l.fields.add(bold(text("Bankverbindung", "Bank details", new Rect(51, 271.7, 51, 4), 8)));
        l.fields.add(value("seller.accountHolder", 51, 275.7, 51, 3.5, 8));
        l.fields.add(labelled(value("seller.iban", 51, 279.2, 51, 3.5, 8)));
        l.fields.add(labelled(value("seller.bic", 51, 282.7, 51, 3.5, 8)));
        l.fields.add(bold(text("Steuerangaben", "Tax details", new Rect(104, 271.7, 41, 4), 8)));
        l.fields.add(labelled(value("seller.vatId", 104, 275.7, 41, 3.5, 8)));
        l.fields.add(labelled(value("seller.taxId", 104, 279.2, 41, 3.5, 8)));
        // The label is the heading, so there is none without a contact.
        Element contact = labelled(value("seller.contactName", 146, 275.7, 59, 3.5, 8));
        contact.label.rect = new Rect(146, 271.7, 59, 4);
        l.fields.add(contact);

        l.fields.add(rightAligned(Element.field("number", true, new Rect(131, 20, 63, 5))));
        l.fields.add(rightAligned(Element.field("page", true, new Rect(131, 25, 63, 5))));

        l.regions.add(new Region(false, new Rect(26, 111.5, 168, 148.5)));
        l.regions.add(new Region(true, new Rect(26, 35, 168, 225)));
        l.parts.add(Element.field("lines"));
        l.parts.add(Element.field("totals"));
        for (String id : List.of("dueDate", "deliveryDate", "period", "buyerReference")) {
            Element e = Element.field(id);
            e.size = 9f;
            l.parts.add(e);
        }
        for (String id : List.of("vatExemptionReason", "paymentTerms", "note")) {
            Element e = Element.field(id);
            e.size = 9f;
            e.label = new Label(false);
            l.parts.add(e);
        }
        // The unit and the VAT rate belong on an invoice, only the position is left out.
        l.columns.remove(Column.POS);
        l.columns.remove(Column.NAME);
        l.columns.add(l.columns.indexOf(Column.UNIT) + 1, Column.NAME);
        l.tableStyle.headerLine = 0;
        l.tableStyle.endLine = 1.4f;
        l.tableStyle.totalsLine = 0;
        l.tableStyle.rowBackground = TableStyle.DEFAULT_BACKGROUND;
        l.tableStyle.overhang = 3;
        return l;
    }

    /**
     * A field on the first page without its label.
     */
    private static Element value(String id, double x, double y, double width, double height, float size) {
        Element e = Element.field(id, false, new Rect(x, y, width, height));
        // 10 is the size of the layout font.
        e.size = size == 10 ? null : (Float) size;
        e.label = new Label(false);
        return e;
    }

    /**
     * A text on the first page.
     */
    private static Element text(String german, String english, Rect rect, float size) {
        Element e = new Element();
        e.type = Element.Type.TEXT;
        e.text.put("de", german);
        e.text.put("en", english);
        e.rect = rect;
        e.size = size == 10 ? null : (Float) size;
        return e;
    }

    private static Element labelled(Element e) {
        e.label = new Label(true);
        return e;
    }

    private static Element bold(Element e) {
        e.bold = true;
        return e;
    }

    /**
     * The body region of the first or the following pages as stored, null if the layout has none.
     */
    public Region region(boolean next) {
        for (Region r : regions)
            if (r.next() == next)
                return r;
        return null;
    }

    /**
     * True if a field is in the layout, with a rectangle or in the body.
     */
    public boolean has(LayoutField field) {
        return fields.stream().anyMatch(e -> e.field() == field) || parts.stream().anyMatch(e -> e.field() == field);
    }

    /**
     * Stores a picture for image elements.
     *
     * @throws LayoutException If the picture is larger than {@link #MAX_IMAGE_BYTES} or not PNG, JPEG or PDF.
     */
    public void putImage(String name, LayoutImage image) throws LayoutException {
        if (!LayoutImage.PNG.equals(image.format()) && !LayoutImage.JPEG.equals(image.format())
                && !image.isVector())
            throw new LayoutException(I18n.t("layout.imageFormat", name));
        if (image.data().length > MAX_IMAGE_BYTES)
            throw new LayoutException(I18n.t("layout.imageTooLarge", name, MAX_IMAGE_BYTES / (1024 * 1024)));
        images.put(name, image);
    }

    // -------------------------------------------------------------------------------------------------- JSON

    /**
     * Checks if the JSON carries the marker of a layout file.
     */
    public static boolean isLayout(JsonNode root) {
        return root != null && root.isObject() && FORMAT.equals(root.path("format").asText(null));
    }

    /**
     * Checks if the bytes are a layout file (JSON with the marker), without reading it further.
     */
    public static boolean isLayout(byte[] json) {
        try {
            return isLayout(MAPPER.readTree(json));
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Reads a layout file.
     *
     * @param json The content of the file.
     * @throws LayoutException If it is no layout file or not valid.
     */
    public static Layout fromJson(byte[] json) throws LayoutException {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (IOException e) {
            throw invalid(e.getMessage());
        }
        if (!isLayout(root))
            throw invalid("no " + FORMAT);
        int version = root.path("version").asInt(VERSION);
        if (version > VERSION)
            throw new LayoutException(I18n.t("layout.newerVersion", version));
        Layout l = new Layout();
        l.fields.clear();
        l.parts.clear();
        if (root.has("pageCount"))
            l.pageCount = root.get("pageCount").asInt();
        JsonNode size = root.get("pageSize");
        if (size != null) {
            if (!size.isArray() || size.size() != 2 || !size.get(0).isNumber() || !size.get(1).isNumber())
                throw invalid("pageSize");
            l.pageWidth = size.get(0).asDouble();
            l.pageHeight = size.get(1).asDouble();
        }
        if (root.hasNonNull("paper"))
            l.paper = paper(root, "paper");
        l.paperPosition = position(root, "paperPosition");
        if (root.hasNonNull("nextPaper")) {
            if (!TEMPLATE_PAPER.equals(root.get("nextPaper").asText()))
                l.nextPaper = paper(root, "nextPaper");
            l.nextPaperPosition = position(root, "nextPaperPosition");
        } else {
            l.nextPaper = l.paper;
            l.nextPaperPosition = l.paperPosition;
        }
        if (root.hasNonNull("continuation")) {
            String c = root.get("continuation").asText();
            for (Continuation v : Continuation.values())
                if (v.json.equals(c))
                    l.continuation = v;
            if (l.continuation == null)
                throw invalid("continuation \"" + c + "\"");
        }
        l.alignValues = root.path("alignValues").asBoolean(true);
        if (root.hasNonNull("continuationPdf")) {
            try {
                l.continuationPdf = Base64.getDecoder().decode(root.get("continuationPdf").asText());
            } catch (IllegalArgumentException e) {
                throw invalid("continuationPdf");
            }
        }
        JsonNode font = root.get("font");
        if (font != null) {
            l.fontName = font.path("name").asText(l.fontName);
            l.fontSize = (float) font.path("size").asDouble(l.fontSize);
        }
        // The pictures first: the elements refer to them.
        JsonNode images = root.get("images");
        if (images != null) {
            if (!images.isObject())
                throw invalid("images");
            for (var e : images.properties()) {
                // An SVG of a development version: left out, its elements report the missing picture, and the user
                // imports the SVG again.
                if ("svg".equals(e.getValue().path("format").asText("")))
                    continue;
                byte[] data;
                try {
                    // Line breaks of a hand-edited file are allowed, other characters are not.
                    data = Base64.getDecoder().decode(e.getValue().path("data").asText("").replaceAll("\\s", ""));
                } catch (IllegalArgumentException ex) {
                    throw invalid("images." + e.getKey() + ": " + ex.getMessage());
                }
                l.putImage(e.getKey(), new LayoutImage(e.getValue().path("format").asText(""), data));
            }
        }
        JsonNode fields = root.get("fields");
        if (fields != null) {
            if (!fields.isArray())
                throw invalid("fields");
            for (JsonNode f : fields) {
                Element e = element(f, "fields");
                if (e.rect == null)
                    throw invalid("fields: " + e.name() + " without rect");
                l.fields.add(e);
            }
        }
        JsonNode body = root.get("body");
        if (body != null) {
            for (JsonNode r : body.path("regions"))
                l.regions.add(new Region(next(r.get("page"), "body.regions"), rect(r.get("rect"), "body.regions")));
            if (body.has("parts")) {
                if (!body.get("parts").isArray())
                    throw invalid("body.parts");
                for (JsonNode p : body.get("parts")) {
                    Element e = element(p, "body.parts");
                    if (e.rect != null)
                        throw invalid("body.parts: " + e.name() + " with rect");
                    l.parts.add(e);
                }
            }
        }
        JsonNode guides = root.get("guides");
        if (guides != null) {
            if (!guides.isArray())
                throw invalid("guides");
            for (JsonNode n : guides) {
                boolean vertical = n.has("x");
                JsonNode position = n.get(vertical ? "x" : "y");
                if (position == null || !position.isNumber())
                    throw invalid("guides: " + n);
                l.guides.add(new Guide(next(n.get("page"), "guides"), vertical, position.asDouble()));
            }
        }
        JsonNode marks = root.get("foldMarks");
        if (marks != null) {
            for (Form f : Form.values())
                if (f.name().equals(marks.path("form").asText()))
                    l.foldMarks = f;
            if (l.foldMarks == null)
                throw invalid("foldMarks: form " + marks.get("form"));
            JsonNode length = marks.get("length");
            if (length != null) {
                if (!length.isNumber() || length.asDouble() < MIN_FOLD_MARK || length.asDouble() > MAX_FOLD_MARK)
                    throw invalid("foldMarks: length " + length);
                l.foldMarkLength = length.asDouble();
            }
        }
        JsonNode table = root.get("table");
        if (table != null) {
            if (table.has("columns")) {
                l.columns.clear();
                for (JsonNode c : table.get("columns")) {
                    Column column = null;
                    for (Column v : Column.values())
                        if (v.json.equals(c.asText()))
                            column = v;
                    if (column == null)
                        throw invalid("table.columns \"" + c.asText() + "\"");
                    l.columns.add(column);
                }
            }
            l.tableHeader = table.path("header").asBoolean(true);
            TableStyle style = l.tableStyle;
            JsonNode lines = table.path("lines");
            style.headerLine = (float) tableNumber(lines, "header", style.headerLine, TableStyle.MAX_LINE);
            style.rowLine = (float) tableNumber(lines, "rows", style.rowLine, TableStyle.MAX_LINE);
            style.endLine = (float) tableNumber(lines, "end", style.endLine, TableStyle.MAX_LINE);
            style.totalsLine = (float) tableNumber(lines, "totals", style.totalsLine, TableStyle.MAX_LINE);
            JsonNode backgrounds = table.path("backgrounds");
            style.headerBackground = color(backgrounds, "header");
            style.rowBackground = color(backgrounds, "rows");
            style.alternate = backgrounds.path("alternate").asBoolean(false);
            style.overhang = tableNumber(table, "overhang", style.overhang, TableStyle.MAX_OVERHANG);
            style.columnScale = tableNumber(table, "columnScale", style.columnScale, TableStyle.MAX_COLUMN_SCALE);
            if (style.columnScale < TableStyle.MIN_COLUMN_SCALE)
                throw invalid("table: columnScale " + table.get("columnScale"));
        }
        return l;
    }

    /**
     * A number of the table style from 0 to the maximum, the default if it is missing.
     */
    private static double tableNumber(JsonNode parent, String key, double defaultValue, double max)
            throws LayoutException {
        JsonNode n = parent.get(key);
        if (n == null)
            return defaultValue;
        if (!n.isNumber() || n.asDouble() < 0 || n.asDouble() > max)
            throw invalid("table: " + key + " " + n);
        return n.asDouble();
    }

    /**
     * A colour like "#f5f5f5", null if it is missing.
     */
    private static Color color(JsonNode parent, String key) throws LayoutException {
        if (!parent.hasNonNull(key))
            return null;
        String value = parent.get(key).asText();
        if (!value.matches("#[0-9a-fA-F]{6}"))
            throw invalid("table: " + key + " " + parent.get(key));
        return new Color(Integer.parseInt(value.substring(1), 16));
    }

    private static String hex(Color color) {
        return String.format("#%06x", color.getRGB() & 0xffffff);
    }

    private static LayoutException invalid(String detail) {
        return new LayoutException(I18n.t("layout.invalid", detail));
    }

    private static boolean next(JsonNode page, String where) throws LayoutException {
        if (page == null || page.isNull() || (page.isInt() && page.asInt() == 1))
            return false;
        if ("next".equals(page.asText()))
            return true;
        throw invalid(where + ": page " + page);
    }

    private static PageSize paper(JsonNode root, String name) throws LayoutException {
        PageSize size = PageSize.ofKey(root.get(name).asText());
        if (size == null)
            throw invalid(name + " " + root.get(name));
        return size;
    }

    private static Position position(JsonNode root, String name) throws LayoutException {
        JsonNode n = root.get(name);
        if (n == null)
            return null;
        if (!n.isArray() || n.size() != 2)
            throw invalid(name + " " + n);
        for (JsonNode value : n)
            if (!value.isNumber() || Math.abs(value.asDouble()) > Position.MAX)
                throw invalid(name + " " + n);
        return new Position(n.get(0).asDouble(), n.get(1).asDouble());
    }

    private static void position(ObjectNode root, String name, Position position) {
        ArrayNode array = root.putArray(name);
        number(array, position.x());
        number(array, position.y());
    }

    private static Rect rect(JsonNode r, String where) throws LayoutException {
        if (r == null || !r.isArray() || r.size() != 4)
            throw invalid(where + ": rect");
        for (JsonNode n : r)
            if (!n.isNumber())
                throw invalid(where + ": rect " + r);
        Rect rect = new Rect(r.get(0).asDouble(), r.get(1).asDouble(), r.get(2).asDouble(), r.get(3).asDouble());
        if (rect.width() <= 0 || rect.height() <= 0)
            throw invalid(where + ": rect " + r);
        return rect;
    }

    private static Element element(JsonNode n, String where) throws LayoutException {
        Element e = new Element();
        if (n.isTextual()) {
            e.id = n.asText();
            return e;
        }
        if (!n.isObject())
            throw invalid(where + ": " + n);
        String type = n.path("type").asText("field");
        switch (type) {
            case "field" -> {
                e.type = Element.Type.FIELD;
                e.id = n.path("id").asText(null);
                if (e.id == null)
                    throw invalid(where + ": field without id");
                if (e.isCode() && n.has("width")) {
                    JsonNode width = n.get("width");
                    if (!width.isNumber() || width.asDouble() < Element.MIN_CODE_WIDTH
                            || width.asDouble() > Element.MAX_CODE_WIDTH)
                        throw invalid(where + ": " + e.name() + ": width " + width);
                    e.width = width.asDouble();
                }
            }
            case "text" -> {
                e.type = Element.Type.TEXT;
                JsonNode t = n.get("text");
                if (t != null && t.isTextual())
                    e.text.put("", t.asText());
                else if (t != null && t.isObject())
                    t.properties().forEach(x -> e.text.put(x.getKey(), x.getValue().asText()));
                else
                    throw invalid(where + ": text without text");
                e.template = n.path("template").asBoolean(false);
            }
            case "image" -> {
                e.type = Element.Type.IMAGE;
                e.image = n.path("image").asText(null);
                if (e.image == null)
                    throw invalid(where + ": image without image");
                if (n.has("width"))
                    e.width = n.get("width").asDouble();
                imageOptions(e, n, where + ": " + e.name());
            }
            default -> throw invalid(where + ": type \"" + type + "\"");
        }
        e.next = next(n.get("page"), where);
        if (n.has("rect"))
            e.rect = rect(n.get("rect"), where + ": " + e.name());
        if (n.has("size"))
            e.size = (float) n.get("size").asDouble();
        if (n.hasNonNull("align")) {
            try {
                e.align = Element.Align.valueOf(n.get("align").asText().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw invalid(where + ": align " + n.get("align"));
            }
        }
        e.bold = n.path("bold").asBoolean(false);
        e.singleLine = n.path("singleLine").asBoolean(false);
        JsonNode space = n.get("spaceBefore");
        if (space != null) {
            if (!space.isNumber() || space.asDouble() < 0 || space.asDouble() > Element.MAX_SPACE)
                throw invalid(where + ": " + e.name() + ": spaceBefore " + space);
            e.spaceBefore = space.asDouble();
        }
        JsonNode label = n.get("label");
        if (label != null && !label.isNull())
            e.label = label(label, where + ": " + e.name());
        JsonNode group = n.get("group");
        if (group != null && !group.isNull()) {
            if (!group.isInt() || group.asInt() < 1)
                throw invalid(where + ": " + e.name() + ": group " + group);
            e.group = group.asInt();
        }
        return e;
    }

    /**
     * Reads how an image is cropped, turned and how opaque it is.
     */
    private static void imageOptions(Element e, JsonNode n, String where) throws LayoutException {
        JsonNode crop = n.get("crop");
        if (crop != null) {
            if (!crop.isArray() || crop.size() != 4)
                throw invalid(where + ": crop " + crop);
            for (JsonNode side : crop)
                if (!side.isNumber())
                    throw invalid(where + ": crop " + crop);
            e.crop = new Crop(crop.get(0).asDouble(), crop.get(1).asDouble(), crop.get(2).asDouble(),
                    crop.get(3).asDouble());
            if (!e.crop.isValid())
                throw invalid(where + ": crop " + crop);
        }
        JsonNode rotation = n.get("rotation");
        if (rotation != null) {
            if (!rotation.isNumber() || Math.abs(rotation.asDouble()) > 360)
                throw invalid(where + ": rotation " + rotation);
            e.rotation = Element.normalizedRotation(rotation.asDouble());
        }
        JsonNode opacity = n.get("opacity");
        if (opacity != null) {
            if (!opacity.isInt() || opacity.asInt() < Element.MIN_OPACITY || opacity.asInt() > 100)
                throw invalid(where + ": opacity " + opacity);
            e.opacity = opacity.asInt();
        }
        JsonNode dpi = n.get("dpi");
        if (dpi != null) {
            if (!dpi.isInt() || dpi.asInt() < Element.MIN_DPI || dpi.asInt() > Element.MAX_DPI)
                throw invalid(where + ": dpi " + dpi);
            e.dpi = dpi.asInt();
        }
    }

    private static Label label(JsonNode n, String where) throws LayoutException {
        if (n.isBoolean())
            return new Label(n.asBoolean());
        Label l = new Label();
        if (n.isTextual()) {
            l.text = n.asText();
            return l;
        }
        if (!n.isObject())
            throw invalid(where + ": label");
        l.text = n.path("text").asText(null);
        l.template = n.path("template").asBoolean(false);
        if (n.has("rect"))
            l.rect = rect(n.get("rect"), where + ": label");
        if (n.hasNonNull("position")) {
            try {
                l.position = Label.Position.valueOf(n.get("position").asText().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw invalid(where + ": label position " + n.get("position"));
            }
        }
        l.dx = n.path("dx").asDouble(0);
        return l;
    }

    /**
     * Writes the layout file.
     */
    public byte[] toJson() {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("format", FORMAT);
        root.put("version", VERSION);
        if (pageCount != null)
            root.put("pageCount", pageCount);
        if (pageWidth != null && pageHeight != null) {
            ArrayNode size = root.putArray("pageSize");
            number(size, pageWidth);
            number(size, pageHeight);
        }
        if (paper != null)
            root.put("paper", paper.key());
        if (paper != null && paperPosition != null)
            position(root, "paperPosition", paperPosition);
        if (!Objects.equals(paper, nextPaper)
                || nextPaper != null && !Objects.equals(paperPosition, nextPaperPosition)) {
            root.put("nextPaper", nextPaper == null ? TEMPLATE_PAPER : nextPaper.key());
            if (nextPaper != null && nextPaperPosition != null)
                position(root, "nextPaperPosition", nextPaperPosition);
        }
        if (continuation != null)
            root.put("continuation", continuation.json);
        if (continuationPdf != null)
            root.put("continuationPdf", Base64.getEncoder().encodeToString(continuationPdf));
        if (!alignValues)
            root.put("alignValues", false);
        ObjectNode font = root.putObject("font");
        font.put("name", fontName);
        number(font, "size", fontSize);
        ArrayNode fieldsNode = root.putArray("fields");
        for (Element e : fields)
            fieldsNode.add(element(e));
        ObjectNode body = root.putObject("body");
        ArrayNode regionsNode = body.putArray("regions");
        for (Region r : regions) {
            ObjectNode o = regionsNode.addObject();
            page(o, r.next());
            rect(o, "rect", r.rect());
        }
        ArrayNode partsNode = body.putArray("parts");
        for (Element e : parts) {
            ObjectNode o = element(e);
            // A field with nothing but its id is written as the id alone.
            if (o.size() == 1 && o.has("id"))
                partsNode.add(e.id);
            else
                partsNode.add(o);
        }
        ObjectNode table = root.putObject("table");
        ArrayNode columnsNode = table.putArray("columns");
        for (Column c : columns)
            columnsNode.add(c.json);
        table.put("header", tableHeader);
        // Only what differs from the defaults.
        TableStyle defaults = new TableStyle();
        if (tableStyle.headerLine != defaults.headerLine || tableStyle.rowLine != defaults.rowLine
                || tableStyle.endLine != defaults.endLine || tableStyle.totalsLine != defaults.totalsLine) {
            ObjectNode lines = table.putObject("lines");
            number(lines, "header", tableStyle.headerLine);
            number(lines, "rows", tableStyle.rowLine);
            number(lines, "end", tableStyle.endLine);
            number(lines, "totals", tableStyle.totalsLine);
        }
        if (tableStyle.headerBackground != null || tableStyle.rowBackground != null) {
            ObjectNode backgrounds = table.putObject("backgrounds");
            if (tableStyle.headerBackground != null)
                backgrounds.put("header", hex(tableStyle.headerBackground));
            if (tableStyle.rowBackground != null) {
                backgrounds.put("rows", hex(tableStyle.rowBackground));
                if (tableStyle.alternate)
                    backgrounds.put("alternate", true);
            }
        }
        if (tableStyle.overhang != defaults.overhang)
            number(table, "overhang", tableStyle.overhang);
        if (tableStyle.columnScale != defaults.columnScale)
            number(table, "columnScale", tableStyle.columnScale);
        if (foldMarks != null) {
            ObjectNode marks = root.putObject("foldMarks");
            marks.put("form", foldMarks.name());
            number(marks, "length", foldMarkLength);
        }
        if (!guides.isEmpty()) {
            ArrayNode guidesNode = root.putArray("guides");
            for (Guide g : guides) {
                ObjectNode o = guidesNode.addObject();
                page(o, g.next());
                number(o, g.vertical() ? "x" : "y", g.position());
            }
        }
        if (!images.isEmpty()) {
            ObjectNode imagesNode = root.putObject("images");
            images.forEach((name, image) -> {
                ObjectNode o = imagesNode.putObject(name);
                o.put("format", image.format());
                o.put("data", Base64.getEncoder().encodeToString(image.data()));
            });
        }
        try {
            return MAPPER.writeValueAsBytes(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ObjectNode element(Element e) {
        ObjectNode o = MAPPER.createObjectNode();
        switch (e.type) {
            case FIELD -> {
                o.put("id", e.id);
                if (e.width != null)
                    number(o, "width", e.width);
            }
            case TEXT -> {
                o.put("type", "text");
                if (e.text.size() == 1 && e.text.containsKey(""))
                    o.put("text", e.text.get(""));
                else {
                    ObjectNode t = o.putObject("text");
                    e.text.forEach(t::put);
                }
                if (e.template)
                    o.put("template", true);
            }
            case IMAGE -> {
                o.put("type", "image");
                o.put("image", e.image);
                if (e.width != null)
                    number(o, "width", e.width);
                if (e.crop != null) {
                    ArrayNode crop = o.putArray("crop");
                    number(crop, e.crop.left());
                    number(crop, e.crop.top());
                    number(crop, e.crop.right());
                    number(crop, e.crop.bottom());
                }
                if (e.rotation != 0)
                    number(o, "rotation", e.rotation);
                if (e.opacity != 100)
                    o.put("opacity", e.opacity);
                if (e.dpi != null)
                    o.put("dpi", e.dpi);
            }
        }
        if (e.rect != null) {
            page(o, e.next);
            rect(o, "rect", e.rect);
        }
        if (e.size != null)
            number(o, "size", e.size);
        if (e.align != null)
            o.put("align", e.align.name().toLowerCase(Locale.ROOT));
        if (e.bold)
            o.put("bold", true);
        if (e.singleLine)
            o.put("singleLine", true);
        if (e.spaceBefore != null)
            number(o, "spaceBefore", e.spaceBefore);
        if (e.group != null)
            o.put("group", e.group);
        Label l = e.label;
        if (l != null) {
            if (!l.shown)
                o.put("label", false);
            else if (l.isSimple() && l.text == null)
                o.put("label", true);
            else if (l.isSimple())
                o.put("label", l.text);
            else {
                ObjectNode lo = o.putObject("label");
                if (l.text != null)
                    lo.put("text", l.text);
                if (l.template)
                    lo.put("template", true);
                if (l.rect != null)
                    rect(lo, "rect", l.rect);
                if (l.position != null)
                    lo.put("position", l.position.name().toLowerCase(Locale.ROOT));
                if (l.dx != 0)
                    number(lo, "dx", l.dx);
            }
        }
        return o;
    }

    private static void page(ObjectNode o, boolean next) {
        if (next)
            o.put("page", "next");
        else
            o.put("page", 1);
    }

    private static void rect(ObjectNode o, String key, Rect r) {
        ArrayNode a = o.putArray(key);
        number(a, r.x());
        number(a, r.y());
        number(a, r.width());
        number(a, r.height());
    }

    /**
     * Whole numbers without decimals, others rounded to a hundredth of a millimetre.
     */
    private static void number(ArrayNode a, double v) {
        double rounded = Math.round(v * 100) / 100.0;
        if (rounded == Math.rint(rounded))
            a.add((long) rounded);
        else
            a.add(rounded);
    }

    private static void number(ObjectNode o, String key, double v) {
        double rounded = Math.round(v * 100) / 100.0;
        if (rounded == Math.rint(rounded))
            o.put(key, (long) rounded);
        else
            o.put(key, rounded);
    }
}
