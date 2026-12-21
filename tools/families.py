"""Group vertically copied formulas without erasing absolute cells or literals."""
import csv
import re
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / 'src/main/resources'
TOKEN = re.compile(r'''"(?:[^"]|"")*"|'(?:[^']|'')*'|(?<![\w.$])(\$?[A-Z]{1,3})([1-9][0-9]*)(?![\w(!])''')
CELL = re.compile(r'([A-Z]+)([0-9]+)')
def normalize_formula(expression, row):
    """Express relative row references as offsets so vertically copied formulas group together."""
    def shift_reference(m):
        """Rewrite a matched relative row while preserving quoted text and sheet names."""
        if not m[1]:
            return m[0]
        return f'{m[1]}[{int(m[2])-row:+}]'
    return TOKEN.sub(shift_reference, expression)

def classify_role(sheet, col, row, expr):
    """Assign a formula role using its location, expression and known template exceptions."""
    if '#REF!' in expr:
        return 'broken'
    if sheet == 'Ledger':
        if col=='FE' and row==2: return 'message-routing'
        if col=='FK' and row==4: return 'review-selection'
        if 9 <= row <= 608:
            if col in ('U','AC','FP','FU','GE','GI','GK','GN') and any(
                    m[1] in ('E','$E') and int(m[2])!=row for m in TOKEN.finditer(expr)):
                return 'cross-row-review'
            if 'FE' <= col <= 'HI' and len(col)==2:
                return 'validation'
            if col=='HJ': return 'validation-summary'
            if col in ('HR','HS'): return 'query-selection' if col=='HR' else 'row-navigation'
            if col in ('U','V','W','X','HT','HW','HO','AO','AR','BO','BR','CO','CR','DO','DR'):
                return 'accounting-rule'
        if row==4 and col=='HJ': return 'review-selection'
        if row==4 and col=='FP': return 'validation-summary'
    if sheet=='Accounts' and col=='X' and 'SWITCH(' in expr: return 'period-selection'
    if (sheet,col,row) in [('BalanceStmt','J',37),('IncomeStmt','H',47)]: return 'reconciliation'
    if sheet=='Summary' and col=='I' and row==3: return 'presentation'
    if sheet=='Outstanding' and col in ('P','Q') and row==41: return 'row-navigation'
    code=re.sub(r'"(?:[^"]|"")*"','',expr)
    if re.search(r'\b(INDIRECT|OFFSET)\(',code): return 'dynamic-review'
    if re.search(r'\b(IF|IFERROR|SWITCH|CHOOSE|IFS)\(',code): return 'branch-review'
    if re.search(r'\b(SUM|SUMIFS?|COUNTIFS?|ROUND)\(',code): return 'aggregate-candidate'
    if re.search(r'\b(VLOOKUP|HLOOKUP|MATCH|INDEX)\(',code): return 'lookup-candidate'
    return 'other-review'

def main():
    """Group formulas by normalized pattern and emit the family catalog with row spans."""
    families=defaultdict(list)
    with (DATA/'formulas.tsv').open(encoding='utf8') as src:
        for line in src:
            key,expr=line.rstrip('\n').split('\t',1)
            sheet,addr=key.split('!')
            col,r=CELL.fullmatch(addr).groups()
            r=int(r)
            families[sheet,col,classify_role(sheet,col,r,expr),normalize_formula(expr,r)].append(r)
    counts=Counter()
    with (DATA/'families.tsv').open('w',newline='',encoding='utf8') as dest:
        writer=csv.writer(dest,delimiter='\t',lineterminator='\n')
        writer.writerow(['sheet','column','role','sample','count','rows'])
        for (sheet,col,label,_),rows in families.items():
            spans=[]
            for r in rows:
                if not spans or r!=spans[-1][1]+1: spans.append([r,r])
                else: spans[-1][1]=r
            writer.writerow([sheet,col,label,col+str(rows[0]),len(rows),
                             ','.join(str(a) if a==b else f'{a}-{b}' for a,b in spans)])
            counts[label]+=len(rows)
    print(len(families),sum(counts.values()),counts)

if __name__=='__main__':
    main()
