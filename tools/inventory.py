"""Build a value-free architecture index for workbook revision 2026-03."""
import sys, re, zipfile, collections, csv
from pathlib import Path
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
resources = root/'src/main/resources'
book = zipfile.ZipFile(sys.argv[1])
def read_xml(name):
    """Parse an XML part under xl after removing its default namespace."""
    return ET.fromstring(re.sub(b' xmlns="[^"]+"', b'', book.read('xl/'+name+'.xml')))

sheets = [s.get('name') for s in read_xml('workbook').find('sheets')]
fills = [int(x.get('fillId','0')) for x in read_xml('styles').find('cellXfs')]
owners = ['help','organization','appointments','committee','instruments','asset-items',
          'liability-items','banking','property','budgets','journal','balance','income',
          'support','query','annual','supplies','instruments','funds','notes']
reports = {'BalanceStmt','IncomeStmt','AllChecksTfrs','FundTransfers','WorkbookSummary','TransactionsList'}
assert len(sheets)==20 and sheets[10]=='Ledger' and sheets[-1]=='Notes'
address = re.compile(r'([A-Z]+)([0-9]+)')
def get_column_number(c):
    """Convert column letters to one-based coordinates for range comparisons."""
    n=0
    for ch in c: n=n*26+ord(ch)-64
    return n

def parse_spans(nodes, attr):
    """Convert space-separated worksheet areas into inclusive numeric rectangles."""
    result=[]
    for node in nodes:
        for area in node.get(attr,'').split():
            ends=area.replace('$','').split(':')
            a,b=map(address.fullmatch,(ends[0],ends[-1]))
            result.append((get_column_number(a[1]),int(a[2]),get_column_number(b[1]),int(b[2])))
    return result

quotes=re.compile(r'"(?:[^"]|"")*"')
cross=re.compile(r"(?:'([^']+)'|([A-Za-z0-9_]+))!")
functions=re.compile(r'([A-Z]+)\(')
def classify_cell(sheet,c,r,kind,blue,valid,formula):
    """Infer cell responsibilities from the sheet, address, content, fill and validation evidence."""
    key=c+str(r)
    tags=set()
    evidence=set()
    owner=owners[sheets.index(sheet)]
    refs=set()
    if valid: tags.add('validation'); evidence.add('dropdown')
    if formula:
        tags.add('derived')
        code=quotes.sub('',formula)
        refs={a or b for a,b in cross.findall(code)}.intersection(sheets)
        fn=set(functions.findall(code.upper()))
        if fn & {'IF','SWITCH','IFERROR','IFS','CHOOSE'}:
            tags.add('branch')
        if fn & {'INDIRECT','OFFSET','ADDRESS','ROW','COLUMN'}:
            tags.add('infrastructure')
        if fn & {'INDIRECT','OFFSET'}: evidence.add('dynamic')
        if fn & {'VLOOKUP','HLOOKUP','MATCH','INDEX'}: tags.add('lookup')
        if fn & {'ROUND','SUM','SUMIF','SUMIFS','COUNTIF','COUNTIFS','ROUNDUP'}:
            tags.add('rule')
        if '"' in formula: evidence.add('text-literal')
        if re.search(r'(?<![A-Za-z0-9_$])\d+',code): evidence.add('number-literal')
        if '#REF!' in code: evidence.add('broken')
        if sheet in reports or (sheet=='Summary' and get_column_number(c)<=9): tags.add('output')
        if sheet=='WorkbookTables': tags.add('infrastructure')
        if sheet=='Ledger' and r>=9:
            if get_column_number('FK')<=get_column_number(c)<=get_column_number('HI'):
                tags.update(['validation','controller-candidate'])
            elif c in ('U','V','W','X','HW','AO','AR','BO','BR','CO','CR','DO','DR'):
                tags.add('rule')
        if sheet=='Accounts' and 'SWITCH' in fn: tags.add('controller-candidate')
        if sheet=='Summary' and key=='I3': tags.add('display')
        if (sheet,key) in [('BalanceStmt','J37'),('IncomeStmt','H47')]:
            tags.update(['validation','rule'])
        if 'branch' in tags and not tags.intersection({'validation','rule','controller-candidate'}):
            tags.add('review-branch')
    elif sheet=='Summary' and key in ('H6','H7'):
        tags.update(['input','controller','parameter']); owner='report-request'
    elif sheet=='Summary' and key=='T10':
        tags.update(['configuration','policy','persist']); owner='accounting-policy'
    elif sheet=='Summary' and key in ('D6','D7','D8','D9','H8'):
        tags.update(['configuration','input','persist'])
    elif sheet=='TransactionsList' and c=='F' and 6<=r<=13:
        tags.update(['input','controller','parameter']); owner='report-request'
    elif sheet=='Ledger' and 9<=r<=608 and (c in 'DEFGHIJKLMNOQ' and len(c)==1 or re.fullmatch('[ABCD][HIJK]',c)):
        tags.update(['input','persist']); evidence.add('transaction-field')
        if c=='E':
            owner='settlement'
            if kind=='text': tags.add('review'); evidence.add('date-as-text')
    elif sheet=='Accounts' and c=='B' and r in range(14,150,15):
        tags.update(['input','configuration','persist'])
    elif sheet=='Ledger' and c=='A' and r==9:
        tags.update(['constant-candidate','review'])
    elif sheet=='Notes':
        tags.update(['input-candidate','persist-candidate'])
    elif blue or valid:
        tags.add('input-candidate')
        if blue: evidence.add('blue')
        if sheet in reports or sheet=='WorkbookTables': tags.add('review')
        else: tags.add('persist-candidate')
    elif kind=='blank':
        tags.update(['layout','review'])
    elif sheet=='Summary' and ((c in ('Y','AB') and 16<=r<=(36 if c=='Y' else 44))
            or key in ('AE20','AE21','AE22','AE25','AH16','AH17','AI5','AI6','AI7','AI8')):
        tags.update(['configuration','reference']); owner='classification'
    elif sheet=='Summary' and c=='S' and 7<=r<=10:
        tags.add('constant'); owner='period'
    elif sheet=='Summary' and get_column_number(c)>=18:
        tags.update(['configuration','reference-candidate','review'])
    elif kind=='text':
        tags.add('display-candidate')
        if sheet!='Instructions': tags.add('review')
    else: tags.update(['constant-candidate','review'])
    return (owner,kind,','.join(sorted(tags)),','.join(sorted(evidence)),','.join(sorted(refs)))

catalog=iter(open(resources/'formulas.tsv',encoding='utf8'))
stats=[]
edges=collections.Counter()
with open(resources/'architecture.tsv','w',encoding='utf8',newline='') as out:
    writer=csv.writer(out,delimiter='\t',lineterminator='\n')
    writer.writerow('sheet column first last owner kind roles evidence references'.split())
    for i,sheet in enumerate(sheets,1):
        page=read_xml('worksheets/sheet'+str(i))
        ranges=parse_spans(page.iter('dataValidation'),'sqref')
        valid=set()
        for x,y,u,v in ranges:
            valid.update((a,b) for a in range(x,u+1) for b in range(y,v+1))
        runs=collections.defaultdict(list)
        counts=collections.Counter()
        for cell in page.iter('c'):
            addr=cell.get('r')
            c,row=address.fullmatch(addr).groups()
            r=int(row)
            code=None
            if cell.find('f') is not None:
                name,code=next(catalog).rstrip('\n').split('\t',1)
                assert name==sheet+'!'+addr and code.startswith('='),name
                kind='formula'
            elif cell.find('v') is None and cell.find('is') is None: kind='blank'
            elif cell.get('t') in ('s','str','inlineStr'): kind='text'
            else: kind='scalar'
            token=(get_column_number(c),r)
            info=classify_cell(sheet,c,r,kind,fills[int(cell.get('s','0'))] in (9,10),token in valid,code)
            valid.discard(token)
            counts.update(['cells',kind]+info[2].split(',')+info[3].split(','))
            for ref in info[4].split(','):
                if ref and ref!=sheet: edges[sheet,ref]+=1
            group=runs[c]
            if group and group[-1][1]+1==r and group[-1][2]==info: group[-1][1]=r
            else: group.append([r,r,info])
        if valid: raise ValueError((sheet,len(valid),'validation targets without cells'))
        for c,groups in runs.items():
            for start,end,info in groups: writer.writerow([sheet,c,start,end,*(x or '-' for x in info)])
        stats.append((sheet,counts))
        print(sheet,counts['cells'],counts['formula'],flush=True)
        del page
assert next(catalog,None) is None
with open(root/'docs/inventory-counts.tsv','w') as out:
    fields=sorted(set().union(*(set(x) for _,x in stats))-{''})
    print('sheet',*fields,sep='\t',file=out)
    for name,x in stats+[('Total',sum((x for _,x in stats),collections.Counter()))]:
        print(name,*(x[k] for k in fields),sep='\t',file=out)
with open(root/'docs/sheet-dependencies.tsv','w') as out:
    print('consumer','source','formula_count',sep='\t',file=out)
    for pair,n in sorted(edges.items()): print(*pair,n,sep='\t',file=out)
