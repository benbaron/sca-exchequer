from backtrace import FormulaTrace
from decimal import Decimal as D
from datetime import date,timedelta
import argparse

parser=argparse.ArgumentParser(description="Isolate the outstanding payment branch with one statement date treated as blank")
parser.add_argument('workbook')
parser.add_argument('--blank-row',type=int,required=True)
args=parser.parse_args()
if not 9<=args.blank_row<=608:
    parser.error("Ledger row must be 9 through 608")
t=FormulaTrace(args.workbook)
def read_value(k):
    """Read a cached workbook value, treating missing cells as empty text."""
    return t.book.read_cell(k)[0] or ''
def read_amount(k):
    """Convert a cached amount to decimal with zero for blanks."""
    return D(read_value(k) or '0')
def read_date(k):
    """Read an Excel serial as a date, leaving absent dates unset."""
    return date(1899,12,30)+timedelta(days=int(read_amount(k))) if read_value(k) else None
year=int(read_amount('Summary!H6'))
month=3*int(read_amount('Summary!H7'))
now=read_value('Summary!AE25')
selected=[]
for n in range(9,609):
 def build_ledger_key(c):
     """Build a ledger address for the row currently under review."""
     return 'Ledger!'+c+str(n)
 d=read_date(build_ledger_key('D'))
 if not d or d.year!=year or d.month>month or read_value(build_ledger_key('K'))!=now:continue
 if read_value(build_ledger_key('AI'))==read_value('Summary!Y35') or read_value(build_ledger_key('AJ'))==read_value('Summary!AB43'):continue
 amounts=[(-1 if read_value(build_ledger_key(p+'J')) else 1)*read_amount(build_ledger_key(p+'H')) for p in 'ABCD']
 if sum(a for p,a in zip('ABCD',amounts) if read_value(build_ledger_key(p+'J'))==read_value('Summary!AB42')):continue
 clear=None if n==args.blank_row else read_date(build_ledger_key('E'))
 if sum(amounts) and (not clear or clear.year!=year or clear.month>month):selected.append((n,sum(amounts)))
print('Selected ledger rows and signed amounts',selected)
outstanding=sum(x for _,x in selected if x<0)
for n in range(14,34):
 amt=read_amount('Outstanding!K'+str(n))
 if amt>=0:continue
 clear=read_date('Outstanding!L'+str(n)) or read_date('Outstanding!F'+str(n))
 if not clear or clear.month>month:outstanding+=amt
print('closing outstanding',outstanding)
b='BalanceStmt!'
delta=outstanding-read_amount(b+'I8')
print('cash',read_amount(b+'I12')+delta,'net worth',read_amount(b+'I33')+delta,'net change',read_amount(b+'J35')+delta,'residual',read_amount(b+'J35')+delta-read_amount(b+'J36'))
