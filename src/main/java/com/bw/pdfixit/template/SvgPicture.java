package com.bw.pdfixit.template;

import com.bw.jtools.shape.AbstractShape;
import com.bw.jtools.shape.ShapeGroup;
import com.bw.jtools.shape.StyledShape;
import com.bw.jtools.svg.SVGConverter;
import com.bw.jtools.svg.SVGException;
import com.bw.pdfixit.I18n;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDFormContentStream;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.function.PDFunction;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType3;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.LinearGradientPaint;
import java.awt.MultipleGradientPaint;
import java.awt.Paint;
import java.awt.RadialGradientPaint;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Line2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * An SVG of a layout, written to a PDF as paths. {@link SvgReader} checks it, jSVG makes shapes of it. Lines are written
 * as their outlines. Nothing becomes pixels: gradients are shadings, a transparent gradient has a soft mask, and an
 * element with an opacity is a transparency group, so its parts don't show through each other.<br>
 * The size is the one of what is visible, without empty margins.
 */
final class SvgPicture {

    /**
     * The longer side of the picture in its own units. They are whole numbers, as the pixels of other pictures.
     */
    private static final int UNITS = 10_000;

    /**
     * The limits: the parts of all paths, the parts of a path that can be cropped, the dashes of a line, and the
     * coordinates outside of the picture.
     */
    private static final int MAX_SEGMENTS = 200_000, MAX_CROP_SEGMENTS = 5_000, MAX_DASHES = 5_000;
    private static final double MAX_COORDINATE = 1e7;

    private final AbstractShape root;
    private final Map<String, Float> opacities;
    private final Rectangle2D bounds;
    private final double scale;
    final int width, height;
    /**
     * The fonts that are not there, see {@link SvgReader.Result#missing()}.
     */
    final Set<String> missing;

    /**
     * A shape that is painted, in the coordinates of its element.
     */
    private record Painted(Shape shape, Paint paint) {
    }

    private SvgPicture(AbstractShape root, SvgReader.Result svg) throws IOException {
        this.root = root;
        opacities = svg.opacities();
        missing = svg.missing();
        Bounds b = new Bounds();
        b.add(root, new AffineTransform(), null);
        bounds = b.result;
        if (bounds == null || !(Math.max(bounds.getWidth(), bounds.getHeight()) > 1e-6)
                || !(Math.min(bounds.getWidth(), bounds.getHeight()) > 1e-9))
            throw new IOException(I18n.t("svg.empty"));
        scale = UNITS / Math.max(bounds.getWidth(), bounds.getHeight());
        width = Math.max(1, (int) Math.round(bounds.getWidth() * scale));
        height = Math.max(1, (int) Math.round(bounds.getHeight() * scale));
    }

    /**
     * @throws IOException If it can't be used, with a message for the user.
     */
    static SvgPicture read(byte[] data) throws IOException {
        SvgReader.Result svg = SvgReader.read(data);
        try {
            return new SvgPicture(SVGConverter.convert(svg.xml()), svg);
        } catch (SVGException | RuntimeException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new IOException(I18n.t("svg.invalid", String.valueOf(cause.getMessage())), e);
        }
    }

    /**
     * The clip path of a group. jSVG has no method to get it. If it can't be read, the picture must not be used: it
     * would show what should be hidden.
     */
    private static Shape clipping(ShapeGroup group) throws IOException {
        try {
            Field field = ShapeGroup.class.getDeclaredField("clipping_");
            field.setAccessible(true);
            return (Shape) field.get(group);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IOException(I18n.t("svg.clipAccess"), e);
        }
    }

    /**
     * What a shape paints: its inside, then its line.
     */
    private static List<Painted> painted(StyledShape s) throws IOException {
        List<Painted> result = new ArrayList<>();
        // jSVG has a transparent color for "none". Null is a gradient that could not be made.
        if (s.fill_ == null || s.stroke_ != null && s.paint_ == null)
            throw new IOException(I18n.t("svg.gradient", ""));
        if (isVisible(s.fill_) && !(s.shape_ instanceof Line2D))
            result.add(new Painted(s.shape_, s.fill_));
        // In Java a line without a width is a thin one.
        if (s.stroke_ instanceof BasicStroke stroke && stroke.getLineWidth() > 0 && isVisible(s.paint_)) {
            checkDashes(s.shape_, stroke);
            result.add(new Painted(stroke.createStrokedShape(s.shape_), s.paint_));
        }
        return result;
    }

    private static boolean isVisible(Paint paint) {
        return !(paint instanceof Color c) || c.getAlpha() > 0;
    }

    private static void checkDashes(Shape shape, BasicStroke stroke) throws IOException {
        if (stroke.getDashArray() == null)
            return;
        double sum = 0;
        for (float dash : stroke.getDashArray())
            sum += dash;
        // The control points are at least as far apart as the curve is long.
        double length = 0, x = 0, y = 0, startX = 0, startY = 0;
        double[] p = new double[6];
        for (PathIterator i = shape.getPathIterator(null); !i.isDone(); i.next()) {
            int type = i.currentSegment(p);
            if (type == PathIterator.SEG_CLOSE) {
                length += Point2D.distance(x, y, startX, startY);
                x = startX;
                y = startY;
                continue;
            }
            int points = type == PathIterator.SEG_CUBICTO ? 3 : type == PathIterator.SEG_QUADTO ? 2 : 1;
            for (int k = 0; k < points; ++k) {
                if (type != PathIterator.SEG_MOVETO)
                    length += Point2D.distance(x, y, p[2 * k], p[2 * k + 1]);
                x = p[2 * k];
                y = p[2 * k + 1];
            }
            if (type == PathIterator.SEG_MOVETO) {
                startX = x;
                startY = y;
            }
        }
        if (!(length / sum * stroke.getDashArray().length < MAX_DASHES))
            throw new IOException(I18n.t("svg.tooComplex"));
    }

    private static int segments(Shape shape) {
        int n = 0;
        for (PathIterator i = shape.getPathIterator(null); !i.isDone(); i.next())
            ++n;
        return n;
    }

    /**
     * The bounds of what is visible. Not {@link Shape#getBounds2D()}: before Java 19 it contains the control points of
     * the curves, so the size of the picture would depend on the version.
     */
    private static final class Bounds {
        private Rectangle2D result;
        private int segments;

        /**
         * @param at   From the coordinates of the parent to the ones of the drawing.
         * @param clip The bounds of the clip paths of the parents, null for none.
         */
        void add(AbstractShape s, AffineTransform at, Rectangle2D clip) throws IOException {
            Shape path = s instanceof ShapeGroup g ? clipping(g) : ((StyledShape) s).clipping_;
            Rectangle2D visible = clip;
            if (path != null) {
                Rectangle2D b = exact(at.createTransformedShape(path));
                visible = clip == null || b == null ? b : clip.createIntersection(b);
                if (visible == null || visible.getWidth() < 0 || visible.getHeight() < 0)
                    return;
            }
            AffineTransform inner = new AffineTransform(at);
            if (s.aft_ != null)
                inner.concatenate(s.aft_);
            if (s instanceof ShapeGroup g) {
                for (AbstractShape child : g.shapes_)
                    add(child, inner, visible);
                return;
            }
            for (Painted p : painted((StyledShape) s)) {
                Rectangle2D b = exact(inner.createTransformedShape(p.shape));
                if (b != null && visible != null)
                    b = b.createIntersection(visible);
                if (b == null || b.getWidth() < 0 || b.getHeight() < 0)
                    continue;
                if (result == null)
                    result = b;
                else
                    result.add(b);
            }
        }

        private Rectangle2D exact(Shape shape) throws IOException {
            segments += segments(shape);
            Rectangle2D rough = shape.getBounds2D();
            double size = Math.max(rough.getWidth(), rough.getHeight());
            if (segments > MAX_SEGMENTS || !(size < Float.MAX_VALUE))
                throw new IOException(I18n.t("svg.tooComplex"));
            double minX = Double.POSITIVE_INFINITY, minY = minX, maxX = Double.NEGATIVE_INFINITY, maxY = maxX;
            double[] p = new double[6];
            for (PathIterator i = shape.getPathIterator(null, Math.max(size / 100_000, 1e-9)); !i.isDone(); i.next())
                if (i.currentSegment(p) != PathIterator.SEG_CLOSE) {
                    minX = Math.min(minX, p[0]);
                    maxX = Math.max(maxX, p[0]);
                    minY = Math.min(minY, p[1]);
                    maxY = Math.max(maxY, p[1]);
                }
            return minX > maxX ? null : new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY);
        }
    }

    // ---------------------------------------------------------------------------------------------- PDF

    /**
     * The part that is left of the picture, in its units.
     */
    Rectangle area(Crop crop) {
        return crop == null ? new Rectangle(width, height) : crop.area(width, height);
    }

    /**
     * The picture as it is in a PDF.
     *
     * @param form  It fills a square of 1 x 1, as an image.
     * @param bytes What it takes in the PDF.
     */
    record Embedded(PDFormXObject form, long bytes) {
    }

    /**
     * Writes the picture to a document.
     *
     * @param rgb  The colour space of the colours, with the values of sRGB.
     * @param crop Null for the whole picture. What is cropped is not in the document: the paths are cut.
     */
    Embedded embed(PDDocument document, PDColorSpace rgb, Crop crop) throws IOException {
        Rectangle area = area(crop);
        Writer writer = new Writer(document, rgb, area, crop != null);
        // The y axis of an SVG goes down.
        AffineTransform at = new AffineTransform(scale, 0, 0, -scale, -bounds.getX() * scale - area.x,
                area.getHeight() + area.y + bounds.getY() * scale);
        PDFormXObject form = writer.form(root, at, false);
        form.setMatrix(AffineTransform.getScaleInstance(1.0 / area.width, 1.0 / area.height));
        return new Embedded(form, writer.bytes);
    }

    /**
     * Draws the whole picture with a transparent background.
     *
     * @param size The longer side in pixels.
     */
    BufferedImage render(int size) throws IOException {
        // Whole pixels: otherwise the last row would be cut off.
        int w = Math.max(1, Math.round((float) width * size / UNITS));
        int h = Math.max(1, Math.round((float) height * size / UNITS));
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(w, h));
            document.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(document, page)) {
                cs.transform(Matrix.getScaleInstance(w, h));
                cs.drawForm(embed(document, PDDeviceRGB.INSTANCE, null).form);
            }
            return new PDFRenderer(document).renderImage(0, 1, ImageType.ARGB);
        }
    }

    /**
     * A content stream, with the colour and the opacity that are set in it.
     */
    private static final class Target {
        final PDFormContentStream cs;
        int rgb = -1;
        int alpha = 255;

        Target(PDFormContentStream cs) {
            this.cs = cs;
        }
    }

    /**
     * Writes shapes. All coordinates are those of the picture, so there is only one coordinate system, also in the
     * forms in it.
     */
    private final class Writer {
        private final PDDocument document;
        private final PDColorSpace rgb;
        private final Rectangle area;
        private final boolean cropped;
        private final Map<Integer, PDExtendedGraphicsState> alphas = new HashMap<>();
        private long bytes;
        private int segments;

        Writer(PDDocument document, PDColorSpace rgb, Rectangle area, boolean cropped) {
            this.document = document;
            this.rgb = rgb;
            this.area = new Rectangle(area.width, area.height);
            this.cropped = cropped;
        }

        private PDFormXObject group(PDColorSpace colorSpace) {
            PDFormXObject form = new PDFormXObject(document);
            form.setResources(new PDResources());
            form.setBBox(new PDRectangle(area.width, area.height));
            // Its opacity is the one of the result, not of each part.
            COSDictionary group = new COSDictionary();
            group.setItem(COSName.TYPE, COSName.GROUP);
            group.setItem(COSName.S, COSName.TRANSPARENCY);
            if (colorSpace != null)
                group.setItem(COSName.CS, colorSpace);
            form.getCOSObject().setItem(COSName.GROUP, group);
            return form;
        }

        /**
         * PDFBox doesn't compress the content of a form.
         */
        private void finish(PDFormXObject form) throws IOException {
            byte[] content;
            try (InputStream in = form.getContentStream().createInputStream()) {
                content = in.readAllBytes();
            }
            try (OutputStream os = form.getCOSObject().createOutputStream(COSName.FLATE_DECODE)) {
                os.write(content);
            }
            bytes += form.getCOSObject().getLength();
        }

        /**
         * A transparency group with an element.
         *
         * @param inner True if its opacity is already set outside.
         */
        PDFormXObject form(AbstractShape s, AffineTransform at, boolean inner) throws IOException {
            PDFormXObject form = group(null);
            try (PDFormContentStream cs = new PDFormContentStream(form)) {
                draw(new Target(cs), s, at, inner);
            }
            finish(form);
            return form;
        }

        private void draw(Target t, AbstractShape s, AffineTransform at, boolean inner) throws IOException {
            Float opacity = inner ? null : opacities.get(s.id_);
            if (opacity != null) {
                int alpha = Math.round(opacity * 255);
                if (alpha > 0) {
                    PDFormXObject form = form(s, at, true);
                    setAlpha(t, alpha);
                    t.cs.drawForm(form);
                }
                return;
            }
            Shape clip = s instanceof ShapeGroup g ? clipping(g) : ((StyledShape) s).clipping_;
            int oldRgb = t.rgb, oldAlpha = t.alpha;
            if (clip != null) {
                // It is in the coordinates of the parent.
                Shape path = cut(at.createTransformedShape(clip));
                if (path == null)
                    return;
                t.cs.saveGraphicsState();
                clip(t, path);
            }
            AffineTransform own = new AffineTransform(at);
            if (s.aft_ != null)
                own.concatenate(s.aft_);
            if (s instanceof ShapeGroup g)
                for (AbstractShape child : g.shapes_)
                    draw(t, child, own, false);
            else
                for (Painted p : painted((StyledShape) s)) {
                    Shape path = cut(own.createTransformedShape(p.shape));
                    if (path != null)
                        paint(t, path, p.paint, own);
                }
            if (clip != null) {
                t.cs.restoreGraphicsState();
                t.rgb = oldRgb;
                t.alpha = oldAlpha;
            }
        }

        /**
         * Cuts off what is cropped.
         *
         * @return Null if nothing is left, or the path is empty.
         */
        private Shape cut(Shape shape) throws IOException {
            int n = segments(shape);
            if (n == 0)
                return null;
            if (!cropped)
                return shape;
            Rectangle2D b = shape.getBounds2D();
            if (area.contains(b))
                return shape;
            // Not intersects(): a thin shape may have no width.
            if (b.getMaxX() < 0 || b.getMaxY() < 0 || b.getX() > area.width || b.getY() > area.height)
                return null;
            if (n > MAX_CROP_SEGMENTS)
                throw new IOException(I18n.t("svg.cropTooComplex"));
            Area rest = new Area(shape);
            rest.intersect(new Area(area));
            return rest.isEmpty() ? null : rest;
        }

        private void paint(Target t, Shape path, Paint paint, AffineTransform at) throws IOException {
            if (paint instanceof Color color) {
                fill(t, path, color);
            } else if (paint instanceof MultipleGradientPaint gradient) {
                Color[] colors = gradient.getColors();
                if (gradient instanceof LinearGradientPaint l && l.getStartPoint().equals(l.getEndPoint()))
                    fill(t, path, colors[colors.length - 1]);
                else
                    shade(t, path, gradient, at);
            } else {
                throw new IOException(I18n.t("svg.unsupported", paint.getClass().getSimpleName()));
            }
        }

        private void fill(Target t, Shape path, Color color) throws IOException {
            if (color.getAlpha() == 0)
                return;
            setAlpha(t, color.getAlpha());
            int value = color.getRGB() & 0xffffff;
            if (t.rgb != value) {
                t.cs.setNonStrokingColor(new PDColor(components(color), rgb));
                t.rgb = value;
            }
            if (write(t, path) == PathIterator.WIND_EVEN_ODD)
                t.cs.fillEvenOdd();
            else
                t.cs.fill();
        }

        private void setAlpha(Target t, int alpha) throws IOException {
            if (t.alpha == alpha)
                return;
            PDExtendedGraphicsState state = alphas.get(alpha);
            if (state == null) {
                state = new PDExtendedGraphicsState();
                state.setNonStrokingAlphaConstant(alpha / 255f);
                alphas.put(alpha, state);
            }
            t.cs.setGraphicsStateParameters(state);
            t.alpha = alpha;
        }

        private void shade(Target t, Shape path, MultipleGradientPaint paint, AffineTransform at) throws IOException {
            AffineTransform m = new AffineTransform(at);
            m.concatenate(paint.getTransform());
            // A gradient for the bounds of a shape without a width or a height draws nothing.
            if (!(Math.abs(m.getDeterminant()) > 1e-9))
                return;
            Color[] colors = paint.getColors();
            boolean sameAlpha = true;
            for (Color c : colors)
                sameAlpha &= c.getAlpha() == colors[0].getAlpha();
            int oldRgb = t.rgb, oldAlpha = t.alpha;
            t.cs.saveGraphicsState();
            clip(t, path);
            if (sameAlpha) {
                setAlpha(t, colors[0].getAlpha());
            } else {
                // The opacity is the brightness of a gray gradient.
                setAlpha(t, 255);
                PDFormXObject gray = group(PDDeviceGray.INSTANCE);
                try (PDFormContentStream cs = new PDFormContentStream(gray)) {
                    cs.transform(new Matrix(m));
                    cs.shadingFill(shading(paint, true));
                }
                finish(gray);
                COSDictionary mask = new COSDictionary();
                mask.setItem(COSName.TYPE, COSName.MASK);
                mask.setItem(COSName.S, COSName.LUMINOSITY);
                mask.setItem(COSName.G, gray);
                PDExtendedGraphicsState state = new PDExtendedGraphicsState();
                state.getCOSObject().setItem(COSName.SMASK, mask);
                t.cs.setGraphicsStateParameters(state);
            }
            t.cs.transform(new Matrix(m));
            t.cs.shadingFill(shading(paint, false));
            t.cs.restoreGraphicsState();
            t.rgb = oldRgb;
            t.alpha = oldAlpha;
        }

        /**
         * A gradient between the values of sRGB, as SVG has it by default. jSVG asks for linear ones.
         *
         * @param opacity True for the opacity as a gray gradient, false for the colours.
         */
        private PDShading shading(MultipleGradientPaint paint, boolean opacity) throws IOException {
            PDShading shading;
            COSArray coords;
            if (paint instanceof RadialGradientPaint r) {
                Point2D center = r.getCenterPoint(), focus = r.getFocusPoint();
                double dx = focus.getX() - center.getX(), dy = focus.getY() - center.getY();
                // It must be inside of the circle.
                double distance = Math.hypot(dx, dy), max = r.getRadius() * 0.99;
                double factor = distance > max ? max / distance : 1;
                PDShadingType3 radial = new PDShadingType3(new COSDictionary());
                radial.setShadingType(PDShading.SHADING_TYPE3);
                coords = numbers(center.getX() + dx * factor, center.getY() + dy * factor, 0, center.getX(),
                        center.getY(), r.getRadius());
                radial.setCoords(coords);
                shading = radial;
            } else {
                LinearGradientPaint l = (LinearGradientPaint) paint;
                PDShadingType2 linear = new PDShadingType2(new COSDictionary());
                linear.setShadingType(PDShading.SHADING_TYPE2);
                coords = numbers(l.getStartPoint().getX(), l.getStartPoint().getY(), l.getEndPoint().getX(),
                        l.getEndPoint().getY());
                linear.setCoords(coords);
                shading = linear;
            }
            shading.setColorSpace(opacity ? PDDeviceGray.INSTANCE : rgb);
            shading.setFunction(PDFunction.create(function(paint, opacity)));
            COSArray extend = new COSArray();
            extend.add(org.apache.pdfbox.cos.COSBoolean.TRUE);
            extend.add(org.apache.pdfbox.cos.COSBoolean.TRUE);
            shading.getCOSObject().setItem(COSName.EXTEND, extend);
            return shading;
        }

        /**
         * The colours or opacities from 0 to 1: a part for each pair of stops. The first and the last one go on to the
         * ends.
         */
        private COSDictionary function(MultipleGradientPaint paint, boolean opacity) {
            List<Float> offsets = new ArrayList<>();
            List<float[]> values = new ArrayList<>();
            float[] fractions = paint.getFractions();
            Color[] colors = paint.getColors();
            for (int i = 0; i < fractions.length; ++i) {
                float[] value = opacity ? new float[]{colors[i].getAlpha() / 255f} : components(colors[i]);
                if (i == 0 && fractions[i] > 0) {
                    offsets.add(0f);
                    values.add(value);
                }
                offsets.add(fractions[i]);
                values.add(value);
                if (i == fractions.length - 1 && fractions[i] < 1) {
                    offsets.add(1f);
                    values.add(value);
                }
            }
            COSArray functions = new COSArray(), limits = new COSArray(), encode = new COSArray();
            for (int i = 0; i + 1 < offsets.size(); ++i) {
                COSDictionary part = new COSDictionary();
                part.setInt(COSName.FUNCTION_TYPE, 2);
                part.setItem(COSName.DOMAIN, numbers(0, 1));
                part.setItem(COSName.C0, numbers(values.get(i)));
                part.setItem(COSName.C1, numbers(values.get(i + 1)));
                part.setInt(COSName.N, 1);
                functions.add(part);
                if (i > 0)
                    limits.add(new COSFloat(offsets.get(i)));
                encode.add(COSInteger.ZERO);
                encode.add(COSInteger.ONE);
            }
            if (functions.size() == 1)
                return (COSDictionary) functions.get(0);
            COSDictionary result = new COSDictionary();
            result.setInt(COSName.FUNCTION_TYPE, 3);
            result.setItem(COSName.DOMAIN, numbers(0, 1));
            result.setItem(COSName.FUNCTIONS, functions);
            result.setItem(COSName.BOUNDS, limits);
            result.setItem(COSName.ENCODE, encode);
            return result;
        }

        private void clip(Target t, Shape path) throws IOException {
            if (write(t, path) == PathIterator.WIND_EVEN_ODD)
                t.cs.clipEvenOdd();
            else
                t.cs.clip();
        }

        /**
         * Writes a path. A tenth of a unit is exact enough and makes the numbers short.
         *
         * @return Its winding rule.
         */
        private int write(Target t, Shape path) throws IOException {
            double[] p = new double[6];
            double x = 0, y = 0, startX = 0, startY = 0;
            PathIterator i = path.getPathIterator(null);
            for (; !i.isDone(); i.next()) {
                if (++segments > 2 * MAX_SEGMENTS)
                    throw new IOException(I18n.t("svg.tooComplex"));
                switch (i.currentSegment(p)) {
                    case PathIterator.SEG_MOVETO -> {
                        t.cs.moveTo(round(p[0]), round(p[1]));
                        x = startX = p[0];
                        y = startY = p[1];
                    }
                    case PathIterator.SEG_LINETO -> {
                        t.cs.lineTo(round(p[0]), round(p[1]));
                        x = p[0];
                        y = p[1];
                    }
                    case PathIterator.SEG_QUADTO -> {
                        t.cs.curveTo(round(x + (p[0] - x) * 2 / 3), round(y + (p[1] - y) * 2 / 3),
                                round(p[2] + (p[0] - p[2]) * 2 / 3), round(p[3] + (p[1] - p[3]) * 2 / 3),
                                round(p[2]), round(p[3]));
                        x = p[2];
                        y = p[3];
                    }
                    case PathIterator.SEG_CUBICTO -> {
                        t.cs.curveTo(round(p[0]), round(p[1]), round(p[2]), round(p[3]), round(p[4]), round(p[5]));
                        x = p[4];
                        y = p[5];
                    }
                    default -> {
                        t.cs.closePath();
                        x = startX;
                        y = startY;
                    }
                }
            }
            return i.getWindingRule();
        }
    }

    private static float round(double value) throws IOException {
        if (!(Math.abs(value) < MAX_COORDINATE))
            throw new IOException(I18n.t("svg.tooComplex"));
        return Math.round(value * 10) / 10f;
    }

    private static float[] components(Color c) {
        return new float[]{c.getRed() / 255f, c.getGreen() / 255f, c.getBlue() / 255f};
    }

    private static COSArray numbers(double... values) {
        COSArray result = new COSArray();
        for (double v : values)
            result.add(new COSFloat((float) v));
        return result;
    }

    private static COSArray numbers(float[] values) {
        COSArray result = new COSArray();
        for (float v : values)
            result.add(new COSFloat(v));
        return result;
    }
}
