package com.bw.pdfixit.template;

import com.bw.jtools.svg.ShapeHelper;
import com.bw.pdfixit.fonts.PdfFontEmbedder;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.LineMetrics;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Makes outlines of a text element of an SVG. jSVG can do that, too, but it has no letter spacing, only one level of
 * "tspan", and takes the visible width of a text to center it.<br>
 * The text is collected with {@link #add} and {@link #place}, then {@link #parts()} makes the outlines.
 */
final class SvgTextLayout {

    /**
     * The fonts are used in this size and scaled then: a small one would not be exact.
     */
    private static final float SIZE = 100;

    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);

    /**
     * The limits of Java for the space between letters, compared to the size of the font.
     */
    static final double MIN_TRACKING = -0.3, MAX_TRACKING = 10;

    /**
     * The bundled fonts. They look the same on each computer, so they are used even if a font with that name is
     * installed.
     */
    private static final Map<String, PdfFontEmbedder.Family> BUNDLED = Map.of(
            "arimo", PdfFontEmbedder.Family.SANS, "tinos", PdfFontEmbedder.Family.SERIF,
            "cousine", PdfFontEmbedder.Family.MONO,
            "sans-serif", PdfFontEmbedder.Family.SANS, "sans", PdfFontEmbedder.Family.SANS,
            "system-ui", PdfFontEmbedder.Family.SANS, "serif", PdfFontEmbedder.Family.SERIF,
            "monospace", PdfFontEmbedder.Family.MONO);

    /**
     * The fonts of the packages of FlatLaf. They are not installed for this: the command line has no user interface.
     *
     * @param name       The name of the family in lower case.
     * @param file       The resource up to the style.
     * @param extension  The end of the resource.
     * @param light      True if there is also a light font (300).
     * @param middle     The weight between normal (400) and bold (700), 0 if there is none.
     * @param middleName The name of its style.
     */
    private record FlatFont(String name, String file, String extension, boolean light, int middle,
                            String middleName) {
        /**
         * @param key    The name of a family in lower case. Light and middle fonts have their own families, too.
         * @param weight The weight that is asked for.
         * @return The weight for this font, 0 if it is another family.
         */
        int weight(String key, int weight) {
            if (key.equals(name))
                return weight;
            if (light && key.equals(name + " light"))
                return weight > 500 ? weight : 300;
            if (middle > 0 && key.equals(name + " " + middleName.toLowerCase(Locale.ROOT)))
                return Math.max(weight, middle);
            return 0;
        }

        /**
         * The font with the weight, or the next one as CSS chooses it.
         */
        String resource(int weight, boolean italic) {
            String style;
            if (light && weight < 400)
                style = "Light";
            else if (weight < 500 || weight == 500 && middle != 500)
                style = italic ? "" : "Regular";
            else
                style = weight <= middle ? middleName : "Bold";
            return "/com/formdev/flatlaf/fonts/" + file + "-" + style + (italic ? "Italic" : "") + extension;
        }
    }

    private static final List<FlatFont> FLAT_FONTS = List.of(
            new FlatFont("inter", "inter/Inter", ".otf", true, 600, "SemiBold"),
            new FlatFont("jetbrains mono", "jetbrains_mono/JetBrainsMono", ".ttf", false, 0, ""),
            new FlatFont("roboto", "roboto/Roboto", ".ttf", true, 500, "Medium"),
            new FlatFont("roboto mono", "roboto_mono/RobotoMono", ".ttf", false, 0, ""));

    /**
     * Bundled fonts with the same widths, if a font isn't installed.
     */
    private static final Map<String, PdfFontEmbedder.Family> ALIKE = Map.of(
            "arial", PdfFontEmbedder.Family.SANS, "helvetica", PdfFontEmbedder.Family.SANS,
            "times new roman", PdfFontEmbedder.Family.SERIF, "times", PdfFontEmbedder.Family.SERIF,
            "courier new", PdfFontEmbedder.Family.MONO, "courier", PdfFontEmbedder.Family.MONO);

    private static final Map<String, Font> LOADED = new ConcurrentHashMap<>();

    /**
     * A font for a text.
     *
     * @param font  In {@link #SIZE}.
     * @param found False if none of the fonts that were asked for is there.
     */
    record Choice(Font font, boolean found) {
    }

    /**
     * How a part of the text looks.
     *
     * @param font          In {@link #SIZE}, with the space between letters.
     * @param size          The size of the font.
     * @param letterSpacing The space after each letter, also in the font.
     * @param wordSpacing   The additional space after a blank.
     * @param anchor        "start", "middle" or "end" of the text is at its position.
     * @param baseline      The line at the position, see {@link #isBaseline}.
     * @param owner         Anything, it is also in the {@link Part}s.
     */
    record Style(Font font, double size, double letterSpacing, double wordSpacing, String anchor, String baseline,
                 Object owner) {
    }

    /**
     * A part of the text with one style.
     *
     * @param owner See {@link Style#owner}.
     */
    record Part(Shape outline, Object owner) {
    }

    private final StringBuilder text = new StringBuilder();
    private final List<Style> styles = new ArrayList<>();
    /**
     * The values of x, y, dx and dy by the index of the character.
     */
    private final Map<String, Map<Integer, Double>> positions = new HashMap<>();
    /**
     * True if the last character is a blank that may be left out at the end.
     */
    private boolean collapsible = true;

    /**
     * The first font of a list that is there.
     *
     * @param families Separated by commas, as in CSS. May be empty.
     * @param weight   400 is normal, 700 is bold. Only Inter and Roboto have others, too.
     */
    static Choice font(String families, int weight, boolean italic) throws IOException {
        boolean bold = weight >= 600;
        boolean named = false;
        for (String f : families.split(",")) {
            String name = f.replaceAll("[\"']", "").trim();
            String key = name.toLowerCase(Locale.ROOT);
            if (key.isEmpty())
                continue;
            named = true;
            for (FlatFont flat : FLAT_FONTS) {
                int own = flat.weight(key, weight);
                if (own > 0)
                    return new Choice(load(flat.resource(own, italic)), true);
            }
            if (BUNDLED.containsKey(key))
                return new Choice(bundled(BUNDLED.get(key), bold, italic), true);
            // Java takes its own font for a name it doesn't know.
            Font font = new Font(name, (bold ? Font.BOLD : 0) | (italic ? Font.ITALIC : 0), (int) SIZE);
            if (!font.getFamily(Locale.ROOT).equals(Font.DIALOG))
                return new Choice(font, true);
            if (ALIKE.containsKey(key))
                return new Choice(bundled(ALIKE.get(key), bold, italic), true);
        }
        return new Choice(bundled(PdfFontEmbedder.Family.SANS, bold, italic), !named);
    }

    private static Font bundled(PdfFontEmbedder.Family family, boolean bold, boolean italic) throws IOException {
        return load(new PdfFontEmbedder.Variant(family, bold, italic).resource());
    }

    private static Font load(String resource) throws IOException {
        Font font = LOADED.get(resource);
        if (font == null) {
            try (InputStream in = SvgTextLayout.class.getResourceAsStream(resource)) {
                if (in == null)
                    throw new IOException(resource);
                font = Font.createFont(Font.TRUETYPE_FONT, in).deriveFont(SIZE);
            } catch (FontFormatException e) {
                throw new IOException(resource, e);
            }
            LOADED.put(resource, font);
        }
        return font;
    }

    /**
     * A font with kerning, the space between letters and lines.
     *
     * @param tracking The space between letters compared to the size, from {@link #MIN_TRACKING} to
     *                 {@link #MAX_TRACKING}.
     */
    static Font withOptions(Font font, double tracking, boolean underline, boolean lineThrough) {
        Map<TextAttribute, Object> options = new HashMap<>();
        options.put(TextAttribute.KERNING, TextAttribute.KERNING_ON);
        if (tracking != 0)
            options.put(TextAttribute.TRACKING, (float) tracking);
        if (underline)
            options.put(TextAttribute.UNDERLINE, TextAttribute.UNDERLINE_ON);
        if (lineThrough)
            options.put(TextAttribute.STRIKETHROUGH, TextAttribute.STRIKETHROUGH_ON);
        return font.deriveFont(options);
    }

    static boolean isBaseline(String name) {
        return List.of("auto", "alphabetic", "baseline", "middle", "central", "hanging", "text-before-edge",
                "text-top", "text-after-edge", "text-bottom").contains(name);
    }

    /**
     * How far the baseline is below the position.
     */
    private static double baseline(Style s) {
        LineMetrics m = s.font.getLineMetrics("x", CONTEXT);
        double shift = switch (s.baseline) {
            case "central" -> (m.getAscent() - m.getDescent()) / 2;
            // Half of the height of an x.
            case "middle" -> new TextLayout("x", s.font, CONTEXT).getBounds().getHeight() / 2;
            case "hanging" -> m.getAscent() * 0.8;
            case "text-before-edge", "text-top" -> m.getAscent();
            case "text-after-edge", "text-bottom" -> -m.getDescent();
            default -> 0;
        };
        return shift * s.size / SIZE;
    }

    /**
     * Adds text.
     *
     * @param preserve False to make one blank of several ones, and to leave them out at both ends of the whole text.
     */
    void add(String s, boolean preserve, Style style) {
        for (int i = 0; i < s.length(); ++i) {
            char c = s.charAt(i);
            boolean blank = c == ' ' || c == '\t' || c == '\n' || c == '\r';
            if (blank && !preserve && collapsible)
                continue;
            text.append(blank ? ' ' : c);
            styles.add(style);
            collapsible = blank && !preserve;
        }
    }

    /**
     * The number of characters until now.
     */
    int length() {
        return text.length();
    }

    /**
     * Sets positions of characters that have none yet: first those of inner elements must be set, then those of the
     * elements around them.
     *
     * @param name   "x", "y", "dx" or "dy".
     * @param start  The first character of the element.
     * @param values One for each character from there on. Those after the last character of the element are not used.
     */
    void place(String name, int start, List<Double> values) {
        Map<Integer, Double> map = positions.computeIfAbsent(name, n -> new HashMap<>());
        for (int i = 0; i < values.size() && start + i < text.length(); ++i)
            map.putIfAbsent(start + i, values.get(i));
    }

    private Double position(String name, int index) {
        Map<Integer, Double> map = positions.get(name);
        return map == null ? null : map.get(index);
    }

    /**
     * Checks if a character is in the font of its style.
     */
    private boolean isInFont(int index) {
        if (index > 0 && Character.isLowSurrogate(text.charAt(index)))
            return isInFont(index - 1);
        return styles.get(index).font.canDisplay(text.codePointAt(index));
    }

    /**
     * The outlines of the text.
     */
    List<Part> parts() {
        int length = text.length() - (collapsible && !text.isEmpty() ? 1 : 0);
        List<Part> result = new ArrayList<>();
        double x = 0, y = 0;
        int i = 0;
        while (i < length) {
            // Up to the next position: the anchor is for all of it.
            int end = i + 1;
            while (end < length && position("x", end) == null && position("y", end) == null)
                ++end;
            Style first = styles.get(i);
            x = position("x", i) == null ? x : position("x", i);
            y = position("y", i) == null ? y : position("y", i);
            double startX = x;
            List<Part> chunk = new ArrayList<>();
            while (i < end) {
                Style s = styles.get(i);
                boolean inFont = isInFont(i);
                int next = i + 1;
                while (next < end && styles.get(next) == s && position("dx", next) == null
                        && position("dy", next) == null && isInFont(next) == inFont
                        && (s.wordSpacing == 0 || text.charAt(next - 1) != ' '))
                    ++next;
                x += position("dx", i) == null ? 0 : position("dx", i);
                y += position("dy", i) == null ? 0 : position("dy", i);
                // The font of Java takes a missing character from other fonts.
                Font font = inFont ? s.font : withOptions(new Font(Font.DIALOG, s.font.getStyle(), (int) SIZE),
                        s.letterSpacing / s.size, false, false);
                TextLayout layout = new TextLayout(text.substring(i, next), font, CONTEXT);
                AffineTransform at = AffineTransform.getTranslateInstance(x, y + baseline(s));
                at.scale(s.size / SIZE, s.size / SIZE);
                chunk.add(new Part(layout.getOutline(at), s.owner));
                x += layout.getAdvance() * s.size / SIZE;
                if (text.charAt(next - 1) == ' ')
                    x += s.wordSpacing;
                i = next;
            }
            double shift = switch (first.anchor) {
                case "middle" -> (startX - x) / 2;
                case "end" -> startX - x;
                default -> 0;
            };
            x += shift;
            AffineTransform move = AffineTransform.getTranslateInstance(shift, 0);
            for (Part p : chunk)
                result.add(new Part(move.createTransformedShape(p.outline), p.owner));
        }
        return result;
    }

    /**
     * The outlines of the text along a path: each character is upright at the place of its middle. Those before and
     * after the path are left out. The positions are not used.
     *
     * @param offset  Where the text is on the path.
     * @param percent True if the offset is a part of the length of the path, from 0 to 1.
     */
    List<Part> partsOnPath(Shape path, double offset, boolean percent) {
        int length = text.length() - (collapsible && !text.isEmpty() ? 1 : 0);
        List<Part> result = new ArrayList<>();
        if (length == 0)
            return result;
        ShapeHelper line = new ShapeHelper(path);
        double pathLength = line.getOutlineLength();
        List<TextLayout> layouts = new ArrayList<>();
        double width = 0;
        for (int i = 0; i < length; ++i) {
            Style s = styles.get(i);
            Font font = isInFont(i) ? s.font : new Font(Font.DIALOG, s.font.getStyle(), (int) SIZE);
            int n = Character.charCount(text.codePointAt(i));
            TextLayout layout = new TextLayout(text.substring(i, Math.min(i + n, length)), font, CONTEXT);
            layouts.add(layout);
            width += layout.getAdvance() * s.size / SIZE;
            if (n == 2 && i + 1 < length) {
                layouts.add(null);
                ++i;
            }
        }
        double x = percent ? offset * pathLength : offset;
        String anchor = styles.get(0).anchor;
        x -= anchor.equals("middle") ? width / 2 : anchor.equals("end") ? width : 0;
        for (int i = 0; i < layouts.size(); ++i) {
            TextLayout layout = layouts.get(i);
            if (layout == null)
                continue;
            Style s = styles.get(i);
            double advance = layout.getAdvance() * s.size / SIZE;
            double middle = x + advance / 2;
            x += advance;
            ShapeHelper.PointOnPath point = middle < 0 || middle > pathLength ? null : line.pointAtLength(middle);
            if (point == null)
                continue;
            AffineTransform at = AffineTransform.getTranslateInstance(point.x_, point.y_);
            at.rotate(point.angle_);
            at.translate(-advance / 2, baseline(s));
            at.scale(s.size / SIZE, s.size / SIZE);
            result.add(new Part(new Path2D.Double(layout.getOutline(null), at), s.owner));
        }
        return result;
    }
}
