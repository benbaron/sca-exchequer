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
            int row = 0;
            var total = ZERO;
            var events = ZERO;
            for (int i = 0; i < getFields("LedgerIssueDate").size(); i++)
            {
                boolean active = ledger.get(getFields("LedgerActive").get(i)).signum() != 0;
                String category = getFields(form.incoming ? "Split1Revenue" : "Split1Expense").get(i);
                boolean selected = active && form.labels.stream().anyMatch(
                                                     label -> input.matchesSetting(category, label));
                boolean merchant =
                        form == ExternalOut && input.readNumber("MerchantSameEntity").signum() != 0;
                if (!selected && !merchant)
                    continue;
                var sources = new StringJoiner(", ");
                var amount = merchant ? sumInstrumentSplits(input, ledger, i, true, sources) : ZERO;
                boolean remittance = merchant && amount.signum() != 0;
                if (!remittance)
                {
                    if (!selected)
                        continue;
                    amount = sumInstrumentSplits(input, ledger, i, false, sources);
                }
                if (!form.incoming)
                    amount = amount.negate();
                String cardKey = getFields("LedgerCardMerchant").get(i);
                boolean event = form == ExternalIn && !input.readText(cardKey).isBlank();
                if (event)
                {
                    warnings.add("Verify event income inferred from " + cardKey +
                                 " because the template lookup is invalid");
                    amounts.put(getFields("TransferExternalEventIn").get(row), amount);
                    events = events.add(amount);
                }
                else
                {
                    amounts.put(getFields(prefix).get(row), amount);
                    total = total.add(amount);
                }
                if (remittance && !active)
                    warnings.add("Review reversed merchant remittance at " + sources);
                lines.add(form.formatTransferRow(input, i, sources, remittance, event, amount));
                row++;
            }
            amounts.put(prefix + "Total", total);
            if (form == ExternalIn)
                amounts.put("TransferExternalEventInTotal", events);
            lines.add(AccountingRegisters.formatRow(form, "Total", "", "", "", "", "", "", total,
                    form == ExternalIn ? events : null));
        }
        return new AccountingRegisters.RegisterOutput(List.copyOf(lines), Map.copyOf(amounts),
                                                      List.copyOf(warnings));
    }

    /**
     * Merchant remittances use only matching splits. A zero remittance falls back to
     * ordinary transfer selection, so the source list must be empty in that case.
     * @param input named classifications
     * @param ledger signed split values
     * @param index zero-based ledger position
     * @param merchantOnly restrict the sum to merchant remittance expenses
     * @param sources contributing input names
     * @return signed total before the outgoing form reverses its sign
     */
    private static BigDecimal sumInstrumentSplits(AccountingSchedules input, Map<String, BigDecimal> ledger,
                                                  int index, boolean merchantOnly, StringJoiner sources)
    {
        var value = ZERO;
        var keys = new ArrayList<String>();
        for (int part = 1; part <= 4; part++)
        {
            String split = "Split" + part;
            if (merchantOnly && !input.matchesSetting(getFields(split + "Expense").get(index),
                                                      "ExpenseLabelMerchantRemittance"))
                continue;
            var signed = ledger.get(getFields(split + "Signed").get(index));
            if (signed.signum() != 0)
                keys.add(getFields(split + "Amount").get(index));
            value = value.add(signed);
        }
        if (!merchantOnly || value.signum() != 0)
            keys.forEach(sources::add);
        return value;
    }

    /**
     * Uses the original check date for receipts and the issue date for payments.
     * @param input named transaction metadata
     * @param index zero-based ledger position
     * @param sources contributing splits
     * @param remittance whether the merchant replaces the check reference
     * @param event whether the receipt belongs in the event column
     * @param amount signed presentation amount
     * @return tab-separated detail with recognition timing preserved
     */
    private String formatTransferRow(AccountingSchedules input, int index, StringJoiner sources,
                                     boolean remittance, boolean event, BigDecimal amount)
    {
        String party = input.readText(getFields("LedgerPayee").get(index));
        String reference =
                input.readText(getFields(remittance ? "LedgerCardMerchant" : "LedgerReference").get(index));
        if (this == ExternalOut && (remittance || (!party.isBlank() &&
                getFields("CorporateAlias").stream().map(input::readText).anyMatch(party::equals))))
        {
            if (!input.readText("CorporateRecipient").isBlank())
                party = input.readText("CorporateRecipient");
            if (remittance)
                party += " - NMR Through " + reference;
        }
        String reason = input.readText(getFields("LedgerNotes").get(index));
        String budget = input.readText(getFields("LedgerBudgetItem").get(index));
        if (!budget.isBlank())
            reason += " -" + budget;
        if (!budget.endsWith(Integer.toString(input.year)))
            reason += " (" + input.year + ")";
        return AccountingRegisters.formatRow(this, sources, input.readText("BranchName"), party, reference,
                input.readDate(getFields(incoming ? "LedgerParty" : "LedgerIssueDate").get(index)),
                input.readText(getFields("LedgerRecognitionTiming").get(index)), reason,
                event ? null : amount, event ? amount : null);
    }
}
