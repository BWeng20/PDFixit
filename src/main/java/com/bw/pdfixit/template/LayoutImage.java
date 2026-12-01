package com.bw.pdfixit.template;

import com.bw.pdfixit.I18n;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * A picture stored in the layout (e.g. a signature), used by image elements.
 *
 * @param format "png", "jpeg" or "svg".
 * @param data   The content of the image file.
 */
public record LayoutImage(String format, byte[] data) {

    public static final String PNG = "png";
    public static final String JPEG = "jpeg";
    public static final String SVG = "svg";

    /**
     * The longer side of the {@link #preview()} of an SVG in pixels.
     */
    private static final int PREVIEW_SIZE = 1200;

    /**
     * A picture from a file. Its content tells the format, only an SVG is known by its name. An SVG is checked
     * completely.
     *
     * @param name The name of the file.
     * @throws IOException If it is another format or an SVG that can't be used, with a message for the user.
     */
    public static LayoutImage of(String name, byte[] data) throws IOException {
        if (data.length > 3 && (data[0] & 0xff) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G')
            return new LayoutImage(PNG, data);
        if (data.length > 1 && (data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xd8)
            return new LayoutImage(JPEG, data);
        if (!name.toLowerCase(Locale.ROOT).endsWith(".svg"))
            throw new IOException(I18n.t("layout.imageFormat", name));
        SvgPicture.read(data);
        return new LayoutImage(SVG, data);
    }

    /**
     * True for a vector graphic: it has no resolution.
     */
    public boolean isVector() {
        return SVG.equals(format);
    }

    /**
     * The picture in pixels, for the editor.
     */
    public BufferedImage preview() throws IOException {
        BufferedImage image = isVector() ? SvgPicture.read(data).render(PREVIEW_SIZE)
                : ImageIO.read(new ByteArrayInputStream(data));
        if (image == null)
            throw new IOException("not readable");
        return image;
    }
}
