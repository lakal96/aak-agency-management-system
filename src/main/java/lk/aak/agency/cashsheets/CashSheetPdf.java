package lk.aak.agency.cashsheets;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPCellEvent;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import lk.aak.agency.service.PdfService.Fonts;
import lk.aak.agency.service.PdfService.Style;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * The daily LANDSCAPE cash sheets: for each lorry the bills pages (bill no, shop and value are printed; the delivery
 * ticks and the cash, cheque and credit boxes are left for the pen) and an evening handover page (cash count and money
 * check), then one summary page for all lorries. Printed text is only what the system read; nothing here is typed in.
 */
final class CashSheetPdf {

    record Bill(String no, String shop, BigDecimal value) { }

    /** read = the bills were read from Connect Plus; when false the sheet has empty rows to write in by hand. */
    record LorryPages(String code, String name, LocalDate billDate, boolean read, List<Bill> bills) { }

    static final int ROWS = 11;
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final Color LINE = new Color(0x66, 0x66, 0x66);
    private static final Color HEAD = new Color(0xE9, 0xE9, 0xE9);
    private static final Color SOFT = new Color(0xF2, 0xF2, 0xF2);
    private static final Style ORG = new Style(8.5f, false, new Color(0x44, 0x44, 0x44));
    private static final Style TITLE = new Style(18, true, Color.BLACK);
    private static final Style SMALL = new Style(8, false, new Color(0x55, 0x55, 0x55));
    private static final Style LABEL = new Style(7, false, new Color(0x55, 0x55, 0x55));
    private static final Style BIG = new Style(13, true, Color.BLACK);
    private static final Style TH = new Style(8, true, Color.BLACK);
    private static final Style TD = new Style(10.5f, false, Color.BLACK);
    private static final Style TDB = new Style(11, true, Color.BLACK);
    private static final Style SEC = new Style(11, true, Color.BLACK);

    private static final PdfPCellEvent TICK_BOX = (cell, pos, canvases) -> {
        PdfContentByte cb = canvases[PdfPTable.LINECANVAS];
        float s = 13, x = pos.getLeft() + (pos.getWidth() - s) / 2, y = pos.getBottom() + (pos.getHeight() - s) / 2;
        cb.setLineWidth(0.9f);
        cb.setColorStroke(new Color(0x33, 0x33, 0x33));
        cb.roundRectangle(x, y, s, s, 2);
        cb.stroke();
    };

    private final Fonts f = new Fonts();

    static byte[] render(LocalDate delivery, LocalDate billDate, List<LorryPages> lorries) {
        return new CashSheetPdf().build(delivery, billDate, lorries);
    }

    private byte[] build(LocalDate delivery, LocalDate billDate, List<LorryPages> lorries) {
        Document doc = new Document(PageSize.A4.rotate(), 30, 30, 26, 22);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfWriter.getInstance(doc, out);
            doc.addTitle("AAK cash sheets " + delivery);
            doc.addAuthor("A.A.K. Agencies");
            doc.open();
            boolean first = true;
            for (LorryPages l : lorries) {
                int pages = Math.max(1, (l.bills().size() + ROWS - 1) / ROWS);
                for (int p = 0; p < pages; p++) {
                    if (!first) doc.newPage();
                    first = false;
                    billsPage(doc, delivery, billDate, l, p, pages);
                }
                doc.newPage();
                handoverPage(doc, delivery, billDate, l);
            }
            if (!first) doc.newPage();
            summaryPage(doc, delivery, billDate, lorries);
            doc.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("Could not build the cash sheets.", e);
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ pages

    private void billsPage(Document doc, LocalDate delivery, LocalDate billDate, LorryPages l, int page, int pages) throws DocumentException {
        header(doc, "Lorry Cash Sheet · Bills", l.name() + " · " + DMY.format(delivery), "Page " + (page + 1) + " of " + pages + " (bills)");
        meta(doc, delivery, billDate, l);
        PdfPTable t = new PdfPTable(new float[]{8, 20, 55, 30, 12, 12, 12, 28, 28, 24, 28, 12});
        t.setWidthPercentage(100);
        for (String h : new String[]{"#", "Bill no.", "Shop", "Bill value", "Done", "ND", "RF", "Cash", "Cheque amount", "Cheque no.", "Credit", "Copy"})
            t.addCell(cell(h, TH, Element.ALIGN_CENTER, HEAD, 22));
        List<Bill> bills = l.bills();
        int from = page * ROWS;
        BigDecimal pageSum = BigDecimal.ZERO;
        for (int i = 0; i < ROWS; i++) {
            Bill b = from + i < bills.size() ? bills.get(from + i) : null;
            t.addCell(cell(b != null ? String.valueOf(from + i + 1) : (bills.isEmpty() ? String.valueOf(i + 1) : ""), SMALL, Element.ALIGN_CENTER, null, 30));
            t.addCell(cell(b != null ? b.no() : "", TDB, Element.ALIGN_CENTER, null, 30));
            t.addCell(cell(b != null ? clip(b.shop(), 44) : "", TD, Element.ALIGN_LEFT, null, 30));
            t.addCell(cell(b != null ? money(b.value()) : "", TDB, Element.ALIGN_RIGHT, b != null ? SOFT : null, 30));
            for (int k = 0; k < 3; k++) t.addCell(tick());
            for (int k = 0; k < 4; k++) t.addCell(cell("", TD, Element.ALIGN_LEFT, null, 30));
            t.addCell(tick());
            if (b != null) pageSum = pageSum.add(b.value());
        }
        boolean lastPage = page == pages - 1;
        BigDecimal total = bills.stream().map(Bill::value).reduce(BigDecimal.ZERO, BigDecimal::add);
        PdfPCell lbl = cell(lastPage ? "TOTAL OF " + bills.size() + " BILLS" : "PAGE TOTAL", TH, Element.ALIGN_RIGHT, HEAD, 28);
        lbl.setColspan(3);
        t.addCell(lbl);
        t.addCell(cell(bills.isEmpty() ? "" : money(lastPage ? total : pageSum), TDB, Element.ALIGN_RIGHT, HEAD, 28));
        PdfPCell rest = cell("", TD, Element.ALIGN_LEFT, HEAD, 28);
        rest.setColspan(8);
        t.addCell(rest);
        doc.add(t);
        String note = "Done = delivered · ND = not delivered · RF = refused · Copy = shop copy kept · Pen only: one line through a mistake, write the right figure, initial it";
        if (!l.read()) note = "THE BILLS OF THIS LORRY WERE NOT READ FROM CONNECT PLUS: write the bill numbers, shops and values in by hand.   " + note;
        doc.add(spaced(note, SMALL, 5));
    }

    private void handoverPage(Document doc, LocalDate delivery, LocalDate billDate, LorryPages l) throws DocumentException {
        header(doc, "Lorry Cash Sheet · Evening Handover", l.name() + " · " + DMY.format(delivery), "Cash counted in front of the driver");
        meta(doc, delivery, billDate, l);
        BigDecimal total = l.bills().stream().map(Bill::value).reduce(BigDecimal.ZERO, BigDecimal::add);

        PdfPTable den = new PdfPTable(new float[]{28, 12, 36, 40});
        den.setWidthPercentage(100);
        for (String h : new String[]{"NOTE", "", "HOW MANY", "AMOUNT"}) den.addCell(cell(h, TH, Element.ALIGN_CENTER, HEAD, 20));
        for (String n : new String[]{"5,000", "1,000", "500", "100", "50", "20", "10", "Coins"}) {
            den.addCell(cell(n, TDB, Element.ALIGN_RIGHT, null, 26));
            den.addCell(cell("Coins".equals(n) ? "" : "×", SMALL, Element.ALIGN_CENTER, null, 26));
            den.addCell(cell("", TD, Element.ALIGN_LEFT, null, 26));
            den.addCell(cell("", TD, Element.ALIGN_LEFT, null, 26));
        }
        PdfPCell tl = cell("TOTAL CASH COUNTED", TH, Element.ALIGN_RIGHT, HEAD, 26);
        tl.setColspan(3);
        den.addCell(tl);
        den.addCell(cell("", TD, Element.ALIGN_LEFT, HEAD, 26));

        PdfPTable sum = new PdfPTable(new float[]{62, 38});
        sum.setWidthPercentage(100);
        String billsLabel = l.bills().isEmpty() ? "Bill value (all bills)" : "Bill value (" + l.bills().size() + " bills)";
        sumRow(sum, billsLabel, l.bills().isEmpty() ? "" : money(total), false);
        sumRow(sum, "Not delivered / refused (ND + RF)", "", false);
        sumRow(sum, "Net sold", "", false);
        sumRow(sum, "Credit given (from the sheet)", "", false);
        sumRow(sum, "Cheques (from the sheet)", "", false);
        sumRow(sum, "Cash that should be handed over", "", true);
        sumRow(sum, "Float returned", "", false);
        sumRow(sum, "Cash counted (left side)", "", false);
        sumRow(sum, "Difference (short is −)", "", true);

        PdfPTable two = new PdfPTable(new float[]{48, 4, 48});
        two.setWidthPercentage(100);
        two.setSpacingBefore(8);
        two.addCell(wrap(den, "CASH COUNT"));
        two.addCell(noBorder(null));
        PdfPCell right = wrap(sum, "MONEY CHECK");
        right.addElement(spaced("Net sold = Bill value − ND − RF.  Cash should be = Net sold − Credit − Cheques.", SMALL, 3));
        right.addElement(spaced("If there is a difference: count again and add the sheet again. Still different? Write why: ______________________________", SMALL, 2));
        two.addCell(right);
        doc.add(two);
        signatures(doc, "Driver", "Cashier", "Checked by");
    }

    private void summaryPage(Document doc, LocalDate delivery, LocalDate billDate, List<LorryPages> lorries) throws DocumentException {
        header(doc, "Daily Cash Summary · all lorries", DMY.format(delivery), "Bill date " + DMY.format(billDate));
        PdfPTable t = new PdfPTable(new float[]{26, 9, 16, 12, 12, 12, 14, 14, 12});
        t.setWidthPercentage(100);
        t.setSpacingBefore(10);
        for (String h : new String[]{"LORRY", "BILLS", "BILL VALUE", "ND + RF", "CREDIT", "CHEQUES", "CASH TO HAND OVER", "CASH COUNTED", "DIFFERENCE"})
            t.addCell(cell(h, TH, Element.ALIGN_CENTER, HEAD, 26));
        int count = 0;
        BigDecimal all = BigDecimal.ZERO;
        for (LorryPages l : lorries) {
            BigDecimal v = l.bills().stream().map(Bill::value).reduce(BigDecimal.ZERO, BigDecimal::add);
            count += l.bills().size();
            all = all.add(v);
            t.addCell(cell(l.name() + "  (" + l.code() + ")", TDB, Element.ALIGN_LEFT, null, 38));
            t.addCell(cell(l.bills().isEmpty() ? "" : String.valueOf(l.bills().size()), TDB, Element.ALIGN_RIGHT, null, 38));
            t.addCell(cell(l.bills().isEmpty() ? "" : money(v), TDB, Element.ALIGN_RIGHT, SOFT, 38));
            for (int k = 0; k < 6; k++) t.addCell(cell("", TD, Element.ALIGN_LEFT, null, 38));
        }
        t.addCell(cell("TOTAL", TH, Element.ALIGN_RIGHT, HEAD, 32));
        t.addCell(cell(count == 0 ? "" : String.valueOf(count), TDB, Element.ALIGN_RIGHT, HEAD, 32));
        t.addCell(cell(count == 0 ? "" : money(all), TDB, Element.ALIGN_RIGHT, HEAD, 32));
        for (int k = 0; k < 6; k++) t.addCell(cell("", TD, Element.ALIGN_LEFT, HEAD, 32));
        doc.add(t);

        PdfPTable safe = new PdfPTable(new float[]{62, 38});
        safe.setWidthPercentage(100);
        sumRow(safe, "Safe: opening cash", "", false);
        sumRow(safe, "+ Cash received from lorries (counted)", "", false);
        sumRow(safe, "− Paid out today (expenses, advances)", "", false);
        sumRow(safe, "− Banked today", "", false);
        sumRow(safe, "Safe: should be", "", true);
        sumRow(safe, "Safe: counted", "", false);
        sumRow(safe, "Difference", "", true);

        PdfPTable checks = new PdfPTable(new float[]{86, 14});
        checks.setWidthPercentage(100);
        for (String c : new String[]{"All lorry sheets handed in and totals checked", "Net on the sheets = Net in RD Sales Entry (each lorry)", "Credit total copied to the credit bills list", "Cheques listed with number and date", "Goods returned counted and Unload done"}) {
            checks.addCell(cell(c, TD, Element.ALIGN_LEFT, SOFT, 26));
            checks.addCell(tickRow());
        }
        PdfPTable two = new PdfPTable(new float[]{48, 4, 48});
        two.setWidthPercentage(100);
        two.setSpacingBefore(12);
        two.addCell(wrap(safe, "SAFE AND BANK"));
        two.addCell(noBorder(null));
        two.addCell(wrap(checks, "CHECKS BEFORE DAY END IN CONNECT PLUS"));
        doc.add(two);
        signatures(doc, "Cashier", "Owner / checker");
    }

    // ------------------------------------------------------------------ pieces

    private void header(Document doc, String title, String right1, String right2) throws DocumentException {
        PdfPTable t = new PdfPTable(new float[]{70, 30});
        t.setWidthPercentage(100);
        PdfPCell left = noBorder(null);
        left.addElement(new Paragraph(f.phrase("A.A.K. AGENCIES", ORG)));
        left.addElement(new Paragraph(f.phrase(title, TITLE)));
        left.setBorder(Rectangle.BOTTOM);
        left.setBorderWidth(2f);
        left.setPaddingBottom(4);
        PdfPCell r = noBorder(null);
        Paragraph p1 = new Paragraph(f.phrase(right1, SMALL));
        p1.setAlignment(Element.ALIGN_RIGHT);
        Paragraph p2 = new Paragraph(f.phrase(right2, SMALL));
        p2.setAlignment(Element.ALIGN_RIGHT);
        r.addElement(p1);
        r.addElement(p2);
        r.setBorder(Rectangle.BOTTOM);
        r.setBorderWidth(2f);
        r.setVerticalAlignment(Element.ALIGN_BOTTOM);
        r.setPaddingBottom(4);
        t.addCell(left);
        t.addCell(r);
        doc.add(t);
    }

    private void meta(Document doc, LocalDate delivery, LocalDate billDate, LorryPages l) throws DocumentException {
        PdfPTable t = new PdfPTable(new float[]{16, 16, 26, 26, 16});
        t.setWidthPercentage(100);
        t.setSpacingBefore(8);
        t.setSpacingAfter(8);
        t.addCell(metaCell("DELIVERY DATE", DMY.format(delivery)));
        t.addCell(metaCell("BILL DATE", DMY.format(l.billDate() == null ? billDate : l.billDate())));
        t.addCell(metaCell("LORRY", l.name() + "   " + l.code()));
        t.addCell(metaCell("DRIVER", ""));
        t.addCell(metaCell("FLOAT GIVEN", ""));
        doc.add(t);
    }

    private PdfPCell metaCell(String label, String value) {
        PdfPCell c = new PdfPCell();
        c.addElement(new Paragraph(f.phrase(label, LABEL)));
        Paragraph v = new Paragraph(f.phrase(value.isEmpty() ? " " : value, BIG));
        v.setSpacingBefore(2);
        c.addElement(v);
        c.setBorderColor(LINE);
        c.setBorderWidth(0.7f);
        c.setPadding(5);
        c.setMinimumHeight(38);
        return c;
    }

    private PdfPCell cell(String text, Style s, int align, Color bg, float height) {
        PdfPCell c = new PdfPCell(f.phrase(text, s));
        c.setHorizontalAlignment(align);
        c.setVerticalAlignment(Element.ALIGN_MIDDLE);
        c.setBorderColor(LINE);
        c.setBorderWidth(0.6f);
        c.setPaddingLeft(5);
        c.setPaddingRight(5);
        c.setPaddingTop(2);
        c.setPaddingBottom(4);
        c.setMinimumHeight(height);
        if (bg != null) c.setBackgroundColor(bg);
        return c;
    }

    private PdfPCell tick() {
        PdfPCell c = cell("", TD, Element.ALIGN_CENTER, null, 30);
        c.setCellEvent(TICK_BOX);
        return c;
    }

    private PdfPCell tickRow() {
        PdfPCell c = cell("", TD, Element.ALIGN_CENTER, null, 26);
        c.setCellEvent(TICK_BOX);
        return c;
    }

    private void sumRow(PdfPTable t, String label, String value, boolean key) {
        t.addCell(cell(label, key ? TDB : TD, Element.ALIGN_LEFT, key ? HEAD : SOFT, 27));
        t.addCell(cell(value, TDB, Element.ALIGN_RIGHT, key ? HEAD : null, 27));
    }

    private PdfPCell noBorder(Phrase p) {
        PdfPCell c = p == null ? new PdfPCell() : new PdfPCell(p);
        c.setBorder(Rectangle.NO_BORDER);
        return c;
    }

    private PdfPCell wrap(PdfPTable inner, String heading) {
        PdfPCell c = noBorder(null);
        Paragraph h = new Paragraph(f.phrase(heading, SEC));
        h.setSpacingAfter(4);
        c.addElement(h);
        c.addElement(inner);
        return c;
    }

    private Paragraph spaced(String text, Style s, float before) {
        Paragraph p = new Paragraph(f.phrase(text, s));
        p.setSpacingBefore(before);
        return p;
    }

    private void signatures(Document doc, String... who) throws DocumentException {
        float[] widths = new float[who.length * 2 - 1];
        for (int i = 0; i < widths.length; i++) widths[i] = i % 2 == 0 ? 30 : 5;
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        t.setSpacingBefore(30);
        for (int i = 0; i < who.length; i++) {
            if (i > 0) t.addCell(noBorder(null));
            PdfPCell c = noBorder(null);
            c.setBorder(Rectangle.TOP);
            c.setBorderWidth(0.8f);
            c.setPaddingTop(3);
            c.addElement(new Paragraph(f.phrase(who[i] + " · name, signature, time", SMALL)));
            t.addCell(c);
        }
        doc.add(t);
    }

    static String money(BigDecimal v) {
        DecimalFormat df = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return df.format(v);
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
