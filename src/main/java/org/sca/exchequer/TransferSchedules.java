package org.sca.exchequer;

import java.math.BigDecimal;
import java.util.*;
import static java.math.BigDecimal.ZERO;
import static org.sca.exchequer.WorkbookNames.getFields;

/** Branch transfers use the first split to select the whole instrument. */
enum TransferSchedules
{
    KingdomIn(true, "RevenueLabelKingdomTransfers"),
    KingdomOut(false, "ExpenseLabelKingdomTransfers"),
    ExternalIn(true, "RevenueLabelOtherTransfers"),
    ExternalOut(false, "ExpenseLabelOtherTransfers", "ExpenseLabelCorporateTransfers");

    private final boolean incoming;
    private final List<String> labels;

    /**
     * Defines a transfer form and its eligible first-split classifications.
     * @param incoming whether the instrument is a receipt
     * @param labels named classification settings
     */
    TransferSchedules(boolean incoming, String... labels)
    {
        this.incoming = incoming;
        this.labels = List.of(labels);
    }

    /**
     * Builds compact forms in ledger order. External event receipts occupy a separate
     * amount column on the same form and never enter the ordinary receipt total.
     * @param input reporting labels, parties, dates and merchant settings
     * @param ledger signed split amounts and active flags
     * @return printable detail, workbook amounts and review warnings
     */
    static AccountingRegisters.RegisterOutput buildTransferSchedules(AccountingSchedules input,
                                                                     Map<String, BigDecimal> ledger)
    {
        var lines = new ArrayList<String>();
        var amounts = new LinkedHashMap<String, BigDecimal>();
        var warnings = new ArrayList<String>();
        lines.add(AccountingRegisters.formatRow("Schedule", "Sources", "Branch", "Counterparty", "Reference",
                "InstrumentDate", "Recognition", "Reason", "Amount", "AsEventIncome"));
        for (var form : values())
        {
            String prefix = "Transfer" + form;
            int detailIndex = 0;
            var total = ZERO;
            var eventIncome = ZERO;
            for (int transactionIndex = 0; transactionIndex < getFields("LedgerIssueDate").size();
                 transactionIndex++)
            {
                boolean active = ledger.get(getFields("LedgerActive").get(transactionIndex)).signum() != 0;
                String category =
                        getFields(form.incoming ? "Split1Revenue" : "Split1Expense").get(transactionIndex);
                boolean selected = active && form.labels.stream().anyMatch(
                                                     label -> input.matchesSetting(category, label));
                boolean allowMerchantRemittance =
                        form == ExternalOut && input.readNumber("MerchantSameEntity").signum() != 0;
                if (!selected && !allowMerchantRemittance)
                    continue;
                var sources = new StringJoiner(", ");
                var amount = allowMerchantRemittance
                                     ? sumInstrumentSplits(input, ledger, transactionIndex, true, sources)
                                     : ZERO;
                boolean remittance = allowMerchantRemittance && amount.signum() != 0;
                if (!remittance)
                {
                    if (!selected)
                        continue;
                    amount = sumInstrumentSplits(input, ledger, transactionIndex, false, sources);
                }
                if (!form.incoming)
                    amount = amount.negate();
                String merchantField = getFields("LedgerCardMerchant").get(transactionIndex);
                boolean isEventReceipt = form == ExternalIn && !input.readText(merchantField).isBlank();
                if (isEventReceipt)
                {
                    warnings.add("Verify event income inferred from " + merchantField +
                                 " because the template lookup is invalid");
                    amounts.put(getFields("TransferExternalEventIn").get(detailIndex), amount);
                    eventIncome = eventIncome.add(amount);
                }
                else
                {
                    amounts.put(getFields(prefix).get(detailIndex), amount);
                    total = total.add(amount);
                }
                if (remittance && !active)
                    warnings.add("Review reversed merchant remittance at " + sources);
                lines.add(form.formatTransferRow(input, transactionIndex, sources, remittance, isEventReceipt,
                                                 amount));
                detailIndex++;
            }
            amounts.put(prefix + "Total", total);
            if (form == ExternalIn)
                amounts.put("TransferExternalEventInTotal", eventIncome);
            lines.add(AccountingRegisters.formatRow(form, "Total", "", "", "", "", "", "", total,
                    form == ExternalIn ? eventIncome : null));
        }
        return new AccountingRegisters.RegisterOutput(List.copyOf(lines), Map.copyOf(amounts),
                                                      List.copyOf(warnings));
    }

    /**
     * Merchant remittances use only matching splits. A zero remittance falls back to
     * ordinary transfer selection, so the source list must be empty in that case.
     * @param input named classifications
     * @param ledger signed split values
     * @param transactionIndex zero-based ledger position
     * @param merchantOnly restrict the sum to merchant remittance expenses
     * @param sources contributing input names
     * @return signed total before the outgoing form reverses its sign
     */
    private static BigDecimal sumInstrumentSplits(AccountingSchedules input, Map<String, BigDecimal> ledger,
                                                  int transactionIndex, boolean merchantOnly,
                                                  StringJoiner sources)
    {
        var value = ZERO;
        var keys = new ArrayList<String>();
        for (int splitNumber = 1; splitNumber <= 4; splitNumber++)
        {
            String split = "Split" + splitNumber;
            if (merchantOnly && !input.matchesSetting(getFields(split + "Expense").get(transactionIndex),
                                                      "ExpenseLabelMerchantRemittance"))
                continue;
            var signed = ledger.get(getFields(split + "Signed").get(transactionIndex));
            if (signed.signum() != 0)
                keys.add(getFields(split + "Amount").get(transactionIndex));
            value = value.add(signed);
        }
        if (!merchantOnly || value.signum() != 0)
            keys.forEach(sources::add);
        return value;
    }

    /**
     * Uses the original check date for receipts and the issue date for payments.
     * @param input named transaction metadata
     * @param transactionIndex zero-based ledger position
     * @param sources contributing splits
     * @param remittance whether the merchant replaces the check reference
     * @param isEventReceipt whether the receipt belongs in the event column
     * @param amount signed presentation amount
     * @return tab-separated detail with recognition timing preserved
     */
    private String formatTransferRow(AccountingSchedules input, int transactionIndex, StringJoiner sources,
                                     boolean remittance, boolean isEventReceipt, BigDecimal amount)
    {
        String party = input.readText(getFields("LedgerPayee").get(transactionIndex));
        String reference = input.readText(
                getFields(remittance ? "LedgerCardMerchant" : "LedgerReference").get(transactionIndex));
        if (this == ExternalOut && (remittance || (!party.isBlank() &&
                getFields("CorporateAlias").stream().map(input::readText).anyMatch(party::equals))))
        {
            if (!input.readText("CorporateRecipient").isBlank())
                party = input.readText("CorporateRecipient");
            if (remittance)
                party += " - NMR Through " + reference;
        }
        String reason = input.readText(getFields("LedgerNotes").get(transactionIndex));
        String budget = input.readText(getFields("LedgerBudgetItem").get(transactionIndex));
        if (!budget.isBlank())
            reason += " -" + budget;
        if (!budget.endsWith(Integer.toString(input.reportingYear)))
            reason += " (" + input.reportingYear + ")";
        return AccountingRegisters.formatRow(
                this, sources, input.readText("BranchName"), party, reference,
                input.readDate(getFields(incoming ? "LedgerParty" : "LedgerIssueDate").get(transactionIndex)),
                input.readText(getFields("LedgerRecognitionTiming").get(transactionIndex)), reason,
                isEventReceipt ? null : amount, isEventReceipt ? amount : null);
    }
}
