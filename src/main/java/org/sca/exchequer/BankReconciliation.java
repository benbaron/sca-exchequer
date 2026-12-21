package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import static java.math.BigDecimal.ZERO;

/** Signed cash movements for one bank account. No posting or matching side effects. */
final class BankReconciliation
{
    /**
     * One signed movement in a bank account.
     *
     * @param amount negative for a payment, positive for a receipt
     * @param issued issue date, null for an opening item
     * @param cleared statement date or null if pending
     * @param reversed reversal date or null if still active
     */
    record BankEntry(BigDecimal amount, LocalDate issued, LocalDate cleared, LocalDate reversed)
    {
    }
    /**
     * Reconciliation snapshot at one inclusive cutoff.
     *
     * @param ledger book balance including pending current movements
     * @param statement reported statement balance
     * @param outstanding remaining opening and current pending amounts
     * @param adjusted statement plus outstanding amounts rounded to cents
     * @param difference ledger less adjusted balance
     * @param priorException whether an earlier cutoff had a discrepancy
     * @param openingReversals cumulative signed adjustment for reversed opening items
     */
    record MonthlyBalance(BigDecimal ledger, BigDecimal statement, BigDecimal outstanding,
                          BigDecimal adjusted, BigDecimal difference, boolean priorException,
                          BigDecimal openingReversals)
    {
    }

    /**
     * Builds an opening snapshot followed by one snapshot per supplied month-end statement.
     * <p>Index zero represents the previous December close. Each later snapshot starts from
     * the same opening book balance, so a reversal affects each applicable balance exactly
     * once. A reversal supersedes the clearance date for a carried item.
     * <p>Current uncleared movements contribute to both ledger and adjusted bank balances. A
     * zero difference therefore cannot establish that the register is complete. The prior
     * exception flag covers earlier snapshots only.
     *
     * @param year reporting calendar year
     * @param openingBook signed book balance before January activity
     * @param statements opening statement followed by consecutive month-end balances
     * @param carry unresolved items brought forward from the previous year
     * @param current signed transactions issued during the reporting year
     * @return immutable snapshots in opening and monthly order
     * @throws IllegalArgumentException if the opening statement is missing or more than twelve months are supplied
     * @see BankReport#buildReport
     */
    static List<MonthlyBalance> reconcileMonths(int year, BigDecimal openingBook, List<BigDecimal> statements,
                                 List<BankEntry> carry, List<BankEntry> current)
    {
        if (statements.isEmpty() || statements.size() > 13)
            throw new IllegalArgumentException("Expected opening and up to twelve monthly balances");
        var months = new ArrayList<MonthlyBalance>();
        boolean priorException = false;
        for (int m = 0; m < statements.size(); m++)
        {
            var cutoff = YearMonth.of(year, 1).plusMonths(m - 1).atEndOfMonth();
            var pendingOpening = ZERO;
            var reversedOpening = ZERO;
            for (var item : carry)
            {
                var settled = item.reversed() != null ? item.reversed() : item.cleared();
                if (settled == null || settled.isAfter(cutoff))
                    pendingOpening = pendingOpening.add(item.amount());
                else if (item.reversed() != null)
                    reversedOpening = reversedOpening.subtract(item.amount());
            }
            var settledBook = openingBook.add(reversedOpening);
            var pending = ZERO;
            for (var item : current)
            {
                if (item.issued().isAfter(cutoff))
                    continue;
                if (item.reversed() != null && !item.reversed().isAfter(cutoff))
                    continue;
                if (item.cleared() != null && !item.cleared().isAfter(cutoff))
                    settledBook = settledBook.add(item.amount());
                else
                    pending = pending.add(item.amount());
            }
            var book = StatementCalculations.roundToCents(settledBook.add(pending));
            var outstanding = pendingOpening.add(pending);
            var statement = statements.get(m);
            var adjusted = StatementCalculations.roundToCents(statement.add(outstanding));
            var difference = StatementCalculations.roundToCents(book.subtract(adjusted));
            months.add(new MonthlyBalance(book, statement, outstanding, adjusted, difference, priorException,
                                 reversedOpening));
            priorException |= difference.signum() != 0;
        }
        return List.copyOf(months);
    }
}
