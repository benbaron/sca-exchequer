package org.sca.exchequer;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.Optional;

/** Read-only decision for an ordinary bank payment. No posting or matching side effects. */
final class ClearingReview
{
    enum ClearingStatus
    {
        OUTSIDE_PERIOD,
        OUTSTANDING,
        CLEARED
    }
    enum ReviewAction
    {
        CORRECT_ISSUE_DATE,
        CORRECT_STATEMENT_DATE,
        SHOW_STATUS
    }
    /**
     * Result of validating a payment for display.
     *
     * @param action next action for the caller
     * @param status payment status when the dates are valid
     */
    record ReviewDecision(ReviewAction action, Optional<ClearingStatus> status)
    {
    }

    /**
     * An issued payment with an optional statement date.
     *
     * @param issued payment issue date
     * @param cleared date on the statement, empty if still outstanding
     */
    record Payment(LocalDate issued, Optional<LocalDate> cleared)
    {
        /**
         * Requires an issue date and an explicit optional clearance. A payment cannot clear before
         * issue.
         *
         * @param issued date the payment was issued
         * @param cleared optional statement date, empty for a pending payment
         * @throws IllegalArgumentException if clearance precedes issue
         * @throws NullPointerException if either argument is null
         */
        Payment
        {
            Objects.requireNonNull(issued);
            Objects.requireNonNull(cleared);
            if (cleared.filter(clearingDate -> clearingDate.isBefore(issued)).isPresent())
                throw new IllegalArgumentException("Clearing precedes issue");
        }

        /**
         * Determines status at an inclusive cutoff. A future clearance leaves an already issued
         * payment outstanding.
         *
         * @param cutoff last calendar day included in the report
         * @return payment status as of the cutoff
         */
        ClearingStatus determineStatusAt(LocalDate cutoff)
        {
            if (issued.isAfter(cutoff))
                return ClearingStatus.OUTSIDE_PERIOD;
            return cleared.filter(clearingDate -> !clearingDate.isAfter(cutoff)).isPresent()
                    ? ClearingStatus.CLEARED
                    : ClearingStatus.OUTSTANDING;
        }
    }

    /**
     * Parses ISO dates and directs the caller to the first field needing correction. An empty
     * statement date means uncleared. Only valid date pairs yield a status.
     *
     * @param issued ISO issue date to validate
     * @param statement ISO statement date or the empty string for a pending payment
     * @param cutoff last calendar day included in the report
     * @return correction action or a decision carrying the payment status
     * @see Payment#determineStatusAt
     */
    static ReviewDecision reviewPayment(String issued, String statement, LocalDate cutoff)
    {
        LocalDate date;
        try
        {
            date = LocalDate.parse(issued);
        }
        catch (DateTimeParseException exception)
        {
            return new ReviewDecision(ReviewAction.CORRECT_ISSUE_DATE, Optional.empty());
        }
        try
        {
            var cleared = statement.isEmpty() ? Optional.<LocalDate>empty()
                                              : Optional.of(LocalDate.parse(statement));
            return new ReviewDecision(ReviewAction.SHOW_STATUS,
                                      Optional.of(new Payment(date, cleared).determineStatusAt(cutoff)));
        }
        catch (DateTimeParseException | IllegalArgumentException exception)
        {
            return new ReviewDecision(ReviewAction.CORRECT_STATEMENT_DATE, Optional.empty());
        }
    }
}
