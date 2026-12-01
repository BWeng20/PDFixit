package com.bw.pdfixit.template;

import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.PdfaValidator;
import com.bw.pdfixit.ValidationResult;
import com.sun.net.httpserver.HttpServer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SVG pictures: what is drawn, that nothing becomes pixels, what is refused, and that a file can't do any harm.
 */
class SvgPictureTest {

    @TempDir
    Path tmp;

    /**
     * An invisible frame would not count, so there is a thin light gray one: the pictures are 100 x 100.
     */
    private static final String FRAME = "<path d='M0 0H100V100H0ZM1 1V99H99V1Z' fill='#eeeeee'/>";

    private static byte[] svg(String content) {
        return bytes("<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink' "
                + "viewBox='0 0 100 100'>" + content + "</svg>");
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static BufferedImage draw(String content) throws Exception {
        SvgPicture picture = SvgPicture.read(svg(FRAME + content));
        Assertions.assertEquals(10_000, picture.width, content);
        Assertions.assertEquals(10_000, picture.height, content);
        return picture.render(400);
    }

    /**
     * Checks the colour and the opacity at a position, with a small tolerance.
     *
     * @param argb As 0xaarrggbb. The colour is not checked if it is 0.
     */
    private static void assertPixel(BufferedImage image, double x, double y, int argb, String what) {
        int actual = image.getRGB((int) (x * 4), (int) (y * 4));
        boolean same = Math.abs((actual >>> 24) - (argb >>> 24)) <= 4;
        for (int shift = 0; shift < 24 && argb != 0; shift += 8)
            same &= Math.abs((actual >> shift & 0xff) - (argb >> shift & 0xff)) <= 6;
        Assertions.assertTrue(same, what + " at " + x + ", " + y + ": " + Integer.toHexString(actual) + " instead of "
                + Integer.toHexString(argb));
    }

    private static void assertPixel(String content, double x, double y, int argb) throws Exception {
        assertPixel(draw(content), x, y, argb, content);
    }

    @Test
    void test_shapes() throws Exception {
        Map<String, double[]> shapes = new LinkedHashMap<>();
        shapes.put("<path d='M20 20 L60 20 60 60 20 60Z' fill='RED'/>", new double[]{25, 25, 65, 40});
        shapes.put("<path d='M20 40a20 20 0 0140 0z' fill='#f00'/>", new double[]{40, 25, 40, 45});
        shapes.put("<path d='M20 60C20 20 60 20 60 60Z' fill='red'/>", new double[]{40, 35, 40, 25});
        shapes.put("<path d='M20 60Q40 20 60 60Z' fill='red'/>", new double[]{40, 45, 40, 35});
        shapes.put("<rect x='20' y='20px' width='40' height='40' rx='20' fill='rgb(255, 0,0)'/>",
                new double[]{40, 22, 22, 22});
        shapes.put("<circle cx='40' cy='40' r='20' fill='rgb(100% 0% 0%)'/>", new double[]{22, 40, 24, 24});
        shapes.put("<ellipse cx='40' cy='40' rx='30' ry='10' fill='#FF0000'/>", new double[]{12, 40, 40, 28});
        shapes.put("<polygon points='20,20 60,20 60 60' fill='red'/>", new double[]{50, 25, 30, 50});
        shapes.put("<polyline points='20,20 60,20 60 60' fill='none' stroke='red' stroke-width='4'/>",
                new double[]{40, 21, 45, 35});
        shapes.put("<line x1='20' y1='40' x2='60' y2='40' stroke='red' stroke-width='4' stroke-linecap='round'/>",
                new double[]{19, 40, 17, 40});
        shapes.put("<line x1='20' y1='40' x2='80' y2='40' stroke='red' stroke-width='4' stroke-dasharray='10, 10'/>",
                new double[]{25, 40, 35, 40});
        shapes.put("<path fill-rule='evenodd' fill='red' d='M20 20H80V80H20ZM40 40H60V60H40Z'/>",
                new double[]{30, 30, 50, 50});
        shapes.put("<g transform='translate(50 50) rotate(90)'><rect width='30' height='10' fill='red' "
                + "transform='scale(1 -1)'/></g>", new double[]{55, 70, 45, 70});
        shapes.put("<rect width='10' height='10' transform='matrix(1 0 0 1 20 30),skewX(45)' fill='red'/>",
                new double[]{35, 38, 22, 38});
        shapes.put("<rect width='10' height='10' transform='rotate(180 20 20)' fill='red'/>",
                new double[]{35, 35, 25, 25});
        for (Map.Entry<String, double[]> s : shapes.entrySet()) {
            BufferedImage image = draw(s.getKey());
            assertPixel(image, s.getValue()[0], s.getValue()[1], 0xffff0000, s.getKey());
            assertPixel(image, s.getValue()[2], s.getValue()[3], 0, s.getKey());
        }
        // A line of no width is not drawn, and neither are sizes of 0.
        assertPixel("<path d='M20 50H80' fill='none' stroke='red' stroke-width='0'/>", 50, 50, 0);
        assertPixel("<rect x='20' y='20' width='0' height='60' stroke='red' stroke-width='9'/>", 20, 50, 0);
    }

    /**
     * Without margins, and the same with other units or a size.
     */
    @Test
    void test_size() throws Exception {
        for (String head : List.of("viewBox='0 0 100 100'", "viewBox='0,0,100,100' width='50mm' height='50mm'",
                "width='100' height='100px'", "width='100%'", "viewBox='-20 -20 500 300' width='1' height='1'")) {
            SvgPicture p = SvgPicture.read(bytes("<svg xmlns='http://www.w3.org/2000/svg' " + head
                    + "><circle cx='50' cy='30' r='20'/><rect x='30' y='10' width='80' height='5'/></svg>"));
            boolean cut = !head.contains("500") && !head.contains("%");
            Assertions.assertEquals(10_000, p.width, head);
            // 70 x 40 to the edge of the drawing, 80 x 40 without one.
            Assertions.assertEquals(cut ? 5714 : 5000, p.height, 3, head);
        }
        // Curves don't reach their control points.
        SvgPicture curve = SvgPicture.read(svg("<path d='M0 80C0 0 80 0 80 80Z'/>"));
        Assertions.assertEquals(7500, curve.height, 5);
        // The line counts, with its corners.
        SvgPicture line = SvgPicture.read(svg("<path d='M10 50H90' stroke='red' stroke-width='8'/>"));
        Assertions.assertEquals(1000, line.height, 2);
        for (String empty : List.of("", "<g/>", "<rect width='10' height='10' fill='none'/>",
                "<rect x='200' width='10' height='10'/>", "<rect width='10' height='10' display='none'/>"))
            assertRefused(svg(empty), "nothing to draw");
    }

    /**
     * The opacity of a group is the one of the result. It is not multiplied with itself for gradients, and works for the
     * inside and the line of a shape, for copies and for groups in groups.
     */
    @Test
    void test_opacity() throws Exception {
        BufferedImage group = draw("<g opacity='0.5'><rect x='10' y='10' width='40' height='40' fill='red'/>"
                + "<rect x='30' y='30' width='40' height='40' fill='blue'/></g>");
        assertPixel(group, 20, 20, 0x80ff0000, "group");
        assertPixel(group, 40, 40, 0x800000ff, "group, overlapping");
        BufferedImage shape = draw("<rect x='20' y='20' width='60' height='60' fill='red' stroke='blue' "
                + "stroke-width='20' style='opacity:50%'/>");
        assertPixel(shape, 50, 50, 0x80ff0000, "shape");
        assertPixel(shape, 25, 50, 0x800000ff, "line over the inside");
        assertPixel("<linearGradient id='g'><stop stop-color='red'/></linearGradient>"
                + "<rect x='20' y='20' width='60' height='60' fill='url(#g)' opacity='0.5'/>", 50, 50, 0x80ff0000);
        assertPixel("<linearGradient id='g'><stop stop-color='red' stop-opacity='.5'/></linearGradient><g opacity='.5'>"
                + "<rect x='20' y='20' width='60' height='60' fill='url(#g)' fill-opacity='0.5'/></g>", 50, 50, 0x20ff0000);
        assertPixel("<defs><rect id='r' x='20' y='20' width='20' height='60' fill='red' opacity='0.5'/></defs>"
                + "<use href='#r'/><use href='#r' x='40' opacity='0.5'/>", 70, 50, 0x40ff0000);
        assertPixel("<g opacity='0.5'><g opacity='0.5'><rect x='20' y='20' width='60' height='60' fill='red'/>"
                + "</g></g>", 50, 50, 0x40ff0000);
        assertPixel("<rect x='20' y='20' width='60' height='60' fill='red' fill-opacity='0.25'/>", 50, 50, 0x40ff0000);
        // The opacity of one element is not the one of the next.
        BufferedImage next = draw("<rect x='5' y='5' width='40' height='40' fill='red' opacity='0.5'/>"
                + "<rect x='50' y='50' width='40' height='40' fill='red'/>");
        assertPixel(next, 70, 70, 0xffff0000, "next");
        assertPixel("<g opacity='0'><rect x='20' y='20' width='60' height='60'/></g>", 50, 50, 0);
    }

    @Test
    void test_gradients() throws Exception {
        String rect = "<rect x='20' y='20' width='60' height='60' fill='url(#g)'/>";
        BufferedImage linear = draw("<linearGradient id='g'><stop offset='0' stop-color='red'/>"
                + "<stop offset='1' stop-color='blue'/></linearGradient>" + rect);
        assertPixel(linear, 20.5, 50, 0xfffd0002, "start");
        // In the middle of the values of sRGB, not of linear ones.
        assertPixel(linear, 50, 50, 0xff800080, "middle");
        assertPixel(linear, 35, 50, 0xffbf0040, "quarter");

        // Hard stops, the colours go on at the ends.
        BufferedImage hard = draw("<linearGradient id='g' x2='0' y2='100%'><stop offset='50%' stop-color='red'/>"
                + "<stop offset='.5' style='stop-color:#00f'/></linearGradient>" + rect);
        assertPixel(hard, 50, 48, 0xffff0000, "above");
        assertPixel(hard, 50, 52, 0xff0000ff, "below");
        BufferedImage end = draw("<linearGradient id='g'><stop offset='1' stop-color='red'/><stop offset='1' "
                + "stop-color='blue'/><stop offset='1' stop-color='lime'/></linearGradient>" + rect);
        assertPixel(end, 70, 50, 0xffff0000, "three stops at the end");

        BufferedImage radial = draw("<radialGradient id='g'><stop offset='0' stop-color='red'/>"
                + "<stop offset='1' stop-color='blue'/></radialGradient>" + rect);
        assertPixel(radial, 50, 50, 0xffff0000, "center");
        assertPixel(radial, 65, 50, 0xff800080, "half");
        assertPixel(radial, 22, 22, 0xff0000ff, "outside");
        // A focus outside of the circle doesn't matter for what is far from it.
        draw("<radialGradient id='g' fx='3' fy='3'><stop offset='0' stop-color='red'/><stop offset='1'/>"
                + "</radialGradient>" + rect);

        // What it doesn't have itself comes from others, also if they follow later. The units are those of the drawing.
        BufferedImage inherited = draw("<linearGradient id='g' xlink:href='#h' x1='40' x2='60'/>"
                + "<radialGradient id='s' cx='3'><stop offset='0' stop-color='red'/><stop offset='1' "
                + "stop-color='blue'/></radialGradient>"
                + "<linearGradient id='h' href='#s' x1='0' gradientUnits='userSpaceOnUse' "
                + "gradientTransform='translate(10)'/>" + rect);
        assertPixel(inherited, 48, 50, 0xffff0000, "inherited, start");
        assertPixel(inherited, 60, 50, 0xff800080, "inherited, middle");
        assertPixel(inherited, 72, 50, 0xff0000ff, "inherited, end");
        // For a line, in a transformed group.
        BufferedImage line = draw("<linearGradient id='g' gradientUnits='userSpaceOnUse' x1='10' x2='40'>"
                + "<stop offset='0' stop-color='red'/><stop offset='1' stop-color='blue'/></linearGradient>"
                + "<g transform='scale(2)'><path d='M10 25H40' stroke='url(#g)' stroke-width='5'/></g>");
        assertPixel(line, 50, 48, 0xff800080, "line");

        // Transparent, also together with the opacity of the element.
        for (String opacity : List.of("1", "0.5")) {
            BufferedImage transparent = draw("<linearGradient id='g'><stop offset='0' stop-color='red'/><stop "
                    + "offset='1' stop-color='red' stop-opacity='0'/></linearGradient><g opacity='" + opacity + "'>"
                    + rect + "</g><rect x='85' y='20' width='10' height='10' fill='red'/>");
            assertPixel(transparent, 50, 50, opacity.equals("1") ? 0x80ff0000 : 0x40ff0000, "transparent");
            assertPixel(transparent, 79, 50, 0, "end");
            assertPixel(transparent, 90, 25, 0xffff0000, "after it");
        }
    }

    @Test
    void test_clipping() throws Exception {
        String def = "<clipPath id='c'><circle cx='40' cy='40' r='20'/></clipPath>";
        String rect = "<rect x='10' y='10' width='80' height='80' fill='red'";
        for (String content : List.of(rect + " clip-path='url(#c)'/>",
                "<g clip-path=\"url('#c')\">" + rect + "/></g>",
                "<g style='clip-path: url( \"#c\" )'><g>" + rect + "/></g></g>",
                "<g clip-path='url(#c)' opacity='1'>" + rect + " transform='scale(1.1)'/></g>",
                "<g id='a' clip-path='url(#c)'>" + rect + " clip-path='url(#c)'/></g>")) {
            BufferedImage image = draw(def + content);
            assertPixel(image, 40, 40, 0xffff0000, content);
            assertPixel(image, 24, 24, 0, content);
            assertPixel(image, 70, 70, 0, content);
        }
        // It moves with its element, also a group, and with an opacity.
        for (String opacity : List.of("1", "0.5")) {
            BufferedImage moved = draw(def + "<g opacity='" + opacity + "' transform='translate(30 30)' "
                    + "clip-path='url(#c)'><rect width='60' height='60' fill='red'/></g>"
                    + "<rect x='5' y='5' width='10' height='10' fill='red'/>");
            assertPixel(moved, 70, 70, opacity.equals("1") ? 0xffff0000 : 0x80ff0000, "moved");
            assertPixel(moved, 40, 40, 0, "moved");
            assertPixel(moved, 10, 10, 0xffff0000, "after the group");
        }
        // Nothing is left, or the rule doesn't matter.
        assertPixel("<clipPath id='c'/><g clip-path='url(#c)'>" + rect + "/></g>", 50, 50, 0);
        assertPixel("<g clip-rule='evenodd'>" + def + rect + " clip-rule='evenodd' clip-path='url(#c)'/></g>", 40, 40,
                0xffff0000);
        // The edge of the drawing cuts, too.
        SvgPicture cut = SvgPicture.read(svg("<rect x='-50' y='20' width='100' height='50' fill='red'/>"));
        Assertions.assertEquals(10_000, cut.width);
        Assertions.assertEquals(10_000, cut.height, 2);
    }

    /**
     * Styles in the order of CSS, copies that only inherit, and what is not displayed.
     */
    @Test
    void test_stylesAndCopies() throws Exception {
        String sheet = "<style type='text/css'><![CDATA[ /* { */ #i{fill:blue} .c , rect { fill : red;font-size:3px }"
                + " .d{fill:lime;-inkscape-stroke:none} ]]></style>";
        String rect = "<rect x='20' y='20' width='60' height='60' ";
        assertPixel(sheet + rect + "fill='blue'/>", 50, 50, 0xffff0000);
        assertPixel(sheet + rect + "class='x d'/>", 50, 50, 0xff00ff00);
        assertPixel(sheet + rect + "class='d' id='i'/>", 50, 50, 0xff0000ff);
        assertPixel(sheet + rect + "class='d' id='i' style='/* ; */fill:#808080;'/>", 50, 50, 0xff808080);
        assertPixel("<g fill='red'>" + rect + "style='fill:inherit'/></g>", 50, 50, 0xffff0000);
        // Inherited, also by a copy, and not by what follows. A gradient has the one of its own place.
        assertPixel(rect + "fill='currentColor'/>", 50, 50, 0xff000000);
        assertPixel("<style>.s{color:red}</style><g class='s'><g color='inherit'>" + rect
                + "style='fill:currentColor'/></g></g>", 50, 50, 0xffff0000);
        assertPixel("<g color='red'><g color='blue'/></g>" + rect + "fill='currentColor'/>", 50, 50, 0xff000000);
        assertPixel("<defs><g id='r'>" + rect + "fill='currentColor'/></g></defs><g color='lime'>"
                + "<use href='#r' color='red'/></g>", 50, 50, 0xffff0000);
        assertPixel(rect + "color='red' stroke='none' fill='CurrentColor'/>", 50, 50, 0xffff0000);
        assertPixel("<g color='red'><linearGradient id='g'><stop stop-color='currentColor'/></linearGradient></g>"
                + "<g color='blue'>" + rect + "fill='url(#g)'/></g>", 50, 50, 0xffff0000);

        String use = "<use xlink:href='#r' x='10' y='10' transform='translate(10 10)' fill='blue' width='1'/>";
        assertPixel("<defs><rect id='r' width='50' height='50' fill='red'/></defs>" + use, 60, 60, 0xffff0000);
        assertPixel("<defs><rect id='r' width='50' height='50'/></defs>" + use, 60, 60, 0xff0000ff);
        assertPixel("<defs><g id='r'><use href='#s'/></g></defs><symbol id='s'><rect width='50' height='50'/></symbol>"
                + use, 60, 60, 0xff0000ff);
        assertPixel("<symbol id='s'><rect width='50' height='50'/></symbol>", 25, 25, 0);

        for (String hidden : List.of("display='none'", "style='display:none'"))
            assertPixel("<g " + hidden + "><rect id='x' x='20' y='20' width='60' height='60'/>"
                    + "<text>not drawn</text></g>", 50, 50, 0);
        // It is drawn if it is used: only its parent isn't displayed.
        assertPixel("<g display='none'><rect id='x' x='20' y='20' width='60' height='60' fill='red'/></g>"
                + "<use href='#x'/>", 50, 50, 0xffff0000);

        // As Inkscape writes it. What is not used doesn't matter.
        assertPixel("<sodipodi:namedview xmlns:sodipodi='http://sodipodi.sourceforge.net/DTD/sodipodi-0.dtd' "
                + "pagecolor='#ffffff'/><title>T</title><metadata><rdf:RDF xmlns:rdf='http://www.w3.org/1999/02/22-rdf-"
                + "syntax-ns#'/></metadata><defs><filter id='f'><feGaussianBlur stdDeviation='3'/></filter><pattern "
                + "id='p'/><marker id='m'/><mask id='k'/><text id='t'>x</text></defs>"
                + rect + "style='fill:#ff0000;fill-opacity:1;stroke:none;stroke-dasharray:none;marker:none;paint-order:"
                + "normal;-inkscape-font-specification:Sans;font-variant-ligatures:normal;mix-blend-mode:normal;"
                + "filter:none;visibility:visible;enable-background:accumulate;isolation:auto'/>", 50, 50, 0xffff0000);
    }

    /**
     * The bounds of what is drawn in the frame: left, top, right, bottom. A color as 0xrrggbb, or -1 for all.
     */
    private static double[] ink(String content, int color) throws Exception {
        BufferedImage image = draw(content);
        double[] result = {1000, 1000, -1, -1};
        for (int y = 8; y < 392; ++y)
            for (int x = 8; x < 392; ++x) {
                int argb = image.getRGB(x, y);
                if (argb >>> 24 > 128 && (color < 0 || (argb & 0xffffff) == color)) {
                    result[0] = Math.min(result[0], x / 4.0);
                    result[1] = Math.min(result[1], y / 4.0);
                    result[2] = Math.max(result[2], (x + 1) / 4.0);
                    result[3] = Math.max(result[3], (y + 1) / 4.0);
                }
            }
        Assertions.assertTrue(result[2] > 0, content);
        return result;
    }

    private static double[] ink(String content) throws Exception {
        return ink(content, -1);
    }

    private static double width(String content) throws Exception {
        double[] ink = ink(content);
        return ink[2] - ink[0];
    }

    /**
     * Text needs no conversion: place, anchor, size, spaces, styles and parts with their own positions.
     */
    @Test
    void test_text() throws Exception {
        // An H of Roboto is 0.711 of the size high, and stands on the baseline.
        double[] h = ink("<text x='30' y='60' font-family='Roboto' font-size='40'>H</text>");
        Assertions.assertEquals(60, h[3], 0.5);
        Assertions.assertEquals(40 * 0.711, h[3] - h[1], 0.5);
        Assertions.assertTrue(h[0] > 30 && h[0] < 35, "" + h[0]);
        // The same size in other units, and from the elements around it.
        for (String size : List.of("font-size='40px'", "font-size='30pt'", "style='font-size:4e1px'"))
            Assertions.assertEquals(60 - h[1], 60 - ink("<text x='30' y='60' font-family='Roboto' " + size
                    + ">H</text>")[1], 0.3, size);
        Assertions.assertEquals(h[1], ink("<style>.s{font-size:20px;font-family:\"Roboto\",serif}</style><g class='s'>"
                + "<g font-size='2em'><text x='30' y='60'><tspan font-size='50%'><tspan font-size='200%'>H</tspan>"
                + "</tspan></text></g></g>")[1], 0.3);

        // The short form.
        String bold = "<text x='5' y='50' font-size='20' font-family='Roboto' font-weight='700' font-style='italic'>HxH"
                + "</text>";
        Assertions.assertArrayEquals(ink(bold), ink("<text x='5' y='50' font-family='serif' "
                + "style='font:italic normal 700 15pt/1.5 \"Roboto\", serif'>HxH</text>"), 0.01);
        Assertions.assertArrayEquals(ink(bold), ink("<style>text{font-weight:300;font:bold 1em x;font:oblique bold "
                + "20px Roboto}</style><text x='5' y='50'>HxH</text>"), 0.01);

        for (String font : List.of("Roboto", "serif", "Cousine")) {
            String start = "<text y='50' font-size='20' font-family='" + font + "' ";
            double[] middle = ink(start + "x='50' text-anchor='middle'>HIH</text>");
            Assertions.assertEquals(100, middle[0] + middle[2], 1, font);
            double[] end = ink(start + "x='90' text-anchor='end'>HIH</text>");
            Assertions.assertEquals(89, end[2], 1.5, font);
            Assertions.assertEquals(middle[2] - middle[0], end[2] - end[0], 0.5, font);
            // Each letter is followed by the space, the last one, too.
            double wide = width(start + "x='10' letter-spacing='5'>HIH</text>");
            Assertions.assertEquals(middle[2] - middle[0] + 10, wide, 0.6, font);
            Assertions.assertEquals(wide, width(start + "x='10' style='letter-spacing:0.25em'>HIH</text>"), 0.6, font);
            double[] both = ink(start + "x='50' text-anchor='middle' letter-spacing='5'>HIH</text>");
            Assertions.assertEquals(95, both[0] + both[2], 1, font);
            // Blanks at the ends and more than one are left out, if they are not preserved.
            double one = width(start + "x='10'>I I</text>");
            Assertions.assertEquals(one, width(start + "x='10'>\n  I <tspan> \t I </tspan> </text>"), 0.3, font);
            double two = width(start + "x='10' xml:space='preserve'>I  I</text>");
            Assertions.assertTrue(two > one + 3, font);
            Assertions.assertEquals(two, width(start + "x='10' style='white-space:pre'>I  I</text>"), 0.3, font);
            Assertions.assertEquals(one + 10, width(start + "x='10' word-spacing='10'>I I</text>"), 0.6, font);
        }

        // Bold, light and medium are other fonts, italic is slanted.
        double normal = width("<text x='5' y='50' font-size='20' font-family='Roboto'>HHHH</text>");
        for (String weight : List.of("300", "500", "bold", "700"))
            Assertions.assertNotEquals(normal, width("<text x='5' y='50' font-size='20' font-family='Roboto' "
                    + "font-weight='" + weight + "'>HHHH</text>"), 0.1, weight);
        double upright = width("<text x='20' y='80' font-size='60' font-family='Roboto'>I</text>");
        Assertions.assertTrue(width("<text x='20' y='80' font-size='60' font-family='Roboto' font-style='italic'>I"
                + "</text>") > upright + 4);
        double[] line = ink("<text x='20' y='50' font-size='40' text-decoration='underline'>HH</text>");
        Assertions.assertTrue(line[3] > 52, "" + line[3]);

        // Positions: absolute ones, ones for each letter, relative ones with units, and those of inner elements first.
        String parts = "<text x='10' y='30' font-size='10' font-family='Roboto' fill='red'>I<tspan x='50' y='60' "
                + "fill='blue'>I</tspan><tspan dx='10' dy='2em' style='fill:lime'>I</tspan></text>";
        double[] red = ink(parts, 0xff0000), blue = ink(parts, 0x0000ff), lime = ink(parts, 0x00ff00);
        Assertions.assertEquals(30, red[3], 0.6);
        Assertions.assertEquals(40, blue[0] - red[0], 0.6);
        Assertions.assertEquals(60, blue[3], 0.6);
        Assertions.assertEquals(80, lime[3], 0.6);
        Assertions.assertTrue(lime[0] > blue[0] + 11 && lime[0] < blue[0] + 15, lime[0] + " " + blue[0]);
        double[] each = ink("<text x='10 20,80' y='50' dy='0 0 20' font-size='10' font-family='Roboto'>"
                + "I<tspan>I</tspan><tspan x='60' fill='red'>I</tspan></text>", 0xff0000);
        Assertions.assertEquals(70, each[3], 0.6);
        Assertions.assertTrue(each[0] > 60 && each[0] < 63, "" + each[0]);
        // Each new position has its own anchor.
        double[] anchors = ink("<text y='20' font-size='10' text-anchor='middle'><tspan x='50' y='20'>HHHHHH</tspan>"
                + "<tspan x='50' y='40' fill='red'>HH</tspan></text>", 0xff0000);
        Assertions.assertEquals(100, anchors[0] + anchors[2], 1);

        // The line at the position.
        String baseline = "<text x='20' y='50' font-size='40' font-family='Roboto' dominant-baseline='";
        double[] hanging = ink(baseline + "hanging'>H</text>"), central = ink(baseline + "central'>H</text>");
        Assertions.assertTrue(hanging[1] > 49 && hanging[1] < 56, "" + hanging[1]);
        Assertions.assertEquals(50, (central[1] + central[3]) / 2, 3);
        Assertions.assertTrue(ink(baseline + "text-after-edge'>H</text>")[3] < 45);

        // Painted as shapes: fill rule, opacity, gradients, lines, copies, the current color and what is not displayed.
        assertPixel("<g fill-rule='evenodd' opacity='0.5'><text id='t' x='20' y='80' font-size='90' "
                + "font-family='Roboto' font-weight='bold' fill='red'>I</text></g>", 32, 50, 0x80ff0000);
        assertPixel("<defs><text id='t' x='20' y='80' font-size='90' font-family='Roboto' font-weight='bold'>"
                + "<tspan fill='currentColor' display='inline'>I</tspan><tspan display='none'>M</tspan></text></defs>"
                + "<use href='#t' color='red'/>", 32, 50, 0xffff0000);
        Assertions.assertTrue(ink("<linearGradient id='g' gradientUnits='userSpaceOnUse' x1='0' x2='1'><stop/>"
                + "<stop offset='1' stop-color='red'/></linearGradient><text x='20' y='80' font-size='60' "
                + "fill='url(#g)'>HH</text>", 0xff0000)[2] > 60);
        Assertions.assertTrue(width("<text x='20' y='80' font-size='60' fill='none' stroke='red' stroke-width='6' "
                + "font-family='Roboto'>I</text>") > upright + 4);
        // A character that isn't in the font, and one of two parts.
        Assertions.assertTrue(width("<text x='20' y='80' font-size='40' font-family='Roboto'>\u6f22</text>") > 10);
        draw("<text x='20 30 40' y='80' font-size='20'>a\ud83d\ude00b</text>");
        // Nothing to draw, also from right to left in the text.
        draw("<text y='50'/><text y='50'>  </text><text y='50' xml:space='preserve'>  </text>"
                + "<text x='5' y='50'>abc \u05d0\u05d1\u05d2 def</text>");
        assertRefused(svg("<text y='50'> </text>"), "nothing to draw");
    }

    @Test
    void test_textOnPath() throws Exception {
        String path = "<defs><path id='p' d='M0 0H60' transform='translate(20 50)'/></defs>";
        String text = "<text font-size='20' font-family='Roboto'";
        double[] plain = ink(path + text + ">\n <textPath href='#p'>HIH</textPath>\n</text>");
        Assertions.assertEquals(50, plain[3], 0.6);
        Assertions.assertTrue(plain[0] > 20 && plain[0] < 23, "" + plain[0]);
        double[] middle = ink(path + text + " text-anchor='middle'><textPath xlink:href='#p' startOffset='50%' "
                + "fill='red'>HIH</textPath></text>", 0xff0000);
        Assertions.assertEquals(100, middle[0] + middle[2], 1);
        double[] spaced = ink(path + text + "><textPath href='#p' startOffset='5' letter-spacing='5'>HIH</textPath>"
                + "</text>");
        Assertions.assertEquals(plain[0] + 5, spaced[0], 0.6);
        Assertions.assertEquals(plain[2] + 15, spaced[2], 0.8);
        // Only what is on the path. The letters are turned with it.
        Assertions.assertTrue(ink(path + text + "><textPath href='#p'>HHHHHHHHHHHH</textPath></text>")[2] < 90);
        double[] down = ink("<defs><path id='p' d='M50 10V90'/></defs>" + text
                + "><textPath href='#p'>HHH</textPath></text>");
        Assertions.assertEquals(50, down[0], 0.6);
        Assertions.assertTrue(down[3] - down[1] > 2 * (down[2] - down[0]), down[3] + " " + down[1]);
    }

    /**
     * The fonts of PDFixit are always there. If no other one is, it is reported, but the picture is used.
     */
    @Test
    void test_fonts() throws Exception {
        for (String found : List.of("Roboto", "'roboto light'", "ROBOTO MEDIUM", "Roboto Mono", "JetBrains Mono",
                "Inter", "Inter Light", "inter semibold", "Arimo", "Tinos, x", "x, Cousine",
                "sans-serif", "x,serif", "monospace", "Arial", "Helvetica", "\"Times New Roman\"", "courier", "")) {
            Assertions.assertTrue(SvgTextLayout.font(found, 400, false).found(), found);
            Assertions.assertEquals(java.util.Set.of(),
                    SvgPicture.read(svg("<text y='50' style='font-family:" + found.replace("'", "\"")
                            .replace("\"", "&quot;") + "'>a</text>")).missing, found);
        }
        for (String family : List.of("Roboto", "Roboto Light", "Roboto Medium"))
            for (int weight : new int[]{100, 300, 400, 500, 700, 900})
                for (boolean italic : new boolean[]{false, true}) {
                    String name = SvgTextLayout.font(family, weight, italic).font().getFontName(Locale.ROOT);
                    Assertions.assertTrue(name.startsWith("Roboto"), name);
                    Assertions.assertEquals(italic, name.contains("Italic"), family + weight + ": " + name);
                    Assertions.assertEquals(weight >= 600, name.contains("Bold"), family + weight + ": " + name);
                }
        // As CSS chooses them, if there is no font with the weight.
        Map<String, String> chosen = new LinkedHashMap<>();
        chosen.put("Inter 100", "Inter Light");
        chosen.put("Inter 400", "Inter Regular");
        chosen.put("Inter 500", "Inter Regular");
        chosen.put("Inter 600", "Inter SemiBold");
        chosen.put("Inter 800", "Inter Bold");
        chosen.put("Inter Light 400", "Inter Light");
        chosen.put("Inter Light 700", "Inter Bold");
        chosen.put("Inter SemiBold 400", "Inter SemiBold");
        chosen.put("Roboto 399", "Roboto Light");
        chosen.put("Roboto 500", "Roboto Medium");
        chosen.put("Roboto 600", "Roboto Bold");
        chosen.put("Roboto Mono 300", "Roboto Mono");
        chosen.put("Roboto Mono 600", "Roboto Mono Bold");
        chosen.put("JetBrains Mono 500", "JetBrains Mono Regular");
        chosen.put("JetBrains Mono 700", "JetBrains Mono Bold");
        for (Map.Entry<String, String> c : chosen.entrySet())
            for (boolean italic : new boolean[]{false, true}) {
                int space = c.getKey().lastIndexOf(' ');
                String name = SvgTextLayout.font(c.getKey().substring(0, space),
                        Integer.parseInt(c.getKey().substring(space + 1)), italic).font().getFontName(Locale.ROOT);
                String plain = name.replace("Regular", "").replace("Italic", "").replaceAll("[ -]+", " ").trim();
                Assertions.assertEquals(c.getValue().replace(" Regular", ""), plain, c.getKey() + ": " + name);
                Assertions.assertEquals(italic, name.contains("Italic"), c.getKey() + ": " + name);
            }
        // All of them draw text.
        for (String family : List.of("Inter", "JetBrains Mono", "Roboto Mono"))
            for (String weight : List.of("300", "400", "600", "700"))
                Assertions.assertTrue(width("<text x='5' y='60' font-size='30' font-family='" + family
                        + "' font-weight='" + weight + "'>HH</text>") > 20, family + " " + weight);

        SvgTextLayout.Choice other = SvgTextLayout.font("No Such Font 1, 'No Such Font 2'", 700, true);
        Assertions.assertFalse(other.found());
        Assertions.assertEquals("Arimo Bold Italic", other.font().getFontName(Locale.ROOT));

        Layout l = layout(svg("<text y='50' font-family='&lt;html>No Such Font, x'>a</text>"),
                new Rect(30, 120, 40, 30), null);
        TemplateEngine.Result r = TemplateEngine.render(TestTemplates.letterhead(true), l, new InvoiceContent(),
                Locale.GERMAN, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertFalse(r.hasErrors());
        Assertions.assertEquals(1, r.problems().size());
        Assertions.assertEquals(Problem.Severity.WARNING, r.problems().get(0).severity());
        Assertions.assertTrue(r.problems().get(0).message().startsWith("The font \"<html>No Such Font\""),
                r.problems().toString());
        Assertions.assertEquals(1, r.pictures().size());
    }

    /**
     * A logo with text as it comes from a drawing program, without any changes: only paths, no font is needed in the
     * PDF, and it is valid in every level.
     */
    @Test
    void test_logoWithText() throws Exception {
        byte[] svg = bytes("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 480 480' font-family='Roboto'>"
                + "<circle cx='240' cy='160' r='120' fill='#2563eb'/>"
                + "<text x='240' y='360' text-anchor='middle' font-size='44' font-weight='700' fill='#0f172a'>"
                + "Beispiel GmbH &amp; Co</text><text x='240' y='400' text-anchor='middle' font-size='24' "
                + "letter-spacing='1.5' fill='#475569'>Beratung und mehr</text></svg>");
        Layout l = layout(svg, new Rect(30, 120, 60, 60), null);
        for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
            TemplateEngine.Result r = render(l, level);
            ValidationResult v = PdfaValidator.validate(r.pdf());
            Assertions.assertTrue(v.isConform(), level + ": " + v);
            try (PDDocument doc = Loader.loadPDF(r.pdf());
                 PDDocument empty = Loader.loadPDF(render(new Layout(), level).pdf())) {
                Assertions.assertEquals(images(empty), images(doc));
                Assertions.assertEquals(empty.getDocument().getObjectsByType(COSName.FONT).size(),
                        doc.getDocument().getObjectsByType(COSName.FONT).size());
            }
        }
    }

    private static void assertRefused(byte[] svg, String reason) {
        String what = new String(svg, 0, Math.min(400, svg.length), StandardCharsets.UTF_8);
        IOException e = Assertions.assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> Assertions.assertThrows(IOException.class, () -> SvgPicture.read(svg), what), what);
        Assertions.assertTrue(String.valueOf(e.getMessage()).contains(reason),
                what + ": " + e.getMessage() + " instead of " + reason);
        Assertions.assertTrue(e.getMessage().length() < 1000, e.getMessage());
    }

    /**
     * Everything that would be drawn wrong is refused, with its reason.
     */
    @Test
    void test_unsupported() {
        String rect = "<rect width='50' height='50' ";
        String stops = "<stop/><stop offset='1'/></linearGradient>";
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("<filter id='f'/>" + rect + "filter='url(#f)'/>", "filter");
        refused.put("<style>rect{filter:blur(3px)}</style>" + rect + "/>", "filter");
        refused.put("<mask id='f'/><g style='mask:url(#f)'>" + rect + "/></g>", "mask");
        refused.put("<pattern id='f'/>" + rect + "fill='url(#f)'/>", "pattern");
        refused.put("<path d='M0 0L9 9' marker-end='url(#f)'/>", "marker");
        for (String property : List.of("font:caption", "font:small-caps 12px x", "font-size:0", "font-size:x", "font-weight:x",
                "font-style:x", "font-variant:small-caps", "text-transform:uppercase", "writing-mode:vertical-rl",
                "direction:rtl", "baseline-shift:super", "dominant-baseline:x", "text-anchor:x",
                "letter-spacing:-5em", "word-spacing:x", "text-decoration:overline"))
            refused.put("<g style='" + property + "'><text y='20'>a</text></g>",
                    // The size is not at its place.
                    property.contains("caps 12") ? "font-size: small-caps" : property.replace(":", ": "));
        refused.put("<text rotate='5'>a</text>", "rotate=");
        refused.put("<text><tspan textLength='5'>a</tspan></text>", "textLength=");
        refused.put("<text x='1 2 5%'>a</text>", "x=\"5%\"");
        refused.put("<text><tref href='#a'/></text>", "<tref>");
        refused.put("<path id='p' d='M0 50H90'/><text>a<textPath href='#p'>b</textPath></text>", "<textPath>");
        refused.put("<g id='p'/><text><textPath href='#p'>b</textPath></text>", "<textPath>");
        refused.put("<text><textPath href='x.svg#p'>b</textPath></text>", "another file");
        refused.put("<image width='10' height='10' href='data:image/png;base64,AAAA'/>", "picture");
        refused.put("<defs><script>1</script></defs>" + rect + "/>", "script");
        refused.put(rect + "onclick='1'/>", "script");
        refused.put(rect + "><animate attributeName='x'/></rect>", "animation");
        refused.put("<use href='other.svg#a'/>", "another file");
        refused.put("<use href='#a'/>", "missing element \"a\"");
        refused.put("<use href='#a'/><clipPath id='a'/>", "<use> <clipPath>");
        refused.put(rect + "fill='url(#a)'/>", "missing element");
        refused.put(rect + "fill='url(#a) red'/>", "url(#a) red");
        refused.put(rect + "fill='url(http://localhost/a#b)'/>", "fill: url(http");
        for (String clip : List.of("<g><rect/></g>", "<rect width='9' height='9'/><circle r='5'/>",
                "<rect width='9' height='9' transform='scale(2)'/>", "<use href='#x'/>",
                "<path clip-rule='evenodd' d='M0 0H9V9Z'/>", "<text y='20'>x</text>"))
            refused.put("<clipPath id='c'>" + clip + "</clipPath>" + rect + "clip-path='url(#c)'/>", "clip path with");
        refused.put("<clipPath id='c' clipPathUnits='objectBoundingBox'/>" + rect + "clip-path='url(#c)'/>",
                "clip path with");
        refused.put("<linearGradient id='g' spreadMethod='reflect'>" + stops + rect + "fill='url(#g)'/>", "reflected");
        refused.put("<linearGradient id='g' gradientUnits='userSpaceOnUse'>" + stops + rect + "fill='url(#g)'/>",
                "gradient \"g\"");
        refused.put("<linearGradient id='g'/>" + rect + "fill='url(#g)'/>", "gradient \"g\"");
        refused.put("<linearGradient id='g' href='#h'/><linearGradient id='h' href='#g'/>" + rect + "stroke='url(#g)'/>",
                "gradient \"g\"");
        refused.put("<radialGradient id='g' r='0'><stop/></radialGradient>" + rect + "fill='url(#g)'/>",
                "gradient \"g\"");
        for (String color : List.of("rebeccapurple", "#ff000080", "#ff", "hsl(1,2%,3%)", "rgba(1,2,3,0.5)",
                "rgb(1,2)", "context-fill", "inherit !important", "var(--c)", "background"))
            refused.put(rect + "fill='" + color + "'/>", "fill: " + color);
        refused.put("<g color='nonsense'>" + rect + "fill='currentColor'/></g>", "color: nonsense");
        for (String property : List.of("visibility:hidden", "mix-blend-mode:multiply", "paint-order:stroke",
                "vector-effect:non-scaling-stroke", "stroke-width:1em", "stroke-linejoin:arcs", "opacity:x",
                "stroke-miterlimit:0", "stroke-dasharray:1 -1", "fill-rule:x", "clip-path:circle(5px)"))
            refused.put(rect + "style='" + property + "'/>", property.replace(":", ": "));
        for (String css : List.of("transform:scale(2)", "width:5px", "clip:auto", "background:red", "nonsense",
                "f\\69ll:red"))
            refused.put(rect + "style='" + css + "'/>", "CSS \"" + css.replaceAll(":.*", ""));
        for (String sheet : List.of("g rect{fill:red}", "rect:hover{fill:red}", "@import 'x.css';", "rect{fill:red",
                "rect[x]{fill:red}", "a.b{}", "}", "@media print{rect{fill:red}}", "r\\65ct{fill:red}"))
            refused.put("<style>" + sheet + "</style>" + rect + "/>", "CSS");
        refused.put("<style media='print'>rect{fill:red}</style>" + rect + "/>", "CSS");
        refused.put("<rect width='50%' height='50'/>", "width=\"50%\"");
        refused.put("<rect width='5cm' height='50'/>", "width=\"5cm\"");
        refused.put("<rect width='1e999' height='50'/>", "width=\"1e999\"");
        for (String transform : List.of("rotate(45deg)", "scale()", "x(1)", "scale(2) junk", "matrix(1 2 3)",
                "scale(1e300)", "scale(NaN)"))
            refused.put(rect + "transform='" + transform + "'/>", "transform=");
        refused.put("<path d='M0 0 &lt;g/>'/>", "d=");
        for (String path : List.of("M0 0 L5 5 A", "M0 0 L5", "L5 5", "5 5", "M0 0,L5 5", "M0 0 A5 5 0 2 0 9 9",
                "M0 0 A5 5 0 1 0 9", "M0 0 Z 5", "M", "M0 0 X5 5", "M0 0 L1e9 5", "M0 0 L5 5px", "M0 0 L--5 5",
                "M0 0L5 5#"))
            refused.put("<path d='" + path + "'/>", "d=\"" + path);
        for (String points : List.of("0 0 5", "0 0 L 5 5", "x", "1 2 3 4e"))
            refused.put("<polygon points='" + points + "'/>", "points=\"" + points);
        refused.put("<svg>" + rect + "/></svg>", "<svg>");
        refused.put("<foreignObject/>", "<foreignObject>");
        refused.put("<switch>" + rect + "/></switch>", "<switch>");
        refused.put(rect + "systemLanguage='de'/>", "<switch>");
        refused.put("<symbol id='s' viewBox='0 0 1 1'>" + rect + "/></symbol><use href='#s'/>", "symbol");
        Locale old = com.bw.pdfixit.I18n.getLocale();
        Assertions.assertEquals("en", old.getLanguage());
        refused.forEach((content, reason) -> assertRefused(svg(content), reason));

        for (String other : List.of("", "text", "<html/>", "<svg/>", "<svg xmlns='http://www.w3.org/2000/svg'>",
                "<svg xmlns='http://www.w3.org/1999/xhtml'/>"))
            assertRefused(bytes(other), "not a valid SVG");
        assertRefused(bytes("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 0 5'/>"), "viewBox");
        assertRefused(bytes("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 5 5' width='9' height='5' "
                + "preserveAspectRatio='none'/>"), "preserveAspectRatio");
        // All reasons at once.
        assertRefused(svg("<image/>" + rect + "filter='url(#f)'/>"), "picture, filter");
    }

    /**
     * Nothing is ever loaded: neither from the network nor from a file, whatever refers to it.
     */
    @Test
    void test_nothingIsLoaded() throws Exception {
        Path secret = tmp.resolve("secret.txt");
        Files.writeString(secret, "M0 0H50V50Z");
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            byte[] answer = bytes("M0 0H50V50Z");
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        try {
            String web = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/";
            // The server works.
            new java.net.URL(web).openStream().close();
            Assertions.assertEquals(1, requests.getAndSet(0));

            String rect = "<rect width='50' height='50'/>";
            String head = "<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink'";
            for (String url : List.of(web + "a", secret.toUri().toString())) {
                for (String content : List.of(
                        "<!DOCTYPE svg SYSTEM '" + url + "'>" + head + ">" + rect + "</svg>",
                        "<!DOCTYPE svg PUBLIC '-//W3C//DTD SVG 1.1//EN' '" + url + "'>" + head + ">" + rect + "</svg>",
                        "<!DOCTYPE svg [<!ENTITY % p SYSTEM '" + url + "'>%p;]>" + head + ">" + rect + "</svg>",
                        "<!DOCTYPE svg [<!ENTITY x SYSTEM '" + url + "'>]>" + head + "><desc>&x;</desc>" + rect
                                + "</svg>",
                        "<?xml-stylesheet href='" + url + "' type='text/css'?>" + head + ">" + rect + "</svg>",
                        head + " xsi:schemaLocation='http://www.w3.org/2000/svg " + url
                                + "' xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance'>" + rect + "</svg>",
                        head + "><xi:include xmlns:xi='http://www.w3.org/2001/XInclude' href='" + url + "'/>" + rect
                                + "</svg>",
                        head + " xml:base='" + url + "'><a xlink:href='" + url + "'>" + rect + "</a></svg>",
                        head + "><defs><font-face><font-face-src><font-face-uri xlink:href='" + url
                                + "'/></font-face-src></font-face><image href='" + url + "'/></defs>" + rect
                                + "</svg>"))
                    Assertions.assertEquals(10_000, SvgPicture.read(bytes(content)).width, content);
                for (String content : List.of("<image width='9' height='9' xlink:href='" + url + "'/>",
                        "<use xlink:href='" + url + "#a'/>", "<style>@import url(" + url + ");</style>",
                        "<style>rect{fill:url(" + url + "#a)}</style>" + rect,
                        "<style>rect{cursor:url(" + url + ");filter:url(" + url + "#a)}</style>" + rect,
                        "<rect width='9' height='9' clip-path='url(" + url + "#a)'/>",
                        "<linearGradient id='g' href='" + url + "#a'><stop/></linearGradient>"
                                + "<rect width='9' height='9' fill='url(#g)'/>",
                        "<script href='" + url + "'/>" + rect,
                        "<foreignObject><iframe xmlns='http://www.w3.org/1999/xhtml' src='" + url
                                + "'/></foreignObject>"))
                    assertRefused(svg(content), "not supported");
                // The text of the entity would be drawn.
                assertRefused(bytes("<!DOCTYPE svg [<!ENTITY x SYSTEM '" + url + "'>]>" + head
                        + "><text y='20'>&x;</text></svg>"), "nothing to draw");
                assertRefused(svg("<style>@font-face{font-family:x;src:url(" + url + ")}</style>"
                        + "<text font-family='x'>a</text>"), "CSS");
            }
            Assertions.assertEquals(0, requests.get());
        } finally {
            server.stop(0);
        }
    }

    private static String nested(String open, String inside, String close, int n) {
        return open.repeat(n) + inside + close.repeat(n);
    }

    /**
     * Small files that would need much memory or time are refused soon.
     */
    @Test
    void test_bombs() {
        String rect = "<rect width='50' height='50'/>";
        // Ten copies of ten copies of ...
        StringBuilder uses = new StringBuilder("<defs><g id='a0'>" + rect + "</g>");
        for (int i = 1; i < 12; ++i)
            uses.append("<g id='a").append(i).append("'>").append(("<use href='#a" + (i - 1) + "'/>").repeat(10))
                    .append("</g>");
        assertRefused(svg(uses + "</defs><use href='#a11'/>"), "too complex");
        // The same without anything that is drawn.
        assertRefused(svg(uses.toString().replace(rect, "<title/>".repeat(500)) + "</defs><use href='#a11'/>"),
                "too complex");
        // Elements that use each other or themselves.
        assertRefused(svg("<g id='a'><use href='#b'/></g><g id='b'><use href='#a'/></g>"), "too complex");
        assertRefused(svg("<use id='a' href='#a'/>"), "too complex");
        // Newer versions of Java refuse more than 100 themselves.
        assertRefused(svg(nested("<g>", rect, "</g>", SvgReader.MAX_DEPTH + 5)), "too complex");
        assertRefused(svg(rect.repeat(10_001)), "too complex");
        // Deep, also where nothing is drawn.
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            try {
                SvgPicture.read(svg(rect + "<defs>" + nested("<g>", "", "</g>", 20_000) + "</defs>"));
            } catch (IOException e) {
                // A limit of the parser is fine, too.
                Assertions.assertTrue(e.getMessage().contains("not a valid SVG"), e.getMessage());
            }
        });

        // A long path with many copies.
        String path = "M0 0" + "L5 5".repeat(200_000);
        assertRefused(svg("<path d='" + path + "Z'/>"), "too complex");
        String shorter = "<defs><path id='p' d='M0 0" + "L50 50 0 50".repeat(5_000) + "Z'/></defs>";
        assertRefused(svg(shorter + "<use href='#p'/>".repeat(9_000)), "too complex");
        // Entities that grow.
        StringBuilder entities = new StringBuilder("<!DOCTYPE svg [<!ENTITY a0 'aaaaaaaaaa'>");
        for (int i = 1; i < 10; ++i)
            entities.append("<!ENTITY a").append(i).append(" '").append(("&a" + (i - 1) + ";").repeat(10)).append("'>");
        assertRefused(bytes(entities + "]><svg xmlns='http://www.w3.org/2000/svg'><desc>&a9;</desc></svg>"),
                "not a valid SVG");
        // Dashes that are much shorter than the line.
        assertRefused(svg("<path d='M0 0H100' stroke='red' stroke-dasharray='0.0001'/>"), "too complex");
        // Long values that would need much time for a pattern, and many rules.
        String blanks = " ".repeat(500_000);
        assertRefused(svg("<style>" + "x ".repeat(500_000) + "</style>"), "CSS");
        assertRefused(svg("<rect width='5' height='5' transform='" + blanks + "x'/>"), "transform");
        assertRefused(svg("<rect width='5' height='5' stroke-dasharray='1" + blanks + "x'/>"), "stroke-dasharray");
        assertRefused(svg("<rect width='5' height='5' fill='rgb(" + blanks + "1)'/>"), "fill");
        assertRefused(svg("<rect width='5" + blanks + "x' height='5'/>"), "width");
        assertRefused(svg("<style>" + ".a{fill:red}".repeat(5_000) + "</style>" + rect), "too complex");
        assertRefused(svg(("<rect style='fill:x' width='1" + "0".repeat(400) + "'/>").repeat(1_000)), "width=");
        // Much text, also in copies, and with positions and styles for each character.
        String letters = "<text y='50'>" + "ab ".repeat(100_000) + "</text>";
        assertRefused(svg(letters), "too complex");
        assertRefused(svg("<defs><text id='t' y='50'>" + "ab ".repeat(1_000) + "</text></defs>"
                + "<use href='#t'/>".repeat(5_000)), "too complex");
        assertRefused(svg("<defs><text id='t' y='50'>" + "<tspan> </tspan>".repeat(1_000) + "</text></defs>"
                + "<use href='#t'/>".repeat(5_000)), "too complex");
        assertRefused(svg("<text y='50' x='" + "5 ".repeat(50_000) + "'>" + "a".repeat(50_000) + "</text>"),
                "too complex");
        assertRefused(svg("<text y='50'>" + nested("<tspan>", "a", "</tspan>", SvgReader.MAX_DEPTH + 5) + "</text>"),
                "too complex");
        assertRefused(svg("<path id='p' d='M0 0" + "L9 9 0 0".repeat(2_000) + "'/><text><textPath href='#p'>"
                + "a".repeat(5_000) + "</textPath></text>"), "too complex");
        assertRefused(new byte[SvgReader.MAX_BYTES + 1], "too big");
    }

    /**
     * The numbers of all paths in a form and the forms in it.
     */
    private static List<Float> coordinates(PDFormXObject form) throws Exception {
        List<Float> result = new ArrayList<>();
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            List<PDFormXObject> forms = new ArrayList<>(List.of(form));
            for (int i = 0; i < forms.size(); ++i) {
                byte[] content = forms.get(i).getContentStream().toByteArray();
                List<Float> operands = new ArrayList<>();
                for (Object o : new PDFStreamParser(content).parse())
                    if (o instanceof COSNumber n)
                        operands.add(n.floatValue());
                    else if (o instanceof org.apache.pdfbox.contentstream.operator.Operator op) {
                        if (List.of("m", "l", "c").contains(op.getName()))
                            result.addAll(operands);
                        operands.clear();
                    }
                for (COSName name : forms.get(i).getResources().getXObjectNames())
                    forms.add((PDFormXObject) forms.get(i).getResources().getXObject(name));
            }
        }
        return result;
    }

    /**
     * What is cropped is not in the PDF, also in groups, lines and clip paths. The rest is at its place.
     */
    @Test
    void test_crop() throws Exception {
        String content = FRAME + "<clipPath id='c'><circle cx='50' cy='50' r='40'/></clipPath>"
                + "<g opacity='0.5'><rect x='10' y='10' width='80' height='30' fill='red'/></g>"
                + "<path d='M10 60C40 90 60 30 90 60' fill='none' stroke='blue' stroke-width='5'/>"
                + "<g clip-path='url(#c)'><rect x='60' y='60' width='40' height='40' fill='lime'/></g>"
                + "<circle cx='12' cy='85' r='8'/>";
        SvgPicture picture = SvgPicture.read(svg(content));
        BufferedImage whole = picture.render(1000);
        // The right part without its lowest fifth.
        Crop crop = new Crop(50, 5, 0, 20);
        Assertions.assertEquals(new java.awt.Rectangle(5000, 500, 5000, 7500), picture.area(crop));
        try (PDDocument doc = new PDDocument()) {
            SvgPicture.Embedded all = picture.embed(doc, PDDeviceRGB.INSTANCE, null);
            SvgPicture.Embedded part = picture.embed(doc, PDDeviceRGB.INSTANCE, crop);
            Assertions.assertTrue(part.bytes() > 0 && part.bytes() < all.bytes() * 2);
            List<Float> numbers = coordinates(part.form());
            Assertions.assertTrue(numbers.size() > 30, numbers.toString());
            for (float n : numbers)
                Assertions.assertTrue(n >= -0.1 && n <= 7500.1, "" + n);
            Assertions.assertTrue(coordinates(all.form()).stream().anyMatch(n -> n > 9000));
        }
        // The same as the whole picture, in a layout.
        Layout l = layout(svg(content), new Rect(30, 120, 100, 100), null);
        BufferedImage page = page(l);
        l.fields.get(0).crop = crop;
        l.fields.get(0).rect = new Rect(80, 125, 50, 75);
        BufferedImage cropped = page(l);
        // The edges may be up to one pixel away: the colour is between those around it.
        for (int x = 803; x < 1297; x += 4)
            for (int y = 1253; y < 1997; y += 4)
                for (int shift = 0; shift < 24; shift += 8) {
                    int min = 255, max = 0;
                    for (int i = 0; i < 9; ++i) {
                        int value = page.getRGB(x + i % 3 - 1, y + i / 3 - 1) >> shift & 0xff;
                        min = Math.min(min, value);
                        max = Math.max(max, value);
                    }
                    int value = cropped.getRGB(x, y) >> shift & 0xff;
                    Assertions.assertTrue(value >= min - 40 && value <= max + 40, x + ", " + y + ": " + value + ", "
                            + min + " to " + max);
                }
        Assertions.assertEquals(0xffffff, cropped.getRGB(600, 1500) & 0xffffff);
        Assertions.assertEquals(0xffffff, cropped.getRGB(1000, 2050) & 0xffffff);
        Assertions.assertTrue((whole.getRGB(120, 850) >>> 24) > 200);
        // Nothing of the picture is left: no error.
        l.fields.get(0).crop = new Crop(45, 45, 45, 45);
        page(l);

        // Too much to cut, but only where it has to be.
        String complex = "<path d='M0 0" + "L50 90 100 0 0 70".repeat(3_000) + "Z'/>";
        SvgPicture big = SvgPicture.read(svg(complex));
        try (PDDocument doc = new PDDocument()) {
            big.embed(doc, PDDeviceRGB.INSTANCE, null);
            Assertions.assertThrows(IOException.class, () -> big.embed(doc, PDDeviceRGB.INSTANCE, crop));
        }
        // The most that can be cut is fast enough.
        String most = "<path d='M0 0" + "L50 90 100 0 0 70".repeat(1_600) + "Z'/>";
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            try (PDDocument doc = new PDDocument()) {
                SvgPicture.read(svg(most)).embed(doc, PDDeviceRGB.INSTANCE, crop);
            }
        });
    }

    private static Layout layout(byte[] svg, Rect rect, Double width) throws Exception {
        Layout l = new Layout();
        l.putImage("logo", LayoutImage.of("Logo.SVG", svg));
        Element e = new Element();
        e.type = Element.Type.IMAGE;
        e.image = "logo";
        e.rect = rect;
        e.width = width;
        (rect != null ? l.fields : l.parts).add(e);
        return l;
    }

    private static TemplateEngine.Result render(Layout l, PdfStandardProfile level) throws Exception {
        TemplateEngine.Result r = TemplateEngine.render(TestTemplates.letterhead(true), l, new InvoiceContent(),
                Locale.GERMAN, level, List.of());
        Assertions.assertEquals(List.of(), r.problems());
        return r;
    }

    private static BufferedImage page(Layout l) throws Exception {
        try (PDDocument doc = Loader.loadPDF(render(l, PdfStandardProfile.PDFA_3U).pdf())) {
            return new org.apache.pdfbox.rendering.PDFRenderer(doc).renderImageWithDPI(0, 254);
        }
    }

    private static final String EVERYTHING = "<linearGradient id='g'><stop stop-color='red'/><stop offset='1' "
            + "stop-color='blue' stop-opacity='0.2'/></linearGradient><radialGradient id='r'><stop stop-color='lime'/>"
            + "<stop offset='0.5' stop-color='#123'/><stop offset='1' stop-color='yellow'/></radialGradient>"
            + "<clipPath id='c'><circle cx='50' cy='50' r='40'/></clipPath>"
            + "<rect x='5' y='5' width='40' height='40' fill='url(#g)' opacity='0.7'/>"
            + "<g opacity='0.5' clip-path='url(#c)'><rect x='30' y='30' width='60' height='60' fill='url(#r)'/>"
            + "<path d='M10 90Q50 10 90 90' fill='none' stroke='url(#g)' stroke-width='6' stroke-dasharray='9 3'/></g>"
            + "<rect x='60' y='5' width='30' height='20' fill='black' fill-opacity='0.4' stroke='red'/>";

    /**
     * In a fixed place and in the body, cropped, turned and transparent: valid in every level, without any pixels, and
     * all colours with the profile of sRGB.
     */
    @Test
    void test_invoice() throws Exception {
        byte[] svg = svg(FRAME + EVERYTHING);
        for (boolean fixed : new boolean[]{true, false}) {
            Layout l = layout(svg, fixed ? new Rect(30, 120, 40, 30) : null, fixed ? null : 35.0);
            if (!fixed)
                l.regions.add(new Region(false, new Rect(25, 100, 165, 150)));
            Element e = (fixed ? l.fields : l.parts).get(0);
            for (boolean changed : new boolean[]{false, true}) {
                if (changed) {
                    e.crop = new Crop(10, 20, 5, 5);
                    e.rotation = 30;
                    e.opacity = 50;
                    // It has no resolution.
                    e.dpi = 72;
                }
                l = Layout.fromJson(l.toJson(null), null);
                e = (fixed ? l.fields : l.parts).get(0);
                Assertions.assertArrayEquals(svg, l.images.get("logo").data());
                for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
                    String what = level + ", fixed " + fixed + ", changed " + changed;
                    TemplateEngine.Result r = render(l, level);
                    ValidationResult v = PdfaValidator.validate(r.pdf());
                    Assertions.assertTrue(v.isConform(), what + ": " + v);
                    PictureSize size = r.pictures().get(0);
                    Assertions.assertEquals(changed ? 8500 : 10_000, size.width(), what);
                    Assertions.assertEquals(changed ? 7500 : 10_000, size.height(), what);
                    Assertions.assertTrue(size.embeddedBytes() > 100 && size.embeddedBytes() < 10_000, what + size);
                    try (PDDocument doc = Loader.loadPDF(r.pdf());
                         PDDocument empty = Loader.loadPDF(render(new Layout(), level).pdf())) {
                        Assertions.assertEquals(images(empty), images(doc), what);
                    }
                }
            }
        }
    }

    private static int images(PDDocument doc) {
        int n = 0;
        for (COSObject o : doc.getDocument().getObjectsByType(COSName.XOBJECT))
            if (o.getObject() instanceof COSStream s && COSName.IMAGE.equals(s.getCOSName(COSName.SUBTYPE)))
                ++n;
        return n;
    }

    /**
     * The same place, size, rotation and opacity as another picture.
     */
    @Test
    void test_placedAsOtherPictures() throws Exception {
        // Four colours, 200 x 100.
        String quarters = "<svg xmlns='http://www.w3.org/2000/svg' width='400' height='300'>"
                + "<g transform='translate(50 70)'><rect width='100' height='50' fill='red'/>"
                + "<rect x='100' width='100' height='50' fill='lime'/><rect y='50' width='100' height='50' "
                + "fill='blue'/><rect x='100' y='50' width='100' height='50'/></g></svg>";
        for (double rotation : new double[]{0, 90, 30})
            for (Crop crop : new Crop[]{null, new Crop(25, 10, 0, 30)}) {
                Layout vector = layout(bytes(quarters), new Rect(30, 120, 60, 50), null);
                Layout pixels = new Layout();
                pixels.putImage("logo", LayoutImage.of("a.png",
                        TestTemplates.quarters("png", BufferedImage.TYPE_INT_RGB)));
                pixels.fields.add(vector.fields.get(0));
                Element e = vector.fields.get(0);
                e.rotation = rotation;
                e.crop = crop;
                e.opacity = 60;
                e.align = Element.Align.RIGHT;
                BufferedImage a = page(vector), b = page(pixels);
                int different = 0;
                for (int y = 1152; y < 1750; y += 5)
                    for (int x = 252; x < 950; x += 5)
                        for (int shift = 0; shift < 24; shift += 8)
                            if (Math.abs((a.getRGB(x, y) >> shift & 0xff) - (b.getRGB(x, y) >> shift & 0xff)) > 12)
                                ++different;
                // Only at the edges, 50,400 values are compared.
                Assertions.assertTrue(different < 400, rotation + ", " + crop + ": " + different);
            }
    }

    /**
     * The last row of the preview is not cut off.
     */
    @Test
    void test_previewHasWholePixels() throws Exception {
        // 405 of 480, as a logo with text.
        SvgPicture picture = SvgPicture.read(svg("<path d='M0 0H96V81H0Z'/>"));
        for (int size : new int[]{560, 1199, 1200, 1201}) {
            BufferedImage image = picture.render(size);
            Assertions.assertEquals(size, image.getWidth());
            Assertions.assertEquals(size * 81 / 96.0, image.getHeight(), 0.6);
            Assertions.assertTrue((image.getRGB(size / 2, image.getHeight() - 1) >>> 24) > 200, "" + size);
        }
    }

    @Test
    void test_layoutImage() throws Exception {
        byte[] svg = svg("<circle r='50'/>");
        LayoutImage image = LayoutImage.of("logo.svg", svg);
        Assertions.assertTrue(image.isVector());
        BufferedImage preview = image.preview();
        Assertions.assertEquals(1200, preview.getWidth());
        Assertions.assertEquals(1200, preview.getHeight());
        // The content counts, not the name.
        byte[] png = TestTemplates.signaturePng(), jpeg = TestTemplates.stampJpeg();
        Assertions.assertEquals(LayoutImage.PNG, LayoutImage.of("a.jpg", png).format());
        Assertions.assertEquals(LayoutImage.JPEG, LayoutImage.of("a.svg", jpeg).format());
        Assertions.assertEquals(200, LayoutImage.of("a", png).preview().getWidth());
        for (String name : List.of("logo.png", "logo.gif", "logo"))
            Assertions.assertThrows(IOException.class, () -> LayoutImage.of(name, svg), name);
        Assertions.assertThrows(IOException.class, () -> LayoutImage.of("a.svg", svg("<image/>")));
        Assertions.assertThrows(IOException.class, () -> LayoutImage.of("a.svg", new byte[0]));

        // A layout of somebody else is checked as well: an error, and nothing is drawn.
        Layout l = layout(svg, new Rect(30, 120, 40, 30), null);
        l.images.put("logo", new LayoutImage(LayoutImage.SVG, svg("<image href='http://localhost/x.png'/>")));
        TemplateEngine.Result r = TemplateEngine.render(TestTemplates.letterhead(true), l, new InvoiceContent(),
                Locale.GERMAN, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertTrue(r.hasErrors());
        Assertions.assertTrue(r.problems().get(0).message().contains("picture"), r.problems().toString());
        Assertions.assertEquals(List.of(), r.pictures());
    }

    /**
     * The private field of jSVG: if it has another name one day, pictures are refused instead of showing what is hidden.
     */
    @Test
    void test_privateFieldOfJsvg() throws Exception {
        Assertions.assertEquals(java.awt.Shape.class,
                com.bw.jtools.shape.ShapeGroup.class.getDeclaredField("clipping_").getType());
        Assertions.assertNotNull(com.bw.jtools.svg.SVGConverter.convert(new ByteArrayInputStream(svg(""))));
    }
}
