from backtrace import Trace
from decimal import Decimal as D
from datetime import date,timedelta
import argparse

parser=argparse.ArgumentParser(description="Isolate the outstanding payment branch with one statement date treated as blank")
parser.add_argument('workbook')
parser.add_argument('--blank-row',type=int,required=True)
args=parser.parse_args()
if not 9<=args.blank_row<=608:
    parser.error("Ledger row must be 9 through 608")
t=Trace(args.workbook)
def val(k):
    """Read a cached workbook value, treating missing cells as empty text."""
    return t.book.read(k)[0] or ''
def num(k):
    """Convert a cached amount to decimal with zero for blanks."""
    return D(val(k) or '0')
def day(k):
    """Read an Excel serial as a date, leaving absent dates unset."""
    return date(1899,12,30)+timedelta(days=int(num(k))) if val(k) else None
year=int(num('Summary!H6'))
month=3*int(num('Summary!H7'))
now=val('Summary!AE25')
selected=[]
for n in range(9,609):
 def key(c):
     """Build a ledger address for the row currently under review."""
     return 'Ledger!'+c+str(n)
 d=day(key('D'))
 if not d or d.year!=year or d.month>month or val(key('K'))!=now:continue
 if val(key('AI'))==val('Summary!Y35') or val(key('AJ'))==val('Summary!AB43'):continue
 amounts=[(-1 if val(key(p+'J')) else 1)*num(key(p+'H')) for p in 'ABCD']
 if sum(a for p,a in zip('ABCD',amounts) if val(key(p+'J'))==val('Summary!AB42')):continue
 clear=None if n==args.blank_row else day(key('E'))
 if sum(amounts) and (not clear or clear.year!=year or clear.month>month):selected.append((n,sum(amounts)))
print('Selected ledger rows and signed amounts',selected)
outstanding=sum(x for _,x in selected if x<0)
for n in range(14,34):
 amt=num('Outstanding!K'+str(n))
 if amt>=0:continue
 clear=day('Outstanding!L'+str(n)) or day('Outstanding!F'+str(n))
 if not clear or clear.month>month:outstanding+=amt
print('closing outstanding',outstanding)
b='BalanceStmt!'
delta=outstanding-num(b+'I8')
print('cash',num(b+'I12')+delta,'net worth',num(b+'I33')+delta,'net change',num(b+'J35')+delta,'residual',num(b+'J35')+delta-num(b+'J36'))
