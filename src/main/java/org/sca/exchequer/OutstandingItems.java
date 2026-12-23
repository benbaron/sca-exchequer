package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static java.math.BigDecimal.ZERO;

/** Signed amounts. An opening reversal supersedes the statement date (CarryReversalDate overrides CarryClearingDate). */
final class OutstandingItems
{
    enum ItemKind
    {
        OUTGOING,
        INCOMING_INSTRUMENT,
        CASH
    }
    /**
     * A payment or receipt whose settlement affects the register.
     *
     * @param amount signed transaction amount
     * @param hasReference whether the reference field is populated
     * @param cleared statement date or null if pending
     * @param reversed reversal date or null if absent
     */
    record PendingItem(BigDecimal amount, boolean hasReference, LocalDate cleared, LocalDate reversed)
    {
        /**
         * Classifies negative amounts as payments and separates positive receipts by the presence
         * of a reference.
         *
         * @return payment, referenced receipt or cash classification
         */
        ItemKind classifyItem()
        {
            if (amount.signum() < 0)
                return ItemKind.OUTGOING;
            return hasReference ? ItemKind.INCOMING_INSTRUMENT : ItemKind.CASH;
        }
    }
    /**
     * A ledger candidate for the outstanding register.
     *
     * @param sourceRow one-based ledger row
     * @param issued transaction issue date
     * @param item signed amount and settlement data
     * @param affectsBank whether bank timing is current
     * @param internalTransfer whether the transfer stays within the organization
     * @param badDebt whether the bad-debt exclusion applies
     */
    record LedgerMovement(int sourceRow, LocalDate issued, PendingItem item, boolean affectsBank,
                          boolean internalTransfer, boolean badDebt)
    {
    }
    /**
     * Signed rollforward for one outstanding category.
     *
     * @param opening balance brought forward
     * @param resolved signed opening items resolved by cutoff
     * @param additions new movements still pending at cutoff
     */
    record MovementTotals(BigDecimal opening, BigDecimal resolved, BigDecimal additions)
    {
        /**
         * Returns the signed carryforward after removing resolved opening amounts and adding new
         * outstanding movements.
         *
         * @return signed amount still outstanding at cutoff
         */
        BigDecimal calculateClosingBalance()
        {
            return opening.subtract(resolved).add(additions);
        }
    }
    /**
     * Outstanding register and adjustments for the income statement.
     *
     * @param totals rollforward by payment or receipt type
     * @param selected eligible ledger movements in source order
     * @param reversedPayments signed total of reversed opening payments
     * @param reversedReceipts signed total of reversed opening receipts
     */
    record OutstandingRegister(Map<ItemKind, MovementTotals> totals, List<LedgerMovement> selected,
                               BigDecimal reversedPayments, BigDecimal reversedReceipts)
    {
    }

    /**
     * Builds the outstanding register and signed category totals through the inclusive cutoff.
     * <p>Opening reversals take precedence over statement dates. Current movements must affect
     * the bank and exclude internal transfers and bad debt. A reversal with no clearance by
     * cutoff requires review because the worksheet's selection formula does not test that
     * condition.
     *
     * @param cutoff last calendar day included in the report
     * @param opening signed items outstanding at the start of the year
     * @param movements ledger candidates before cutoff and eligibility checks
     * @return category totals, selected ledger rows and opening reversals
     * @throws IllegalArgumentException if a selected movement is reversed but still uncleared at cutoff
     * @see MovementTotals#calculateClosingBalance
     */
    static OutstandingRegister calculateOutstandingItems(LocalDate cutoff, List<PendingItem> opening,
                                                         List<LedgerMovement> movements)
    {
        var totals = new EnumMap<ItemKind, MovementTotals>(ItemKind.class);
        for (ItemKind kind : ItemKind.values())
            totals.put(kind, new MovementTotals(ZERO, ZERO, ZERO));
        var selected = new ArrayList<LedgerMovement>();
        var payments = ZERO;
        var receipts = ZERO;
        for (var item : opening)
        {
            var event = item.reversed() != null ? item.reversed() : item.cleared();
            boolean resolved = event != null && !event.isAfter(cutoff);
            var previousTotals = totals.get(item.classifyItem());
            totals.put(item.classifyItem(),
                       new MovementTotals(previousTotals.opening().add(item.amount()),
                                          resolved ? previousTotals.resolved().add(item.amount())
                                                   : previousTotals.resolved(),
                                          ZERO));
            if (resolved && item.reversed() != null)
            {
                if (item.amount().signum() < 0)
                    payments = payments.add(item.amount());
                else
                    receipts = receipts.add(item.amount());
            }
        }
        for (var movement : movements)
        {
            var item = movement.item();
            if (!movement.affectsBank() || movement.internalTransfer() || movement.badDebt() ||
                movement.issued().getYear() != cutoff.getYear() || movement.issued().isAfter(cutoff) ||
                item.amount().signum() == 0)
                continue;
            if (item.cleared() != null && !item.cleared().isAfter(cutoff))
                continue;
            // RegisterSourceRow does not test LedgerActive. Flag ambiguous cases for review.
            if (item.reversed() != null && !item.reversed().isAfter(cutoff))
                throw new IllegalArgumentException("Review uncleared reversal for ledger row " +
                                                   movement.sourceRow());
            selected.add(movement);
            var previousTotals = totals.get(item.classifyItem());
            totals.put(item.classifyItem(),
                       new MovementTotals(previousTotals.opening(), previousTotals.resolved(),
                                          previousTotals.additions().add(item.amount())));
        }
        return new OutstandingRegister(Map.copyOf(totals), List.copyOf(selected), payments, receipts);
    }
}
