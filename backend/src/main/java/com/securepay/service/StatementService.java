package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.exception.ApiException;
import com.securepay.ledger.Money;
import com.securepay.model.Account;
import com.securepay.model.BankTransaction;
import com.securepay.model.LedgerEntry;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.LedgerEntryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Account statements built from the ledger, the record that actually moved the money: opening balance, every
 * movement with a running balance, and the closing balance, which always equals the opening balance plus the
 * movements. Downloadable as CSV or PDF.
 */
@Service
public class StatementService {

    public record Line(LocalDateTime at, String reference, String description, String type, long debitPaise,
                       long creditPaise, long balancePaise) {
    }

    public record Statement(String accountNumber, String accountType, String holder, LocalDate from, LocalDate to,
                            long openingPaise, long totalInPaise, long totalOutPaise, long closingPaise, List<Line> lines,
                            LocalDateTime generatedAt) {
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd MMM yyyy");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm");

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;
    private final AuditService audit;
    private final ZoneId zone;
    private final Clock clock;

    public StatementService(AccountRepository accounts, LedgerEntryRepository entries, AuditService audit,
                            SecurePayProperties props, Clock clock) {
        this.accounts = accounts;
        this.entries = entries;
        this.audit = audit;
        this.zone = props.zone();
        this.clock = clock;
    }

    @Transactional // not read-only: the download is written to the audit log
    public Statement build(Long userId, Long accountId, LocalDate from, LocalDate to) {
        if (to.isBefore(from) || from.plusDays(366).isBefore(to)) throw ApiException.badRequest("Choose a date range of at most one year");
        Account account = accounts.findById(accountId)
                .filter(a -> a.getUser() != null && a.getUser().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Account not found"));
        var start = from.atStartOfDay(zone).toInstant();
        var end = to.plusDays(1).atStartOfDay(zone).toInstant();
        long opening = entries.balanceBefore(accountId, start);
        long balance = opening;
        long in = 0;
        long out = 0;
        List<Line> lines = new ArrayList<>();
        for (LedgerEntry e : entries.findForStatement(accountId, start, end)) {
            boolean credit = e.getDirection() == LedgerEntry.Direction.CREDIT;
            balance += credit ? e.getAmountPaise() : -e.getAmountPaise();
            if (credit) in += e.getAmountPaise();
            else out += e.getAmountPaise();
            BankTransaction t = e.getTransaction();
            lines.add(new Line(LocalDateTime.ofInstant(e.getCreatedAt(), zone), t.getReference(), describe(t, credit),
                    t.getType().name(), credit ? 0 : e.getAmountPaise(), credit ? e.getAmountPaise() : 0, balance));
        }
        audit.log(account.getUser().getEmail(), "STATEMENT_DOWNLOADED", account.getAccountNumber(), from + " to " + to);
        return new Statement(account.getAccountNumber(), account.getType().name(), account.getUser().getFullName(), from, to,
                opening, in, out, balance, lines, LocalDateTime.now(clock.withZone(zone)));
    }

    private static String describe(BankTransaction t, boolean credit) {
        Account other = credit ? t.getFromAccount() : t.getToAccount();
        String party = other == null ? "" : other.getUser() == null ? "SecurePay" : other.getUser().getFullName();
        String text = t.getDescription() == null ? t.getType().name() : t.getDescription();
        return party.isEmpty() || text.contains(party) ? text : text + " - " + party;
    }

    // ------------------------------------------------------------------ CSV

    public byte[] csv(Statement s) {
        StringBuilder out = new StringBuilder();
        out.append("SecurePay statement,").append(cell(s.accountNumber())).append(',').append(cell(s.holder())).append('\n');
        out.append("Period,").append(s.from()).append(" to ").append(s.to()).append('\n');
        out.append("Opening balance (INR),").append(plain(s.openingPaise())).append('\n');
        out.append("date,reference,type,description,debit,credit,balance\n");
        for (Line l : s.lines()) {
            out.append(l.at()).append(',').append(l.reference()).append(',').append(l.type()).append(',')
                    .append(cell(l.description())).append(',')
                    .append(l.debitPaise() == 0 ? "" : plain(l.debitPaise())).append(',')
                    .append(l.creditPaise() == 0 ? "" : plain(l.creditPaise())).append(',')
                    .append(plain(l.balancePaise())).append('\n');
        }
        out.append("Closing balance (INR),").append(plain(s.closingPaise())).append('\n');
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Quotes a cell, and stops spreadsheet apps from running text that starts like a formula (CSV injection). */
    static String cell(String v) {
        if (v == null) return "";
        String safe = !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    // ------------------------------------------------------------------ PDF

    public byte[] pdf(Statement s) {
        SimplePdf pdf = new SimplePdf();
        List<String[]> rows = new ArrayList<>();
        for (Line l : s.lines()) {
            rows.add(new String[]{l.at().format(DAY), l.reference(), l.description(),
                    l.debitPaise() == 0 ? "" : rupees(l.debitPaise()), l.creditPaise() == 0 ? "" : rupees(l.creditPaise()),
                    rupees(l.balancePaise())});
        }
        int[] x = {40, 105, 215, 400, 465, 530};
        boolean[] right = {false, false, false, true, true, true};
        int perPage = 42;
        int pages = Math.max(1, (rows.size() + perPage - 1) / perPage);
        for (int p = 0; p < pages; p++) {
            SimplePdf.Page page = pdf.page();
            page.text(40, 800, 16, true, "SecurePay - Account statement");
            page.text(40, 782, 9, false, "Account " + s.accountNumber() + " (" + s.accountType() + ")   Holder: " + s.holder());
            page.text(40, 770, 9, false, "Period " + s.from().format(DAY) + " to " + s.to().format(DAY)
                    + "   Generated " + s.generatedAt().format(STAMP) + " IST");
            if (p == 0) {
                page.text(40, 750, 10, true, "Opening balance: Rs. " + rupees(s.openingPaise()) + "    Money in: Rs. "
                        + rupees(s.totalInPaise()) + "    Money out: Rs. " + rupees(s.totalOutPaise())
                        + "    Closing balance: Rs. " + rupees(s.closingPaise()));
            }
            int y = 728;
            String[] head = {"Date", "Reference", "Details", "Debit", "Credit", "Balance"};
            for (int c = 0; c < head.length; c++) page.text(right[c] ? x[c] + 50 : x[c], y, 8, true, head[c], right[c]);
            page.line(40, y - 4, 555, y - 4);
            y -= 16;
            List<String[]> chunk = rows.subList(p * perPage, Math.min(rows.size(), (p + 1) * perPage));
            if (rows.isEmpty()) page.text(40, y, 9, false, "No movements in this period.");
            for (String[] r : chunk) {
                for (int c = 0; c < r.length; c++) {
                    String v = c == 2 && r[c].length() > 38 ? r[c].substring(0, 37) + "..." : c == 1 && r[c].length() > 20 ? r[c].substring(0, 20) : r[c];
                    page.text(right[c] ? x[c] + 50 : x[c], y, 8, false, v, right[c]);
                }
                y -= 15;
            }
            page.text(40, 30, 7, false, "Amounts in Indian rupees (INR). All money in SecurePay is virtual: a portfolio demo, not a bank."
                    + "   Page " + (p + 1) + " of " + pages);
        }
        return pdf.toBytes();
    }

    /** For CSV: no thousands separators, which would split the number into two columns. */
    private static String plain(long paise) {
        return Money.toRupees(paise).toPlainString();
    }

    private static String rupees(long paise) {
        BigDecimal r = Money.toRupees(paise);
        return String.format("%,.2f", r);
    }
}
