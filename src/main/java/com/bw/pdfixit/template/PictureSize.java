package com.bw.pdfixit.template;

/**
 * How much a picture of the layout takes in an invoice, see {@link Element#dpi}. An SVG has units instead of pixels,
 * they only tell its aspect ratio.
 *
 * @param name           The name in {@link Layout#images}.
 * @param crop           What is cut off, null for nothing. The sizes are those of the rest.
 * @param width          The original width in pixels.
 * @param height         The original height in pixels.
 * @param bytes          What it takes in its original resolution.
 * @param embeddedWidth  The width in the invoice in pixels.
 * @param embeddedHeight The height in the invoice in pixels.
 * @param embeddedBytes  What it takes in the invoice.
 */
public record PictureSize(String name, Crop crop, int width, int height, long bytes, int embeddedWidth,
                          int embeddedHeight, long embeddedBytes) {
}
