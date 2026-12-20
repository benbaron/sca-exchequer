"""Read-only backward trace of the 2026-03 catalog. Python 3.10+, standard library."""
import argparse
import csv
import re
import zipfile
import xml.etree.ElementTree as ET
from functools import lru_cache
from pathlib import Path

DATA = Path(__file__).resolve().parents[1]/'src/main/resources'
CELL = r'[A-Z]{1,3}[1-9][0-9]*'
SHEET = r"(?:'[^']+'|[A-Za-z_][A-Za-z0-9_.]*)!"
REF = re.compile(r'(?<![A-Za-z0-9_.])('+SHEET+r')?('+CELL+r')(?::('+CELL+r'))?(?![A-Za-z0-9_(!])')
STRING = re.compile(r'"(?:[^"]|"")*"')
DYNAMIC = re.compile(r'INDIRECT\(([^()]*)\)',re.I)
NS = '{http://schemas.openxmlformats.org/spreadsheetml/2006/main}'

def split(cell):
    """Split an uppercase A1 address into column letters and a one-based row."""
    col,row = re.fullmatch(r'([A-Z]+)([0-9]+)',cell).groups()
    return col,int(row)

def column(col):
    """Convert Excel column letters to a one-based column number."""
    n=0
    for c in col:
        n=n*26+ord(c)-64
    return n

def parents(sheet, formula):
    """Yield qualified cell and range references while ignoring quoted formula strings."""
    code=STRING.sub(' ',formula).replace('$','')
    for m in REF.finditer(code):
        name=m[1][:-1].strip("'") if m[1] else sheet
        yield name+'!'+m[2]+(':'+m[3] if m[3] else '')

def covers(edge, target):
    """Check whether a dependency names the target or contains it within a same-sheet range."""
    if ':' not in edge:
        return edge==target
    sheet,area=edge.split('!')
    owner,key=target.split('!')
    if sheet!=owner:
        return False
    (a,x),(b,y)=map(split,area.split(':'))
    c,r=split(key)
    return column(a)<=column(c)<=column(b) and x<=r<=y

class Workbook:
    def __init__(self,path,sheets):
        """Open the workbook, verify sheet order and load shared strings and fill identifiers."""
        self.zip=zipfile.ZipFile(path)
        self.sheets=[s.get('name') for s in ET.fromstring(self.zip.read('xl/workbook.xml')).iter(NS+'sheet')]
        if self.sheets!=sheets:
            raise ValueError('Expected reference worksheet order')
        self.shared=[''.join(x.itertext()) for x in ET.fromstring(self.zip.read('xl/sharedStrings.xml'))]
        styles=ET.fromstring(self.zip.read('xl/styles.xml'))
        self.fills=[int(x.get('fillId','0')) for x in styles.find(NS+'cellXfs')]

    @lru_cache(maxsize=4)
    def page(self,sheet):
        """Cache worksheet values, visible blue input hints and formula flags by address."""
        data={}
        hidden=set()
        path='xl/worksheets/sheet%d.xml'%(self.sheets.index(sheet)+1)
        with self.zip.open(path) as stream:
            for _,node in ET.iterparse(stream):
                if node.tag==NS+'col' and node.get('hidden') in ('1','true'):
                    hidden.update(range(int(node.get('min')),int(node.get('max'))+1))
                if node.tag!=NS+'row':
                    continue
                row_hidden=node.get('hidden') in ('1','true')
                for c in node.iter(NS+'c'):
                    v=c.findtext(NS+'v')
                    if c.get('t')=='s' and v:
                        v=self.shared[int(v)]
                    blue=self.fills[int(c.get('s','0'))] in (9,10)
                    if v or blue:
                        key=c.get('r')
                        visible=blue and not row_hidden and column(split(key)[0]) not in hidden
                        data[key]=(v,visible,c.find(NS+'f') is not None)
                node.clear()
        return data

    def read(self,key):
        """Return a cell's value and style and formula flags, using empty defaults for absent cells."""
        sheet,cell=key.split('!')
        return self.page(sheet).get(cell,(None,False,False))

def resolve(sheet,expr,read):
    """Resolve a simple INDIRECT concatenation from literals and cached cells, or return None."""
    pieces=[]
    for term in expr.replace('$','').split('&'):
        term=term.strip()
        if STRING.fullmatch(term):
            pieces.append(term[1:-1])
            continue
        m=REF.fullmatch(term)
        if not m or m[3]:
            return None
        value=read(next(parents(sheet,term)))[0]
        if not value or value.startswith('#'):
            return None
        pieces.append(value)
    target=''.join(pieces)
    m=REF.fullmatch(target)
    return next(parents(sheet,target)) if m else None

class Trace:
    def __init__(self,path=None):
        """Index formula text and row roles, optionally loading workbook evidence for dynamic links."""
        self.roles={}
        self.sheets=[]
        with (DATA/'architecture.tsv').open(encoding='utf8') as stream:
            for item in csv.DictReader(stream,delimiter='\t'):
                sheet=item['sheet']
                if sheet not in self.sheets:
                    self.sheets.append(sheet)
                self.roles.setdefault((sheet,item['column']),[]).append(
                    (int(item['first']),int(item['last']),item['roles']))
        self.book=Workbook(path,self.sheets) if path else None
        with (DATA/'formulas.tsv').open(encoding='utf8') as stream:
            self.formulas=dict(line.rstrip('\n').split('\t',1) for line in stream)

    def edges(self,key):
        """Collect direct dependencies and report broken, cached and unresolved dynamic references."""
        sheet=key.split('!')[0]
        formula=self.formulas.get(key,'')
        edges=list(dict.fromkeys(parents(sheet,formula)))
        notes=[]
        if '#REF!' in formula:
            notes.append('broken reference')
        expressions=DYNAMIC.findall(formula)
        for expr in expressions:
            target=resolve(sheet,expr,self.book.read) if self.book else None
            if target and target.split('!')[0] in self.sheets:
                notes.append('cached INDIRECT -> '+target)
                edges.append(target)
            else:
                notes.append('unresolved INDIRECT')
        if len(expressions)<formula.upper().count('INDIRECT(') or 'OFFSET(' in formula.upper():
            notes.append('unresolved dynamic target')
        return edges,notes

    def context(self,key):
        """Read labels from the same table, never from adjacent transaction records."""
        if not self.book or ':' in key:
            return ''
        sheet,cell=key.split('!')
        c,r=split(cell)
        anchors=[]
        if sheet=='Ledger' and 9<=r<=608 and column(c)<=column('DM'):
            anchors=[c+'6',c+'7']
        elif sheet=="Accounts" and 5<=column(c)<=17 and 8<=r<=133 and (r-8)%15<=5:
            base=8+15*((r-8)//15)
            anchors=["D"+str(r),c+str(base-1)]
        elif sheet=='Outstanding':
            if 14<=r<=33 and column(c)<=13:
                anchors=['B4',c+'12',c+'13']
            elif 41<=r<=325 and column(c)<=13:
                anchors=['B37',c+'39',c+'40']
            elif 53<=r<=55 and c in ('AG','AH','AI','AJ'):
                anchors=['AF'+str(r),c+'51',c+'52']
        elif sheet=='Summary' and c in 'GHI' and 13<=r<=15:
            anchors=['B'+str(r)]
        elif sheet=='BalanceStmt' and c in 'HIJ' and 8<=r<=10:
            anchors=['C'+str(r)]
        labels=[]
        for anchor in anchors:
            value=self.book.read(sheet+'!'+anchor)[0]
            if value:
                labels.append(anchor+'='+' '.join(value.split()))
        return ' | '.join(labels)

    def label(self,key):
        """Combine a cell description with nearby table labels when available."""
        label=self.description(key)
        context=self.context(key)
        return label+(' ['+context+']' if context else '')

    def description(self,key):
        """Describe a range, formula or source cell using catalog roles and available workbook evidence."""
        if ':' in key:
            return 'range (select a member to descend)'
        if key in self.formulas:
            return self.formulas[key]
        sheet,cell=key.split('!')
        c,r=split(cell)
        for lo,hi,roles in self.roles.get((sheet,c),[]):
            if lo<=r<=hi:
                if self.book:
                    _,visible,is_formula=self.book.read(key)
                    if visible and not is_formula:
                        return 'visible light-blue entry candidate | '+roles
                return roles
        return 'unknown or unstored'

    def tree(self,key,depth,seen):
        """Print a depth-limited dependency tree while tracking previously visited cells."""
        print('  '*len(seen)+key+'  '+self.label(key))
        if key in seen or depth==0 or key not in self.formulas:
            return
        edges,notes=self.edges(key)
        for note in notes:
            print('  '*(len(seen)+1)+note)
        for parent in edges:
            self.tree(parent,depth-1,seen+[key])

    def path(self,keys):
        """Print a proposed backward chain and reject any step without a verified dependency."""
        for index,key in enumerate(keys):
            print(key+'  '+self.label(key))
            if index+1==len(keys):
                break
            edges,notes=self.edges(key)
            target=keys[index+1]
            if not any(covers(e,target) for e in edges):
                raise ValueError(f'No verified edge {key} <- {target} {notes}')
            for note in notes:
                print('  '+note)

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('destination')
    parser.add_argument('--depth',type=int,default=2)
    parser.add_argument('--workbook',type=Path)
    parser.add_argument('--via',nargs='+',help='verify an ordered list of predecessors')
    args=parser.parse_args()
    trace=Trace(args.workbook)
    if args.via:
        trace.path([args.destination]+args.via)
    else:
        trace.tree(args.destination,args.depth,[])
