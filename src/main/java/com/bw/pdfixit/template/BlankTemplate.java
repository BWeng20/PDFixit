package com.bw.pdfixit.template;

import com.bw.pdfixit.invoice.InvoiceData;
import com.bw.pdfixit.template.model.Element;
import com.bw.pdfixit.template.model.Label;
import com.bw.pdfixit.template.model.Layout;
import com.bw.pdfixit.template.model.LayoutField;
import com.bw.pdfixit.template.model.PageFormat;
import com.bw.pdfixit.template.model.PageSize;
import com.bw.pdfixit.template.model.Rect;
import com.bw.pdfixit.template.model.Region;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The generated template for an invoice without a letterhead: a template file with one empty page, kept in the
 * settings directory, so the layout can be edited and is used again for the next invoice, as with any other
 * template. The PDF is always A4; the size of the printed pages is the paper of the layout, see {@link #paper}.
 */
public final class BlankTemplate {

    /**
     * The size of text and of the table columns on a small page (A5), compared to the other pages: the columns don't
     * fit otherwise.
     */
    private static final double SMALL = 0.8;

    /**
     * A page is small if its shorter side is below this size in mm.
     */
    private static final double SMALL_WIDTH = 160;

    /**
     * Smaller text can't be read well, in points.
     */
    private static final float MIN_SIZE = 6;

    private BlankTemplate() {
    }

    /**
     * The file of the template. It exists after {@link #create()}.
     */
    public static Path file() {
        return InvoiceData.settingsDirectory().resolve("templates").resolve("blank.pdf");
    }

    /**
     * Checks if a file is the generated template.
     */
    public static boolean isBlank(Path file) {
        return file().equals(file);
    }

    /**
     * The size of the pages that are printed with the layout of the generated template, A4 if it has none.
     */
    public static PageSize paper(Layout layout) {
        return layout.paper == null ? PageSize.A4 : layout.paper;
    }

    /**
     * The size of text and table columns on a page, compared to A4.
     */
    static double textScale(double width, double height) {
        return Math.min(width, height) < SMALL_WIDTH ? SMALL : 1;
    }

    /**
     * Checks if the letterhead of a template is an empty page: the generated template, or a template that was made
     * without letterhead. Its paper can be chosen freely, see {@link #paper}.
     *
     * @param letterhead The pages, see {@link TemplateFile.Template#letterhead()}.
     */
    public static boolean isEmpty(byte[] letterhead) {
        try (PDDocument document = Loader.loadPDF(letterhead)) {
            if (document.getNumberOfPages() != 1)
                return false;
            PDPage page = document.getPage(0);
            return !page.hasContents() && page.getAnnotations().isEmpty();
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * The letterhead of a template without one: an empty A4 page.
     */
    public static byte[] letterhead() throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle((float) Rect.toPoints(PageSize.A4.width()),
                    (float) Rect.toPoints(PageSize.A4.height())));
            page.setResources(new PDResources());
            document.addPage(page);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    /**
     * Creates the generated template, if it doesn't exist. An edited layout is kept.
     */
    public static void create() throws IOException {
        create(file());
    }

    static void create(Path file) throws IOException {
        if (TemplateFile.isTemplate(file))
            return;
        Files.createDirectories(file.toAbsolutePath().getParent());
        TemplateFile.write(file, letterhead(), layout(PageSize.A4), null);
    }

    /**
     * The layout to start with: the one for A4 ({@link #layout()}), fitted to the page. What is below the body keeps
     * its distance to the lower edge, right aligned fields keep theirs to the right edge, and the body takes the rest.
     * On A5 everything is smaller, see {@link #SMALL}.
     */
    public static Layout layout(PageSize page) {
        Layout l = layout();
        l.paper = page;
        l.nextPaper = page;
        double scale = textScale(page.width(), page.height());
        boolean small = scale < 1;
        double left = small ? 15 : 25;
        double right = page.width() - (small ? 15 : 20);
        double rightAligned = page.width() - (small ? 12 : 10);
        double a4Height = PageFormat.A4.height;
        double bodyEnd = l.region(false).rect().bottom();
        l.fontSize *= (float) scale;
        l.tableStyle.columnScale = scale;
        double infoStart = right;
        for (Element e : l.fields) {
            Rect r = e.rect;
            // The return address is one line, it is above the fields at the right and has more room.
            double width = e.singleLine ? r.width() : r.width() * scale;
            double x;
            if (e.align == Element.Align.RIGHT) {
                x = rightAligned - width;
                infoStart = Math.min(infoStart, x);
            } else {
                x = left + (r.x() - 25) * scale;
                width = Math.min(width, right - x);
            }
            double y = r.y() > bodyEnd ? page.height() - (a4Height - r.y()) * scale : r.y() * scale;
            e.rect = new Rect(round(x), round(y), round(width), round(r.height() * scale));
            if (e.size != null)
                e.size = (float) round(Math.max(MIN_SIZE, e.size * scale));
        }
        // The recipient is beside the fields at the right.
        for (Element e : l.fields)
            if (e.field() == LayoutField.BUYER_ADDRESS) {
                Rect r = e.rect;
                e.rect = new Rect(r.x(), r.y(), round(Math.min(r.width(), infoStart - 2 - r.x())), r.height());
            }
        double end = page.height() - (a4Height - bodyEnd) * scale;
        l.regions.replaceAll(region -> {
            double y = region.rect().y() * scale;
            return new Region(region.next(), new Rect(left, round(y), round(right - left), round(end - y)));
        });
        return l;
    }

    private static double round(double mm) {
        return Math.round(mm * 100) / 100.0;
    }

    /**
     * The layout for A4: DIN 5008 (form B) with what is otherwise printed on the letterhead. The name of the
     * seller is at the top, the contact and the tax numbers (§ 14 UStG) are in the footer; the address is the return
     * address of DIN 5008. The following pages are empty, too.
     */
    static Layout layout() {
        Layout l = Layout.din5008(Layout.Form.B);
        l.continuation = Layout.Continuation.BLANK;
        Element name = Element.field("seller.name", false, new Rect(25, 20, 165, 8));
        name.size = 14f;
        name.bold = true;
        name.label = new Label(false);
        l.fields.add(name);
        // Below the body, which ends at 265 mm.
        String[] contact = {"seller.contactName", "seller.phone", "seller.email"};
        for (int i = 0; i < contact.length; ++i)
            l.fields.add(footer(contact[i], 25, 272 + i * 4));
        String[] tax = {"seller.vatId", "seller.taxId"};
        for (int i = 0; i < tax.length; ++i)
            l.fields.add(footer(tax[i], 110, 272 + i * 4));
        return l;
    }

    private static Element footer(String id, double x, double y) {
        Element e = Element.field(id, false, new Rect(x, y, 80, 4));
        e.size = 8f;
        return e;
    }
}
