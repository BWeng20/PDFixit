package com.bw.pdfixit.ui.template;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.template.SvgImport;
import com.bw.pdfixit.template.model.LayoutImage;
import com.bw.pdfixit.ui.AreaCanvas;
import com.bw.pdfixit.ui.RoundSvgButton;
import com.bw.pdfixit.ui.ViewArea;
import com.bw.pdfixit.ui.ZoomSteps;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JToolBar;
import javax.swing.JViewport;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Point;
import java.awt.Window;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;

/**
 * Imports an SVG, see {@link SvgImport}: on the left what jSVG draws, on the right the PDF of paths that goes into the
 * documents, drawn by PDFBox. Both are zoomed and moved together, as the pages in the layout editor. The user decides if
 * the PDF is used; the layout keeps only the PDF.<br>
 * A frame on the left is the area of the PDF, at first what is visible. The user makes it smaller or bigger, also over
 * what lies outside of the area of the SVG (shown pale); two buttons set it around the content or to the area of the
 * SVG. After each change the PDF is made again.
 */
final class SvgImportDialog extends JDialog {

    private final FrameCanvas drawing = new FrameCanvas();
    private final FrameCanvas pdf = new FrameCanvas();
    private final JScrollPane drawingScroll = new JScrollPane(drawing);
    private final JScrollPane pdfScroll = new JScrollPane(pdf);
    private final JTextArea status = new JTextArea(2, 40);
    private final JButton apply = new JButton(I18n.t("common.apply"));
    private final JButton zoomFitButton = new JButton(I18n.t("zoom.fit"));
    private final JButton zoomOutButton = new JButton("−");
    private final JButton zoomInButton = new JButton("+");
    private final JLabel zoomLabel = new JLabel("400 %", SwingConstants.CENTER);
    private final RoundSvgButton contentButton = new RoundSvgButton("/svg/svg-frame-content.svg",
            RoundSvgButton.NAVIGATION_SIZE_IN_FONT_HEIGHTS);
    private final RoundSvgButton areaButton = new RoundSvgButton("/svg/svg-frame-area.svg",
            RoundSvgButton.NAVIGATION_SIZE_IN_FONT_HEIGHTS);
    /**
     * The zoom in percent, 0 if the picture is fitted to the window. 100 % is one pixel of the drawing per pixel of
     * the screen.
     */
    private int zoom;
    /**
     * The size of the drawings in pixels, 0 until jSVG has drawn.
     */
    private int pictureWidth, pictureHeight;
    private SvgImport svg;
    /**
     * The area of the PDF, in pixels of the drawing.
     */
    private Rectangle2D frame;
    /**
     * Counts the conversions that were started: only the PDF of the last one is shown.
     */
    private int conversion;
    private boolean scrollingTogether;
    private LayoutImage result;
    private boolean applied;

    private SvgImportDialog(Window owner, String name) {
        super(owner, I18n.t("svgImport.title", name), ModalityType.APPLICATION_MODAL);
        pdf.setEditable(false);
        drawing.setRotationEnabled(false);
        drawing.setAreaListener(new AreaCanvas.AreaListener() {
            @Override
            public void added(ViewArea area) {
                setFrame(area.rect());
            }

            @Override
            public void changed(int index, ViewArea area) {
                setFrame(area.rect());
            }

            @Override
            public void removed(int index) {
                setFrame(svg.content());
            }

            @Override
            public void selectionChanged() {
                // The handles are always there, also after a click beside the frame.
                if (drawing.getSelected() < 0 && drawing.getAreaCount() > 0)
                    drawing.select(0);
            }
        });
        for (AreaCanvas canvas : new AreaCanvas[]{drawing, pdf}) {
            canvas.addComponentListener(new ComponentAdapter() {
                @Override
                public void componentResized(ComponentEvent e) {
                    // The fitted picture changes with the window: so does the percent that is shown.
                    updateZoom();
                }
            });
        }
        // The wheel scrolls, with Ctrl it zooms around the mouse, like in the layout editor.
        for (JScrollPane scroll : new JScrollPane[]{drawingScroll, pdfScroll}) {
            scroll.setWheelScrollingEnabled(false);
            scroll.addMouseWheelListener(e -> {
                if (e.isControlDown()) {
                    // Touchpads send small parts of a step, too.
                    if (e.getWheelRotation() == 0 || pictureWidth == 0)
                        return;
                    int target = nextZoom(e.getWheelRotation() < 0);
                    if (target != zoom)
                        setZoom(target, SwingUtilities.convertPoint(e.getComponent(), e.getPoint(),
                                scroll.getViewport()));
                } else {
                    JScrollBar bar = e.isShiftDown() ? scroll.getHorizontalScrollBar() : scroll.getVerticalScrollBar();
                    bar.setValue(bar.getValue() + e.getUnitsToScroll() * 24);
                }
            });
        }

        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        zoomFitButton.setToolTipText(I18n.t("zoom.fit.tip"));
        zoomFitButton.addActionListener(e -> setZoom(0, null));
        zoomOutButton.setToolTipText(I18n.t("zoom.out.tip"));
        zoomOutButton.addActionListener(e -> setZoom(nextZoom(false), null));
        zoomInButton.setToolTipText(I18n.t("zoom.in.tip"));
        zoomInButton.addActionListener(e -> setZoom(nextZoom(true), null));
        zoomLabel.setPreferredSize(zoomLabel.getPreferredSize());
        zoomLabel.setMinimumSize(zoomLabel.getPreferredSize());
        zoomLabel.setMaximumSize(zoomLabel.getPreferredSize());
        bar.add(zoomFitButton);
        bar.add(zoomOutButton);
        bar.add(zoomLabel);
        bar.add(zoomInButton);
        bar.addSeparator();
        contentButton.setToolTipText(I18n.t("svgImport.frameContent.tip"));
        contentButton.addActionListener(e -> setFrame(svg.content()));
        areaButton.setToolTipText(I18n.t("svgImport.frameArea.tip"));
        areaButton.addActionListener(e -> setFrame(svg.svgArea()));
        contentButton.setEnabled(false);
        areaButton.setEnabled(false);
        bar.add(contentButton);
        bar.add(areaButton);
        // The hint is long: it wraps below the tools.
        JTextArea hint = new JTextArea(I18n.t("svgImport.hint"));
        hint.setLineWrap(true);
        hint.setWrapStyleWord(true);
        hint.setEditable(false);
        hint.setFocusable(false);
        hint.setOpaque(false);
        hint.setFont(UIManager.getFont("Label.font"));
        hint.setForeground(UIManager.getColor("Label.disabledForeground"));
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.add(bar, BorderLayout.NORTH);
        top.add(hint, BorderLayout.CENTER);
        updateZoom();

        JPanel views = new JPanel(new GridLayout(1, 2, 8, 0));
        views.add(titled(I18n.t("svgImport.drawing"), drawingScroll));
        views.add(titled(I18n.t("svgImport.pdf"), pdfScroll));

        status.setLineWrap(true);
        status.setWrapStyleWord(true);
        status.setEditable(false);
        status.setOpaque(false);
        status.setFont(UIManager.getFont("Label.font"));
        apply.setEnabled(false);
        apply.addActionListener(e -> {
            applied = true;
            dispose();
        });
        JButton cancel = new JButton(I18n.t("common.cancel"));
        cancel.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        buttons.add(apply);
        buttons.add(cancel);
        JPanel bottom = new JPanel(new BorderLayout(8, 0));
        bottom.add(status, BorderLayout.CENTER);
        bottom.add(buttons, BorderLayout.EAST);

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        root.add(top, BorderLayout.NORTH);
        root.add(views, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);
        setContentPane(root);
        getRootPane().setDefaultButton(apply);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(1100, 700);
        setLocationRelativeTo(owner);
    }

    private static JPanel titled(String title, JComponent content) {
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.add(new JLabel(title), BorderLayout.NORTH);
        panel.add(content, BorderLayout.CENTER);
        return panel;
    }

    /**
     * Shows the dialog (modal) and imports the SVG in the background.
     *
     * @param name The name of the file, for the title.
     * @param data The content of the SVG or SVGZ file.
     * @return The PDF for the layout, null if the user cancelled or the SVG can't be imported.
     */
    static LayoutImage show(Window owner, String name, byte[] data) {
        SvgImportDialog dialog = new SvgImportDialog(owner, name);
        dialog.start(data);
        dialog.setVisible(true);
        return dialog.applied ? dialog.result : null;
    }

    /**
     * Reads in a background thread, then converts the content; each step has its time limit in {@link SvgImport}.
     */
    private void start(byte[] data) {
        status.setText(I18n.t("svgImport.reading"));
        Thread thread = new Thread(() -> {
            try {
                SvgImport read = SvgImport.read(data);
                SwingUtilities.invokeLater(() -> showDrawing(read));
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> status.setText(I18n.t("svgImport.failed", ex.getMessage())));
            }
        }, "SVG import dialog");
        thread.setDaemon(true);
        thread.start();
    }

    private void showDrawing(SvgImport read) {
        if (!isDisplayable())
            return;
        svg = read;
        BufferedImage image = read.drawing();
        pictureWidth = image.getWidth();
        pictureHeight = image.getHeight();
        Rectangle2D whole = new Rectangle2D.Double(0, 0, pictureWidth, pictureHeight);
        drawing.setImage(image, 1);
        drawing.setLimit(whole);
        pdf.setLimit(whole);
        contentButton.setEnabled(true);
        areaButton.setEnabled(read.svgArea() != null);
        setFrame(read.content());
        updateZoom();
    }

    /**
     * Sets the frame, as far as it is in the drawing, and makes the PDF of it. Without such a part the frame stays as
     * it was.
     */
    private void setFrame(Rectangle2D area) {
        Rectangle2D inside = area.createIntersection(new Rectangle2D.Double(0, 0, pictureWidth, pictureHeight));
        boolean changed = false;
        if (inside.getWidth() >= 1 && inside.getHeight() >= 1 && !inside.equals(frame)) {
            frame = inside;
            changed = true;
        }
        drawing.setAreas(List.of(new ViewArea(frame)));
        drawing.select(0);
        pdf.setAreas(List.of(new ViewArea(frame)));
        if (changed)
            convert();
    }

    /**
     * Makes the PDF of the frame in a background thread.
     */
    private void convert() {
        int number = ++conversion;
        SvgImport read = svg;
        Rectangle2D area = frame;
        apply.setEnabled(false);
        status.setText(I18n.t("svgImport.converting"));
        Thread thread = new Thread(() -> {
            try {
                SvgImport.Converted converted = read.convert(area);
                SwingUtilities.invokeLater(() -> showPdf(number, converted));
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> {
                    if (number == conversion)
                        status.setText(I18n.t("svgImport.failed", ex.getMessage()));
                });
            }
        }, "SVG import dialog");
        thread.setDaemon(true);
        thread.start();
    }

    private void showPdf(int number, SvgImport.Converted converted) {
        if (!isDisplayable() || number != conversion)
            return;
        result = converted.image();
        pdf.setImage(converted.preview(), 1);
        if (!scrollingTogether) {
            pdf.setDisplayWidth(displayWidth());
            validate();
            // Both views are as big now: they scroll together.
            pdfScroll.getHorizontalScrollBar().setModel(drawingScroll.getHorizontalScrollBar().getModel());
            pdfScroll.getVerticalScrollBar().setModel(drawingScroll.getVerticalScrollBar().getModel());
            scrollingTogether = true;
            apply.requestFocusInWindow();
        }
        status.setText(I18n.t("svgImport.done", (result.data().length + 1023) / 1024));
        apply.setEnabled(true);
    }

    // ---------------------------------------------------------------------------------------------- zoom

    /**
     * The zoom that is shown now in percent: the zoom, or what the fitted picture is.
     */
    private int currentZoom() {
        return zoom > 0 ? zoom : (int) Math.round(drawing.getScale() * 100);
    }

    private int nextZoom(boolean bigger) {
        return ZoomSteps.next(zoom, currentZoom(), ZoomSteps.largest(pictureWidth, pictureHeight), bigger);
    }

    private int displayWidth() {
        return (int) Math.round(pictureWidth * zoom / 100.0);
    }

    /**
     * Zooms both views. The point of the picture that is below the given point stays below it.
     *
     * @param percent The zoom in percent, 0 to fit the picture to the window.
     * @param anchor  A point in the coordinates of the viewport, null for its center.
     */
    private void setZoom(int percent, Point anchor) {
        if (pictureWidth == 0)
            return;
        JViewport viewport = drawingScroll.getViewport();
        Point at = anchor == null ? new Point(viewport.getWidth() / 2, viewport.getHeight() / 2) : anchor;
        Point position = viewport.getViewPosition();
        Point2D onPicture = drawing.toPoints(new Point(position.x + at.x, position.y + at.y));
        zoom = percent;
        // Both first, then the position: the views scroll together.
        drawing.setDisplayWidth(displayWidth());
        pdf.setDisplayWidth(displayWidth());
        validate();
        Point now = drawing.toComponentPoint(onPicture);
        viewport.setViewPosition(new Point(
                Math.max(0, Math.min(now.x - at.x, drawing.getWidth() - viewport.getWidth())),
                Math.max(0, Math.min(now.y - at.y, drawing.getHeight() - viewport.getHeight()))));
        updateZoom();
    }

    private void updateZoom() {
        boolean has = pictureWidth > 0;
        zoomLabel.setText(has ? currentZoom() + " %" : " ");
        zoomLabel.setToolTipText(has && zoom == 0 ? I18n.t("zoom.fitted", currentZoom()) : null);
        zoomFitButton.setEnabled(has && zoom != 0);
        zoomOutButton.setEnabled(has && nextZoom(false) != zoom);
        zoomInButton.setEnabled(has && nextZoom(true) != zoom);
    }
}
