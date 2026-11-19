package com.bw.pdfixit.template;

import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Guide;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.PageSize;
import com.bw.pdfixit.template.model.Position;
import com.bw.pdfixit.template.model.Rect;
import com.bw.pdfixit.template.model.Region;
import com.bw.pdfixit.template.model.TableStyle;

import java.util.ArrayList;
import java.util.List;

/**
 * Takes the elements of a layout along when its pages get another size, see {@link PaperSetup}. Page 1 and the
 * following pages can change differently.
 */
final class LayoutResizer {

    /**
     * The limits of font sizes in the layout editor, in points.
     */
    private static final double MIN_SIZE = 5, MAX_SIZE = 36;

    /**
     * An element that takes at least this part of the width of the page keeps its distance to both edges.
     */
    private static final double WIDE = 0.6;

    /**
     * An element is at the right if its distance to the right edge is less than this part of the width of the page. The
     * middle of the page doesn't tell: on a wide page, columns that belong to the left side reach beyond it.
     */
    private static final double NEAR = 0.2;

    private LayoutResizer() {
    }

    /**
     * A page as it is printed.
     *
     * @param width      Its width in mm.
     * @param height     Its height in mm.
     * @param letterhead Where the letterhead is on it. Null if the elements can't follow it: there is none, or a part
     *                   of it is outside of the page.
     */
    record Sheet(double width, double height, PageFit.Fit letterhead) {

        /**
         * A page with a letterhead.
         *
         * @param width    The width of the letterhead in mm.
         * @param height   The height of the letterhead in mm.
         * @param paper    See {@link Layout#paper}.
         * @param position See {@link Layout#paperPosition}.
         */
        static Sheet of(double width, double height, PageSize paper, Position position) {
            if (paper == null)
                return new Sheet(width, height, PageFit.of(width, height, null, null));
            return new Sheet(paper.width(), paper.height(), PageFit.isCutOff(width, height, paper, position) ? null
                    : PageFit.of(width, height, paper, position));
        }

        private boolean isSameSize(Sheet other) {
            return LayoutResizer.isSameSize(width, height, other.width, other.height);
        }

        private boolean isChangedBy(Sheet after) {
            return !equals(after) && (!isSameSize(after) || letterhead != null && after.letterhead != null);
        }
    }

    /**
     * Pages that differ less are the same, e.g. A4 in mm and in whole points.
     */
    static boolean isSameSize(double width, double height, double otherWidth, double otherHeight) {
        return Math.abs(width - otherWidth) < 0.5 && Math.abs(height - otherHeight) < 0.5;
    }

    /**
     * Takes all elements, the body regions and the guides along to other pages. If the whole letterhead is on the page
     * before and after, everything keeps its place on it. Otherwise, or if an element would leave the new page, it is
     * fitted from page to page, see {@link #adapt}; on a page of the same size it stays where it is then.<br>
     * The sizes of the body (it continues on the following pages) and the size of the text are those of page 1.
     *
     * @param before     Page 1 before.
     * @param after      Page 1 now.
     * @param nextBefore The following pages before.
     * @param nextAfter  The following pages now.
     * @param nextRegion The body region of the following pages before, see {@link TemplateEngine#nextRegion}. It gets
     *                   one of the layout if it can't be derived from the one of page 1 any more. Null if there is no
     *                   body.
     */
    static void transfer(Layout l, Sheet before, Sheet after, Sheet nextBefore, Sheet nextAfter, Rect nextRegion) {
        if (!before.isChangedBy(after) && !nextBefore.isChangedBy(nextAfter))
            return;
        boolean same = before.equals(nextBefore) && after.equals(nextAfter);
        if (!same && l.region(true) == null && nextRegion != null)
            l.regions.add(new Region(true, nextRegion));
        double bodyEnd = l.region(false) != null ? l.region(false).rect().bottom() : before.height * 0.8;
        double nextEnd = l.region(true) != null ? l.region(true).rect().bottom()
                : nextRegion != null ? nextRegion.bottom() : nextBefore.height * 0.8;
        double factor = transfer(l, false, before, after, bodyEnd);
        double nextFactor = transfer(l, true, nextBefore, nextAfter, nextEnd);
        sizes(l, factor, nextFactor);
    }

    /**
     * @return How much smaller or bigger the elements are now.
     */
    private static double transfer(Layout l, boolean next, Sheet before, Sheet after, double bodyEnd) {
        if (!before.isChangedBy(after))
            return 1;
        if (before.letterhead != null && after.letterhead != null) {
            double factor = after.letterhead.scale() / before.letterhead.scale();
            double dx = after.letterhead.x() - before.letterhead.x() * factor;
            double dy = after.letterhead.y() - before.letterhead.y() * factor;
            if (before.isSameSize(after) || staysInside(l, next, before, after, factor, dx, dy)) {
                follow(l, next, factor, dx, dy);
                return factor;
            }
        }
        return adapt(l, next, before, after, bodyEnd);
    }

    /**
     * Checks if nothing leaves the page that was on it before.
     */
    private static boolean staysInside(Layout l, boolean next, Sheet before, Sheet after, double factor, double dx,
                                       double dy) {
        List<Rect> rects = new ArrayList<>();
        for (Element e : l.fields)
            if (e.next == next) {
                rects.add(e.rect);
                if (e.label != null && e.label.rect != null)
                    rects.add(e.label.rect);
            }
        if (l.region(next) != null)
            rects.add(l.region(next).rect());
        for (Rect r : rects)
            if (r.isInside(before.width, before.height)
                    && !scaled(r, factor, dx, dy).isInside(after.width, after.height))
                return false;
        return true;
    }

    /**
     * Scales and moves everything in the same way, as the letterhead below it.
     */
    private static void follow(Layout l, boolean next, double factor, double dx, double dy) {
        for (Element e : l.fields)
            if (e.next == next) {
                e.rect = scaled(e.rect, factor, dx, dy);
                if (e.label != null && e.label.rect != null)
                    e.label.rect = scaled(e.label.rect, factor, dx, dy);
            }
        l.regions.replaceAll(r -> r.next() != next ? r : new Region(next, scaled(r.rect(), factor, dx, dy)));
        l.guides.replaceAll(g -> g.next() != next ? g : new Guide(next, g.vertical(),
                round(g.position() * factor + (g.vertical() ? dx : dy))));
    }

    private static Rect scaled(Rect r, double factor, double dx, double dy) {
        return new Rect(round(r.x() * factor + dx), round(r.y() * factor + dy), round(r.width() * factor),
                round(r.height() * factor));
    }

    /**
     * Fits everything to another page. There is no letterhead to follow, so the whole page is used: what is at the
     * right or below the body keeps its distance to that edge, what is wide to both sides, and the body takes the rest.
     * Text is only smaller on a small page, see {@link BlankTemplate#textScale}. Elements that would overlap now get
     * narrower.
     *
     * @param bodyEnd The lower edge of the body before.
     * @return How much smaller or bigger the elements are now.
     */
    private static double adapt(Layout l, boolean next, Sheet from, Sheet to, double bodyEnd) {
        if (from.isSameSize(to))
            return 1;
        double factor = BlankTemplate.textScale(to.width, to.height)
                / BlankTemplate.textScale(from.width, from.height);
        List<Rect> before = l.fields.stream().map(e -> e.rect).toList();
        for (Element e : l.fields) {
            if (e.next != next)
                continue;
            Rect rect = adapted(e.rect, e.align == Element.Align.RIGHT, bodyEnd, from, to, factor);
            if (e.singleLine) {
                // The return address: a small font can't get much smaller.
                double width = Math.max(rect.width(), Math.min(e.rect.width(), to.width() - rect.x() - 5));
                rect = new Rect(rect.x(), rect.y(), round(width), rect.height());
            }
            e.rect = rect;
            if (e.label != null && e.label.rect != null)
                e.label.rect = adapted(e.label.rect, false, bodyEnd, from, to, factor);
        }
        l.regions.replaceAll(region -> {
            if (region.next() != next)
                return region;
            Rect r = region.rect();
            Rect wide = adapted(r, false, Double.MAX_VALUE, from, to, factor);
            // Its upper edge stays below the head of the page, also if it was higher than the new page.
            double y = Math.min(r.y() * factor, to.height() - 10);
            double end = Math.min(to.height(), to.height() - (from.height() - r.bottom()) * factor);
            return new Region(next, new Rect(wide.x(), round(y), wide.width(), round(Math.max(10, end - y))));
        });
        separate(l, next, before);
        l.guides.replaceAll(g -> {
            if (g.next() != next)
                return g;
            double size = g.vertical() ? from.width() : from.height();
            double newSize = g.vertical() ? to.width() : to.height();
            boolean far = g.vertical() ? size - g.position() < size * NEAR : g.position() >= bodyEnd;
            return new Guide(next, g.vertical(),
                    round(far ? newSize - (size - g.position()) * factor : g.position() * factor));
        });
        return factor;
    }

    /**
     * Makes elements narrower that overlap another one at their right, if they didn't before. If a text doesn't fit any
     * more, that is reported; texts on top of each other are not.
     *
     * @param before The rectangles of {@link Layout#fields} on the other page.
     */
    private static void separate(Layout l, boolean next, List<Rect> before) {
        for (int i = 0; i < before.size(); ++i)
            for (int k = 0; k < before.size(); ++k) {
                Element left = l.fields.get(i), right = l.fields.get(k);
                if (left.next != next || right.next != next || left.rect.x() >= right.rect.x()
                        || !overlap(left.rect, right.rect) || overlap(before.get(i), before.get(k)))
                    continue;
                Rect r = left.rect;
                left.rect = new Rect(r.x(), r.y(), round(Math.max(5, right.rect.x() - 1 - r.x())), r.height());
            }
    }

    private static boolean overlap(Rect a, Rect b) {
        return Math.min(a.right(), b.right()) - Math.max(a.x(), b.x()) > 0.05
                && Math.min(a.bottom(), b.bottom()) - Math.max(a.y(), b.y()) > 0.05;
    }

    private static Rect adapted(Rect r, boolean right, double bodyEnd, Sheet from, Sheet to, double factor) {
        double width = r.width() * factor;
        double x = r.x() * factor;
        double farX = to.width() - (from.width() - r.right()) * factor;
        if (r.width() >= from.width() * WIDE)
            width = Math.max(10, farX - x);
        else if (right || from.width() - r.right() < from.width() * NEAR)
            x = farX - width;
        width = Math.min(width, to.width());
        x = Math.max(0, Math.min(x, to.width() - width));
        double height = Math.min(r.height() * factor, to.height());
        double y = r.y() >= bodyEnd - 0.5 ? to.height() - (from.height() - r.y()) * factor : r.y() * factor;
        y = Math.max(0, Math.min(y, to.height() - height));
        return new Rect(round(x), round(y), round(width), round(height));
    }

    /**
     * Scales the fonts, the table, the pictures and the distances, within the limits of the layout editor.
     */
    private static void sizes(Layout l, double factor, double nextFactor) {
        float nextSize = fontSize(l.fontSize, nextFactor);
        l.fontSize = fontSize(l.fontSize, factor);
        for (Element e : l.fields) {
            // The size of the layout is the one of page 1.
            if (e.next && e.size == null && nextSize != l.fontSize)
                e.size = nextSize;
            else
                sizes(e, e.next ? nextFactor : factor);
        }
        for (Element e : l.parts) {
            sizes(e, factor);
            if (factor == 1)
                continue;
            if (e.isCode(l.fields()))
                e.width = limit((e.width != null ? e.width : Element.DEFAULT_CODE_WIDTH) * factor,
                        Element.MIN_CODE_WIDTH, Element.MAX_CODE_WIDTH);
            else if (e.type == Element.Type.IMAGE)
                e.width = limit((e.width != null ? e.width : BodyFlow.DEFAULT_IMAGE_WIDTH) * factor, 5, 200);
        }
        if (factor == 1)
            return;
        TableStyle style = l.tableStyle;
        style.columnScale = limit(style.columnScale * factor, TableStyle.MIN_COLUMN_SCALE, TableStyle.MAX_COLUMN_SCALE);
        style.overhang = limit(style.overhang * factor, 0, TableStyle.MAX_OVERHANG);
    }

    private static void sizes(Element e, double factor) {
        if (factor == 1)
            return;
        if (e.size != null)
            e.size = fontSize(e.size, factor);
        if (e.spaceBefore != null)
            e.spaceBefore = limit(e.spaceBefore * factor, 0, Element.MAX_SPACE);
        if (e.label != null)
            e.label.dx = limit(e.label.dx * factor, -50, 150);
    }

    private static float fontSize(float size, double factor) {
        return factor == 1 ? size : (float) limit(size * factor, MIN_SIZE, MAX_SIZE);
    }

    private static double limit(double value, double min, double max) {
        return round(Math.max(min, Math.min(max, value)));
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}
