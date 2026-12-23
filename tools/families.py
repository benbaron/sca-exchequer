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
    def shift_reference(reference_match):
        """Rewrite a matched relative row while preserving quoted text and sheet names."""
        if not reference_match[1]:
            return reference_match[0]
        return f'{reference_match[1]}[{int(reference_match[2])-row:+}]'
    return TOKEN.sub(shift_reference, expression)

def classify_role(sheet, column, row, formula):
    """Assign a formula role using its location, expression and known template exceptions."""
    if '#REF!' in formula:
        return 'broken'
    if sheet == 'Ledger':
        if column=='FE' and row==2: return 'message-routing'
        if column=='FK' and row==4: return 'review-selection'
        if 9 <= row <= 608:
            if column in ('U','AC','FP','FU','GE','GI','GK','GN') and any(
                    reference_match[1] in ('E','$E') and int(reference_match[2])!=row
                    for reference_match in TOKEN.finditer(formula)):
                return 'cross-row-review'
            if 'FE' <= column <= 'HI' and len(column)==2:
                return 'validation'
            if column=='HJ': return 'validation-summary'
            if column in ('HR','HS'): return 'query-selection' if column=='HR' else 'row-navigation'
            if column in ('U','V','W','X','HT','HW','HO','AO','AR','BO','BR','CO','CR','DO','DR'):
                return 'accounting-rule'
        if row==4 and column=='HJ': return 'review-selection'
        if row==4 and column=='FP': return 'validation-summary'
    if sheet=='Accounts' and column=='X' and 'SWITCH(' in formula: return 'period-selection'
    if (sheet,column,row) in [('BalanceStmt','J',37),('IncomeStmt','H',47)]: return 'reconciliation'
    if sheet=='Summary' and column=='I' and row==3: return 'presentation'
    if sheet=='Outstanding' and column in ('P','Q') and row==41: return 'row-navigation'
    code=re.sub(r'"(?:[^"]|"")*"','',formula)
    if re.search(r'\b(INDIRECT|OFFSET)\(',code): return 'dynamic-review'
    if re.search(r'\b(IF|IFERROR|SWITCH|CHOOSE|IFS)\(',code): return 'branch-review'
    if re.search(r'\b(SUM|SUMIFS?|COUNTIFS?|ROUND)\(',code): return 'aggregate-candidate'
    if re.search(r'\b(VLOOKUP|HLOOKUP|MATCH|INDEX)\(',code): return 'lookup-candidate'
    return 'other-review'

def main():
    """Group formulas by normalized pattern and emit the family catalog with row spans."""
    families=defaultdict(list)
    with (DATA/'formulas.tsv').open(encoding='utf8') as catalog_file:
        for line in catalog_file:
            key,formula=line.rstrip('\n').split('\t',1)
            sheet,address=key.split('!')
            column,row_number=CELL.fullmatch(address).groups()
            row_number=int(row_number)
            families[sheet,column,classify_role(sheet,column,row_number,formula),
                     normalize_formula(formula,row_number)].append(row_number)
    counts=Counter()
    with (DATA/'families.tsv').open('w',newline='',encoding='utf8') as families_file:
        writer=csv.writer(families_file,delimiter='\t',lineterminator='\n')
        writer.writerow(['sheet','column','role','sample','count','rows'])
        for (sheet,column,label,_),rows in families.items():
            spans=[]
            for row_number in rows:
                if not spans or row_number!=spans[-1][1]+1: spans.append([row_number,row_number])
                else: spans[-1][1]=row_number
            writer.writerow([sheet,column,label,column+str(rows[0]),len(rows),
                             ','.join(str(first_row) if first_row==last_row else f'{first_row}-{last_row}'
                                      for first_row,last_row in spans)])
            counts[label]+=len(rows)
    print(len(families),sum(counts.values()),counts)

if __name__=='__main__':
    main()
