from backtrace import FormulaTrace
from decimal import Decimal
from datetime import date,timedelta
import argparse

parser=argparse.ArgumentParser(description="Isolate the outstanding payment branch with one statement date treated as blank")
parser.add_argument('workbook')
parser.add_argument('--blank-row',type=int,required=True)
args=parser.parse_args()
if not 9<=args.blank_row<=608:
    parser.error("Ledger row must be 9 through 608")
trace=FormulaTrace(args.workbook)
def read_value(cell_key):
    """Read a cached workbook value, treating missing cells as empty text."""
    return trace.book.read_cell(cell_key)[0] or ''
def read_amount(cell_key):
    """Convert a cached amount to decimal with zero for blanks."""
    return Decimal(read_value(cell_key) or '0')
def read_date(cell_key):
    """Read an Excel serial as a date, leaving absent dates unset."""
    return date(1899,12,30)+timedelta(days=int(read_amount(cell_key))) if read_value(cell_key) else None
reporting_year=int(read_amount('Summary!H6'))
cutoff_month=3*int(read_amount('Summary!H7'))
current_timing=read_value('Summary!AE25')
selected=[]
for ledger_row in range(9, 609):
    def build_ledger_key(column):
        """Build a ledger address for the row currently under review."""
        return 'Ledger!' + column + str(ledger_row)

    issue_date = read_date(build_ledger_key('D'))
    if (not issue_date or issue_date.year != reporting_year or issue_date.month > cutoff_month
            or read_value(build_ledger_key('K')) != current_timing):
        continue
    if (read_value(build_ledger_key('AI')) == read_value('Summary!Y35')
            or read_value(build_ledger_key('AJ')) == read_value('Summary!AB43')):
        continue
    split_amounts = [
        (-1 if read_value(build_ledger_key(split_column + 'J')) else 1)
        * read_amount(build_ledger_key(split_column + 'H'))
        for split_column in 'ABCD'
    ]
    if sum(signed_amount for split_column, signed_amount in zip('ABCD', split_amounts)
           if read_value(build_ledger_key(split_column + 'J')) == read_value('Summary!AB42')):
        continue
    clearing_date = None if ledger_row == args.blank_row else read_date(build_ledger_key('E'))
    if sum(split_amounts) and (not clearing_date or clearing_date.year != reporting_year
                               or clearing_date.month > cutoff_month):
        selected.append((ledger_row, sum(split_amounts)))
print('Selected ledger rows and signed amounts', selected)
outstanding = sum(payment_amount for _, payment_amount in selected if payment_amount < 0)
for opening_row in range(14, 34):
    opening_amount = read_amount('Outstanding!K' + str(opening_row))
    if opening_amount >= 0:
        continue
    resolution_date = read_date('Outstanding!L' + str(opening_row)) or read_date('Outstanding!F' + str(opening_row))
    if not resolution_date or resolution_date.month > cutoff_month:
        outstanding += opening_amount
print('closing outstanding', outstanding)
balance_sheet = 'BalanceStmt!'
cash_adjustment = outstanding - read_amount(balance_sheet + 'I8')
print('cash', read_amount(balance_sheet + 'I12') + cash_adjustment,
      'net worth', read_amount(balance_sheet + 'I33') + cash_adjustment,
      'net change', read_amount(balance_sheet + 'J35') + cash_adjustment,
      'residual', read_amount(balance_sheet + 'J35') + cash_adjustment - read_amount(balance_sheet + 'J36'))
