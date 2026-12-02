package com.bw.pdfixit.template;

import com.bw.pdfixit.PdfStandardProfile;
import com.bw.pdfixit.PdfaValidator;
import com.bw.pdfixit.ValidationResult;
import com.bw.pdfixit.template.model.Crop;
import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.LayoutImage;
import com.bw.pdfixit.template.model.Rect;
import com.bw.pdfixit.template.model.Region;
import com.sun.net.httpserver.HttpServer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import java.awt.geom.Rectangle2D;
import java.awt.Color;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

/**
 * The import of SVG pictures: the PDF shows what jSVG draws, nothing becomes pixels, the invoice stays valid, and a
 * file can't do any harm.
 */
class SvgPictureTest {

    @TempDir
    Path tmp;

    /**
     * An invisible frame would not count, so there is a thin light gray one: the pictures are 100 x 100.
     */
    private static final String FRAME = "<path d='M0 0H100V100H0ZM1 1V99H99V1Z' fill='#eeeeee'/>";

    private static final String EVERYTHING = "<linearGradient id='g'><stop stop-color='red'/><stop offset='1' "
            + "stop-color='blue' stop-opacity='0.2'/></linearGradient><radialGradient id='r'><stop stop-color='lime'/>"
            + "<stop offset='0.5' stop-color='#123'/><stop offset='1' stop-color='yellow'/></radialGradient>"
            + "<clipPath id='c'><circle cx='50' cy='50' r='40'/></clipPath>"
            + "<rect x='5' y='5' width='40' height='40' fill='url(#g)' opacity='0.7'/>"
            + "<g opacity='0.5' clip-path='url(#c)'><rect x='30' y='30' width='60' height='60' fill='url(#r)'/>"
            + "<path d='M10 90Q50 10 90 90' fill='none' stroke='url(#g)' stroke-width='6' stroke-dasharray='9 3'/></g>"
            + "<rect x='60' y='5' width='30' height='20' fill='black' fill-opacity='0.4' stroke='red'/>";

    private static byte[] svg(String content) {
        return bytes("<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink' "
                + "viewBox='0 0 100 100'>" + content + "</svg>");
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The PDF of an SVG, as the import makes it.
     */
    private static LayoutImage pdf(byte[] svg) throws IOException {
        SvgImport read = SvgImport.read(svg);
        return read.convert(read.content()).image();
    }

    /**
     * How many values (red, green, blue) of every third pixel differ by more than a little.
     */
    private static int differences(BufferedImage a, BufferedImage b) {
        Assertions.assertEquals(a.getWidth(), b.getWidth());
        Assertions.assertEquals(a.getHeight(), b.getHeight());
        int n = 0;
        for (int y = 0; y < a.getHeight(); y += 3)
            for (int x = 0; x < a.getWidth(); x += 3)
                for (int shift = 0; shift < 24; shift += 8)
                    if (Math.abs((a.getRGB(x, y) >> shift & 0xff) - (b.getRGB(x, y) >> shift & 0xff)) > 24)
                        ++n;
        return n;
    }

    /**
     * The PDF looks as jSVG draws: shapes, lines, gradients, opacity, clip paths, text. Only edges may differ a little.
     */
    @Test
    void test_pdfLikeJsvg() throws Exception {
        List<String> contents = List.of(
                "<path d='M20 20 L60 20 60 60 20 60Z' fill='red'/><circle cx='70' cy='70' r='20' fill='#0a0'/>",
                "<path d='M20 60C20 20 60 20 60 60Z' fill='red'/><path d='M20 90Q40 50 60 90Z' fill='blue'/>",
                "<polyline points='20,20 60,20 60 60' fill='none' stroke='red' stroke-width='4' "
                        + "stroke-linejoin='round'/><line x1='20' y1='80' x2='80' y2='80' stroke='blue' "
                        + "stroke-width='4' stroke-dasharray='10, 5' stroke-linecap='round'/>",
                "<path fill-rule='evenodd' fill='red' d='M20 20H80V80H20ZM40 40H60V60H40Z'/>",
                "<g transform='translate(50 50) rotate(30)'><rect width='30' height='10' fill='red' "
                        + "transform='scale(1 -1) skewX(20)'/></g>",
                "<linearGradient id='g'><stop offset='0' stop-color='red'/><stop offset='1' stop-color='blue'/>"
                        + "</linearGradient><rect x='10' y='10' width='80' height='80' fill='url(#g)'/>",
                "<radialGradient id='g' fx='0.3'><stop offset='0' stop-color='red'/><stop offset='0.5' "
                        + "stop-color='#ff0'/><stop offset='1' stop-color='blue'/></radialGradient>"
                        + "<rect x='10' y='10' width='80' height='80' fill='url(#g)'/>",
                "<linearGradient id='g' x2='0' y2='1'><stop offset='0' stop-color='red'/><stop offset='1' "
                        + "stop-color='red' stop-opacity='0'/></linearGradient>"
                        + "<rect x='10' y='10' width='80' height='80' fill='url(#g)'/>",
                "<g opacity='0.5'><rect x='10' y='10' width='50' height='50' fill='red'/>"
                        + "<rect x='40' y='40' width='50' height='50' fill='blue' fill-opacity='0.5'/></g>",
                "<clipPath id='c'><circle cx='50' cy='50' r='30'/></clipPath><g clip-path='url(#c)'>"
                        + "<rect x='10' y='10' width='80' height='80' fill='red'/></g>",
                "<style>.a{fill:green}</style><rect class='a' x='10' y='10' width='30' height='30'/>"
                        + "<defs><rect id='u' width='20' height='20' fill='blue'/></defs><use href='#u' x='60' y='60'/>",
                "<text x='10' y='50' font-family='sans-serif' font-size='20' fill='navy'>Logo</text>",
                EVERYTHING);
        for (String content : contents) {
            SvgImport svg = SvgImport.read(svg(FRAME + content));
            SvgImport.Converted converted = svg.convert(svg.content());
            BufferedImage drawing = svg.drawing(), pdf = converted.preview();
            Assertions.assertEquals(SvgImport.PREVIEW_SIZE, Math.max(drawing.getWidth(), drawing.getHeight()));
            int different = differences(drawing, pdf);
            // 640,000 pixels are compared, three values each.
            Assertions.assertTrue(different < 6_000, different + ": " + content);
        }
    }

    /**
     * Without margins: the visible drawing counts.
     */
    @Test
    void test_size() throws Exception {
        int[] rects = SvgPicture.size(SvgPicture.read(svg("<rect x='10' y='10' width='70' height='40'/>")).content);
        Assertions.assertEquals(10_000, rects[0]);
        Assertions.assertEquals(5714, rects[1], 2);
        // Curves don't reach their control points.
        int[] curve = SvgPicture.size(SvgPicture.read(svg("<path d='M0 80C0 0 80 0 80 80Z'/>")).content);
        Assertions.assertEquals(7500, curve[1], 5);
        // The line counts, with its corners.
        int[] line = SvgPicture.size(SvgPicture.read(svg("<path d='M10 50H90' stroke='red' stroke-width='8'/>")).content);
        Assertions.assertEquals(1000, line[1], 2);
        for (String empty : List.of("", "<g/>", "<rect width='10' height='10' fill='none'/>"))
            Assertions.assertThrows(IOException.class, () -> SvgPicture.read(svg(empty)), empty);
        Assertions.assertThrows(IOException.class, () -> SvgPicture.read(bytes("no svg")));
        Assertions.assertThrows(IOException.class, () -> SvgPicture.read(new byte[0]));
    }

    /**
     * The area of the PDF: at first what is visible in the SVG. It can be smaller, bigger with a transparent margin, and
     * include what lies outside of the area of the SVG.
     */
    @Test
    void test_area() throws Exception {
        // The letter "g" a little below the area of the SVG.
        SvgImport svg = SvgImport.read(svg("<rect x='10' y='10' width='80' height='60' fill='blue'/>"
                + "<rect x='40' y='80' width='20' height='30' fill='red'/>"));
        Rectangle2D content = svg.content(), area = svg.svgArea();
        BufferedImage drawing = svg.drawing();
        Assertions.assertEquals(SvgImport.PREVIEW_SIZE, Math.max(drawing.getWidth(), drawing.getHeight()));
        // There is room around the area of the SVG and for what lies below it.
        Assertions.assertTrue(area.getMinX() > 0 && area.getMinY() > 0, area.toString());
        Assertions.assertTrue(area.getMaxX() < drawing.getWidth(), area.toString());
        double perUnit = area.getWidth() / 100;
        Assertions.assertTrue(area.getMaxY() + 10 * perUnit < drawing.getHeight(), area.toString());
        // Visible is what is in the area: from 10 to 100.
        Assertions.assertEquals(80 * perUnit, content.getWidth(), 1);
        Assertions.assertEquals(90 * perUnit, content.getHeight(), 1);
        // What lies outside is pale in the drawing.
        int y = (int) (area.getMaxY() + 5 * perUnit), x = (int) (area.getX() + 50 * perUnit);
        Color pale = new Color(drawing.getRGB(x, y));
        Assertions.assertTrue(pale.getRed() > 200 && pale.getGreen() > 120 && pale.getGreen() < 230, pale.toString());

        // At first.
        Assertions.assertArrayEquals(new int[]{8889, 10_000}, size(svg.convert(content).image()));
        // Bigger, also below the area of the SVG: all of the red rectangle is in the PDF.
        Rectangle2D bigger = new Rectangle2D.Double(content.getX() - 10 * perUnit, content.getY(),
                content.getWidth() + 20 * perUnit, content.getHeight() + 20 * perUnit);
        SvgImport.Converted big = svg.convert(bigger);
        Assertions.assertArrayEquals(new int[]{9091, 10_000}, size(big.image()));
        Color red = new Color(big.preview().getRGB(x, y));
        Assertions.assertTrue(red.getRed() > 240 && red.getGreen() < 20 && red.getBlue() < 20, red.toString());
        // Its margin is transparent: the preview is white there.
        Assertions.assertEquals(Color.WHITE, new Color(big.preview().getRGB((int) (bigger.getX() + 2),
                (int) (bigger.getY() + 2))));
        // Smaller: only the blue one.
        Rectangle2D blue = new Rectangle2D.Double(area.getX() + 10 * perUnit, area.getY() + 10 * perUnit,
                80 * perUnit, 60 * perUnit);
        Assertions.assertArrayEquals(new int[]{10_000, 7500}, size(svg.convert(blue).image()));
        // Outside of the drawing nothing is left.
        Assertions.assertThrows(IOException.class, () -> svg.convert(new Rectangle2D.Double(-50, -50, 10, 10)));
    }

    private static int[] size(LayoutImage pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.data())) {
            PDRectangle box = doc.getPage(0).getMediaBox();
            return new int[]{Math.round(box.getWidth()), Math.round(box.getHeight())};
        }
    }

    /**
     * One page of the size of the picture, without pixels and with the colours in sRGB.
     */
    @Test
    void test_pdf() throws Exception {
        LayoutImage image = pdf(svg(FRAME + EVERYTHING));
        Assertions.assertEquals(LayoutImage.PDF, image.format());
        Assertions.assertTrue(image.isVector());
        try (PDDocument doc = Loader.loadPDF(image.data())) {
            Assertions.assertEquals(1, doc.getNumberOfPages());
            PDRectangle box = doc.getPage(0).getMediaBox();
            Assertions.assertEquals(10_000, box.getWidth());
            Assertions.assertEquals(10_000, box.getHeight());
            Assertions.assertEquals(0, images(doc));
            Assertions.assertEquals(1, profiles(doc));
            Assertions.assertFalse(new String(image.data(), StandardCharsets.ISO_8859_1).contains("/DeviceRGB"));
        }
        Assertions.assertTrue(image.data().length < 20_000, "" + image.data().length);
    }

    /**
     * An SVGZ is the same as its SVG.
     */
    @Test
    void test_svgz() throws Exception {
        byte[] plain = svg(FRAME + EVERYTHING);
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(packed)) {
            gzip.write(plain);
        }
        SvgImport a = SvgImport.read(plain), b = SvgImport.read(packed.toByteArray());
        Assertions.assertEquals(0, differences(a.drawing(), b.drawing()));
    }

    /**
     * A small SVGZ that unpacks to much is refused, and reading stops when the thread is interrupted.
     */
    @Test
    void test_limits() throws Exception {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(packed)) {
            gzip.write(bytes("<svg xmlns='http://www.w3.org/2000/svg'><!-- "));
            byte[] spaces = new byte[1024 * 1024];
            java.util.Arrays.fill(spaces, (byte) ' ');
            for (int i = 0; i <= SvgPicture.MAX_BYTES / spaces.length; ++i)
                gzip.write(spaces);
            gzip.write(bytes(" --><rect width='9' height='9'/></svg>"));
        }
        Assertions.assertTrue(packed.size() < 100_000);
        IOException tooLarge = Assertions.assertThrows(IOException.class, () -> SvgImport.read(packed.toByteArray()));
        Assertions.assertTrue(tooLarge.getMessage().contains("16"), tooLarge.getMessage());

        Thread.currentThread().interrupt();
        try {
            Assertions.assertThrows(InterruptedIOException.class, () -> SvgPicture.read(svg(FRAME)));
        } finally {
            Thread.interrupted();
        }
    }

    /**
     * Each step ends after the time limit, also for a big SVG.
     */
    @Test
    void test_timeLimit() {
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < 200_000; ++i)
            content.append("<rect x='").append(i % 100).append("' y='").append(i / 2000).append("' width='1' "
                    + "height='1' fill='#").append(String.format("%06x", i * 97 & 0xffffff)).append("'/>");
        long start = System.nanoTime();
        try {
            SvgImport read = SvgImport.read(svg(content.toString()));
            read.convert(read.content());
        } catch (IOException e) {
            Assertions.assertTrue(e.getMessage().contains(String.valueOf(SvgImport.TIMEOUT_SECONDS)), e.getMessage());
        }
        // Two steps, a little more for starting the threads.
        double seconds = (System.nanoTime() - start) / 1e9;
        Assertions.assertTrue(seconds < 2 * SvgImport.TIMEOUT_SECONDS + 2, "" + seconds);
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
                List<String> contents = List.of(
                        "<!DOCTYPE svg SYSTEM '" + url + "'>" + head + ">" + rect + "</svg>",
                        "<!DOCTYPE svg PUBLIC '-//W3C//DTD SVG 1.1//EN' '" + url + "'>" + head + ">" + rect + "</svg>",
                        "<!DOCTYPE svg [<!ENTITY % p SYSTEM '" + url + "'>%p;]>" + head + ">" + rect + "</svg>",
                        "<!DOCTYPE svg [<!ENTITY x SYSTEM '" + url + "'>]>" + head + "><text y='20'>&x;</text>"
                                + rect + "</svg>",
                        "<?xml-stylesheet href='" + url + "' type='text/css'?>" + head + ">" + rect + "</svg>",
                        head + " xsi:schemaLocation='http://www.w3.org/2000/svg " + url
                                + "' xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance'>" + rect + "</svg>",
                        head + "><xi:include xmlns:xi='http://www.w3.org/2001/XInclude' href='" + url + "'/>" + rect
                                + "</svg>",
                        head + " xml:base='" + url + "'><a xlink:href='" + url + "'>" + rect + "</a></svg>",
                        head + "><image width='9' height='9' xlink:href='" + url + "'/>" + rect + "</svg>",
                        head + "><use xlink:href='" + url + "#a'/>" + rect + "</svg>",
                        head + "><style>@import url(" + url + ");rect{fill:url(" + url + "#a)}</style>" + rect
                                + "</svg>",
                        head + "><style>@font-face{font-family:x;src:url(" + url + ")}</style>"
                                + "<text font-family='x'>a</text>" + rect + "</svg>",
                        head + "><rect width='9' height='9' clip-path='url(" + url + "#a)'/>" + rect + "</svg>",
                        head + "><script href='" + url + "'/>" + rect + "</svg>",
                        head + "><foreignObject><iframe xmlns='http://www.w3.org/1999/xhtml' src='" + url
                                + "'/></foreignObject>" + rect + "</svg>");
                for (String content : contents) {
                    try {
                        SvgImport read = SvgImport.read(bytes(content));
                        read.convert(read.content());
                    } catch (IOException e) {
                        // Refusing it is fine, too.
                    }
                }
            }
            Assertions.assertEquals(0, requests.get());
        } finally {
            server.stop(0);
        }
    }

    private static Layout layout(byte[] svg, Rect rect, Double width) throws Exception {
        Layout l = new Layout();
        l.putImage("logo", pdf(svg));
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

    private static int images(PDDocument doc) {
        int n = 0;
        for (COSObject o : doc.getDocument().getObjectsByType(COSName.XOBJECT))
            if (o.getObject() instanceof COSStream s && COSName.IMAGE.equals(s.getCOSName(COSName.SUBTYPE)))
                ++n;
        return n;
    }

    /**
     * The ICC profiles of RGB in a document: streams with three components and the signature of a profile.
     */
    private static int profiles(PDDocument doc) throws IOException {
        int n = 0;
        for (COSObjectKey key : doc.getDocument().getXrefTable().keySet())
            if (doc.getDocument().getObjectFromPool(key).getObject() instanceof COSStream s
                    && s.getInt(COSName.N) == 3) {
                byte[] head;
                try (java.io.InputStream in = s.createInputStream()) {
                    head = in.readNBytes(40);
                }
                if (head.length == 40 && new String(head, 36, 4, StandardCharsets.ISO_8859_1).equals("acsp"))
                    ++n;
            }
        return n;
    }

    /**
     * In a fixed place and in the body, cropped, turned and transparent: valid in every level, without any pixels, and
     * one profile of sRGB for all colours.
     */
    @Test
    void test_invoice() throws Exception {
        byte[] svg = svg(FRAME + EVERYTHING);
        for (boolean fixed : new boolean[]{true, false}) {
            Layout l = layout(svg, fixed ? new Rect(30, 120, 40, 30) : null, fixed ? null : 35.0);
            byte[] stored = l.images.get("logo").data();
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
                l = Layout.fromJson(l.toJson());
                e = (fixed ? l.fields : l.parts).get(0);
                Assertions.assertEquals(LayoutImage.PDF, l.images.get("logo").format());
                Assertions.assertArrayEquals(stored, l.images.get("logo").data());
                for (PdfStandardProfile level : TemplatePreparer.LEVELS) {
                    String what = level + ", fixed " + fixed + ", changed " + changed;
                    TemplateEngine.Result r = render(l, level);
                    ValidationResult v = PdfaValidator.validate(r.pdf());
                    Assertions.assertTrue(v.isConform(), what + ": " + v);
                    PictureSize size = r.pictures().get(0);
                    Assertions.assertEquals(changed ? 8500 : 10_000, size.width(), what);
                    Assertions.assertEquals(changed ? 7500 : 10_000, size.height(), what);
                    Assertions.assertEquals(stored.length, size.bytes(), what);
                    try (PDDocument doc = Loader.loadPDF(r.pdf());
                         PDDocument empty = Loader.loadPDF(render(new Layout(), level).pdf())) {
                        Assertions.assertEquals(images(empty), images(doc), what);
                        Assertions.assertEquals(profiles(empty) + 1, profiles(doc), what);
                    }
                }
            }
        }
    }

    /**
     * What is cropped is hidden, the rest is at its place.
     */
    @Test
    void test_crop() throws Exception {
        String content = FRAME + "<clipPath id='c'><circle cx='50' cy='50' r='40'/></clipPath>"
                + "<g opacity='0.5'><rect x='10' y='10' width='80' height='30' fill='red'/></g>"
                + "<path d='M10 60C40 90 60 30 90 60' fill='none' stroke='blue' stroke-width='5'/>"
                + "<g clip-path='url(#c)'><rect x='60' y='60' width='40' height='40' fill='lime'/></g>"
                + "<circle cx='12' cy='85' r='8'/>";
        // The right part without its lowest fifth.
        Crop crop = new Crop(50, 5, 0, 20);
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
        // Nothing of the picture is left: no error.
        l.fields.get(0).crop = new Crop(45, 45, 45, 45);
        page(l);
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
                pixels.putImage("logo", LayoutImages.of("a.png",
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

    @Test
    void test_layoutImage() throws Exception {
        LayoutImage image = pdf(svg("<circle r='50'/>"));
        BufferedImage preview = LayoutImages.preview(image);
        Assertions.assertEquals(1200, preview.getWidth());
        Assertions.assertEquals(1200, preview.getHeight());
        // The content counts, not the name.
        byte[] png = TestTemplates.signaturePng(), jpeg = TestTemplates.stampJpeg();
        Assertions.assertEquals(LayoutImage.PNG, LayoutImages.of("a.jpg", png).format());
        Assertions.assertEquals(LayoutImage.JPEG, LayoutImages.of("a.svg", jpeg).format());
        Assertions.assertEquals(200, LayoutImages.preview(LayoutImages.of("a", png)).getWidth());
        // An SVG is imported, not chosen as a picture.
        for (String name : List.of("logo.svg", "logo.png", "logo"))
            Assertions.assertThrows(IOException.class, () -> LayoutImages.of(name, svg("<circle r='50'/>")), name);
        Assertions.assertThrows(IOException.class, () -> LayoutImages.of("a.png", new byte[0]));
    }

    /**
     * A picture of the format "svg" of a development version is left out: its element reports the missing picture.
     */
    @Test
    void test_oldSvgIsLeftOut() throws Exception {
        Layout l = layout(svg("<circle r='50'/>"), new Rect(30, 120, 40, 30), null);
        String json = new String(l.toJson(), StandardCharsets.UTF_8).replace("\"pdf\"", "\"svg\"");
        Layout old = Layout.fromJson(json.getBytes(StandardCharsets.UTF_8));
        Assertions.assertTrue(old.images.isEmpty());
        TemplateEngine.Result r = TemplateEngine.render(TestTemplates.letterhead(true), old, new InvoiceContent(),
                Locale.GERMAN, PdfStandardProfile.PDFA_3U, List.of());
        Assertions.assertTrue(r.hasErrors());
        Assertions.assertEquals(List.of(), r.pictures());
    }
}
