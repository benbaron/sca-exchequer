package org.sca.exchequer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static java.math.BigDecimal.ZERO;

/** Signed amounts. An opening reversal supersedes the statement date (Outstanding U:W). */
final class Outstanding {
    enum Kind { OUTGOING, INCOMING_INSTRUMENT, CASH }
    record Item(BigDecimal amount, boolean hasReference, LocalDate cleared, LocalDate reversed) {
        /**
         * Classifies negative amounts as payments and separates positive receipts by the presence
         * of a reference.
         */
        Kind kind() {
            if (amount.signum()<0) return Kind.OUTGOING;
            return hasReference ? Kind.INCOMING_INSTRUMENT : Kind.CASH;
        }
    }
    record Movement(int sourceRow, LocalDate issued, Item item, boolean affectsBank,
                    boolean internalTransfer, boolean badDebt) {}
    record Totals(BigDecimal opening, BigDecimal resolved, BigDecimal additions) {
        /**
         * Returns the signed carryforward after removing resolved opening amounts and adding new
         * outstanding movements.
         */
        BigDecimal closing() { return opening.subtract(resolved).add(additions); }
    }
    record Result(Map<Kind,Totals> totals, List<Movement> selected,
                  BigDecimal reversedPayments, BigDecimal reversedReceipts) {}

    /**
     * Builds the outstanding register and signed category totals through the inclusive cutoff.
     * <p>Opening reversals take precedence over statement dates. Current movements must affect
     * the bank and exclude internal transfers and bad debt. A reversal with no clearance by
     * cutoff requires review because the worksheet's selection formula does not test that
     * condition.
     */
    static Result calculate(LocalDate cutoff, List<Item> opening, List<Movement> movements) {
        var totals = new EnumMap<Kind,Totals>(Kind.class);
        for (Kind kind: Kind.values()) totals.put(kind,new Totals(ZERO,ZERO,ZERO));
        var selected = new ArrayList<Movement>();
        var payments=ZERO;
        var receipts=ZERO;
        for (var item:opening) {
            var event=item.reversed()!=null ? item.reversed() : item.cleared();
            boolean resolved=event!=null && !event.isAfter(cutoff);
            var old=totals.get(item.kind());
            totals.put(item.kind(),new Totals(old.opening().add(item.amount()),
                    resolved ? old.resolved().add(item.amount()) : old.resolved(), ZERO));
            if (resolved && item.reversed()!=null) {
                if (item.amount().signum()<0) payments=payments.add(item.amount());
                else receipts=receipts.add(item.amount());
            }
        }
        for (var movement:movements) {
            var item=movement.item();
            if (!movement.affectsBank() || movement.internalTransfer() || movement.badDebt()
                    || movement.issued().getYear()!=cutoff.getYear() || movement.issued().isAfter(cutoff)
                    || item.amount().signum()==0) continue;
            if (item.cleared()!=null && !item.cleared().isAfter(cutoff)) continue;
            // Ledger HR does not test reversal eligibility X. Flag ambiguous cases for review.
            if (item.reversed()!=null && !item.reversed().isAfter(cutoff))
                throw new IllegalArgumentException("Review uncleared reversal at Ledger!Q"+movement.sourceRow());
            selected.add(movement);
            var old=totals.get(item.kind());
            totals.put(item.kind(),new Totals(old.opening(),old.resolved(),old.additions().add(item.amount())));
        }
        return new Result(Map.copyOf(totals),List.copyOf(selected),payments,receipts);
    }
}
