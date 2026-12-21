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

sheets = [sheet_node.get('name') for sheet_node in read_xml('workbook').find('sheets')]
fills = [int(style.get('fillId','0')) for style in read_xml('styles').find('cellXfs')]
owners = ['help','organization','appointments','committee','instruments','asset-items',
          'liability-items','banking','property','budgets','journal','balance','income',
          'support','query','annual','supplies','instruments','funds','notes']
reports = {'BalanceStmt','IncomeStmt','AllChecksTfrs','FundTransfers','WorkbookSummary','TransactionsList'}
assert len(sheets)==20 and sheets[10]=='Ledger' and sheets[-1]=='Notes'
address = re.compile(r'([A-Z]+)([0-9]+)')
def get_column_number(column):
    """Convert column letters to one-based coordinates for range comparisons."""
    column_number=0
    for letter in column: column_number=column_number*26+ord(letter)-64
    return column_number

def parse_spans(nodes, attribute):
    """Convert space-separated worksheet areas into inclusive numeric rectangles."""
    result=[]
    for node in nodes:
        for area in node.get(attribute,'').split():
            ends=area.replace('$','').split(':')
            first_cell,last_cell=map(address.fullmatch,(ends[0],ends[-1]))
            result.append((get_column_number(first_cell[1]),int(first_cell[2]),get_column_number(last_cell[1]),int(last_cell[2])))
    return result

quotes=re.compile(r'"(?:[^"]|"")*"')
cross=re.compile(r"(?:'([^']+)'|([A-Za-z0-9_]+))!")
functions=re.compile(r'([A-Z]+)\(')
def classify_cell(sheet,column,row_number,kind,blue,valid,formula):
    """Infer cell responsibilities from the sheet, address, content, fill and validation evidence."""
    key=column+str(row_number)
    tags=set()
    evidence=set()
    owner=owners[sheets.index(sheet)]
    referenced_sheets=set()
    if valid: tags.add('validation'); evidence.add('dropdown')
    if formula:
        tags.add('derived')
        code=quotes.sub('',formula)
        referenced_sheets={quoted_sheet or plain_sheet for quoted_sheet,plain_sheet in cross.findall(code)}.intersection(sheets)
        function_names=set(functions.findall(code.upper()))
        if function_names & {'IF','SWITCH','IFERROR','IFS','CHOOSE'}:
            tags.add('branch')
        if function_names & {'INDIRECT','OFFSET','ADDRESS','ROW','COLUMN'}:
            tags.add('infrastructure')
        if function_names & {'INDIRECT','OFFSET'}: evidence.add('dynamic')
        if function_names & {'VLOOKUP','HLOOKUP','MATCH','INDEX'}: tags.add('lookup')
        if function_names & {'ROUND','SUM','SUMIF','SUMIFS','COUNTIF','COUNTIFS','ROUNDUP'}:
            tags.add('rule')
        if '"' in formula: evidence.add('text-literal')
        if re.search(r'(?<![A-Za-z0-9_$])\d+',code): evidence.add('number-literal')
        if '#REF!' in code: evidence.add('broken')
        if sheet in reports or (sheet=='Summary' and get_column_number(column)<=9): tags.add('output')
        if sheet=='WorkbookTables': tags.add('infrastructure')
        if sheet=='Ledger' and row_number>=9:
            if get_column_number('FK')<=get_column_number(column)<=get_column_number('HI'):
                tags.update(['validation','controller-candidate'])
            elif column in ('U','V','W','X','HW','AO','AR','BO','BR','CO','CR','DO','DR'):
                tags.add('rule')
        if sheet=='Accounts' and 'SWITCH' in function_names: tags.add('controller-candidate')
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
    elif sheet=='TransactionsList' and column=='F' and 6<=row_number<=13:
        tags.update(['input','controller','parameter']); owner='report-request'
    elif sheet=='Ledger' and 9<=row_number<=608 and (column in 'DEFGHIJKLMNOQ' and len(column)==1
            or re.fullmatch('[ABCD][HIJK]',column)):
        tags.update(['input','persist']); evidence.add('transaction-field')
        if column=='E':
            owner='settlement'
            if kind=='text': tags.add('review'); evidence.add('date-as-text')
    elif sheet=='Accounts' and column=='B' and row_number in range(14,150,15):
        tags.update(['input','configuration','persist'])
    elif sheet=='Ledger' and column=='A' and row_number==9:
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
    elif sheet=='Summary' and ((column in ('Y','AB') and 16<=row_number<=(36 if column=='Y' else 44))
            or key in ('AE20','AE21','AE22','AE25','AH16','AH17','AI5','AI6','AI7','AI8')):
        tags.update(['configuration','reference']); owner='classification'
    elif sheet=='Summary' and column=='S' and 7<=row_number<=10:
        tags.add('constant'); owner='period'
    elif sheet=='Summary' and get_column_number(column)>=18:
        tags.update(['configuration','reference-candidate','review'])
    elif kind=='text':
        tags.add('display-candidate')
        if sheet!='Instructions': tags.add('review')
    else: tags.update(['constant-candidate','review'])
    return (owner,kind,','.join(sorted(tags)),','.join(sorted(evidence)),','.join(sorted(referenced_sheets)))

catalog=iter(open(resources/'formulas.tsv',encoding='utf8'))
stats=[]
edges=collections.Counter()
with open(resources/'architecture.tsv','w',encoding='utf8',newline='') as output_file:
    writer=csv.writer(output_file,delimiter='\t',lineterminator='\n')
    writer.writerow('sheet column first last owner kind roles evidence references'.split())
    for sheet_number,sheet in enumerate(sheets,1):
        page=read_xml('worksheets/sheet'+str(sheet_number))
        ranges=parse_spans(page.iter('dataValidation'),'sqref')
        valid=set()
        for first_column,first_row,last_column,last_row in ranges:
            valid.update((column_number,row_number)
                         for column_number in range(first_column,last_column+1)
                         for row_number in range(first_row,last_row+1))
        runs=collections.defaultdict(list)
        counts=collections.Counter()
        for cell in page.iter('c'):
            cell_address=cell.get('r')
            column,row_text=address.fullmatch(cell_address).groups()
            row_number=int(row_text)
            code=None
            if cell.find('f') is not None:
                name,code=next(catalog).rstrip('\n').split('\t',1)
                assert name==sheet+'!'+cell_address and code.startswith('='),name
                kind='formula'
            elif cell.find('v') is None and cell.find('is') is None: kind='blank'
            elif cell.get('t') in ('s','str','inlineStr'): kind='text'
            else: kind='scalar'
            token=(get_column_number(column),row_number)
            classification=classify_cell(sheet,column,row_number,kind,fills[int(cell.get('s','0'))] in (9,10),token in valid,code)
            valid.discard(token)
            counts.update(['cells',kind]+classification[2].split(',')+classification[3].split(','))
            for referenced_sheet in classification[4].split(','):
                if referenced_sheet and referenced_sheet!=sheet: edges[sheet,referenced_sheet]+=1
            group=runs[column]
            if group and group[-1][1]+1==row_number and group[-1][2]==classification: group[-1][1]=row_number
            else: group.append([row_number,row_number,classification])
        if valid: raise ValueError((sheet,len(valid),'validation targets without cells'))
        for column,groups in runs.items():
            for start,end,classification in groups:
                writer.writerow([sheet,column,start,end,
                                 *(attribute or '-' for attribute in classification)])
        stats.append((sheet,counts))
        print(sheet,counts['cells'],counts['formula'],flush=True)
        del page
assert next(catalog,None) is None
with open(root/'docs/inventory-counts.tsv','w') as output_file:
    fields=sorted(set().union(*(set(sheet_counts) for _,sheet_counts in stats))-{''})
    print('sheet',*fields,sep='\t',file=output_file)
    for name,sheet_counts in stats+[('Total',sum((sheet_counts for _,sheet_counts in stats),collections.Counter()))]:
        print(name,*(sheet_counts[metric] for metric in fields),sep='\t',file=output_file)
with open(root/'docs/sheet-dependencies.tsv','w') as output_file:
    print('consumer','source','formula_count',sep='\t',file=output_file)
    for pair,dependency_count in sorted(edges.items()): print(*pair,dependency_count,sep='\t',file=output_file)
