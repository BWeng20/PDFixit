package com.bw.pdfixit.template;

import com.bw.jtools.svg.PaintWrapper;
import com.bw.jtools.svg.Path;
import com.bw.jtools.svg.SvgColor;
import com.bw.pdfixit.I18n;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.Text;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringTokenizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Checks an SVG and makes a simple one of it for jSVG. What jSVG doesn't draw, or draws differently without telling it,
 * is refused: a wrong logo on an invoice must not go unnoticed. The new SVG has only checked values and references to
 * itself, and
 * <ul>
 * <li>the styles (attributes, simple style sheets, "style" attributes) are attributes</li>
 * <li>what isn't displayed is left out, jSVG would draw it</li>
 * <li>"use" is replaced by a copy: for jSVG its attributes would replace those of the element</li>
 * <li>a gradient has all its values and stops itself, and stops at the same place are a little apart (Java needs
 * that)</li>
 * <li>text is paths, see {@link SvgTextLayout}</li>
 * <li>each element has a new id, and the opacity is in {@link Result#opacities()}: jSVG can only make each shape
 * transparent, not a group, and gradients twice</li>
 * </ul>
 * Nothing outside the file is ever read, and the number of elements is limited, also of those "use" makes.
 */
final class SvgReader {

    /**
     * The limits: the size of the file, the number of elements that are drawn, and how deep they are.
     */
    static final int MAX_BYTES = 2 * 1024 * 1024, MAX_ELEMENTS = 10_000, MAX_DEPTH = 60;

    /**
     * More limits: the length of the new SVG (copies of a long path), the nodes and rules that are looked at, the rules
     * of the style sheets, the length of values that are taken apart, and how many reasons are in a message.
     */
    private static final int MAX_LENGTH = 8 * 1024 * 1024, MAX_WORK = 2_000_000, MAX_RULES = 2_000, MAX_VALUE = 2_000,
            MAX_REASONS = 6;

    /**
     * The limits of text: what a character takes compared to other work, and the length of a path with text on it.
     */
    private static final int TEXT_WORK = 100, MAX_TEXT_PATH = 20_000;

    /**
     * The size of text without one, and the smallest and biggest one.
     */
    private static final double TEXT_SIZE = 16, MIN_TEXT_SIZE = 1e-4, MAX_TEXT_SIZE = 1e5;

    private static final String SVG = "http://www.w3.org/2000/svg";
    private static final String XLINK = "http://www.w3.org/1999/xlink";

    /**
     * Bigger numbers are refused.
     */
    private static final double MAX_NUMBER = 1e6;

    /**
     * The least distance of two stops of a gradient.
     */
    private static final double STOP_DISTANCE = 0.00001;

    private static final String NUMBER = "[+-]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?";
    private static final Pattern LENGTH = Pattern.compile("(" + NUMBER + ")(px|%)?");
    private static final Pattern TEXT_LENGTH = Pattern.compile("(" + NUMBER + ")(px|pt|pc|mm|cm|in|em|ex|rem|%)?");
    private static final Pattern NUMBERS = Pattern.compile(NUMBER);
    private static final Pattern TRANSFORM = Pattern.compile("\\s*+,?\\s*+([a-zA-Z]++)\\s*+\\(([^()]*+)\\)\\s*+");
    private static final Pattern URL = Pattern.compile("url\\(\\s*(['\"]?)#([^'\"()\\s]+)\\1\\s*\\)");
    private static final Pattern HEX = Pattern.compile("#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})");
    private static final Pattern RGB = Pattern.compile("rgb\\(([^()]*)\\)");
    private static final Pattern SELECTOR = Pattern.compile("\\*|[.#]?[A-Za-z_][\\w-]*");

    /**
     * The geometry of the shapes: the attributes that are numbers. The last ones of "rect", and those of "circle" and
     * "ellipse", must be positive, otherwise nothing is drawn.
     */
    private static final Map<String, List<String>> SHAPES = Map.of(
            "path", List.of(), "polyline", List.of(), "polygon", List.of(),
            "line", List.of("x1", "y1", "x2", "y2"),
            "rect", List.of("x", "y", "rx", "ry", "width", "height"),
            "circle", List.of("cx", "cy", "r"),
            "ellipse", List.of("cx", "cy", "rx", "ry"));

    /**
     * The commands of a path, and how many numbers each of them has.
     */
    private static final String COMMANDS = "MLHVCSQTAZ";
    private static final int[] OPERANDS = {2, 2, 1, 1, 6, 4, 4, 2, 7, 0};

    /**
     * Elements that draw nothing where they are. If one that isn't supported is used, the property that refers to it is
     * refused.
     */
    private static final Set<String> NOT_DRAWN = Set.of("title", "desc", "metadata", "defs", "style", "symbol",
            "clipPath", "linearGradient", "radialGradient", "filter", "mask", "pattern", "marker");

    private static final Set<String> ANIMATIONS = Set.of("animate", "animateColor", "animateMotion",
            "animateTransform", "set", "discard");

    /**
     * Properties that are only supported with these values, i.e. if they change nothing.
     */
    private static final Map<String, Set<String>> FIXED = Map.ofEntries(
            Map.entry("mask", Set.of("none")), Map.entry("mask-image", Set.of("none")),
            Map.entry("filter", Set.of("none")),
            Map.entry("marker", Set.of("none")), Map.entry("marker-start", Set.of("none")),
            Map.entry("marker-mid", Set.of("none")), Map.entry("marker-end", Set.of("none")),
            Map.entry("visibility", Set.of("visible")), Map.entry("mix-blend-mode", Set.of("normal")),
            Map.entry("paint-order", Set.of("normal", "fill", "fill stroke", "fill stroke markers",
                    "fill markers stroke")),
            Map.entry("vector-effect", Set.of("none")),
            Map.entry("color-interpolation", Set.of("auto", "srgb")));

    /**
     * Properties that change nothing in a picture without filters and interaction.
     */
    private static final Set<String> IGNORED = Set.of("line-height", "kerning", "unicode-bidi", "alignment-baseline",
            "inline-size", "shape-inside", "shape-subtract", "shape-padding", "shape-margin",
            "shape-rendering", "color-rendering", "image-rendering", "enable-background", "overflow", "pointer-events",
            "cursor", "isolation", "solid-color", "solid-opacity", "flood-color", "flood-opacity", "lighting-color",
            "color-interpolation-filters", "block-progression", "glyph-orientation-vertical",
            "glyph-orientation-horizontal", "clip-rule", "user-select");

    /**
     * The properties of text. They are inherited, and only checked if there is text.
     */
    private static final Set<String> TEXT = Set.of("font", "font-family", "font-size", "font-style", "font-weight",
            "font-variant", "font-variant-caps", "letter-spacing", "word-spacing", "text-anchor", "text-decoration",
            "text-decoration-line", "text-transform", "white-space", "writing-mode", "direction",
            "dominant-baseline", "baseline-shift");

    /**
     * Properties of text that are only supported with these values.
     */
    private static final Map<String, Set<String>> TEXT_FIXED = Map.of(
            "font", Set.of(),
            "font-variant", Set.of("normal", "none"), "font-variant-caps", Set.of("normal"),
            "text-transform", Set.of("none"),
            "writing-mode", Set.of("horizontal-tb", "lr", "lr-tb"), "direction", Set.of("ltr"),
            "baseline-shift", Set.of("baseline", "0", "0px", "0%"));

    private static final Map<String, Double> TEXT_SIZES = Map.of("xx-small", 9.0, "x-small", 10.0, "small", 13.0,
            "medium", 16.0, "large", 18.0, "x-large", 24.0, "xx-large", 32.0);

    /**
     * The supported properties. Those of INHERITED are inherited.
     */
    private static final Set<String> INHERITED = Set.of("fill", "fill-opacity", "fill-rule", "stroke", "stroke-width",
            "stroke-opacity", "stroke-linecap", "stroke-linejoin", "stroke-miterlimit", "stroke-dasharray",
            "stroke-dashoffset");
    private static final Set<String> OTHER = Set.of("opacity", "clip-path", "display", "color", "stop-color",
            "stop-opacity");

    /**
     * @param xml       The SVG for jSVG.
     * @param opacities The opacity (0 to 1) of elements by their id in the new SVG, only if it is less than 1.
     * @param missing   The fonts of the text that are not there, another one is used for them.
     */
    record Result(String xml, Map<String, Float> opacities, Set<String> missing) {
    }

    /**
     * How a part of a text is painted.
     *
     * @param properties   The own ones of the element in the text and those of the elements around it in the text.
     * @param currentColor See {@link #currentColor}.
     */
    private record TextPaint(Map<String, String> properties, String currentColor) {
    }

    /**
     * A rule of a style sheet for one simple selector.
     */
    private record Rule(String selector, Map<String, String> declarations) {
        /**
         * 0 for all elements, then by tag, class and id.
         */
        int specificity() {
            return selector.equals("*") ? 0 : selector.startsWith(".") ? 2 : selector.startsWith("#") ? 3 : 1;
        }

        boolean matches(Element e, Set<String> classes) {
            return switch (specificity()) {
                case 0 -> true;
                case 2 -> classes.contains(selector.substring(1));
                case 3 -> e.getAttribute("id").equals(selector.substring(1));
                default -> selector.equals(e.getLocalName());
            };
        }
    }

    private final Map<String, Element> ids = new HashMap<>();
    private final List<Rule> rules = new ArrayList<>();
    /**
     * The properties of the elements, see {@link #style}. An element may be used many times.
     */
    private final Map<Element, Map<String, String>> styles = new IdentityHashMap<>();
    /**
     * What is not supported, for the message.
     */
    private final Set<String> unsupported = new LinkedHashSet<>();
    /**
     * The new ids of the gradients and clip paths. An empty one is a clip path that hides everything.
     */
    private final Map<String, String> gradients = new HashMap<>();
    private final Map<String, String> clips = new HashMap<>();
    private final Map<String, Float> opacities = new HashMap<>();
    private final StringBuilder definitions = new StringBuilder();
    private final StringBuilder drawing = new StringBuilder();
    private int count, work;
    /**
     * The value of "currentColor" for the element that is drawn, inherited from the ones it is in.
     */
    private String currentColor = "#000000";
    /**
     * The properties of text for the element that is drawn. The font size is a number, without a unit. If it isn't
     * valid, it is as it was.
     */
    private Map<String, String> text = Map.of();
    private final Set<String> missing = new LinkedHashSet<>();

    private SvgReader() {
    }

    /**
     * @throws IOException If it is no SVG, too complex, or has something that is not supported; with a message for the
     *                     user.
     */
    static Result read(byte[] data) throws IOException {
        if (data.length > MAX_BYTES)
            throw tooComplex();
        Element root = parse(data).getDocumentElement();
        if (!SVG.equals(root.getNamespaceURI()) || !"svg".equals(root.getLocalName()))
            throw new IOException(I18n.t("svg.invalid", "<" + root.getNodeName() + ">"));
        return new SvgReader().convert(root);
    }

    /**
     * With the parser of the JDK, whatever other libraries bring along. A DTD is not read, and entities can't refer to
     * files; the JDK limits how much they expand to.
     */
    private static Document parse(byte[] data) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            // Throws fatal errors, and doesn't print them.
            builder.setErrorHandler(new DefaultHandler());
            return builder.parse(new ByteArrayInputStream(data));
        } catch (SAXException | ParserConfigurationException e) {
            throw new IOException(I18n.t("svg.invalid", String.valueOf(e.getMessage())), e);
        }
    }

    private Result convert(Element root) throws IOException {
        scan(root);
        // The sheets are complete now. Rules of the same specificity keep their order.
        rules.sort((a, b) -> Integer.compare(a.specificity(), b.specificity()));
        Map<String, String> style = style(root);
        String box = viewBox(root);
        if (root.hasAttribute("transform"))
            unsupported.add("svg transform");
        if (!"none".equals(style.get("display")))
            group(root, style, null, 0);
        if (!unsupported.isEmpty())
            throw new IOException(I18n.t("svg.unsupported", unsupported.stream().limit(MAX_REASONS)
                    .collect(Collectors.joining(", ")) + (unsupported.size() > MAX_REASONS ? ", …" : "")));
        return new Result("<svg xmlns=\"" + SVG + "\"" + box + "><defs>" + definitions + "</defs>" + drawing + "</svg>",
                opacities, missing);
    }

    private static IOException tooComplex() {
        return new IOException(I18n.t("svg.tooComplex"));
    }

    private void work(int n) throws IOException {
        work += n;
        if (work > MAX_WORK || drawing.length() > MAX_LENGTH)
            throw tooComplex();
    }

    /**
     * Collects the ids and the style sheets, and finds what is never supported, wherever it is. Not recursive: the
     * document may be very deep.
     */
    private void scan(Element root) throws IOException {
        Node n = root;
        while (n != null) {
            if (n instanceof Element e && SVG.equals(e.getNamespaceURI())) {
                String name = e.getLocalName();
                ids.putIfAbsent(e.getAttribute("id"), e);
                if ("script".equals(name))
                    unsupported.add(I18n.t("svg.script"));
                else if (ANIMATIONS.contains(name))
                    unsupported.add(I18n.t("svg.animation"));
                else if ("style".equals(name))
                    sheet(e);
                NamedNodeMap attributes = e.getAttributes();
                for (int i = 0; i < attributes.getLength(); ++i)
                    if (attributes.item(i).getNodeName().toLowerCase(Locale.ROOT).startsWith("on"))
                        unsupported.add(I18n.t("svg.script"));
            }
            Node next = n.getFirstChild();
            while (next == null && n != null && n != root) {
                next = n.getNextSibling();
                if (next == null)
                    n = n.getParentNode();
            }
            n = n == root && next == null ? null : next;
        }
        ids.remove("");
    }

    // ---------------------------------------------------------------------------------------------- styles

    private void sheet(Element e) throws IOException {
        String type = e.getAttribute("type").trim();
        String media = e.getAttribute("media").trim();
        String text = withoutComments(e.getTextContent());
        if (!type.isEmpty() && !type.equals("text/css") || !media.isEmpty() && !media.equals("all")
                || text.contains("@") || text.contains("\\")) {
            unsupported.add(I18n.t("svg.css", "<style>"));
            return;
        }
        int from = 0;
        int open = text.indexOf('{');
        while (open >= 0) {
            int close = text.indexOf('}', open);
            int nested = text.indexOf('{', open + 1);
            if (close < 0 || nested >= 0 && nested < close)
                break;
            Map<String, String> declarations = declarations(text.substring(open + 1, close));
            for (String selector : text.substring(from, open).split(",", -1)) {
                if (SELECTOR.matcher(selector.trim()).matches())
                    rules.add(new Rule(selector.trim(), declarations));
                else
                    unsupported.add(I18n.t("svg.css", shorten(selector.trim())));
                if (rules.size() > MAX_RULES)
                    throw tooComplex();
            }
            from = close + 1;
            open = nested;
        }
        if (!text.substring(from).isBlank())
            unsupported.add(I18n.t("svg.css", "<style>"));
    }

    private static String withoutComments(String css) {
        StringBuilder result = new StringBuilder();
        int from = 0;
        while (true) {
            int start = css.indexOf("/*", from);
            int end = start < 0 ? -1 : css.indexOf("*/", start + 2);
            if (end < 0)
                // A comment without an end goes to the end of the text.
                return result.append(css, from, start < 0 ? css.length() : start).toString();
            result.append(css, from, start).append(' ');
            from = end + 2;
        }
    }

    private Map<String, String> declarations(String css) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String declaration : css.split(";")) {
            if (declaration.isBlank())
                continue;
            int colon = declaration.indexOf(':');
            if (colon < 0 || declaration.contains("\\")) {
                unsupported.add(I18n.t("svg.css", shorten(declaration.trim())));
                continue;
            }
            String name = declaration.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            // Also of -inkscape-font-specification and of custom properties, they can't be used without var().
            if (!TEXT.contains(name) && (name.startsWith("-inkscape-") || name.startsWith("--")
                    || name.startsWith("font") || name.startsWith("text-")
                    || IGNORED.contains(name) && !name.equals("clip-rule")))
                continue;
            String value = declaration.substring(colon + 1).trim();
            if (name.equals("font") && font(value, result))
                continue;
            if (isProperty(name))
                result.put(name, value);
            else
                unsupported.add(I18n.t("svg.css", shorten(name)));
        }
        return result;
    }

    /**
     * Takes a short form like "italic bold 12px/1.5 Arial, sans-serif" apart.
     *
     * @return False if it is something else.
     */
    private static boolean font(String value, Map<String, String> result) {
        if (value.length() > MAX_VALUE)
            return false;
        String style = "normal", weight = "normal";
        String[] words = value.split("\\s+");
        int i = 0;
        for (; i < words.length; ++i) {
            String word = words[i].toLowerCase(Locale.ROOT);
            if (word.equals("italic") || word.equals("oblique"))
                style = word;
            else if (List.of("bold", "bolder", "lighter").contains(word) || word.matches("[1-9]00"))
                weight = word;
            else if (!word.equals("normal"))
                break;
        }
        if (i + 1 >= words.length)
            return false;
        // The height of the lines doesn't matter.
        result.put("font-size", words[i].replaceAll("/.*", ""));
        result.put("font-style", style);
        result.put("font-weight", weight);
        result.put("font-family", String.join(" ", List.of(words).subList(i + 1, words.length)));
        // What was set before.
        result.remove("font");
        result.put("font-variant", "normal");
        return true;
    }

    private static boolean isProperty(String name) {
        return INHERITED.contains(name) || OTHER.contains(name) || FIXED.containsKey(name) || TEXT.contains(name)
                || name.equals("clip-rule");
    }

    /**
     * The properties of an element without the inherited ones: first the attributes, then the style sheets, then the
     * "style" attribute.
     */
    private Map<String, String> style(Element e) throws IOException {
        Map<String, String> known = styles.get(e);
        if (known != null)
            return known;
        work(rules.size() + 1);
        Map<String, String> result = new LinkedHashMap<>();
        styles.put(e, result);
        Set<String> classes = Set.copyOf(Arrays.asList(e.getAttribute("class").trim().split("\\s")));
        NamedNodeMap attributes = e.getAttributes();
        for (int i = 0; i < attributes.getLength(); ++i) {
            Attr a = (Attr) attributes.item(i);
            if (a.getNamespaceURI() == null && isProperty(a.getName()))
                result.put(a.getName(), a.getValue().trim());
        }
        for (Rule rule : rules)
            if (rule.matches(e, classes))
                result.putAll(rule.declarations);
        result.putAll(declarations(withoutComments(e.getAttribute("style"))));
        for (Map.Entry<String, String> p : result.entrySet()) {
            Set<String> allowed = FIXED.get(p.getKey());
            String value = p.getValue().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            if (allowed != null && !allowed.contains(value))
                unsupported.add(switch (p.getKey()) {
                    case "filter" -> I18n.t("svg.filter");
                    case "mask", "mask-image" -> I18n.t("svg.mask");
                    case "marker", "marker-start", "marker-mid", "marker-end" -> I18n.t("svg.marker");
                    default -> p.getKey() + ": " + shorten(value);
                });
        }
        return result;
    }

    private static String shorten(String s) {
        return shorten(s, 40);
    }

    private static String shorten(String s, int length) {
        return s.length() > length ? s.substring(0, length) + "…" : s;
    }

    // ---------------------------------------------------------------------------------------------- elements

    private List<Element> children(Element e) throws IOException {
        List<Element> result = new ArrayList<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            work(1);
            // Elements of other namespaces are data of the program that made the file.
            if (n instanceof Element child && SVG.equals(child.getNamespaceURI()))
                result.add(child);
        }
        return result;
    }

    private void draw(Element e, int depth) throws IOException {
        String name = e.getLocalName();
        if (NOT_DRAWN.contains(name) || ANIMATIONS.contains(name) || "script".equals(name))
            return;
        Map<String, String> style = style(e);
        if ("none".equals(style.get("display")))
            return;
        String outerColor = currentColor;
        Map<String, String> outerText = text;
        if (e.hasAttribute("requiredExtensions") || e.hasAttribute("requiredFeatures")
                || e.hasAttribute("systemLanguage")) {
            unsupported.add("<switch>");
        } else if (name.equals("g") || name.equals("a")) {
            group(e, style, transform(e), depth);
        } else if (name.equals("use")) {
            use(e, style, depth);
        } else if (name.equals("text")) {
            text(e, style, depth);
        } else if (SHAPES.containsKey(name)) {
            String geometry = geometry(e);
            String attributes = geometry == null ? null : attributes(style, transform(e));
            if (attributes != null)
                drawing.append('<').append(name).append(attributes).append(geometry).append("/>");
        } else {
            unsupported.add(name.equals("image") ? I18n.t("svg.image") : "<" + shorten(name) + ">");
        }
        currentColor = outerColor;
        text = outerText;
    }

    private void group(Element e, Map<String, String> style, AffineTransform transform, int depth) throws IOException {
        if (depth > MAX_DEPTH)
            throw tooComplex();
        String attributes = attributes(style, transform);
        if (attributes == null)
            return;
        drawing.append("<g").append(attributes).append('>');
        for (Element child : children(e))
            draw(child, depth + 1);
        drawing.append("</g>");
    }

    /**
     * A group with a copy of the element. If elements use each other, the depth ends it.
     */
    private void use(Element e, Map<String, String> style, int depth) throws IOException {
        Element target = target(e);
        if (target == null)
            return;
        String name = target.getLocalName();
        if (!name.equals("g") && !name.equals("a") && !name.equals("use") && !name.equals("symbol")
                && !name.equals("text") && !SHAPES.containsKey(name)) {
            unsupported.add("<use> <" + shorten(name) + ">");
            return;
        }
        AffineTransform transform = transform(e);
        transform.translate(number(e, "x", 0), number(e, "y", 0));
        if (depth > MAX_DEPTH)
            throw tooComplex();
        String attributes = attributes(style, transform);
        if (attributes == null)
            return;
        drawing.append("<g").append(attributes).append('>');
        if (name.equals("symbol")) {
            if (target.hasAttribute("viewBox"))
                unsupported.add("<symbol viewBox>");
            Map<String, String> symbol = style(target);
            if (!"none".equals(symbol.get("display")))
                group(target, symbol, transform(target), depth + 1);
        } else {
            draw(target, depth + 1);
        }
        drawing.append("</g>");
    }

    /**
     * The element an element refers to, null if there is no reference (it is nothing then) or if it can't be used.
     */
    private Element target(Element e) throws IOException {
        work(1);
        String href = e.hasAttribute("href") ? e.getAttribute("href") : e.getAttributeNS(XLINK, "href");
        href = href.trim();
        if (href.isEmpty())
            return null;
        if (!href.startsWith("#")) {
            unsupported.add(I18n.t("svg.external"));
            return null;
        }
        return byId(href.substring(1));
    }

    private Element byId(String id) {
        Element e = ids.get(id);
        if (e == null)
            unsupported.add(I18n.t("svg.missing", shorten(id)));
        return e;
    }

    /**
     * The attributes of an element in the new SVG: its id, the transformation and the properties.
     *
     * @return Null if a clip path hides it.
     */
    private String attributes(Map<String, String> style, AffineTransform transform) throws IOException {
        if (++count > MAX_ELEMENTS)
            throw tooComplex();
        String id = "e" + count;
        StringBuilder result = new StringBuilder(" id=\"").append(id).append('"');
        if (transform != null && !transform.isIdentity())
            add(result, "transform", matrix(transform));
        setCurrentColor(style);
        setText(style);
        for (Map.Entry<String, String> p : style.entrySet()) {
            String name = p.getKey(), value = p.getValue();
            if (INHERITED.contains(name)) {
                String checked = value.equals("inherit") ? null : property(name, value);
                if (checked != null)
                    add(result, name, checked);
            } else if (name.equals("opacity")) {
                double opacity = opacity(name, value);
                if (opacity < 1)
                    opacities.put(id, (float) opacity);
            } else if (name.equals("clip-path") && !value.equals("none")) {
                Matcher m = URL.matcher(value);
                if (m.matches()) {
                    String clip = clip(m.group(2));
                    if (clip.isEmpty())
                        return null;
                    add(result, name, "url(#" + clip + ")");
                } else {
                    unsupported.add(name + ": " + shorten(value));
                }
            }
        }
        return result.toString();
    }

    private void setCurrentColor(Map<String, String> style) {
        String value = style.get("color");
        if (value != null && !value.equals("inherit")) {
            String color = color("color", value);
            if (color != null)
                currentColor = color;
        }
    }

    private static void add(StringBuilder result, String name, String value) {
        result.append(' ').append(name).append("=\"").append(value).append('"');
    }

    /**
     * Checks an inherited property.
     *
     * @return The value for the new SVG, null if it can't be used (reported).
     */
    private String property(String name, String value) throws IOException {
        String v = value.toLowerCase(Locale.ROOT);
        switch (name) {
            case "fill", "stroke" -> {
                Matcher url = URL.matcher(value);
                if (!url.matches())
                    return color(name, value);
                String gradient = gradient(url.group(2));
                return gradient == null ? null : "url(#" + gradient + ")";
            }
            case "fill-opacity", "stroke-opacity" -> {
                return plain(opacity(name, value));
            }
            case "fill-rule" -> {
                if (v.equals("nonzero") || v.equals("evenodd"))
                    return v;
            }
            case "stroke-linecap" -> {
                if (v.equals("butt") || v.equals("round") || v.equals("square"))
                    return v;
            }
            case "stroke-linejoin" -> {
                if (v.equals("miter") || v.equals("round") || v.equals("bevel"))
                    return v;
            }
            case "stroke-dasharray" -> {
                return dashes(value);
            }
            default -> {
                // Lengths and the miter limit.
                Double number = number(v);
                if (number != null && (number >= 0 || name.equals("stroke-dashoffset"))
                        && (number >= 1 || !name.equals("stroke-miterlimit")))
                    return plain(number);
            }
        }
        unsupported.add(name + ": " + shorten(value));
        return null;
    }

    private String dashes(String value) {
        if (value.equalsIgnoreCase("none"))
            return "none";
        StringBuilder result = new StringBuilder();
        double sum = 0;
        for (String s : value.length() > MAX_VALUE ? new String[]{""} : value.trim().split("\\s*,\\s*|\\s+")) {
            Double number = number(s);
            if (number == null || number < 0) {
                unsupported.add("stroke-dasharray: " + shorten(value));
                return null;
            }
            sum += number;
            result.append(result.isEmpty() ? "" : ",").append(plain(number));
        }
        return sum > 0 ? result.toString() : "none";
    }

    private double opacity(String name, String value) {
        Matcher m = LENGTH.matcher(value);
        if (m.matches() && !"px".equals(m.group(2)))
            return Math.max(0, Math.min(1, Double.parseDouble(m.group(1)) / (m.group(2) == null ? 1 : 100)));
        unsupported.add(name + ": " + shorten(value));
        return 1;
    }

    /**
     * Checks a colour. jSVG draws one it doesn't know in black.
     *
     * @return "none" or the colour as #rrggbb, null if it isn't supported (reported).
     */
    private String color(String name, String value) {
        String v = value.toLowerCase(Locale.ROOT);
        if (v.equals("none") || v.equals("transparent"))
            return "none";
        if (v.equals("currentcolor"))
            return currentColor;
        if (HEX.matcher(v).matches())
            return v.length() == 7 ? v : "#" + v.charAt(1) + v.charAt(1) + v.charAt(2) + v.charAt(2) + v.charAt(3)
                    + v.charAt(3);
        Matcher rgb = RGB.matcher(v);
        if (rgb.matches() && v.length() < MAX_VALUE) {
            String[] parts = rgb.group(1).trim().split("\\s*,\\s*|\\s+");
            StringBuilder hex = new StringBuilder("#");
            for (String part : parts) {
                Matcher m = LENGTH.matcher(part);
                if (m.matches() && !"px".equals(m.group(2))) {
                    double c = Double.parseDouble(m.group(1)) * (m.group(2) == null ? 1 : 2.55);
                    hex.append(String.format(Locale.ROOT, "%02x", Math.round(Math.max(0, Math.min(255, c)))));
                }
            }
            if (parts.length == 3 && hex.length() == 7)
                return hex.toString();
        } else if (v.matches("[a-z]+") && !List.of("inherit", "initial", "unset", "background", "currentbackground")
                .contains(v)) {
            PaintWrapper known = SvgColor.getPredefinedPaintWrapper(v);
            if (known != null && known.getColor() != null)
                return String.format(Locale.ROOT, "#%06x", known.getColor().getRGB() & 0xffffff);
        }
        unsupported.add(name + ": " + shorten(value));
        return null;
    }

    // ---------------------------------------------------------------------------------------------- text

    /**
     * Takes over the properties of text of an element.
     */
    private void setText(Map<String, String> style) {
        Map<String, String> result = null;
        for (Map.Entry<String, String> p : style.entrySet())
            if (TEXT.contains(p.getKey()) && !p.getValue().equals("inherit")) {
                if (result == null)
                    result = new HashMap<>(text);
                String value = p.getValue();
                if (p.getKey().equals("font-size")) {
                    Double size = textSize(value.toLowerCase(Locale.ROOT));
                    value = size == null ? value : plain(size);
                }
                result.put(p.getKey(), value);
            }
        if (result != null)
            text = result;
    }

    private Double textSize(String value) {
        Double outer = number(text.getOrDefault("font-size", ""));
        double parent = outer == null ? TEXT_SIZE : outer;
        if (value.equals("larger") || value.equals("smaller"))
            return value.equals("larger") ? parent * 1.2 : parent / 1.2;
        return TEXT_SIZES.containsKey(value) ? TEXT_SIZES.get(value) : textLength(value, parent);
    }

    /**
     * A length in a text, with a unit.
     *
     * @param size The size of the font, also for percentages.
     * @return Null if it is something else.
     */
    private static Double textLength(String value, double size) {
        Matcher m = TEXT_LENGTH.matcher(value.trim());
        if (value.length() > MAX_VALUE || !m.matches())
            return null;
        double number = Double.parseDouble(m.group(1)) * switch (m.group(2) == null ? "" : m.group(2)) {
            case "pt" -> 96.0 / 72;
            case "pc", "rem" -> 16;
            case "mm" -> 96 / 25.4;
            case "cm" -> 96 / 2.54;
            case "in" -> 96;
            case "em" -> size;
            case "ex" -> size / 2;
            case "%" -> size / 100;
            default -> 1;
        };
        return Math.abs(number) <= MAX_NUMBER ? number : null;
    }

    /**
     * The style for the text of the current element.
     *
     * @param paint The properties to paint it with, see {@link TextPaint}.
     */
    private SvgTextLayout.Style textStyle(Map<String, String> paint) throws IOException {
        work(TEXT_WORK);
        Map<String, String> t = new HashMap<>();
        text.forEach((name, value) -> t.put(name, value.toLowerCase(Locale.ROOT).trim()));
        for (Map.Entry<String, Set<String>> fixed : TEXT_FIXED.entrySet())
            if (t.containsKey(fixed.getKey()) && !fixed.getValue().contains(t.get(fixed.getKey())))
                unsupported.add(fixed.getKey() + ": " + shorten(t.get(fixed.getKey())));
        Double size = number(t.getOrDefault("font-size", plain(TEXT_SIZE)));
        if (size == null || size < MIN_TEXT_SIZE || size > MAX_TEXT_SIZE) {
            unsupported.add("font-size: " + shorten(t.get("font-size")));
            size = TEXT_SIZE;
        }
        double letters = spacing(t, "letter-spacing", size), words = spacing(t, "word-spacing", size);
        if (letters / size < SvgTextLayout.MIN_TRACKING || letters / size > SvgTextLayout.MAX_TRACKING) {
            unsupported.add("letter-spacing: " + shorten(t.get("letter-spacing")));
            letters = 0;
        }
        String weightName = t.getOrDefault("font-weight", "normal");
        Double weight = switch (weightName) {
            case "normal", "lighter" -> Double.valueOf(400);
            case "bold", "bolder" -> Double.valueOf(700);
            default -> number(weightName);
        };
        if (weight == null || weight < 1 || weight > 1000) {
            unsupported.add("font-weight: " + shorten(weightName));
            weight = 400.0;
        }
        String style = t.getOrDefault("font-style", "normal");
        if (!style.equals("normal") && !style.equals("italic") && !style.startsWith("oblique"))
            unsupported.add("font-style: " + shorten(style));
        String anchor = t.getOrDefault("text-anchor", "start");
        if (!List.of("start", "middle", "end").contains(anchor))
            unsupported.add("text-anchor: " + shorten(anchor));
        String baseline = t.getOrDefault("dominant-baseline", "auto");
        if (!SvgTextLayout.isBaseline(baseline))
            unsupported.add("dominant-baseline: " + shorten(baseline));
        String lines = t.getOrDefault("text-decoration", "") + " " + t.getOrDefault("text-decoration-line", "");
        if (lines.contains("overline"))
            unsupported.add("text-decoration: overline");

        String families = text.getOrDefault("font-family", "");
        SvgTextLayout.Choice choice = SvgTextLayout.font(shorten(families, MAX_VALUE), weight.intValue(),
                !style.equals("normal"));
        if (!choice.found())
            missing.add(shorten(families.split(",")[0].replaceAll("[\"']", "").trim()));
        return new SvgTextLayout.Style(SvgTextLayout.withOptions(choice.font(), letters / size,
                lines.contains("underline"), lines.contains("line-through")), size, letters, words, anchor, baseline,
                new TextPaint(paint, currentColor));
    }

    private double spacing(Map<String, String> t, String name, double size) {
        String value = t.getOrDefault(name, "normal");
        Double spacing = value.equals("normal") ? Double.valueOf(0) : textLength(value, size);
        if (spacing == null)
            unsupported.add(name + ": " + shorten(value));
        return spacing == null ? 0 : spacing;
    }

    private void text(Element e, Map<String, String> style, int depth) throws IOException {
        String attributes = attributes(style, transform(e));
        if (attributes == null)
            return;
        drawing.append("<g").append(attributes).append('>');
        List<Element> paths = children(e).stream().filter(c -> c.getLocalName().equals("textPath")).toList();
        SvgTextLayout layout = new SvgTextLayout();
        collect(e, Map.of(), layout, depth);
        work(TEXT_WORK * layout.length());
        for (Element path : paths)
            textPath(path, depth);
        List<SvgTextLayout.Part> parts = layout.parts();
        if (!paths.isEmpty() && parts.stream().anyMatch(p -> !p.outline().getBounds2D().isEmpty()))
            // Before or after the text on the path.
            unsupported.add("<textPath>");
        add(parts);
        drawing.append("</g>");
    }

    private void add(List<SvgTextLayout.Part> parts) throws IOException {
        for (SvgTextLayout.Part part : parts) {
            TextPaint paint = (TextPaint) part.owner();
            String outline = outline(part.outline());
            if (outline.isEmpty())
                continue;
            currentColor = paint.currentColor;
            // The rule is for shapes, not for letters.
            Map<String, String> properties = new HashMap<>(paint.properties);
            properties.put("fill-rule", "nonzero");
            drawing.append("<path").append(attributes(properties, null)).append(" d=\"").append(outline).append("\"/>");
            work(1);
        }
    }

    /**
     * Collects the text of an element and the ones in it.
     *
     * @param paint See {@link TextPaint#properties()}.
     */
    private void collect(Element e, Map<String, String> paint, SvgTextLayout layout, int depth) throws IOException {
        if (depth > MAX_DEPTH)
            throw tooComplex();
        for (String name : List.of("rotate", "textLength"))
            if (e.hasAttribute(name))
                unsupported.add(name + "=\"" + shorten(e.getAttribute(name)) + "\"");
        int start = layout.length();
        boolean preserve = isPreserved(e);
        SvgTextLayout.Style style = null;
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            work(1);
            if (n instanceof Text t) {
                if (style == null)
                    style = textStyle(paint);
                layout.add(t.getData(), preserve, style);
                work(t.getLength());
            } else if (n instanceof Element child && SVG.equals(child.getNamespaceURI())) {
                String name = child.getLocalName();
                if (name.equals("tspan") || name.equals("a")) {
                    Map<String, String> own = style(child);
                    if ("none".equals(own.get("display")))
                        continue;
                    String outerColor = currentColor;
                    Map<String, String> outerText = text;
                    setCurrentColor(own);
                    setText(own);
                    Map<String, String> merged = new HashMap<>(paint);
                    for (Map.Entry<String, String> p : own.entrySet())
                        if (INHERITED.contains(p.getKey()) && !p.getValue().equals("inherit"))
                            merged.put(p.getKey(), p.getValue());
                    collect(child, merged, layout, depth + 1);
                    currentColor = outerColor;
                    text = outerText;
                } else if (!NOT_DRAWN.contains(name) && !name.equals("textPath")) {
                    unsupported.add("<" + shorten(name) + ">");
                }
            }
        }
        if (e.getLocalName().equals("textPath"))
            return;
        Double size = number(text.getOrDefault("font-size", ""));
        for (String name : List.of("x", "y", "dx", "dy"))
            if (!e.getAttribute(name).isBlank())
                layout.place(name, start, lengths(e, name, size == null ? TEXT_SIZE : size));
    }

    /**
     * Text along a path.
     */
    private void textPath(Element e, int depth) throws IOException {
        Map<String, String> style = style(e);
        Element target = "none".equals(style.get("display")) ? null : target(e);
        if (target == null)
            return;
        String d = target.getAttribute("d");
        String path = target.getLocalName().equals("path") && d.length() <= MAX_TEXT_PATH ? path(d) : null;
        String offset = e.getAttribute("startOffset").trim();
        Double start = offset.isEmpty() ? Double.valueOf(0) : textLength(offset, 100);
        if (path == null || start == null || e.getAttribute("side").equals("right")) {
            unsupported.add("<textPath>");
            return;
        }
        Shape shape;
        try {
            shape = transform(target).createTransformedShape(new Path(path).getPath());
        } catch (RuntimeException ex) {
            unsupported.add("<textPath>");
            return;
        }
        String outerColor = currentColor;
        Map<String, String> outerText = text;
        setCurrentColor(style);
        setText(style);
        Map<String, String> paint = new HashMap<>(style);
        paint.keySet().retainAll(INHERITED);
        paint.values().removeIf(v -> v.equals("inherit"));
        SvgTextLayout layout = new SvgTextLayout();
        collect(e, paint, layout, depth + 1);
        // Each character looks for its place on the path.
        work((TEXT_WORK + path.length() / 10) * layout.length());
        boolean percent = offset.endsWith("%");
        add(layout.partsOnPath(shape, percent ? start / 100 : start, percent));
        currentColor = outerColor;
        text = outerText;
    }

    private List<Double> lengths(Element e, String attribute, double size) throws IOException {
        List<Double> result = new ArrayList<>();
        StringTokenizer tokens = new StringTokenizer(e.getAttribute(attribute), " ,\t\r\n");
        while (tokens.hasMoreTokens()) {
            work(1);
            String token = tokens.nextToken();
            Double length = token.endsWith("%") ? null : textLength(token, size);
            if (length == null) {
                unsupported.add(attribute + "=\"" + shorten(token) + "\"");
                return List.of();
            }
            result.add(length);
        }
        return result;
    }

    /**
     * Checks if all blanks of a text are kept.
     */
    private boolean isPreserved(Element e) {
        String space = text.get("white-space");
        if (space != null)
            return space.startsWith("pre") && !space.equals("pre-line") || space.equals("break-spaces");
        for (Node n = e; n instanceof Element parent; n = n.getParentNode())
            if (parent.hasAttributeNS(XMLConstants.XML_NS_URI, "space"))
                return parent.getAttributeNS(XMLConstants.XML_NS_URI, "space").equals("preserve");
        return false;
    }

    /**
     * The commands of a path for an outline.
     */
    private static String outline(Shape shape) {
        StringBuilder result = new StringBuilder();
        double[] p = new double[6];
        for (PathIterator i = shape.getPathIterator(null); !i.isDone(); i.next()) {
            int type = i.currentSegment(p);
            result.append("MLQCZ".charAt(type));
            int n = type == PathIterator.SEG_CLOSE ? 0 : type == PathIterator.SEG_CUBICTO ? 6
                    : type == PathIterator.SEG_QUADTO ? 4 : 2;
            for (int k = 0; k < n; ++k)
                result.append(k == 0 ? "" : " ").append(new BigDecimal(p[k]).round(new MathContext(8))
                        .stripTrailingZeros().toPlainString());
        }
        return result.toString();
    }

    // ---------------------------------------------------------------------------------------------- geometry

    /**
     * The geometry of a shape.
     *
     * @return Null if it draws nothing.
     */
    private String geometry(Element e) {
        StringBuilder result = new StringBuilder();
        String name = e.getLocalName();
        if (name.equals("path") || name.equals("polyline") || name.equals("polygon")) {
            String attribute = name.equals("path") ? "d" : "points";
            String value = e.getAttribute(attribute).trim();
            if (value.isEmpty() || value.equals("none"))
                return null;
            // Points are the operands of one command.
            String path = path(name.equals("path") ? value : "M" + value);
            if (path == null || !name.equals("path")
                    && path.chars().skip(1).anyMatch(c -> COMMANDS.indexOf(Character.toUpperCase(c)) >= 0)) {
                unsupported.add(attribute + "=\"" + shorten(value) + "\"");
                return null;
            }
            add(result, attribute, name.equals("path") ? path : path.substring(1));
        }
        for (String attribute : SHAPES.get(name)) {
            String value = e.getAttribute(attribute).trim();
            boolean size = attribute.equals("width") || attribute.equals("height") || attribute.equals("r")
                    || name.equals("ellipse") && attribute.startsWith("r");
            if (value.isEmpty() || attribute.startsWith("r") && value.equals("auto")) {
                if (size)
                    return null;
                // Without one radius the corners of a rectangle use the other one.
                if (!attribute.startsWith("r"))
                    add(result, attribute, "0");
                continue;
            }
            double number = number(e, attribute, 0);
            if (size && number <= 0)
                return null;
            if (!attribute.startsWith("r") || number >= 0)
                add(result, attribute, plain(number));
        }
        return result.toString();
    }

    /**
     * Checks the commands of a path and their numbers: jSVG takes an incomplete path as well.
     *
     * @return The path with a blank between all numbers, also the flags of arcs. Null if it isn't valid.
     */
    private static String path(String d) {
        StringBuilder result = new StringBuilder(d.length() * 5 / 4);
        Matcher number = NUMBERS.matcher(d);
        int pos = 0, command = -1, operand = 0;
        while (true) {
            int start = pos;
            while (pos < d.length() && (Character.isWhitespace(d.charAt(pos)) || d.charAt(pos) == ','))
                ++pos;
            if (pos == d.length())
                break;
            char c = d.charAt(pos);
            int next = COMMANDS.indexOf(Character.toUpperCase(c));
            if (next >= 0) {
                // The one before is complete, the first one sets the start, and there is no comma before it.
                if (command < 0 ? next != 0 : operand % Math.max(1, OPERANDS[command]) != 0
                        || operand == 0 && OPERANDS[command] > 0)
                    return null;
                if (d.substring(start, pos).indexOf(',') >= 0)
                    return null;
                command = next;
                operand = 0;
                result.append(c);
                ++pos;
                continue;
            }
            if (command < 0 || OPERANDS[command] == 0)
                return null;
            int flag = OPERANDS[command] == 7 ? operand % 7 : 0;
            int end;
            if (flag == 3 || flag == 4) {
                if (c != '0' && c != '1')
                    return null;
                end = pos + 1;
            } else {
                if (!number.region(pos, d.length()).lookingAt())
                    return null;
                end = number.end();
                if (!(Math.abs(Double.parseDouble(d.substring(pos, end))) <= MAX_NUMBER))
                    return null;
            }
            result.append(operand == 0 ? "" : " ").append(d, pos, end);
            pos = end;
            ++operand;
        }
        boolean complete = command >= 0 && (OPERANDS[command] == 0
                || operand > 0 && operand % OPERANDS[command] == 0);
        return complete ? result.toString() : null;
    }

    /**
     * A number, also with "px".
     *
     * @return Null if it is something else or too big.
     */
    private static Double number(String value) {
        Matcher m = LENGTH.matcher(value.trim());
        if (!m.matches() || "%".equals(m.group(2)))
            return null;
        double number = Double.parseDouble(m.group(1));
        return Math.abs(number) <= MAX_NUMBER ? number : null;
    }

    private double number(Element e, String attribute, double defaultValue) {
        String value = e.getAttribute(attribute).trim();
        if (value.isEmpty())
            return defaultValue;
        Double number = number(value);
        if (number == null) {
            unsupported.add(attribute + "=\"" + shorten(value) + "\"");
            return defaultValue;
        }
        return number;
    }

    private static String plain(double number) {
        return new BigDecimal(number).round(new MathContext(12)).stripTrailingZeros()
                .toPlainString();
    }

    private static String matrix(AffineTransform t) {
        return "matrix(" + plain(t.getScaleX()) + "," + plain(t.getShearY()) + "," + plain(t.getShearX()) + ","
                + plain(t.getScaleY()) + "," + plain(t.getTranslateX()) + "," + plain(t.getTranslateY()) + ")";
    }

    private AffineTransform transform(Element e) {
        return transform(e.getAttribute("transform"));
    }

    private AffineTransform transform(String value) {
        AffineTransform result = new AffineTransform();
        if (value.isBlank() || value.trim().equals("none"))
            return result;
        Matcher m = TRANSFORM.matcher(value);
        int end = value.length() > MAX_VALUE ? -1 : 0;
        while (end >= 0 && end < value.length() && m.region(end, value.length()).lookingAt()) {
            end = m.end();
            List<Double> v = new ArrayList<>();
            Matcher numbers = NUMBERS.matcher(m.group(2));
            while (numbers.find())
                v.add(Double.parseDouble(numbers.group()));
            // Nothing else between the numbers, e.g. a unit.
            boolean valid = numbers.reset().replaceAll("").matches("[\\s,]*");
            int n = valid ? v.size() : -1;
            if (m.group(1).equals("matrix") && n == 6)
                result.concatenate(new AffineTransform(v.get(0), v.get(1), v.get(2), v.get(3), v.get(4), v.get(5)));
            else if (m.group(1).equals("translate") && (n == 1 || n == 2))
                result.translate(v.get(0), n == 2 ? v.get(1) : 0);
            else if (m.group(1).equals("scale") && (n == 1 || n == 2))
                result.scale(v.get(0), v.get(n - 1));
            else if (m.group(1).equals("rotate") && n == 1)
                result.rotate(Math.toRadians(v.get(0)));
            else if (m.group(1).equals("rotate") && n == 3)
                result.rotate(Math.toRadians(v.get(0)), v.get(1), v.get(2));
            else if (m.group(1).equals("skewX") && n == 1)
                result.shear(Math.tan(Math.toRadians(v.get(0))), 0);
            else if (m.group(1).equals("skewY") && n == 1)
                result.shear(0, Math.tan(Math.toRadians(v.get(0))));
            else
                end = -1;
            if (end < 0)
                break;
        }
        double[] values = new double[6];
        result.getMatrix(values);
        boolean valid = end == value.length();
        for (double v : values)
            valid &= Math.abs(v) <= MAX_NUMBER;
        if (valid)
            return result;
        unsupported.add("transform=\"" + shorten(value) + "\"");
        return new AffineTransform();
    }

    /**
     * The visible part of the drawing, as an attribute. The size it is shown with doesn't matter.
     */
    private String viewBox(Element root) {
        String value = root.getAttribute("viewBox").trim();
        Double width = number(root.getAttribute("width")), height = number(root.getAttribute("height"));
        boolean size = width != null && height != null && width > 0 && height > 0;
        if (value.isEmpty())
            return size ? " viewBox=\"0 0 " + plain(width) + " " + plain(height) + "\"" : "";
        String[] parts = shorten(value, MAX_VALUE).split("\\s*,\\s*|\\s+");
        StringBuilder result = new StringBuilder();
        double[] box = new double[4];
        for (int i = 0; i < parts.length && i < 4; ++i) {
            Double number = number(parts[i]);
            box[i] = number == null ? Double.NaN : number;
            if (number != null)
                result.append(i == 0 ? "" : " ").append(plain(number));
        }
        if (parts.length != 4 || !(box[2] > 0 && box[3] > 0) || Double.isNaN(box[0] + box[1])) {
            unsupported.add("viewBox=\"" + shorten(value) + "\"");
            return "";
        }
        if (size && root.getAttribute("preserveAspectRatio").trim().startsWith("none")
                && Math.abs(width / height * box[3] / box[2] - 1) > 0.01)
            unsupported.add("preserveAspectRatio=\"none\"");
        return " viewBox=\"" + result + "\"";
    }

    // ---------------------------------------------------------------------------------------------- definitions

    /**
     * Adds a clip path. jSVG only uses the geometry of its shapes, and adds several ones to one path: where they overlap
     * there may be a hole.
     *
     * @return Its new id, empty if it hides everything (also if it isn't supported, that is reported).
     */
    private String clip(String id) throws IOException {
        String known = clips.get(id);
        if (known != null)
            return known;
        clips.put(id, "");
        Element e = byId(id);
        if (e == null)
            return "";
        Map<String, String> style = style(e);
        boolean simple = e.getLocalName().equals("clipPath") && transform(e).isIdentity()
                && !e.getAttribute("clipPathUnits").equals("objectBoundingBox")
                && style.getOrDefault("clip-path", "none").equals("none");
        String shape = null;
        for (Element child : children(e)) {
            String name = child.getLocalName();
            Map<String, String> childStyle = style(child);
            if (NOT_DRAWN.contains(name) || "none".equals(childStyle.get("display")))
                continue;
            boolean edges = name.equals("path") || name.startsWith("poly");
            if (shape != null || !SHAPES.containsKey(name) || name.equals("line") || !transform(child).isIdentity()
                    || !childStyle.getOrDefault("clip-path", "none").equals("none")
                    || edges && isEvenOddClip(child)) {
                simple = false;
                break;
            }
            String geometry = geometry(child);
            shape = geometry == null ? "" : "<" + name + geometry + "/>";
        }
        if (!simple) {
            unsupported.add(I18n.t("svg.clip"));
            return "";
        }
        if (shape == null || shape.isEmpty())
            return "";
        String result = "c" + clips.size();
        definitions.append("<clipPath id=\"").append(result).append("\">").append(shape).append("</clipPath>");
        clips.put(id, result);
        return result;
    }

    /**
     * The rule is inherited.
     */
    private boolean isEvenOddClip(Element e) throws IOException {
        for (Node n = e; n instanceof Element parent; n = n.getParentNode()) {
            String rule = style(parent).get("clip-rule");
            if (rule != null && !rule.equals("inherit"))
                return !rule.equalsIgnoreCase("nonzero");
        }
        return false;
    }

    /**
     * Adds a gradient with everything it has from the ones it refers to.
     *
     * @return Its new id, null if it isn't supported (reported).
     */
    private String gradient(String id) throws IOException {
        if (gradients.containsKey(id))
            return gradients.get(id);
        gradients.put(id, null);
        Element first = byId(id);
        if (first == null)
            return null;
        String type = first.getLocalName();
        if (!isGradient(first)) {
            unsupported.add(type.equals("pattern") ? I18n.t("svg.pattern") : "<" + shorten(type) + ">");
            return null;
        }
        boolean linear = type.equals("linearGradient");
        Map<String, String> values = new HashMap<>();
        List<Element> stops = List.of();
        Set<Element> seen = new HashSet<>();
        Element e = first;
        while (e != null && isGradient(e) && seen.add(e)) {
            List<String> names = new ArrayList<>(List.of("gradientUnits", "gradientTransform", "spreadMethod"));
            if (e.getLocalName().equals(type))
                names.addAll(List.of("x1", "y1", "x2", "y2", "cx", "cy", "r", "fx", "fy", "fr"));
            for (String name : names)
                if (!e.getAttribute(name).isBlank())
                    values.putIfAbsent(name, e.getAttribute(name).trim());
            if (stops.isEmpty())
                stops = children(e).stream().filter(c -> c.getLocalName().equals("stop")).toList();
            e = target(e);
        }
        if (e != null || stops.isEmpty() || stops.size() > MAX_ELEMENTS) {
            // Not a gradient, a circle, or nothing to draw with.
            unsupported.add(I18n.t("svg.gradient", shorten(id)));
            return null;
        }
        if (!values.getOrDefault("spreadMethod", "pad").equals("pad"))
            unsupported.add(I18n.t("svg.spread"));
        boolean user = values.getOrDefault("gradientUnits", "").equals("userSpaceOnUse");
        StringBuilder result = new StringBuilder();
        if (user)
            add(result, "gradientUnits", "userSpaceOnUse");
        AffineTransform transform = transform(values.getOrDefault("gradientTransform", ""));
        if (!transform.isIdentity())
            add(result, "gradientTransform", matrix(transform));
        if (linear) {
            for (String name : List.of("x1", "y1", "x2", "y2"))
                add(result, name, plain(coordinate(values.get(name), name.equals("x2") ? 1 : 0, user, id)));
        } else {
            double cx = coordinate(values.get("cx"), 0.5, user, id), cy = coordinate(values.get("cy"), 0.5, user, id);
            double r = coordinate(values.get("r"), 0.5, user, id);
            add(result, "cx", plain(cx));
            add(result, "cy", plain(cy));
            add(result, "r", plain(r));
            add(result, "fx", plain(values.containsKey("fx") ? coordinate(values.get("fx"), 0, user, id) : cx));
            add(result, "fy", plain(values.containsKey("fy") ? coordinate(values.get("fy"), 0, user, id) : cy));
            if (r <= 0 || coordinate(values.getOrDefault("fr", "0"), 0, user, id) != 0)
                unsupported.add(I18n.t("svg.gradient", shorten(id)));
        }
        String newId = "g" + gradients.size();
        definitions.append('<').append(type).append(" id=\"").append(newId).append('"').append(result).append('>');
        addStops(stops);
        definitions.append("</").append(type).append('>');
        gradients.put(id, newId);
        return newId;
    }

    private static boolean isGradient(Element e) {
        return e.getLocalName().equals("linearGradient") || e.getLocalName().equals("radialGradient");
    }

    /**
     * A coordinate of a gradient. Percentages of the size of the drawing are not supported, also not as the default.
     */
    private double coordinate(String value, double defaultValue, boolean user, String id) {
        if (value == null && (!user || defaultValue == 0))
            return defaultValue;
        Matcher m = LENGTH.matcher(value == null ? "" : value);
        if (m.matches() && !(user && "%".equals(m.group(2)))) {
            double number = Double.parseDouble(m.group(1)) / ("%".equals(m.group(2)) ? 100 : 1);
            if (Math.abs(number) <= MAX_NUMBER)
                return number;
        }
        unsupported.add(I18n.t("svg.gradient", shorten(id)));
        return 1;
    }

    private void setColorAt(Element e) throws IOException {
        List<Element> path = new ArrayList<>();
        for (Node n = e; n instanceof Element parent; n = n.getParentNode()) {
            work(1);
            path.add(0, parent);
        }
        currentColor = "#000000";
        for (Element parent : path)
            setCurrentColor(style(parent));
    }

    private void addStops(List<Element> stops) throws IOException {
        // Java needs at least two.
        int n = Math.max(2, stops.size());
        double[] offsets = new double[n];
        String[] colors = new String[n];
        for (int i = 0; i < n; ++i) {
            Element stop = stops.get(Math.min(i, stops.size() - 1));
            Map<String, String> style = style(stop);
            // The color of the place of the stop, not of the element with the gradient.
            String outerColor = currentColor;
            setColorAt(stop);
            String offset = stop.getAttribute("offset").trim();
            offsets[i] = offset.isEmpty() ? 0 : opacity("offset", offset);
            String color = color("stop-color", style.getOrDefault("stop-color", "black"));
            currentColor = outerColor;
            double opacity = opacity("stop-opacity", style.getOrDefault("stop-opacity", "1"));
            colors[i] = " stop-color=\"" + (color == null || color.equals("none") ? "#000000" : color)
                    + "\" stop-opacity=\"" + plain("none".equals(color) ? 0 : opacity) + "\"/>";
            if (i > 0)
                offsets[i] = Math.max(offsets[i], offsets[i - 1] + STOP_DISTANCE);
        }
        // Those at the end must not be after it.
        double max = 1;
        for (int i = n - 1; i >= 0; --i) {
            offsets[i] = Math.min(offsets[i], max);
            max = offsets[i] - STOP_DISTANCE;
        }
        if (offsets[0] < 0)
            unsupported.add("<stop>");
        for (int i = 0; i < n; ++i)
            definitions.append("<stop offset=\"").append(plain(offsets[i])).append('"').append(colors[i]);
    }
}
