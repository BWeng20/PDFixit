package com.bw.pdfixit.ui.invoice;

import com.bw.pdfixit.Log;
import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.Rect;
import com.bw.pdfixit.template.model.Region;
import com.bw.pdfixit.ui.ZoomView;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;

import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The pages of a PDF one below the other, to put in a scroll pane. For a template the regions of a layout are drawn on
 * the pages. The pages are zoomed and moved like all views of pages, see {@link ZoomView}; fitted, each page is as wide
 * as the view. There is no {@link com.bw.pdfixit.ui.ZoomBar}: the preview keeps its room, Ctrl and the mouse wheel zoom.
 * <br>
 * Rendering is slow: {@link #render} is meant for a background thread, {@link #setPages} for the event thread. If the
 * zoom needs a sharper picture, the pages are rendered again in the background; the ones we have are scaled until then.
 */
public final class PagesView extends ZoomView implements Scrollable {

    /**
     * The resolution the pages are rendered at, at least.
     */
    private static final float DPI = 70;
    /**
     * The pages are not rendered sharper than this for a big zoom: they are scaled. It keeps the memory small.
     */
    private static final float MAX_DPI = 144;
    private static final int MAX_PAGES = 8;
    private static final int BORDER = 6;
    private static final int GAP = 8;
    private static final Color FIELD = new Color(0x4A7FC1);

    /**
     * The rendered pages.
     *
     * @param images The images of the first pages.
     * @param pages  The number of pages of the document.
     * @param pdf    The document, to render it again for a bigger zoom.
     * @param dpi    The resolution of the images.
     */
    public record Rendered(List<BufferedImage> images, int pages, byte[] pdf, float dpi) {
    }

    private Rendered rendered;
    /**
     * The regions drawn on each page, in mm; parallel to the images.
     */
    private List<List<Rect>> regions = List.of();
    /**
     * A text instead of pages, null if there are pages.
     */
    private String message;
    /**
     * Counts the pages that were set and the renderings that were started: only the last result is shown.
     */
    private int generation;
    /**
     * The resolution of the rendering that runs now, 0 if none runs.
     */
    private float renderingDpi;
    /**
     * The resolution the pages should be rendered at for what is shown now, see {@link #renderDpi()}.
     */
    private volatile float neededDpi = DPI;

    public PagesView() {
        super();
        setOpaque(true);
        // The zoom or the size of the view changed: maybe the pages need a sharper picture.
        addPropertyChangeListener("shownZoom", e -> sharpen());
    }

    /**
     * Renders the first pages of a PDF at the lowest resolution.
     */
    public static Rendered render(byte[] pdf) throws IOException {
        return render(pdf, DPI);
    }

    /**
     * Renders the first pages of a PDF.
     *
     * @param dpi The resolution, see {@link #renderDpi()}.
     */
    public static Rendered render(byte[] pdf, float dpi) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFRenderer renderer = new PDFRenderer(doc);
            List<BufferedImage> images = new ArrayList<>();
            for (int i = 0; i < Math.min(doc.getNumberOfPages(), MAX_PAGES); ++i)
                images.add(renderer.renderImageWithDPI(i, dpi));
            return new Rendered(images, doc.getNumberOfPages(), pdf, dpi);
        }
    }

    /**
     * @return The resolution that is sharp enough for the zoom that is shown now. It may be read in another thread,
     * before the pages are rendered there.
     */
    public float renderDpi() {
        return neededDpi;
    }

    /**
     * Shows pages.
     *
     * @param layout The layout whose regions are drawn: the first page gets the regions of the first page, the second
     *               page those of the following pages. Null for none.
     */
    public void setPages(Rendered rendered, Layout layout) {
        ++generation;
        renderingDpi = 0;
        this.rendered = rendered;
        this.message = null;
        List<List<Rect>> list = new ArrayList<>();
        for (int i = 0; i < rendered.images().size(); ++i)
            list.add(layout == null ? List.of() : regions(layout, i));
        this.regions = list;
        changed();
    }

    /**
     * A text instead of pages.
     */
    public void setMessage(String text) {
        ++generation;
        renderingDpi = 0;
        this.rendered = null;
        this.regions = List.of();
        this.message = text;
        changed();
    }

    private void changed() {
        revalidate();
        repaint();
        fireShownZoom();
    }

    private static List<Rect> regions(Layout layout, int pageIndex) {
        List<Rect> list = new ArrayList<>();
        boolean next = pageIndex > 0;
        for (Element e : layout.fields)
            if (e.isFixed() && e.next == next)
                list.add(e.rect);
        for (Region r : layout.regions)
            if (r.next() == next)
                list.add(r.rect());
        return list;
    }

    // ---------------------------------------------------------------------------------------------- sharper pages

    /**
     * Renders the pages again in the background if the zoom needs a sharper picture than they have.
     */
    private void sharpen() {
        int shown = getShownZoom();
        // Without pages (e.g. while the next ones are made) the last resolution stays for them.
        if (shown <= 0 || rendered == null)
            return;
        neededDpi = Math.max(DPI, Math.min(MAX_DPI, (float) Math.ceil(shown * 0.72)));
        float dpi = neededDpi;
        // Small differences are not worth it, and a rendering that is sharp enough may run already.
        if (dpi <= rendered.dpi() + 2 || dpi <= renderingDpi)
            return;
        final int gen = ++generation;
        final byte[] pdf = rendered.pdf();
        renderingDpi = dpi;
        new SwingWorker<Rendered, Void>() {
            @Override
            protected Rendered doInBackground() throws Exception {
                return render(pdf, dpi);
            }

            @Override
            protected void done() {
                if (gen != generation)
                    return;
                renderingDpi = 0;
                try {
                    rendered = get();
                    repaint();
                } catch (Exception e) {
                    // The pages we have stay, they are only less sharp.
                    Log.exception(e);
                }
            }
        }.execute();
    }

    // ---------------------------------------------------------------------------------------------- layout

    /**
     * The size of a page in points.
     */
    private double pointsWide(BufferedImage image) {
        return image.getWidth() * 72.0 / rendered.dpi();
    }

    private double pointsHigh(BufferedImage image) {
        return image.getHeight() * 72.0 / rendered.dpi();
    }

    /**
     * The width of a fitted page: the width of the viewport, with room for the vertical scroll bar even if it is
     * hidden. Otherwise a page a bit taller than the viewport would switch the scroll bar on and off with each layout.
     */
    private int fitWidth() {
        JViewport viewport = viewport();
        int width = viewport == null ? getWidth() : viewport.getWidth();
        if (viewport != null && viewport.getParent() instanceof JScrollPane scrollPane) {
            JScrollBar bar = scrollPane.getVerticalScrollBar();
            if (bar != null && !bar.isVisible())
                width -= bar.getPreferredSize().width;
        }
        return Math.max(1, width - 2 * BORDER);
    }

    /**
     * Where the pages are shown, one below the other; a page narrower than the view is in its middle.
     */
    private List<Rectangle> pageBounds() {
        List<Rectangle> list = new ArrayList<>();
        if (rendered == null)
            return list;
        int fit = fitWidth();
        int y = BORDER;
        for (BufferedImage image : rendered.images()) {
            int w = getZoom() > 0 ? (int) Math.round(pointsWide(image) * getZoom() / 100.0) : fit;
            int h = (int) Math.round(w * pointsHigh(image) / pointsWide(image));
            list.add(new Rectangle(Math.max(BORDER, (getWidth() - w) / 2), y, w, h));
            y += h + GAP;
        }
        return list;
    }

    @Override
    public Dimension getPreferredSize() {
        if (message != null) {
            FontMetrics fm = getFontMetrics(UIManager.getFont("Label.font"));
            return new Dimension(fm.stringWidth(message) + 2 * BORDER, fm.getHeight() + 2 * BORDER);
        }
        List<Rectangle> pages = pageBounds();
        if (pages.isEmpty())
            return new Dimension(2 * BORDER, 2 * BORDER);
        int widest = 0;
        for (Rectangle r : pages)
            widest = Math.max(widest, r.width);
        Rectangle last = pages.get(pages.size() - 1);
        return new Dimension(widest + 2 * BORDER, last.y + last.height + BORDER);
    }

    // ---------------------------------------------------------------------------------------------- zoom

    @Override
    protected boolean hasContent() {
        return rendered != null && !rendered.images().isEmpty();
    }

    @Override
    protected int fittedZoom() {
        return (int) Math.round(fitWidth() / pointsWide(rendered.images().get(0)) * 100);
    }

    /**
     * The page below the point (or the last above it), and where on it as a share of its size: x is the share of the
     * width, y the index of the page plus the share of its height.
     */
    @Override
    protected Point2D contentAt(Point p) {
        List<Rectangle> pages = pageBounds();
        int index = 0;
        for (int i = 0; i < pages.size(); ++i) {
            index = i;
            if (pages.get(i).y + pages.get(i).height > p.y)
                break;
        }
        Rectangle r = pages.get(index);
        return new Point2D.Double((p.x - r.x) / (double) r.width, index + (p.y - r.y) / (double) r.height);
    }

    @Override
    protected Point pointOf(Point2D content) {
        List<Rectangle> pages = pageBounds();
        int index = Math.max(0, Math.min(pages.size() - 1, (int) Math.floor(content.getY())));
        Rectangle r = pages.get(index);
        return new Point((int) Math.round(r.x + content.getX() * r.width),
                (int) Math.round(r.y + (content.getY() - index) * r.height));
    }

    // ---------------------------------------------------------------------------------------------- scrolling

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
        return 16;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
        return Math.max(16, (orientation == SwingConstants.VERTICAL ? visibleRect.height : visibleRect.width) - 16);
    }

    /**
     * Fitted, the pages are as wide as the view. Zoomed, the view scrolls if they are wider.
     */
    @Override
    public boolean getScrollableTracksViewportWidth() {
        return getZoom() <= 0 || (viewport() != null && viewport().getWidth() >= getPreferredSize().width);
    }

    /**
     * Pages lower than the view: the component fills it, so its background is everywhere.
     */
    @Override
    public boolean getScrollableTracksViewportHeight() {
        return viewport() != null && viewport().getHeight() >= getPreferredSize().height;
    }

    // ---------------------------------------------------------------------------------------------- painting

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setColor(UIManager.getColor("Panel.background"));
            g2.fillRect(0, 0, getWidth(), getHeight());
            if (message != null) {
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setFont(UIManager.getFont("Label.font"));
                g2.setColor(UIManager.getColor("Label.foreground"));
                g2.drawString(message, BORDER, BORDER + g2.getFontMetrics().getAscent());
                return;
            }
            if (rendered == null)
                return;
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            List<Rectangle> pages = pageBounds();
            for (int i = 0; i < pages.size(); ++i) {
                Rectangle r = pages.get(i);
                BufferedImage image = rendered.images().get(i);
                g2.drawImage(image, r.x, r.y, r.width, r.height, null);
                paintRegions(g2, r, i < regions.size() ? regions.get(i) : List.of(), r.width / pointsWide(image));
                g2.setColor(Color.GRAY);
                g2.drawRect(r.x - 1, r.y - 1, r.width + 1, r.height + 1);
            }
        } finally {
            g2.dispose();
        }
    }

    /**
     * The regions on a page; they are in mm.
     *
     * @param pixelsPerPoint The scale of the page on the screen.
     */
    private static void paintRegions(Graphics2D g2, Rectangle page, List<Rect> regions, double pixelsPerPoint) {
        double scale = pixelsPerPoint * 72 / 25.4;
        for (Rect r : regions) {
            int x = page.x + (int) Math.round(r.x() * scale);
            int y = page.y + (int) Math.round(r.y() * scale);
            int w = (int) Math.round(r.width() * scale);
            int h = (int) Math.round(r.height() * scale);
            g2.setComposite(AlphaComposite.SrcOver.derive(0.15f));
            g2.setColor(FIELD);
            g2.fillRect(x, y, w, h);
            g2.setComposite(AlphaComposite.SrcOver);
            g2.drawRect(x, y, w, h);
        }
    }
}
