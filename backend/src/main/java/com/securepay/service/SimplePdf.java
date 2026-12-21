package com.securepay.service;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Just enough PDF for a text statement: A4 pages, the two standard Helvetica fonts, text and lines. Standard fonts
 * need no embedding and every PDF reader has them; they only cover Latin-1, so other characters become "?".
 */
final class SimplePdf {

    static final class Page {
        private final StringBuilder content = new StringBuilder();

        void text(double x, double y, double size, boolean bold, String text) {
            text(x, y, size, bold, text, false);
        }

        /** right = x is where the text ends (for amounts), estimated from Helvetica's average width. */
        void text(double x, double y, double size, boolean bold, String text, boolean right) {
            double at = right ? x - text.length() * size * 0.5 : x;
            content.append("BT /").append(bold ? "F2 " : "F1 ").append(size).append(" Tf ")
                    .append(fmt(at)).append(' ').append(fmt(y)).append(" Td (").append(escape(text)).append(") Tj ET\n");
        }

        void line(double x1, double y1, double x2, double y2) {
            content.append("0.5 w ").append(fmt(x1)).append(' ').append(fmt(y1)).append(" m ")
                    .append(fmt(x2)).append(' ').append(fmt(y2)).append(" l S\n");
        }
    }

    private final List<Page> pages = new ArrayList<>();

    Page page() {
        Page p = new Page();
        pages.add(p);
        return p;
    }

    byte[] toBytes() {
        // Objects: 1 catalog, 2 page tree, 3-4 fonts, then a page and its content stream for each page.
        List<String> objects = new ArrayList<>();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) kids.append(5 + 2 * i).append(" 0 R ");
        objects.add("<< /Type /Catalog /Pages 2 0 R >>");
        objects.add("<< /Type /Pages /Kids [" + kids + "] /Count " + pages.size() + " >>");
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>");
        for (int i = 0; i < pages.size(); i++) {
            byte[] stream = pages.get(i).content.toString().getBytes(StandardCharsets.ISO_8859_1);
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents "
                    + (6 + 2 * i) + " 0 R >>");
            objects.add("<< /Length " + stream.length + " >>\nstream\n" + new String(stream, StandardCharsets.ISO_8859_1) + "endstream");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "%PDF-1.4\n");
        long[] offsets = new long[objects.size()];
        for (int i = 0; i < objects.size(); i++) {
            offsets[i] = out.size();
            write(out, (i + 1) + " 0 obj\n" + objects.get(i) + "\nendobj\n");
        }
        long xref = out.size();
        StringBuilder table = new StringBuilder("xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n");
        for (long o : offsets) table.append(String.format("%010d 00000 n \n", o));
        table.append("trailer\n<< /Size ").append(objects.size() + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        write(out, table.toString());
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '\u20B9') b.append("Rs.");
            else if (c == '(' || c == ')' || c == '\\') b.append('\\').append(c);
            else if (c < 32) b.append(' ');
            else if (c > 255) b.append('?');
            else b.append(c);
        }
        return b.toString();
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(java.util.Locale.ROOT, "%.2f", v);
    }
}
