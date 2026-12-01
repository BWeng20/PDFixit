package com.bw.pdfixit.template;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.PdfStandard;
import com.bw.pdfixit.QrCodes;
import com.bw.pdfixit.fonts.ImportedFont;
import com.bw.pdfixit.fonts.ImportedFonts;
import com.bw.pdfixit.invoice.TextTemplate;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDICCBased;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.util.Matrix;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.Raster;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Draws the fixed elements of a layout on top of the pages of a prepared template (see {@link TemplatePreparer}). The
 * content of the template is never read or changed; new content is appended.<br>
 * Values are not shrunk or clipped: a value that doesn't fit its region is drawn anyway (so a preview shows it) and
 * reported as an error, see {@link #problems()}.<br>
 * Text is black (DeviceGray); pictures and colours use an ICCBased sRGB colour space, so the result is valid PDF/A
 * also with a CMYK output intent. One instance per document: fonts and pictures are embedded once (a picture that is
 * cropped in different ways once for each).
 */
public class Overlay {

    /**
     * The gap between a label and its value on the same line, in mm.
     */
    public static final double LABEL_GAP = 2;

    /**
     * Joins the lines of a value that is printed on one line, e.g. the return address.
     */
    public static final String LINE_JOINER = " · ";

    /**
     * Rounding tolerance when checking that something fits, in points.
     */
    private static final float TOLERANCE = 0.05f;

    /**
     * The quality of a cropped JPEG, it has to be compressed again.
     */
    private static final float JPEG_QUALITY = 0.95f;

    /**
     * The line width of the fold marks in points.
     */
    private static final float FOLD_MARK_WIDTH = 0.5f;

    /**
     * A warning is given if the modules of a QR code are smaller than this (mm): hard to scan when printed.
     */
    private static final double MIN_MODULE = 0.3;

    /**
     * A picture as it is embedded.
     *
     * @param name The name in {@link Layout#images}.
     * @param crop Null for the whole picture.
     */
    private record Embedded(String name, Crop crop) {
    }

    /**
     * A picture in the document. It is placed by its original size ({@link PictureSize#width()} and
     * {@link PictureSize#height()}), so it has the same place if it is reduced.
     */
    record Picture(PDXObject image, PictureSize size) {
    }

    final PDDocument document;
    final Layout layout;
    final Locale language;
    final LayoutFonts fonts;
    /**
     * The values for the fields in texts.
     */
    InvoiceContent content = new InvoiceContent();
    private final List<Problem> problems = new ArrayList<>();
    /**
     * Where the labels and values were drawn, see {@link Placement}.
     */
    private final List<Placement> placements = new ArrayList<>();
    private final Set<String> reported = new HashSet<>();
    private final Map<Embedded, Picture> images = new HashMap<>();
    private PDColorSpace srgb;

    /**
     * An overlay with the imported fonts of the user.
     *
     * @param language The printed language (labels, page numbers, texts of free elements).
     */
    public Overlay(PDDocument document, Layout layout, Locale language) {
        this(document, layout, language, ImportedFonts.fonts());
    }

    /**
     * @param imported The imported fonts the font of the layout may refer to.
     */
    public Overlay(PDDocument document, Layout layout, Locale language, List<ImportedFont> imported) {
        this.document = document;
        this.layout = layout;
        this.language = language;
        this.fonts = new LayoutFonts(document, layout.fontName, imported);
        if (fonts.problem != null)
            problems.add(new Problem(Problem.Severity.ERROR, fonts.problem, null));
    }

    /**
     * Everything found so far that doesn't fit or can't be drawn.
     */
    public List<Problem> problems() {
        return problems;
    }

    /**
     * Where the labels and values were drawn so far.
     */
    public List<Placement> placements() {
        return placements;
    }

    /**
     * Adds an area to the placement of an element part on a page, see {@link Placement}.
     */
    void place(boolean fixed, int index, boolean label, int page, Rectangle2D area) {
        for (int i = 0; i < placements.size(); ++i) {
            Placement p = placements.get(i);
            if (p.fixed() == fixed && p.index() == index && p.label() == label && p.page() == page) {
                placements.set(i, new Placement(fixed, index, label, page, p.area().createUnion(area)));
                return;
            }
        }
        placements.add(new Placement(fixed, index, label, page, area));
    }

    /**
     * The default label of a field in a language, e.g. "Rechnungsnummer" for "number".
     */
    public static String defaultLabel(String id, Locale language) {
        return I18n.t(language, "print.label." + id);
    }

    /**
     * The label text of a field: the one of the layout (with its fields filled in) or the default one.
     */
    public String labelText(Element e) {
        if (e.label != null && e.label.text != null && !e.label.text.isBlank())
            return e.label.template ? fill(e, e.label.text) : e.label.text;
        return defaultLabel(e.id, language);
    }

    /**
     * The text of a text element in the printed language, with its fields filled in.
     */
    String text(Element e) {
        String text = e.text(language.getLanguage());
        return e.template ? fill(e, text) : text;
    }

    /**
     * Fills in the fields of a text. If it has an error, that is reported and the text stays as it is.
     */
    private String fill(Element e, String text) {
        try {
            return TextTemplate.parse(text, LayoutField.textFields()).fill(content.values, content.dates, content.due,
                    language);
        } catch (IllegalArgumentException ex) {
            // A text is read several times, and all texts have the same name.
            if (reported.add(System.identityHashCode(e) + "/" + text))
                problems.add(new Problem(Problem.Severity.ERROR,
                        I18n.t("template.text.error", text, ex.getMessage()), e, 0));
            return text;
        }
    }

    /**
     * The value of the page number, e.g. "Seite 1 von 2".
     */
    public String pageText(int page, int pageCount) {
        return I18n.t(language, "print.page", page, pageCount);
    }

    /**
     * Draws the fixed elements of the first page or of a following page, on the first page also the fold marks.
     *
     * @param page       The page.
     * @param next       False for the first page, true for a following page.
     * @param values     The values by field id; a missing or blank value is not printed, and neither is its label.
     *                   The value of {@code page} is made here.
     * @param pageNumber The number of the page (1-based).
     * @param pageCount  The number of pages of the invoice.
     */
    public void drawFixed(PDPage page, boolean next, Map<String, String> values, int pageNumber, int pageCount)
            throws IOException {
        try (PDPageContentStream cs = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND,
                true, true)) {
            Canvas canvas = new Canvas(cs, page, this, pageNumber);
            if (!next && layout.foldMarks != null) {
                drawFoldMark(canvas, layout.foldMarks.upperFold);
                drawFoldMark(canvas, layout.foldMarks.lowerFold);
            }
            for (int index = 0; index < layout.fields.size(); ++index) {
                Element e = layout.fields.get(index);
                if (e.next != next)
                    continue;
                canvas.target(true, index);
                switch (e.type) {
                    case FIELD -> {
                        LayoutField f = e.field();
                        if (f == null) {
                            reportOnce(e, "template.check.unknownField");
                            continue;
                        }
                        if (f.placement == LayoutField.Placement.FLOWING_ONLY) {
                            reportOnce(e, "template.check.flowingOnly");
                            continue;
                        }
                        String value = f == LayoutField.PAGE ? pageText(pageNumber, pageCount) : values.get(e.id);
                        if (value == null || value.isBlank())
                            continue;
                        if (f.kind == LayoutField.Kind.CODE) {
                            PDRectangle box = canvas.box(e.rect);
                            float side = Math.min(box.getWidth(), box.getHeight());
                            float x = switch (e.align == null ? Element.Align.LEFT : e.align) {
                                case LEFT -> box.getLowerLeftX();
                                case CENTER -> box.getLowerLeftX() + (box.getWidth() - side) / 2;
                                case RIGHT -> box.getUpperRightX() - side;
                            };
                            drawCode(canvas, e, QrCodes.create(value), x, box.getUpperRightY(), side, pageNumber);
                            continue;
                        }
                        boolean line = f.kind == LayoutField.Kind.LINE || e.singleLine;
                        drawText(canvas, e, value, line, e.isLabelShown() ? labelText(e) : null, pageNumber);
                    }
                    case TEXT -> {
                        String text = text(e);
                        if (!text.isBlank())
                            drawText(canvas, e, text, false, null, pageNumber);
                    }
                    case IMAGE -> drawImage(canvas, e, pageNumber);
                }
            }
        }
    }

    /**
     * Draws a fold mark: a line from the left edge of the page.
     *
     * @param position The distance from the top of the page in mm.
     */
    private void drawFoldMark(Canvas canvas, double position) throws IOException {
        float y = canvas.height - (float) Rect.toPoints(position);
        canvas.cs.setStrokingColor(0f);
        canvas.cs.setLineWidth(FOLD_MARK_WIDTH);
        canvas.cs.moveTo(0, y);
        canvas.cs.lineTo((float) Rect.toPoints(layout.foldMarkLength), y);
        canvas.cs.stroke();
    }

    void reportOnce(Element e, String key) {
        if (reported.add(key + "/" + e.name()))
            problems.add(new Problem(Problem.Severity.ERROR, I18n.t(key, e.name()), e, 0));
    }

    /**
     * Draws a QR code as one black shape on a white square. The free space around the code is inside of the square,
     * so it can be scanned also on a background.
     *
     * @param x    The left edge of the square.
     * @param top  The upper edge of the square.
     * @param side The side of the square.
     * @param page For the reports (1-based).
     */
    void drawCode(Canvas canvas, Element e, boolean[][] modules, float x, float top, float side, int page)
            throws IOException {
        float m = side / (modules.length + 2 * QrCodes.QUIET_ZONE);
        if (Rect.toMm(m) < MIN_MODULE)
            problems.add(new Problem(Problem.Severity.WARNING, I18n.t("template.fit.codeSmall", e.name(), page,
                    (int) Math.ceil(MIN_MODULE * (modules.length + 2 * QrCodes.QUIET_ZONE))), e, page));
        PDPageContentStream cs = canvas.cs;
        cs.saveGraphicsState();
        cs.setNonStrokingColor(1f);
        cs.addRect(x, top - side, side, side);
        cs.fill();
        cs.setNonStrokingColor(0f);
        for (int row = 0; row < modules.length; ++row) {
            float bottom = top - (QrCodes.QUIET_ZONE + row + 1) * m;
            // Neighbours in a row are one rectangle.
            for (int from = 0; from < modules.length; ++from) {
                if (!modules[row][from])
                    continue;
                int to = from;
                while (to < modules.length && modules[row][to])
                    ++to;
                cs.addRect(x + (QrCodes.QUIET_ZONE + from) * m, bottom, (to - from) * m, m);
                from = to;
            }
        }
        // All at once: no thin light lines between the rows.
        cs.fill();
        cs.restoreGraphicsState();
        canvas.place(x, top, side, side);
    }

    void error(Element e, int page, String key, Object... args) {
        problems.add(new Problem(Problem.Severity.ERROR, I18n.t(key, args), e, page));
    }

    float size(Element e) {
        return e.size != null ? e.size : layout.fontSize;
    }

    /**
     * Draws a value with its label.
     *
     * @param line  True if the value is one line (lines of the value are joined), false if it wraps.
     * @param label The label text, null for none.
     */
    private void drawText(Canvas canvas, Element e, String value, boolean line, String label, int page)
            throws IOException {
        float size = size(e);
        PDFont font = fonts.get(e.bold);
        PDFont labelFont = fonts.regular();
        value = checkGlyphs(e, page, font, TextLayout.clean(value));
        if (line)
            value = String.join(LINE_JOINER, value.lines().map(String::trim).filter(s -> !s.isEmpty()).toList());
        if (label != null)
            label = checkGlyphs(e, page, labelFont, TextLayout.clean(label).replace('\n', ' '));

        PDRectangle region = canvas.box(e.rect);
        float x = region.getLowerLeftX();
        float width = region.getWidth();
        float top = region.getUpperRightY();
        float lineHeight = size * TextLayout.LINE_SPACING;
        Element.Align align = e.align == null ? Element.Align.LEFT : e.align;
        int labelLines = 0;

        canvas.label = true;
        if (label != null && e.label != null && e.label.rect != null) {
            // A label that was moved: in its own rectangle.
            PDRectangle box = canvas.box(e.label.rect);
            float w = TextLayout.width(labelFont, size, label);
            if (w > box.getWidth() + TOLERANCE || lineHeight > box.getHeight() + TOLERANCE)
                error(e, page, "template.fit.labelTooWide", e.name(), page);
            canvas.text(labelFont, size, box.getLowerLeftX(), box.getUpperRightY() - TextLayout.ascent(labelFont, size),
                    label);
        } else if (label != null && line) {
            // In front of the value on the same line.
            float w = TextLayout.width(labelFont, size, label);
            canvas.text(labelFont, size, x, top - TextLayout.ascent(labelFont, size), label);
            float gap = (float) Rect.toPoints(LABEL_GAP);
            x += w + gap;
            width -= w + gap;
        } else if (label != null) {
            // On a line of its own above the value.
            if (TextLayout.width(labelFont, size, label) > width + TOLERANCE)
                error(e, page, "template.fit.labelTooWide", e.name(), page);
            canvas.text(labelFont, size, x, top - TextLayout.ascent(labelFont, size), label);
            labelLines = 1;
        }

        canvas.label = false;
        List<String> lines;
        if (line) {
            lines = List.of(value);
            if (TextLayout.width(font, size, value) > width + TOLERANCE)
                error(e, page, "template.fit.tooWide", e.name(), page);
        } else {
            lines = TextLayout.wrap(font, size, value, Math.max(width, 1));
        }
        int room = (int) Math.floor((region.getHeight() + TOLERANCE) / lineHeight);
        if (labelLines + lines.size() > room) {
            if (line && labelLines == 0)
                error(e, page, "template.fit.tooHighLine", e.name(), page);
            else
                error(e, page, "template.fit.tooHigh", e.name(), page, labelLines + lines.size(), room);
        }
        float baseline = top - TextLayout.ascent(font, size) - labelLines * lineHeight;
        for (String l : lines) {
            float w = TextLayout.width(font, size, l);
            float lx = switch (align) {
                case LEFT -> x;
                case CENTER -> x + (width - w) / 2;
                case RIGHT -> x + width - w;
            };
            canvas.text(font, size, lx, baseline, l);
            baseline -= lineHeight;
        }
    }

    /**
     * Reports the first character the font doesn't have and removes all of them.
     */
    private String checkGlyphs(Element e, int page, PDFont font, String text) {
        String missing = TextLayout.missingCharacter(font, text);
        if (missing == null)
            return text;
        error(e, page, "template.fit.missingGlyph", e.name(), page, fonts.name(),
                missing + String.format(" (U+%04X)", missing.codePointAt(0)));
        return TextLayout.withoutMissing(font, text);
    }

    /**
     * Draws a picture into its rectangle: as large as possible with its aspect ratio (also if it is turned), at the
     * top, aligned horizontally.
     */
    private void drawImage(Canvas canvas, Element e, int page) throws IOException {
        Picture picture = image(e, page);
        if (picture == null)
            return;
        int width = picture.size().width(), height = picture.size().height();
        PDRectangle box = canvas.box(e.rect);
        float[] turned = turnedSize(e, width, height);
        float scale = Math.min(box.getWidth() / turned[0], box.getHeight() / turned[1]);
        float w = turned[0] * scale;
        Element.Align align = e.align == null ? Element.Align.LEFT : e.align;
        float x = switch (align) {
            case LEFT -> box.getLowerLeftX();
            case CENTER -> box.getLowerLeftX() + (box.getWidth() - w) / 2;
            case RIGHT -> box.getUpperRightX() - w;
        };
        drawPicture(canvas, e, picture.image(), x, box.getUpperRightY(), width * scale, height * scale);
    }

    /**
     * The size of the upright box around a picture that is turned.
     *
     * @param width  The width of the picture before it is turned.
     * @param height The height of the picture before it is turned.
     * @return Width and height of the box.
     */
    static float[] turnedSize(Element e, float width, float height) {
        double angle = Math.toRadians(e.rotation);
        double sin = Math.abs(Math.sin(angle)), cos = Math.abs(Math.cos(angle));
        return new float[]{(float) (width * cos + height * sin), (float) (width * sin + height * cos)};
    }

    /**
     * Draws a picture with the rotation and opacity of its element.
     *
     * @param x      The left edge of the box around the turned picture, see {@link #turnedSize}.
     * @param top    The upper edge of that box.
     * @param width  The width of the picture before it is turned.
     * @param height The height of the picture before it is turned.
     */
    static void drawPicture(Canvas canvas, Element e, PDXObject image, float x, float top, float width,
                            float height) throws IOException {
        float[] box = turnedSize(e, width, height);
        // Turned around its center; positive angles of PDF are counterclockwise.
        Matrix m = Matrix.getRotateInstance(-Math.toRadians(e.rotation), x + box[0] / 2, top - box[1] / 2);
        m.translate(-width / 2, -height / 2);
        m.scale(width, height);
        canvas.cs.saveGraphicsState();
        if (e.opacity < 100) {
            PDExtendedGraphicsState state = new PDExtendedGraphicsState();
            state.setNonStrokingAlphaConstant(e.opacity / 100f);
            canvas.cs.setGraphicsStateParameters(state);
        }
        if (image instanceof PDFormXObject form) {
            // An SVG, it fills a square of 1 x 1 as well.
            canvas.cs.transform(m);
            canvas.cs.drawForm(form);
        } else {
            canvas.cs.drawImage((PDImageXObject) image, m);
        }
        canvas.cs.restoreGraphicsState();
        canvas.place(x, top, box[0], box[1]);
    }

    /**
     * The picture of an image element, created once per document. What is cropped is not embedded, so it can't be
     * recovered from the invoice. It is reduced to the resolution of its elements, if it gets smaller.
     *
     * @return The picture, null if it can't be used (reported).
     */
    Picture image(Element e, int page) throws IOException {
        Embedded key = new Embedded(e.image, e.crop);
        if (images.containsKey(key))
            return images.get(key);
        Picture picture = null;
        LayoutImage data = layout.images.get(e.image);
        if (data == null) {
            reportOnce(e, "template.check.missingImage");
        } else if (data.isVector()) {
            try {
                SvgPicture svg = SvgPicture.read(data.data());
                SvgPicture.Embedded embedded = svg.embed(document, srgb(), e.crop);
                Rectangle area = svg.area(e.crop);
                picture = new Picture(embedded.form(), new PictureSize(e.image, e.crop, area.width, area.height,
                        embedded.bytes(), area.width, area.height, embedded.bytes()));
                if (!svg.missing.isEmpty())
                    problems.add(new Problem(Problem.Severity.WARNING, I18n.t("svg.font",
                            String.join(", ", svg.missing), e.name()), e, page));
            } catch (IOException | RuntimeException ex) {
                error(e, page, "template.fit.image", e.name(), ex.getMessage());
            }
        } else {
            try {
                // The file of a whole JPEG is used as it is.
                PDImageXObject original = LayoutImage.JPEG.equals(data.format()) && e.crop == null
                        ? JPEGFactory.createFromByteArray(document, data.data())
                        : embed(read(data, e.crop), data.format());
                if (original.getColorSpace() instanceof PDDeviceCMYK) {
                    error(e, page, "template.fit.image", e.name(), "CMYK");
                } else {
                    PDImageXObject image = reduced(e, data, original);
                    picture = new Picture(image, new PictureSize(e.image, e.crop, original.getWidth(),
                            original.getHeight(), bytes(original), image.getWidth(), image.getHeight(),
                            bytes(image)));
                    if (image.getColorSpace() instanceof PDDeviceRGB) {
                        // DeviceRGB is forbidden in PDF/A with a CMYK output intent.
                        image.setColorSpace(srgb());
                    }
                }
            } catch (IOException | RuntimeException ex) {
                error(e, page, "template.fit.image", e.name(), ex.getMessage());
                picture = null;
            }
        }
        images.put(key, picture);
        return picture;
    }

    /**
     * The pictures that are in the document.
     */
    List<PictureSize> pictures() {
        return images.values().stream().filter(Objects::nonNull).map(Picture::size).toList();
    }

    private static BufferedImage read(LayoutImage data, Crop crop) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(data.data()));
        if (img == null)
            throw new IOException("not readable");
        if (crop != null) {
            Rectangle r = crop.area(img.getWidth(), img.getHeight());
            img = img.getSubimage(r.x, r.y, r.width, r.height);
        }
        return LayoutImage.PNG.equals(data.format()) ? grayToRgb(img) : img;
    }

    /**
     * Changes a gray picture to RGB with the same values, and keeps its transparency. Java takes gray values as linear,
     * but those of a PNG usually have the curve of sRGB. {@link LosslessFactory} gets them with
     * {@link BufferedImage#getRGB}, which converts them, or embeds the linear colour space of Java if the picture is
     * transparent: both ways it would get too bright. Gray JPEGs are written with their own values.
     *
     * @return The given picture if it isn't gray. One with a palette has RGB colours, also if they are gray.
     */
    static BufferedImage grayToRgb(BufferedImage img) {
        ColorModel model = img.getColorModel();
        if (!(model instanceof ComponentColorModel) || model.getColorSpace().getType() != ColorSpace.TYPE_GRAY)
            return img;
        int width = img.getWidth(), height = img.getHeight();
        Raster raster = img.getRaster();
        boolean alpha = model.hasAlpha();
        // 8 or 16 bits for each sample.
        double max = (1 << model.getComponentSize(0)) - 1;
        BufferedImage rgb = new BufferedImage(width, height,
                alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        int[] row = new int[width];
        for (int y = 0; y < height; ++y) {
            for (int x = 0; x < width; ++x) {
                int gray = (int) Math.round(raster.getSample(x, y, 0) * 255 / max);
                int opacity = alpha ? (int) Math.round(raster.getSample(x, y, 1) * 255 / max) : 255;
                row[x] = opacity << 24 | gray << 16 | gray << 8 | gray;
            }
            rgb.setRGB(0, y, width, 1, row, 0, width);
        }
        return rgb;
    }

    private PDImageXObject embed(BufferedImage img, String format) throws IOException {
        return LayoutImage.JPEG.equals(format) ? JPEGFactory.createFromImage(document, plain(img), JPEG_QUALITY)
                : LosslessFactory.createFromImage(document, img);
    }

    /**
     * Reduces a picture to the resolution that is needed, see {@link Element#dpi}.
     *
     * @return The original one if it has no more pixels than needed, or if it doesn't get smaller: the edges of a
     * drawing with few colours get many more colours.
     */
    private PDImageXObject reduced(Element e, LayoutImage data, PDImageXObject original) throws IOException {
        int width = neededWidth(e, original.getWidth(), original.getHeight());
        if (width >= original.getWidth())
            return original;
        int height = Math.max(1, (int) Math.round((double) original.getHeight() * width / original.getWidth()));
        BufferedImage img;
        try {
            img = read(data, e.crop);
        } catch (IOException ex) {
            // A JPEG that can only be used as it is.
            return original;
        }
        PDImageXObject reduced = embed(scaled(img, width, height), data.format());
        return bytes(reduced) < bytes(original) ? reduced : original;
    }

    /**
     * The width that is needed, in pixels. The picture is embedded once, so the element that needs most decides.
     *
     * @param width  The original width in pixels.
     * @param height The original height in pixels.
     */
    private int neededWidth(Element element, int width, int height) {
        double needed = 0;
        for (Element e : layout.fields)
            if (isSamePicture(e, element)) {
                float[] turned = turnedSize(e, width, height);
                double scale = Math.min(Rect.toPoints(e.rect.width()) / turned[0],
                        Rect.toPoints(e.rect.height()) / turned[1]);
                needed = Math.max(needed, e.dpi == null ? width : width * scale / 72 * e.dpi);
            }
        for (Element e : layout.parts)
            if (isSamePicture(e, element)) {
                double printed = Rect.toPoints(e.width != null ? e.width : BodyFlow.DEFAULT_IMAGE_WIDTH);
                needed = Math.max(needed, e.dpi == null ? width : printed / 72 * e.dpi);
            }
        return needed == 0 ? width : (int) Math.min(width, Math.ceil(needed - 0.001));
    }

    private static boolean isSamePicture(Element a, Element b) {
        return a.type == Element.Type.IMAGE && Objects.equals(a.image, b.image) && Objects.equals(a.crop, b.crop);
    }

    /**
     * Makes a picture smaller, in steps of a half: all pixels count, otherwise thin lines would get lost. The gray of
     * a JPEG and transparency are kept.
     */
    static BufferedImage scaled(BufferedImage img, int width, int height) {
        int type = img.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB
                : img.getType() == BufferedImage.TYPE_BYTE_GRAY ? BufferedImage.TYPE_BYTE_GRAY
                : BufferedImage.TYPE_INT_RGB;
        BufferedImage result = img;
        do {
            int w = Math.max(width, (result.getWidth() + 1) / 2);
            int h = Math.max(height, (result.getHeight() + 1) / 2);
            BufferedImage step = new BufferedImage(w, h, type);
            Graphics2D g = step.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(result, 0, 0, w, h, null);
            g.dispose();
            result = step;
        } while (result.getWidth() > width || result.getHeight() > height);
        return result;
    }

    /**
     * The size of a picture in the PDF, with its transparency.
     */
    private static long bytes(PDImageXObject image) throws IOException {
        PDImageXObject mask = image.getSoftMask();
        return image.getCOSObject().getLength() + (mask == null ? 0 : mask.getCOSObject().getLength());
    }

    /**
     * A copy of the picture of a JPEG as sRGB or gray: others can't be written as JPEG again.
     */
    private static BufferedImage plain(BufferedImage img) {
        BufferedImage copy = new BufferedImage(img.getWidth(), img.getHeight(),
                img.getType() == BufferedImage.TYPE_BYTE_GRAY ? BufferedImage.TYPE_BYTE_GRAY : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = copy.createGraphics();
        g.drawImage(img, 0, 0, null);
        g.dispose();
        return copy;
    }

    /**
     * The ICCBased sRGB colour space of the document, one ICC stream for all uses.
     */
    PDColorSpace srgb() throws IOException {
        if (srgb == null) {
            COSStream stream = document.getDocument().createCOSStream();
            try (InputStream icc = PdfStandard.openSrgbProfile();
                 OutputStream os = stream.createOutputStream(COSName.FLATE_DECODE)) {
                icc.transferTo(os);
            }
            stream.setInt(COSName.N, 3);
            COSArray array = new COSArray();
            array.add(COSName.ICCBASED);
            array.add(stream);
            srgb = PDICCBased.create(array, null);
        }
        return srgb;
    }

    /**
     * The content stream of a page with the coordinates of the displayed page: the origin in the lower left corner of
     * the visible page, also if the page is rotated or its crop box doesn't start at 0, 0.
     */
    static final class Canvas {
        final PDPageContentStream cs;
        /**
         * Width and height of the displayed page in points.
         */
        final float width, height;
        private final Overlay owner;
        private final int pageNumber;
        /**
         * The element the text that is drawn now belongs to, see {@link Placement}.
         */
        private boolean fixed;
        private int index = -1;
        boolean label;

        /**
         * @param owner      Receives the placements of what is drawn.
         * @param pageNumber The number of the page (1-based).
         */
        Canvas(PDPageContentStream cs, PDPage page, Overlay owner, int pageNumber) throws IOException {
            this.cs = cs;
            this.owner = owner;
            this.pageNumber = pageNumber;
            PDRectangle box = page.getCropBox();
            float llx = box.getLowerLeftX(), lly = box.getLowerLeftY(), w = box.getWidth(), h = box.getHeight();
            int rotation = ((page.getRotation() % 360) + 360) % 360;
            Matrix m = switch (rotation) {
                case 90 -> new Matrix(0, 1, -1, 0, llx + w, lly);
                case 180 -> new Matrix(-1, 0, 0, -1, llx + w, lly + h);
                case 270 -> new Matrix(0, -1, 1, 0, llx, lly + h);
                default -> new Matrix(1, 0, 0, 1, llx, lly);
            };
            boolean turned = rotation == 90 || rotation == 270;
            width = turned ? h : w;
            height = turned ? w : h;
            cs.transform(m);
            cs.setNonStrokingColor(0f);
        }

        /**
         * A rectangle of the layout in the coordinates of the canvas.
         */
        PDRectangle box(Rect r) {
            float w = (float) Rect.toPoints(r.width());
            float h = (float) Rect.toPoints(r.height());
            return new PDRectangle((float) Rect.toPoints(r.x()), height - (float) Rect.toPoints(r.y()) - h, w, h);
        }

        /**
         * The element the following texts belong to.
         *
         * @param fixed True for an element of {@link Layout#fields}, false for one of {@link Layout#parts}.
         */
        void target(boolean fixed, int index) {
            this.fixed = fixed;
            this.index = index;
            this.label = false;
        }

        /**
         * Records a drawn area (in the coordinates of the canvas) for the current element.
         */
        void place(float x, float top, float w, float h) {
            if (index >= 0)
                owner.place(fixed, index, label, pageNumber, new Rectangle2D.Double(x, height - top, w, h));
        }

        void text(PDFont font, float size, float x, float baseline, String text) throws IOException {
            if (text.isEmpty())
                return;
            float ascent = TextLayout.ascent(font, size);
            place(x, baseline + ascent, TextLayout.width(font, size, text), ascent + TextLayout.descent(font, size));
            cs.beginText();
            cs.setFont(font, size);
            cs.newLineAtOffset(x, baseline);
            cs.showText(text);
            cs.endText();
        }
    }
}
