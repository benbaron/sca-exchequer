# Officers and submission review

Use the [synthetic return](../examples/submission.txt) to try the commands.
The regular `validate` command remains available for financial checks alone.

## Follow the officer records

The `officers` command prints branch headings and a tab-separated roster.
It includes personal contact details and membership numbers. Keep this output
with the branch's restricted records.

1. The Summary fields identify the branch and reporting quarter.
   `BranchLocation` selects the reporting entity from the template's
   [location table](../src/main/resources/entities.tsv). Repeated locations
   use the first match. The lookup ignores case and accepts ordinary spaces
   in place of nonbreaking spaces.
2. The Exchequers sheet supplies the primary officer and up to three deputies.
   Enter `ExchequerLegalName`, `ExchequerSocietyName`, `ExchequerMembership`
   and `ExchequerExpiry` once. The committee row reuses those values.
   Membership identifiers from properties files retain leading zeros.
3. The FinancialCommittee sheet supplies the Seneschal and up to 18 additional
   members. Numbered slots may have gaps. Use `CommitteeSetup=Open` for paid
   members in good standing present at a business meeting or `CommitteeSetup=Listed`
   for the officers specified by branch policy. The template's full selection
   text also works. A listed committee with no additional officers prompts review.
4. The BalanceStmt captions follow the two legal names. A missing legal name
   is flagged separately so that an instruction cannot become a person's name.

## Review a return

The `submission` command combines [financial validation](VALIDATION.md) with
personnel and signing checks. It prints field names and findings without the roster.
The sample omits `ExchequerSignature`, `ExchequerSignedDate`,
`SeneschalSignature` and `SeneschalSignedDate`. Each omission is reported
individually. Record actual signing evidence only after the officers sign.

The Java review uses quarter end as the comparison date. Earlier membership
expiry and signing dates prompt review. Missing membership details, office
email or optional role titles also prompt review. These are local review
choices. They do not establish eligibility or a new SCA policy. Dates accept
ISO calendar dates or integral Excel date serials.

Exit code 2 indicates errors or missing required entries. Code 1 indicates
review findings only. Code 0 means no implemented check found an issue.
The program checks only the presence of signature entries and their dates.
It cannot verify identity, signatures or the contents of an attachment.

## Manual completion

Prepare the report tabs for signing. The workbook recommends the Transactions
List for printing ledger activity. Verify that both the Seneschal and Exchequer
have signed every financial report. Confirm the accepted signature format,
delivery method and deadline with the Kingdom Exchequer. Neither command
signs or sends a return.
