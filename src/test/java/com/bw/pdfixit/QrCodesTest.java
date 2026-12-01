package com.bw.pdfixit;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Map;
import java.util.Random;

class QrCodesTest {

    private static final double MM = 72 / 25.4;

    /**
     * Draws a code as filled squares, without its quiet zone.
     *
     * @param x     The left edge in mm.
     * @param y     The lower edge in mm.
     * @param side  The side in mm.
     * @param angle Counterclockwise in degrees, around the lower left corner.
     */
    private static void draw(PDPageContentStream cs, String text, double x, double y, double side, double angle)
            throws Exception {
        boolean[][] modules = QrCodes.create(text);
        cs.saveGraphicsState();
        cs.transform(Matrix.getRotateInstance(Math.toRadians(angle), (float) (x * MM), (float) (y * MM)));
        float m = (float) (side * MM / modules.length);
        for (int row = 0; row < modules.length; ++row)
            for (int col = 0; col < modules.length; ++col)
                if (modules[row][col])
                    cs.addRect(col * m, (modules.length - 1 - row) * m, m, m);
        cs.fill();
        cs.restoreGraphicsState();
    }

    private static List<String> texts(List<QrCodes.Found> found) {
        return found.stream().map(QrCodes.Found::text).sorted().toList();
    }

    @Test
    void test_severalCodesOfAPage() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                draw(cs, "https://example.com/small", 20, 260, 12, 0);
                draw(cs, "BIG", 20, 130, 90, 0);
                draw(cs, "turned", 160, 150, 30, 33);
                // As picture.
                boolean[][] modules = QrCodes.create("Picture äöü €");
                BufferedImage img = new BufferedImage(modules.length, modules.length, BufferedImage.TYPE_BYTE_GRAY);
                for (int y = 0; y < modules.length; ++y)
                    for (int x = 0; x < modules.length; ++x)
                        img.setRGB(x, y, modules[y][x] ? 0 : 0xffffff);
                BufferedImage big = new BufferedImage(img.getWidth() * 8, img.getWidth() * 8, BufferedImage.TYPE_BYTE_GRAY);
                Graphics2D g = big.createGraphics();
                g.drawImage(img, 0, 0, big.getWidth(), big.getHeight(), null);
                g.dispose();
                cs.drawImage(LosslessFactory.createFromImage(doc, big), (float) (30 * MM), (float) (40 * MM),
                        (float) (25 * MM), (float) (25 * MM));
            }
            List<QrCodes.Found> found = QrCodes.find(doc, 0);
            Assertions.assertEquals(List.of("BIG", "Picture äöü €", "https://example.com/small",
                    "turned"), texts(found));
            // From top to bottom, at the right place: in points from the upper left corner.
            Assertions.assertEquals("https://example.com/small", found.get(0).text());
            Rectangle2D area = found.get(0).area();
            Assertions.assertEquals(20 * MM, area.getX(), MM);
            Assertions.assertEquals((297 - 260 - 12) * MM, area.getY(), MM);
            Assertions.assertEquals(12 * MM, area.getWidth(), MM);
            Assertions.assertEquals(12 * MM, area.getHeight(), MM);

            // A rotated page: in points of the displayed page.
            page.setRotation(90);
            for (QrCodes.Found f : QrCodes.find(doc, 0))
                if (f.text().equals("https://example.com/small")) {
                    Assertions.assertEquals(260 * MM, f.area().getX(), MM);
                    Assertions.assertEquals(20 * MM, f.area().getY(), MM);
                }
        }
    }

    @Test
    void test_pageWithoutCode() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage(PDRectangle.A4));
            // Tiny pages, too.
            doc.addPage(new PDPage(new PDRectangle(1, 1)));
            Assertions.assertEquals(List.of(), QrCodes.find(doc, 0));
            Assertions.assertEquals(List.of(), QrCodes.find(doc, 1));
        }
    }

    /**
     * A big page gets a lower resolution.
     */
    @Test
    void test_bigPage() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A0);
            doc.addPage(page);
            doc.addPage(new PDPage(PDRectangle.A4));
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                draw(cs, "poster", 400, 600, 60, 0);
            }
            double dpi = QrCodes.dpi(doc, 0);
            BufferedImage image = QrCodes.render(doc, 0, dpi);
            Assertions.assertTrue((long) image.getWidth() * image.getHeight() < 36_000_000, image.toString());
            Assertions.assertEquals(List.of("poster"), texts(QrCodes.read(image, dpi)));
            Assertions.assertEquals(300, QrCodes.dpi(doc, 1));
        }
    }

    /**
     * A code as an image of 8 pixels per module, on paper.
     */
    private static BufferedImage image(BitMatrix matrix, Color dark, Color light) {
        BufferedImage img = new BufferedImage(900, 700, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(light);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setColor(dark);
        for (int y = 0; y < matrix.getHeight(); ++y)
            for (int x = 0; x < matrix.getWidth(); ++x)
                if (matrix.get(x, y))
                    g.fillRect(100 + x * 8, 80 + y * 8, 8, 8);
        g.dispose();
        return img;
    }

    private static BitMatrix matrix(String text, Map<EncodeHintType, ?> hints) throws Exception {
        return new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints);
    }

    /**
     * Light on dark, and a bad scan.
     */
    @Test
    void test_invertedAndNoisy() throws Exception {
        BitMatrix matrix = matrix("inverted", Map.of());
        Assertions.assertEquals(List.of("inverted"),
                texts(QrCodes.read(image(matrix, Color.WHITE, new Color(30, 30, 60)), 300)));

        BufferedImage img = image(matrix("noisy", Map.of()), new Color(70, 70, 70), new Color(215, 210, 200));
        Random random = new Random(7);
        for (int y = 0; y < img.getHeight(); ++y)
            for (int x = 0; x < img.getWidth(); ++x) {
                int v = Math.max(0, Math.min(255, new Color(img.getRGB(x, y)).getRed()
                        + (int) (random.nextGaussian() * 25)));
                img.setRGB(x, y, new Color(v, v, v).getRGB());
            }
        Assertions.assertEquals(List.of("noisy"), texts(QrCodes.read(img, 300)));
    }

    /**
     * A payment code is read in the character set it names, without a marker for it in the QR code. A reader that
     * guesses takes these for ISO 8859-1 or something else.
     */
    @Test
    void test_characterSetOfPaymentCodes() throws Exception {
        Map<Integer, String> names = Map.of(1, "Müller €", 2, "François", 3, "Łukasz Żółć",
                5, "Иван", 6, "Γιώργος", 8, "François €");
        Map<Integer, String> charsets = Map.of(1, "UTF-8", 2, "ISO-8859-1", 3, "ISO-8859-2", 5, "ISO-8859-5",
                6, "ISO-8859-7", 8, "ISO-8859-15");
        for (int number : names.keySet()) {
            String payload = "BCD\n002\n" + number + "\nSCT\n\n" + names.get(number) + "\nDE71110220330123456789\nEUR1";
            // One char for each byte: the bytes of the character set are stored.
            String bytes = new String(payload.getBytes(Charset.forName(charsets.get(number))), "ISO-8859-1");
            BufferedImage img = image(matrix(bytes, Map.of()), Color.BLACK, Color.WHITE);
            Assertions.assertEquals(List.of(payload), texts(QrCodes.read(img, 300)), charsets.get(number));
        }
    }

    @Test
    void test_createLimits() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> QrCodes.create("x".repeat(3000)));
        Assertions.assertEquals(21, QrCodes.create("A").length);
    }
}
