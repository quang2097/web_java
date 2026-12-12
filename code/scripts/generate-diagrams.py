"""Generate editable, uncompressed draw.io General/UML diagrams and SVG previews.

Standard library only. Run: python scripts/generate-diagrams.py
Schema comes from Flyway V1..V5, class signatures from Java, scenarios from
diagram_content.py. No credentials, .env or database connections are read.
"""
from __future__ import annotations
import collections
import csv
import hashlib
import heapq
import html
import json
import math
import re
import textwrap
import xml.etree.ElementTree as ET
from pathlib import Path
from diagram_content import MODULES, FLOWS, OVERVIEW, NOTES

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'docs' / 'diagrams'
JAVA = ROOT / 'backend/src/main/java/com/supermarket'
DATE = '2026-12-07'
FOLDERS = ['01-bieu-do-hoat-dong-tong-quat','02-bieu-do-hoat-dong-chi-tiet',
           '03-bieu-do-mien','04-thiet-ke-co-so-du-lieu','05-bieu-do-lop']
C = dict(ink='#22354b', line='#64748b', blue='#eaf2fb', green='#eaf5ee',
         amber='#fff5dd', red='#fceced', muted='#526478', white='#ffffff')

def lines(value, width, size=13):
    limit = max(8, int((width - 24) / (size * .56)))
    return [part for line in str(value).split('\n') for part in
            (textwrap.wrap(line, limit, break_long_words=True, break_on_hyphens=False) or [''])]

def split_sql(value):
    result, begin, depth, quoted = [], 0, 0, False
    for i, ch in enumerate(value):
        if ch == "'": quoted = not quoted
        if not quoted:
            if ch == '(': depth += 1
            if ch == ')': depth -= 1
            if ch == ',' and depth == 0:
                result.append(value[begin:i].strip()); begin = i + 1
    return result + [value[begin:].strip()]

def schema():
    tables, refs, sources = {}, [], []
    def column(table, statement):
        name, rest = statement.split(None, 1)
        typ = re.match(r'(?:TIMESTAMP WITH TIME ZONE|[A-Z]+(?:\([^)]*\))?)', rest).group()
        row = dict(name=name, type=typ, definition=rest,
                   pk='PRIMARY KEY' in rest, nullable='NOT NULL' not in rest and 'PRIMARY KEY' not in rest,
                   unique='UNIQUE' in rest or 'PRIMARY KEY' in rest, identity='IDENTITY' in rest)
        fk = re.search(r'REFERENCES\s+(\w+)\((\w+)\)', rest)
        if fk: row['references'] = list(fk.groups())
        tables[table]['columns'].append(row)
    for path in sorted((ROOT / 'backend/src/main/resources/db/migration').glob('V*.sql')):
        sql = re.sub(r'--[^\n]*', '', path.read_text(encoding='utf-8'))
        sources.append(str(path.relative_to(ROOT)).replace('\\','/'))
        for statement in sql.split(';'):
            statement = statement.strip()
            create = re.fullmatch(r'CREATE TABLE (\w+)\s*\((.*)\)', statement, re.S)
            alter = re.fullmatch(r'ALTER TABLE (\w+) ADD COLUMN (.*)', statement, re.S)
            if create:
                table, body = create.groups()
                tables[table] = dict(columns=[], constraints=[], migration=path.name)
                for part in split_sql(body):
                    if re.match(r'(CONSTRAINT|UNIQUE|CHECK|FOREIGN KEY)\b', part): tables[table]['constraints'].append(part)
                    else: column(table, part)
            elif alter: column(*alter.groups())
    for table, spec in tables.items():
        for col in spec['columns']:
            if 'references' in col:
                refs.append(dict(child=table, parent=col['references'][0], column=col['name'],
                                 parent_column=col['references'][1],
                                 many='0..1' if col['unique'] else '0..*', one='0..1' if col['nullable'] else '1'))
    return tables, refs, sources

TABLES, REFS, SQL_SOURCES = schema()
JAVA_FILES = {p.stem:p for p in JAVA.rglob('*.java')}
ENTITY_TABLE = {}
for name, path in JAVA_FILES.items():
    text = path.read_text(encoding='utf-8')
    m = re.search(r'@Table\(name\s*=\s*"(\w+)"', text)
    if m: ENTITY_TABLE[name] = m[1]
TABLE_ENTITY = {v:k for k,v in ENTITY_TABLE.items()}
DOMAIN_LABELS = dict(employees='Nhân viên', accounts='Tài khoản', customers='Khách hàng',
    products='Sản phẩm', skus='Biến thể / mã hàng', categories='Danh mục', warehouses='Kho',
    inventory='Tồn kho', invoices='Hoá đơn', invoice_lines='Chi tiết hoá đơn', payments='Thanh toán',
    suppliers='Nhà cung cấp', import_receipts='Phiếu nhập hàng', import_lines='Chi tiết phiếu nhập',
    revoked_tokens='Token đã thu hồi', password_requests='Yêu cầu cấp lại mật khẩu')
DOMAIN_ATTRS = dict(employees=['mã nhân viên','họ và tên'], accounts=['tên đăng nhập','mật khẩu đã băm','vai trò','trạng thái hoạt động'],
    customers=['họ tên','số điện thoại (tuỳ chọn)'], products=['tên, mô tả','ảnh (tuỳ chọn)','đang kinh doanh'],
    skus=['mã SKU / mã vạch','quy cách, đơn vị','giá bán hiện tại'], categories=['tên danh mục'],
    warehouses=['mã kho','tên kho'], inventory=['số lượng hiện tại','ngưỡng cảnh báo'],
    invoices=['thời điểm tạo / thu tiền','DRAFT | PAID | CANCELLED','tổng tiền'],
    invoice_lines=['số lượng, giá bán lịch sử','snapshot mã, tên, đơn vị'],
    payments=['CASH | TRANSFER','số tiền, tiền nhận, tiền thừa','mã giao dịch (tuỳ chọn)'],
    suppliers=['tên','điện thoại / địa chỉ (tuỳ chọn)'], import_receipts=['thời điểm tạo','ghi chú (tuỳ chọn)','tổng giá vốn'],
    import_lines=['số lượng nhập','giá vốn mỗi đơn vị'], revoked_tokens=['jti JWT','thời điểm hết hạn'],
    password_requests=['thông tin nhân viên xác minh','PENDING | APPROVED | REJECTED','lý do, thời điểm tạo / xử lý'])

def java_info(name):
    path = JAVA_FILES[name]
    code = path.read_text(encoding='utf-8')
    tokens=r'"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|/\*[\s\S]*?\*/|//[^\n]*'
    no_comments = re.sub(tokens,lambda m: '' if m.group().startswith(('//','/*')) else m.group(),code)
    structural = re.sub(r'"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'',
                        lambda m:' '*len(m.group()),no_comments)
    fields = []
    field_pattern=r'\b(private|public|protected)\s+(?:static\s+)?(?:final\s+)?([\w.$]+(?:<[^;={}]+>)?(?:\[\])?)\s+(\w+(?:\s*,\s*\w+)*)\s*(?:=[^;]+)?;'
    for access, typ, names in re.findall(field_pattern, no_comments):
        for field in names.split(','):
            field=field.strip()
            if field!='serialVersionUID':fields.append(f'{dict(public="+",private="−",protected="#")[access]} {field}: {typ.strip()}')
    if 'interface ' in no_comments:
        methods = re.findall(r'^\s*(?:@[^\n]+\n\s*)*([\w<>?,. ]+)\s+(\w+)\(([^)]*)\)\s*;', no_comments, flags=re.M)
    else:
        methods=[]
        patterns=[r'(?:public|protected)\s+(?:static\s+)?([\w<>?,. ]+)\s+(\w+)\(']
        if name=='SecurityConfig': patterns.append(r'@Bean\s+([\w<>?,.]+)\s+(\w+)\(')
        if name=='ApiExceptionHandler': patterns.append(r'^\s*(ResponseEntity<[^\n]+>)\s+(\w+)\(')
        for pattern in patterns:
            for match in re.finditer(pattern,no_comments,re.M):
                # A static method inside a nested record belongs to that record,
                # not to the enclosing service class.
                prefix=structural[:match.start()]
                if prefix.count('{')-prefix.count('}')!=1: continue
                start=match.end();end=start;depth=1;quote=False
                while end<len(no_comments) and depth:
                    ch=no_comments[end]
                    if ch=='"' and no_comments[end-1]!='\\':quote=not quote
                    if not quote:
                        if ch=='(':depth+=1
                        if ch==')':depth-=1
                    end+=1
                if re.match(r'\s*(?:throws [^{]+)?\{',no_comments[end:]):
                    methods.append((*match.groups(),no_comments[start:end-1]))
    operations = []
    for typ, method, params in methods:
        if method == name or 'record' in typ: continue
        params = re.sub(r'@\w+(?:\([^)]*\))?\s*', '', params)
        params = ' '.join(params.split())
        operations.append(f'+ {method}({params}): {typ.strip()}')
    records = []
    for match in re.finditer(r'public\s+record\s+(\w+)\s*\(', no_comments):
        start = match.end(); depth=1; end=start
        while end < len(no_comments) and depth:
            if no_comments[end]=='(': depth+=1
            if no_comments[end]==')': depth-=1
            end+=1
        params = no_comments[start:end-1]
        params = re.sub(r'@\w+(?:\([^)]*\))?\s*', '', params)
        attrs=[]
        for parameter in split_sql(params):
            parameter=' '.join(parameter.split())
            typ,field=parameter.rsplit(' ',1)
            attrs.append('+ '+field+': '+typ)
        records.append((match.group(1), attrs))
    deps = set(re.findall(r'private\s+final\s+(\w+)\s+\w+', no_comments))
    stereotype = 'interface · Spring Data JPA' if 'interface ' in no_comments else ('RestController' if '@RestController' in code else 'Service' if '@Service' in code else 'Component' if '@Component' in code else 'Configuration' if '@Configuration' in code else 'class')
    if name in ENTITY_TABLE: stereotype='JPA Entity'
    return dict(name=name, fields=fields, operations=operations, records=records, deps=deps,
                stereotype=stereotype, source=str(path.relative_to(ROOT)).replace('\\','/'))

class Graph:
    def __init__(self, key, title, subtitle='', width=1500, height=1000):
        self.key, self.title, self.subtitle = key, title, subtitle
        self.width, self.height = width, height
        self.nodes, self.edges, self.backgrounds = [], [], []
        self.sources=[]
    def node(self, key, label, x, y, w=260, h=None, kind='action', fill=None, fields=None, methods=None):
        if h is None: h = max(64, 25 + len(lines(label,w))*18)
        n=dict(id=str(key), label=label,x=x,y=y,w=w,h=h,kind=kind, fill=fill or C['blue'],fields=fields or [],methods=methods or [])
        self.nodes.append(n); return n
    def edge(self, a, b, label='', source_label='', target_label='', dashed=False, relation=False, color=None, points=None, sides=None):
        self.edges.append(dict(source=str(a),target=str(b),label=label,source_label=source_label,target_label=target_label,
                               dashed=dashed,relation=relation,color=color or C['line'],points=points,sides=sides))
    def note(self, label, x=60, y=None, w=None):
        if y is None: y=self.height-130
        return self.node('note-'+str(len(self.nodes)),label,x,y,w or self.width-120,kind='note',fill=C['amber'])
    def class_box(self, key, title, attrs, methods, x, y, width=400, stereotype='class', fill=None):
        size=12
        attrs=[s for a in attrs for s in lines(a,width,size)]
        methods=[s for a in methods for s in lines(a,width,size)]
        label=f'«{stereotype}»\n{title}'
        headh=max(58,len(lines(label,width,13))*18+16)
        h=headh+max(len(attrs),1)*18+16+(max(len(methods),1)*18+16 if methods else 0)
        n=self.node(key,label,x,y,width,h,'class',fill or C['blue'],attrs,methods)
        n['headh']=headh
        return n
    def route(self):
        lookup={n['id']:n for n in self.nodes}
        for edge in self.edges:
            source,target=lookup[edge['source']],lookup[edge['target']]
            dx=target['x']+target['w']/2-source['x']-source['w']/2
            dy=target['y']+target['h']/2-source['y']-source['h']/2
            if edge['sides']: s,t=edge['sides']
            elif abs(dx)>abs(dy)*.7: s,t=('right','left') if dx>0 else ('left','right')
            else: s,t=('bottom','top') if dy>0 else ('top','bottom')
            edge['sides']=(s,t)
            def port(n,side):
                return {'top':(n['x']+n['w']/2,n['y']), 'bottom':(n['x']+n['w']/2,n['y']+n['h']),
                        'left':(n['x'],n['y']+n['h']/2), 'right':(n['x']+n['w'],n['y']+n['h']/2)}[side]
            a,b=port(source,s),port(target,t)
            if edge['points'] is not None: route=[a]+edge['points']+[b]
            elif self.key.startswith(('ACT','OVR','SYS')):
                if s=='bottom' and t=='top':
                    mid=(a[1]+b[1])/2; route=[a,(a[0],mid),(b[0],mid),b]
                else:
                    mid=(a[0]+b[0])/2; route=[a,(mid,a[1]),(mid,b[1]),b]
            else: route=self._astar(source,target,s,t,a,b)
            clean=[]
            for point in route:
                point=tuple(round(z,2) for z in point)
                if not clean or point!=clean[-1]: clean.append(point)
            j=1
            while j<len(clean)-1:
                if (clean[j-1][0]==clean[j][0]==clean[j+1][0]) or (clean[j-1][1]==clean[j][1]==clean[j+1][1]): clean.pop(j)
                else: j+=1
            edge['route']=clean
    def _astar(self, source,target,s,t,a,b):
        # Rectilinear visibility grid around all boxes; avoids going through classes.
        delta={'left':(-24,0),'right':(24,0),'top':(0,-24),'bottom':(0,24)}
        start=(a[0]+delta[s][0],a[1]+delta[s][1]); goal=(b[0]+delta[t][0],b[1]+delta[t][1])
        obstacles=[(n['x']-10,n['y']-10,n['x']+n['w']+10,n['y']+n['h']+10)
                   for n in self.nodes if n['kind']!='note']
        xs=sorted(set([30,self.width-30,start[0],goal[0]]+[p for r in obstacles for p in (r[0]-14,r[2]+14)]))
        ys=sorted(set([118,self.height-160,start[1],goal[1]]+[p for r in obstacles for p in (r[1]-14,r[3]+14)]))
        si=(xs.index(start[0]),ys.index(start[1])); gi=(xs.index(goal[0]),ys.index(goal[1]))
        def clear(p,q):
            x1,y1=xs[p[0]],ys[p[1]]; x2,y2=xs[q[0]],ys[q[1]]
            return not any((l<x1<r and max(min(y1,y2),top)<min(max(y1,y2),bottom)) if x1==x2 else
                           (top<y1<bottom and max(min(x1,x2),l)<min(max(x1,x2),r)) for l,top,r,bottom in obstacles)
        def heuristic(p): return abs(xs[p[0]]-goal[0])+abs(ys[p[1]]-goal[1])
        queue=[(heuristic(si),0,si,0)]; distances={(si,0):0}; previous={}; last=None
        while queue:
            _,cost,p,direction=heapq.heappop(queue)
            state=(p,direction)
            if cost!=distances.get(state): continue
            if p==gi: last=state; break
            for dx,dy,nd in ((1,0,1),(-1,0,1),(0,1,2),(0,-1,2)):
                q=(p[0]+dx,p[1]+dy)
                if not(0<=q[0]<len(xs) and 0<=q[1]<len(ys)) or not clear(p,q): continue
                nc=cost+abs(xs[p[0]]-xs[q[0]])+abs(ys[p[1]]-ys[q[1]])+(45 if direction and nd!=direction else 0)
                ns=(q,nd)
                if nc<distances.get(ns,math.inf):
                    distances[ns]=nc; previous[ns]=state; heapq.heappush(queue,(nc+heuristic(q),nc,q,nd))
        if last is None:
            return [a,start,(start[0],goal[1]),goal,b]
        path=[]
        while last in previous:
            path.append((xs[last[0][0]],ys[last[0][1]])); last=previous[last]
        return [a,start]+list(reversed(path))+[b]

    def model(self):
        self.route()
        model=ET.Element('mxGraphModel',dx='1500',dy='1000',grid='1',gridSize='10',guides='1',tooltips='1',connect='1',
                         arrows='1',fold='1',page='1',pageScale='1',pageWidth=str(self.width),pageHeight=str(self.height),math='0',shadow='0')
        root=ET.SubElement(model,'root'); ET.SubElement(root,'mxCell',id='0'); ET.SubElement(root,'mxCell',id='1',parent='0')
        def vertex(key,label,x,y,w,h,style,parent='1'):
            cell=ET.SubElement(root,'mxCell',id=key,value=label,style=style,vertex='1',parent=parent)
            ET.SubElement(cell,'mxGeometry',x=str(x),y=str(y),width=str(w),height=str(h),**{'as':'geometry'})
        common=f'html=0;whiteSpace=wrap;fontFamily=Arial;fontSize=13;fontColor={C["ink"]};strokeWidth=1.4;'
        vertex('title',self.title,50,24,self.width-100,38,common+'text;strokeColor=none;fillColor=none;align=left;fontSize=23;fontStyle=1;')
        vertex('subtitle',self.subtitle,50,68,self.width-100,36,common+'text;strokeColor=none;fillColor=none;align=left;fontColor=#526478;fontSize=12;')
        for i,bg in enumerate(self.backgrounds):
            x,y,w,h,label=bg
            vertex('partition-'+str(i),label,x,y,w,h,common+'swimlane;horizontal=1;startSize=38;collapsible=0;fontStyle=1;fillColor=#f8fafc;swimlaneFillColor=#ffffff;strokeColor=#cbd5e1;')
        for n in self.nodes:
            kind=n['kind']; style=common+f'strokeColor={C["line"]};fillColor={n["fill"]};spacing=10;'
            if kind=='initial': style+='ellipse;aspect=fixed;fillColor=#22354b;strokeColor=#22354b;'
            elif kind=='final': style+='shape=doubleEllipse;aspect=fixed;fillColor=#22354b;strokeColor=#22354b;'
            elif kind in ('decision','merge'): style+='rhombus;'
            elif kind=='note': style+='shape=note;size=16;align=left;fontSize=12;'
            elif kind=='class':
                style+=f'swimlane;horizontal=1;startSize={n["headh"]};collapsible=0;fontStyle=1;align=center;swimlaneFillColor=#ffffff;'
            else: style+='rounded=1;arcSize=18;'
            vertex(n['id'],n['label'],n['x'],n['y'],n['w'],n['h'],style)
            if kind=='class':
                attrs='\n'.join(n['fields']) or ' '
                ah=max(len(n['fields']),1)*18+12
                vertex(n['id']+'-attrs',attrs,0,n['headh'],n['w'],ah,common+'text;align=left;verticalAlign=top;spacingLeft=10;spacingTop=6;fontSize=12;strokeColor=none;fillColor=none;',n['id'])
                if n['methods']:
                    vertex(n['id']+'-ops','\n'.join(n['methods']),0,n['headh']+ah,n['w'],n['h']-n['headh']-ah,common+'text;align=left;verticalAlign=top;spacingLeft=10;spacingTop=6;fontSize=12;strokeColor=#cbd5e1;fillColor=none;',n['id'])
        anchors={'top':(.5,0),'bottom':(.5,1),'left':(0,.5),'right':(1,.5)}
        for i,e in enumerate(self.edges):
            s,t=e['sides']; ax,ay=anchors[s]; bx,by=anchors[t]
            style=f'edgeStyle=orthogonalEdgeStyle;rounded=0;html=0;whiteSpace=wrap;fontFamily=Arial;fontSize=11;fontColor={C["ink"]};strokeColor={e["color"]};strokeWidth=1.4;endArrow={"none" if e["relation"] else "open"};endFill=0;labelBackgroundColor=#ffffff;exitX={ax};exitY={ay};exitDx=0;exitDy=0;entryX={bx};entryY={by};entryDx=0;entryDy=0;'
            if e['dashed']: style+='dashed=1;'
            key='edge-'+str(i)
            cell=ET.SubElement(root,'mxCell',id=key,value=e['label'],style=style,edge='1',parent='1',source=e['source'],target=e['target'])
            geom=ET.SubElement(cell,'mxGeometry',relative='1',**{'as':'geometry'})
            array=ET.SubElement(geom,'Array',**{'as':'points'})
            for x,y in e['route'][1:-1]: ET.SubElement(array,'mxPoint',x=str(x),y=str(y))
            for suffix,label,offset in [('source',e['source_label'],-.86),('target',e['target_label'],.86)]:
                if label:
                    tag=ET.SubElement(root,'mxCell',id=key+'-'+suffix,value=label,style='edgeLabel;html=0;align=center;verticalAlign=middle;resizable=0;labelBackgroundColor=#ffffff;fontSize=12;',vertex='1',connectable='0',parent=key)
                    ET.SubElement(tag,'mxGeometry',x=str(offset),y='-13',relative='1',**{'as':'geometry'})
        return model

    def svg(self):
        def esc(s): return html.escape(str(s),quote=True)
        output=[f'<svg xmlns="http://www.w3.org/2000/svg" width="{self.width}" height="{self.height}" viewBox="0 0 {self.width} {self.height}" role="img" aria-label="{esc(self.title)}">',
                '<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="8" markerHeight="8" orient="auto-start-reverse"><path d="M1 1 L9 5 L1 9" fill="none" stroke="#64748b" stroke-width="1.3"/></marker></defs>',
                '<rect width="100%" height="100%" fill="white"/>']
        def rect(x,y,w,h,fill,stroke=C['line'],rx=0): output.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{rx}" fill="{fill}" stroke="{stroke}" stroke-width="1.4"/>')
        def txt(label,x,y,w,size=13,anchor='middle',weight='normal',color=C['ink'],fixed=None):
            ls=fixed if fixed is not None else lines(label,w,size)
            xx=x+w/2 if anchor=='middle' else x+12
            output.append(f'<text x="{xx}" y="{y}" font-family="Arial, sans-serif" font-size="{size}" font-weight="{weight}" text-anchor="{anchor}" fill="{color}">')
            for i,line in enumerate(ls): output.append(f'<tspan x="{xx}" dy="{0 if i==0 else 18}">{esc(line)}</tspan>')
            output.append('</text>')
        txt(self.title,38,51,self.width-76,23,'start','bold',fixed=[self.title])
        txt(self.subtitle,38,87,self.width-76,12,'start',color=C['muted'])
        for x,y,w,h,label in self.backgrounds:
            rect(x,y,w,h,'white','#cbd5e1');rect(x,y,w,38,'#f1f5f9','#cbd5e1');txt(label,x,y+24,w,13,weight='bold')
        for e in self.edges:
            path='M '+' L '.join(f'{x},{y}' for x,y in e['route'])
            output.append(f'<path d="{path}" fill="none" stroke="{e["color"]}" stroke-width="1.4"'+(' stroke-dasharray="6 4"' if e['dashed'] else '')+(' marker-end="url(#arrow)"' if not e['relation'] else '')+'/>')
        for n in self.nodes:
            x,y,w,h=n['x'],n['y'],n['w'],n['h'];kind=n['kind']
            if kind in ('initial','final'):
                output.append(f'<circle cx="{x+w/2}" cy="{y+h/2}" r="{w/2}" fill="{C["ink"]}"/>')
                if kind=='final': output.append(f'<circle cx="{x+w/2}" cy="{y+h/2}" r="{w/2-5}" fill="none" stroke="white" stroke-width="2"/>')
                continue
            if kind in ('decision','merge'):
                output.append(f'<polygon points="{x+w/2},{y} {x+w},{y+h/2} {x+w/2},{y+h} {x},{y+h/2}" fill="{n["fill"]}" stroke="{C["line"]}" stroke-width="1.4"/>')
            elif kind=='note':
                output.append(f'<path d="M{x},{y} H{x+w-16} L{x+w},{y+16} V{y+h} H{x} Z M{x+w-16},{y} V{y+16} H{x+w}" fill="{n["fill"]}" stroke="{C["line"]}" stroke-width="1.2"/>')
            elif kind=='class':
                headh=n['headh']
                rect(x,y,w,h,'white');rect(x,y,w,headh,n['fill']); txt(n['label'],x,y+22,w,13,weight='bold')
                txt('',x,y+headh+20,w,12,'start',fixed=n['fields'] or [' '])
                ah=max(len(n['fields']),1)*18+12
                if n['methods']:
                    output.append(f'<path d="M{x},{y+headh+ah} H{x+w}" stroke="#cbd5e1"/>')
                    txt('',x,y+headh+20+ah,w,12,'start',fixed=n['methods'])
                continue
            else: rect(x,y,w,h,n['fill'],rx=12)
            size=12 if kind=='note' else 13
            # Diamonds wrap inside their centre, leaving the sloping sides clear.
            ls=lines(n['label'],w*.68 if kind=='decision' else w,size)
            txt('',x,y+h/2-(len(ls)-1)*9+4,w,size,'start' if kind=='note' else 'middle',fixed=ls)
        for e in self.edges:
            points=e['route']; segments=list(zip(points,points[1:])); length=[abs(a[0]-b[0])+abs(a[1]-b[1]) for a,b in segments]
            for label,frac in ((e['label'],.5),(e['source_label'],.06),(e['target_label'],.94)):
                if not label: continue
                dist=sum(length)*frac
                for (a,b),ll in zip(segments,length):
                    if dist<=ll or (a,b)==segments[-1]:
                        ratio=dist/ll if ll else 0; xx=a[0]+(b[0]-a[0])*ratio; yy=a[1]+(b[1]-a[1])*ratio
                        width=max(40,len(label)*6.1+12);rect(xx-width/2,yy-16,width,22,'white','none');txt(label,xx-width/2,yy-1,width,11,fixed=[label]);break
                    dist-=ll
        output.append('</svg>');return '\n'.join(output)

MANIFEST=[]
def save(folder, filename, pages, module='', kind=''):
    path=OUT/folder/(filename+'.drawio');path.parent.mkdir(parents=True,exist_ok=True)
    mx=ET.Element('mxfile',host='app.diagrams.net',modified=DATE+'T00:00:00.000Z',agent='Supermarket documentation generator',version='24.7.17',type='device',compressed='false',pages=str(len(pages)),libraries='general;uml')
    page_info=[]
    for i,g in enumerate(pages,1):
        diagram=ET.SubElement(mx,'diagram',id=g.key,name=g.title)
        diagram.append(g.model())
        preview=path.parent/(filename+f'--{i:02d}.svg')
        preview.write_text(g.svg(),encoding='utf-8')
        page_info.append(dict(id=g.key,title=g.title,preview=str(preview.relative_to(OUT)).replace('\\','/'),width=g.width,height=g.height,nodes=len(g.nodes),edges=len(g.edges),sources=g.sources))
    ET.indent(mx,space='  ');ET.ElementTree(mx).write(path,encoding='utf-8',xml_declaration=True)
    MANIFEST.append(dict(file=str(path.relative_to(OUT)).replace('\\','/'),module=module,kind=kind,pages=page_info))

def activity(f):
    if f['code']=='AI-02': return ai_chat_activity(f)
    step_count=len(f['steps']);height=310+step_count*160+170
    g=Graph('ACT-'+f['code'],'Biểu đồ hoạt động chi tiết · '+f['title'],f['code']+'  |  '+f['endpoint'],1500,height)
    lane_labels=['Người dùng / Vue / launcher','Ứng dụng Spring Boot','PostgreSQL / tích hợp ngoài']
    if f['module']=='09-cau-hinh-khoi-tao': lane_labels=['Người vận hành / PowerShell','Ứng dụng Spring Boot','PostgreSQL / tệp cấu hình']
    for i,label in enumerate(lane_labels): g.backgrounds.append((40+i*330,130,330,height-310,label))
    g.node('start','',190,190,24,24,'initial')
    previous='start';previous_decision=False
    for i,step in enumerate(f['steps']):
        lane,label=step[:2];y=260+i*160;decision=len(step)>2
        width=220 if decision else 278; h=112 if decision else max(76,len(lines(label,width))*18+24)
        key=f'step-{i}';x=40+lane*330+(330-width)/2
        g.node(key,label,x,y,width,h,'decision' if decision else 'action',C['amber'] if decision else C['blue'])
        g.edge(previous,key,'Có / hợp lệ' if previous_decision else '',sides=('bottom','top'))
        if decision:
            error='alternative-'+str(i)
            g.node(error,step[2],1080,y-2,340,max(76,len(lines(step[2],340))*18+24),'action',C['red'])
            g.edge(key,error,'Không / khác',color='#ae5757',sides=('right','left'))
            g.node(error+'-end','',1435,y+35,24,24,'final')
            g.edge(error,error+'-end',sides=('right','left'))
        previous,previous_decision=key,decision
    final_y=280+step_count*160
    g.node('end','',190,final_y,28,28,'final');g.edge(previous,'end',sides=('bottom','top'))
    g.note((f['note']+'\n' if f['note'] else '')+'Ký hiệu: chấm đặc = bắt đầu; vòng kép = kết thúc; hình thoi = điều kiện; mũi tên = luồng điều khiển. Nhánh “khác” có thể là kết quả hợp lệ thay thế.',y=height-140)
    g.sources=module_sources(f['module']);return g

def ai_chat_activity(f):
    g=Graph('ACT-AI-02','Biểu đồ hoạt động chi tiết · Hỏi đáp dữ liệu kinh doanh',
            'AI-02  |  POST /api/management/ai/chat · hai nhánh GEMINI / LOCAL hội tụ về cùng phản hồi',1580,1900)
    for x,w,label in [(40,350,'Quản lý / Admin · Vue'),(390,700,'Ứng dụng Spring Boot'),(1090,440,'CSDL / Gemini')]:
        g.backgrounds.append((x,130,w,1580,label))
    g.node('start','',200,185,26,26,'initial')
    g.node('question','Nhập câu hỏi <=1000 ký tự hoặc chọn câu gợi ý',70,250,290,85)
    g.node('access','Đúng quyền và đầu vào?',620,385,240,110,'decision',C['amber'])
    g.node('reject','HTTP 400/403; hiển thị lỗi',65,400,290,80,fill=C['red'])
    g.node('reject-end','',195,520,28,28,'final')
    g.node('snapshot','Tính summary 14 ngày và forecast từ dữ liệu thực',1165,555,290,100)
    g.node('prompt','Tạo snapshot số liệu; ràng buộc chỉ trả lời từ dữ liệu',595,700,290,90)
    g.node('key','Có Gemini key?',620,845,240,100,'decision',C['amber'])
    g.node('call','Gọi Gemini generateContent; timeout 25 giây',1165,1000,290,90)
    g.node('valid','Phản hồi thành công và có văn bản?',1190,1150,240,120,'decision',C['amber'])
    g.node('local','localAnswer(question, summary, forecast)\nmode = LOCAL',445,1145,300,112,fill=C['green'])
    g.node('gemini','Dùng câu trả lời từ Gemini\nmode = GEMINI',1165,1330,290,85,fill=C['green'])
    g.node('merge','',850,1470,48,48,'merge',C['amber'])
    g.node('answer','Hiển thị câu trả lời và mode; cho gửi tiếp câu hỏi',65,1585,300,86)
    g.node('end','',200,1735,28,28,'final')
    for a,b in [('start','question'),('question','access'),('snapshot','prompt'),('prompt','key'),('call','valid'),('gemini','merge'),('local','merge'),('merge','answer'),('answer','end')]:
        g.edge(a,b,sides=('bottom','top'))
    g.edge('access','reject','Không',sides=('left','right'));g.edge('reject','reject-end',sides=('bottom','top'))
    g.edge('access','snapshot','Có',sides=('bottom','top'))
    g.edge('key','call','Có',sides=('right','top'))
    g.edge('key','local','Không',points=[(515,895),(515,1095),(595,1095)],sides=('left','top'))
    g.edge('valid','local','Lỗi / rỗng',sides=('left','right'))
    g.edge('valid','gemini','Thành công',sides=('bottom','top'))
    g.note('LOCAL là nhánh dự phòng hợp lệ cả khi thiếu key và khi Gemini lỗi; không phải kết thúc lỗi. AI không chạy SQL hoặc lưu lịch sử chat. Nhánh Gemini lỗi có thể bổ sung thông báo chẩn đoán vào trả lời LOCAL.',y=1795)
    g.sources=module_sources(f['module']);return g

def overview(module):
    title=MODULES[module][0];steps=OVERVIEW[module];width=max(1500,len(steps)*335+100);height=1060
    g=Graph('OVR-'+module,'Biểu đồ hoạt động tổng quát · '+title,'Các nhánh là lựa chọn chức năng, không phải các tác vụ chạy song song.',width,height)
    center=width/2
    g.node('start','',center-13,135,26,26,'initial')
    g.node('open','Mở chức năng; kiểm tra phiên và quyền phù hợp' if module!='09-cau-hinh-khoi-tao' else 'Người vận hành chọn công cụ Windows / chế độ khởi động',center-190,200,380,72)
    g.node('choose','Chọn tác vụ',center-90,320,180,98,'decision',C['amber'])
    g.edge('start','open',sides=('bottom','top'));g.edge('open','choose',sides=('bottom','top'))
    for i,step in enumerate(steps):
        x=50+i*335;g.node('task-'+str(i),step,x,500,300,108)
        g.edge('choose','task-'+str(i),str(i+1),points=[(center,455),(x+150,455)],sides=('bottom','top'))
        g.edge('task-'+str(i),'merge',points=[(x+150,660),(center,660)],sides=('bottom','top'))
    g.node('merge','',center-22,710,44,44,'merge',C['amber'])
    g.node('continue','Tiếp tục?',center-80,795,160,90,'decision',C['amber']);g.edge('merge','continue',sides=('bottom','top'))
    g.edge('continue','choose','Có',points=[(25,840),(25,369)],sides=('left','left'))
    g.node('end','',center+240,826,28,28,'final');g.edge('continue','end','Không',sides=('right','left'))
    g.note(NOTES[module],y=950);g.sources=module_sources(module);return g

def module_sources(module):
    _,tables,classes,repos=MODULES[module]
    sources=[str(JAVA_FILES[n].relative_to(ROOT)).replace('\\','/') for n in classes+repos if n in JAVA_FILES]
    if module=='09-cau-hinh-khoi-tao':
        sources+=['scripts/start-supermarket.ps1','scripts/environment.ps1','scripts/find-postgres-password.ps1','scripts/activate.ps1',
                  'Start-Supermarket.cmd','Reset-Admin-Password.cmd','Configure-Database.cmd','Find-Postgres-Password.cmd']
    return sorted(set(sources))

def table_fields(table):
    result=[]
    for c in TABLES[table]['columns']:
        flags=[]
        if c['pk']: flags.append('PK')
        if 'references' in c: flags.append('FK')
        if not c['nullable']: flags.append('NN')
        if c['unique'] and not c['pk']: flags.append('UQ')
        if c['identity']: flags.append('IDENTITY')
        default=re.search(r'DEFAULT\s+([^\s,]+)',c['definition'])
        if default and not c['identity']: flags.append('DEFAULT '+default.group(1))
        result.append(c['name']+' : '+c['type']+('  ['+', '.join(flags)+']' if flags else '  [NULL]'))
    result.extend(c if c.startswith('CONSTRAINT') else 'CONSTRAINT '+c for c in TABLES[table]['constraints'])
    return result

def relational(module=None, mode='database'):
    keys=MODULES[module][1] if module else list(TABLES)
    keys=list(dict.fromkeys(keys))
    # Use dependency-friendly stable slots; feature diagrams keep fewer columns.
    order=['employees','accounts','password_requests','revoked_tokens','suppliers','import_receipts','import_lines','warehouses',
           'customers','invoices','skus','inventory','payments','invoice_lines','products','categories']
    keys=[k for k in order if k in keys]
    cols=4 if len(keys)>9 else 3 if len(keys)>4 else 2
    boxw=440 if mode=='database' else 340;gap=110;rows=math.ceil(len(keys)/cols)
    title={'database':'Thiết kế cơ sở dữ liệu','domain':'Biểu đồ miền','entity':'Biểu đồ lớp thực thể JPA'}[mode]
    subtitle=(MODULES[module][0] if module else 'Toàn hệ thống · 16 bảng / thực thể')
    g=Graph(('DB' if mode=='database' else 'DOMAIN' if mode=='domain' else 'ENTITY')+'-'+(module or 'all'),title+' · '+subtitle,
            'Nguồn: Flyway V1–V5 + JPA hiện tại. Quan hệ hiển thị đúng lực lượng và tính tuỳ chọn.',cols*(boxw+gap)+100,1000)
    y=160
    for row in range(rows):
        heights=[]
        for col,table in enumerate(keys[row*cols:(row+1)*cols]):
            x=70+col*(boxw+gap)
            if mode=='database':
                attrs=table_fields(table);name=table;ster='table';fill=C['green']
            elif mode=='domain':
                attrs=DOMAIN_ATTRS[table];name=DOMAIN_LABELS[table]+'\n('+TABLE_ENTITY[table]+')';ster='khái niệm miền';fill=C['blue']
            else:
                info=java_info(TABLE_ENTITY[table]);attrs=info['fields'];name=TABLE_ENTITY[table];ster='JPA Entity';fill=C['blue']
            methods=java_info(TABLE_ENTITY[table])['operations'] if mode=='entity' else []
            n=g.class_box(table,name,attrs,methods,x,y,boxw,ster,fill);heights.append(n['h'])
        y+=max(heights)+130
    g.height=y+210
    for ref in REFS:
        if ref['child'] in keys and ref['parent'] in keys:
            label=ref['column'] if mode=='database' else {'handled_by':'xử lý','account_id':'yêu cầu cho','employee_id':'nhân viên','customer_id':'khách hàng','category_id':'phân loại','product_id':'thuộc sản phẩm','sku_id':'mặt hàng','warehouse_id':'tại kho','invoice_id':'của hoá đơn','receipt_id':'của phiếu nhập','supplier_id':'cung cấp'}.get(ref['column'],ref['column'])
            many='1..*' if mode=='domain' and ref['column'] in ('invoice_id','receipt_id') and ref['child'] in ('invoice_lines','import_lines') else ref['many']
            g.edge(ref['child'],ref['parent'],label,many,ref['one'],relation=True)
    note=(NOTES[module]+'\n' if module else '')
    note+=('PK: khoá chính · FK: khoá ngoại · NN: NOT NULL · UQ: UNIQUE. SQL dùng NUMERIC(19,2); API nhận tiền nguyên VNĐ.\n'
           'CHECK: tồn/giá/tổng >=0; quantity dòng >0; enum role/status/method. Cặp Inventory(kho,SKU) và InvoiceLine(hoá đơn,SKU) duy nhất.' if mode=='database' else
           'Lực lượng ở đầu nối: 1 = bắt buộc một; 0..1 = tuỳ chọn một; 0..* = không hoặc nhiều. Association không suy diễn kế thừa/composition ngoài code.\n'
           'Vai trò là giá trị enum của Account, không phải ba lớp con. Báo cáo, dự báo, giỏ và AI không tạo bảng riêng.')
    g.note(note,y=y+30)
    g.sources=SQL_SOURCES if mode=='database' else [str(JAVA_FILES[TABLE_ENTITY[k]].relative_to(ROOT)).replace('\\','/') for k in keys]
    return g

def implementation(module):
    title,tables,names,repos=MODULES[module]
    names=list(dict.fromkeys(names+repos))
    columns=[[],[],[]]
    for name in names:
        info=java_info(name)
        col=0 if name.endswith('Controller') or name in ('SupermarketApplication','SecurityConfig') else 2 if name.endswith('Repository') else 1
        columns[col].append(info)
    width=1820;g=Graph('CLASS-'+module,'Biểu đồ lớp · '+title,'Tên lớp, thuộc tính, phương thức và phụ thuộc lấy từ Java hiện tại. Nét đứt: uses.',width,1000)
    positions={};ys=[]
    for col,infos in enumerate(columns):
        y=160
        for info in infos:
            # Very large services retain all public operations, without invented methods.
            n=g.class_box(info['name'],info['name'],info['fields'],info['operations'],70+col*580,y,460,info['stereotype'],C['green'] if col==2 else C['blue'])
            positions[info['name']]=n;y+=n['h']+100
        ys.append(y)
    g.height=max(ys)+190
    for name in names:
        info=java_info(name)
        for dep in sorted(info['deps']):
            if dep in positions:g.edge(name,dep,'uses',dashed=True)
    g.note(NOTES[module]+'\nRepository là interface kế thừa JpaRepository; các thao tác CRUD kế thừa không lặp lại trong từng ô.',y=g.height-145)
    g.sources=module_sources(module)
    pages=[g]
    records=[]
    for name in names:
        if not name.endswith('Repository'):
            records.extend((name,r,fields) for r,fields in java_info(name)['records'])
    if records:
        dto=Graph('DTO-'+module,'Biểu đồ lớp DTO · '+title,'«record» là Java record lồng trong lớp sở hữu; DTO không đồng nghĩa với bảng dữ liệu.',1820,1000)
        columns_y=[160,160,160]
        for owner,name,attrs in records:
            col=min(range(3),key=lambda i:columns_y[i]);y=columns_y[col]
            n=dto.class_box(owner+'.'+name,name,attrs,[],70+col*580,y,460,'record · '+owner,C['amber'])
            columns_y[col]=y+n['h']+65
        dto.height=max(columns_y)+170;dto.note('DTO sử dụng đúng tên/kiểu trường trong mã. Quan hệ tới entity được thể hiện trong sơ đồ miền/JPA; không tự coi DTO là thực thể lưu trữ.',y=dto.height-130)
        dto.sources=module_sources(module);pages.append(dto)
    return pages

def system_activity():
    g=Graph('SYS-overview','Biểu đồ hoạt động tổng quát · Hệ thống quản lý siêu thị','Phiên bản triển khai hiện tại · STAFF / MANAGER / ADMIN',2100,1440)
    center=1050
    g.node('start','',1037,130,26,26,'initial')
    g.node('startup','Khởi động launcher / Spring Boot; Flyway; bootstrap có điều kiện',820,190,460,80)
    g.node('login','Đăng nhập; nhận JWT trong bộ nhớ',850,320,400,72)
    g.node('valid','Phiên hợp lệ?',950,445,200,100,'decision',C['amber'])
    g.edge('start','startup',sides=('bottom','top'));g.edge('startup','login',sides=('bottom','top'));g.edge('login','valid',sides=('bottom','top'))
    g.edge('valid','login','Không',points=[(740,495),(740,356)],sides=('left','left'))
    g.node('menu','Chọn chức năng theo vai trò',900,610,300,100,'decision',C['amber']);g.edge('valid','menu','Có',sides=('bottom','top'))
    tasks=[('pos','POS + nhận diện ảnh','STAFF / MANAGER / ADMIN'),('inv','Hoá đơn + thu tiền + in','STAFF / MANAGER / ADMIN'),
           ('cat','Danh mục / sản phẩm / SKU','MANAGER / ADMIN'),('stock','Kho / NCC / nhập hàng','MANAGER / ADMIN'),
           ('report','Báo cáo / dự báo / AI chat','MANAGER / ADMIN'),('acc','Tài khoản / mật khẩu','Tự đổi: mọi vai trò; quản lý: M/A')]
    for i,(key,label,role) in enumerate(tasks):
        x=55+i*340;g.node(key,label+'\n'+role,x,825,300,100)
        g.edge('menu',key,'',points=[(1050,765),(x+150,765)],sides=('bottom','top'))
        g.edge(key,'merge','',points=[(x+150,985),(1050,985)],sides=('bottom','top'))
    g.node('merge','',1025,1030,50,50,'merge',C['amber'])
    g.node('continue','Tiếp tục phiên?',950,1130,200,90,'decision',C['amber']);g.edge('merge','continue',sides=('bottom','top'))
    g.edge('continue','menu','Có',points=[(25,1175),(25,660)],sides=('left','left'))
    g.node('logout','Đăng xuất / hết hạn; xoá phiên',1390,1140,370,70);g.edge('continue','logout','Không',sides=('right','left'))
    g.node('end','',1820,1160,28,28,'final');g.edge('logout','end',sides=('right','left'))
    g.note('Mỗi API kiểm tra JWT, tài khoản, version và quyền. VietQR cần thu ngân xác nhận đã nhận tiền; AI nhận diện cần key. Không có đăng ký công khai, email reset, hoàn tiền hoặc tự đối soát ngân hàng.',y=1300)
    g.sources=['frontend/src/router/index.js','frontend/src/App.vue','backend/src/main/java/com/supermarket/SecurityConfig.java'];return g

def frontend():
    g=Graph('CLASS-frontend','Biểu đồ lớp / thành phần · Frontend Vue','Các ô «Vue component», «Pinia store», «module JS» thể hiện loại thật; không gọi chúng là Java class.',1740,1430)
    items=[('App.vue',['accountName, password, showForgot, busy'],['login()','submitForgotRequest()','logout()'],'Vue component'),
           ('router/index.js',['routes: 6 màn hình','roles: metadata mỗi route'],['beforeEach(to)'],'module JS'),
           ('stores/auth.js',['user, accessToken, authMessage, expiryTimer'],['setSession(data)','clearSession(message)','isAuthenticated, role, isManagerOrAdmin'],'Pinia store'),
           ('api/http.js',[],['apiFetch(path, options)','formatVnd(value)','formatDateTime(iso)'],'module JS'),
           ('PosView.vue',['cart, activeInvoice, completedInvoice, aiMatches'],['scanBarcode()','runSearch()','addSkuToCart()','startCheckout()','recognizeByAi()'],'Vue component'),
           ('InvoicePayment.vue',['invoice: prop','method, received, busy, transferConfirmed'],['submit(action)','emit paid / cancelled'],'Vue component'),
           ('InvoicesView.vue',['invoices, selected, loading'],['load()','onInvoiceUpdated(invoice)','printReceipt()'],'Vue component'),
           ('CatalogView.vue',['products, categories, form, editProduct'],['createProduct()','saveProduct()','saveSku()','mutate()'],'Vue component'),
           ('StockView.vue',['inventory, forecast, importForm, suppliers'],['loadAll()','submitImport()','saveThreshold()','createWarehouse()','createSupplier()'],'Vue component'),
           ('ReportsView.vue',['summary, chartInstance, messages'],['loadSummary()','renderChart()','askAi()'],'Vue component'),
           ('AccountsView.vue',['pwdForm, accForm, accounts, requests'],['submitChangePassword()','createAccount()','toggleEnabled()','approveRequest()','rejectRequest()'],'Vue component')]
    ys=[160]*3
    for index,(name,attrs,ops,kind) in enumerate(items):
        col=index%3;n=g.class_box(name,name,attrs,ops,60+col*560,ys[col],450,kind);ys[col]+=n['h']+100
    g.height=max(ys)+180
    for source,target,label in [('App.vue','router/index.js','RouterView'),('App.vue','stores/auth.js','session'),('api/http.js','stores/auth.js','JWT / 401'),('PosView.vue','InvoicePayment.vue','DRAFT'),('InvoicesView.vue','InvoicePayment.vue','mở lại DRAFT')]:
        g.edge(source,target,label,dashed=True)
    g.note('Các view gọi apiFetch; các view quản lý kiểm tra role qua router/backend. Chart.js được tạo/huỷ trong ReportsView. Không lưu JWT hoặc giỏ hàng trong localStorage.',y=g.height-135)
    g.sources=['frontend/src/'+name for name,*_ in items if '/' in name]+['frontend/src/App.vue','frontend/src/components/InvoicePayment.vue']
    return g

def enums():
    g=Graph('CLASS-enums','Biểu đồ lớp · Vai trò & trạng thái enum','Các enum là kiểu giá trị được lưu bằng chuỗi; không phải bảng danh mục riêng.',1480,900)
    for i,(name,values,owner) in enumerate([
        ('Role',['ADMIN','MANAGER','STAFF'],'Account.role'),
        ('Invoice.Status',['DRAFT','PAID','CANCELLED'],'Invoice.status'),
        ('Payment.Method',['CASH','TRANSFER'],'Payment.method'),
        ('PasswordRequest.Status',['PENDING','APPROVED','REJECTED'],'PasswordRequest.status')]):
        x=90+(i%2)*720;y=170+(i//2)*300
        g.class_box(name,name,values,[],x,y,540,'enumeration',C['amber'])
        g.node('owner-'+str(i),owner,x+80,y+205,380,60)
        g.edge('owner-'+str(i),name,'kiểu thuộc tính',dashed=True,sides=('top','bottom'))
    g.note('Invoice: DRAFT -> PAID hoặc CANCELLED; PAID không có nhánh refund. PasswordRequest: PENDING -> APPROVED hoặc REJECTED. Version chống cập nhật đồng thời; enum không kế thừa vai trò.',y=800)
    g.sources=[str(JAVA_FILES[n].relative_to(ROOT)).replace('\\','/') for n in ['Role','Invoice','Payment','PasswordRequest']]
    return g

def common_classes():
    g=Graph('CLASS-common','Biểu đồ lớp · Lỗi API & kiểm soát truy cập','Thành phần dùng chung cho mọi module nghiệp vụ.',1760,1000)
    for i,name in enumerate(['ApiException','ApiExceptionHandler','AuthRateLimitFilter']):
        info=java_info(name);g.class_box(name,name,info['fields'],info['operations'],60+i*570,170,460,info['stereotype'])
    g.edge('ApiExceptionHandler','ApiException','handles',dashed=True)
    maxy=max(n['y']+n['h'] for n in g.nodes)
    g.height=maxy+260
    g.note('ApiExceptionHandler ánh xạ: 400 dữ liệu sai; 401 xác thực; 403 quyền; 404 không thấy; 409 trùng/xung đột; 413 ảnh lớn. Rate limiter trả 429 + Retry-After trước controller. Phần này không tạo bảng riêng.',y=maxy+90)
    g.sources=[str(JAVA_FILES[n].relative_to(ROOT)).replace('\\','/') for n in ['ApiException','ApiExceptionHandler','AuthRateLimitFilter']]
    return g

def validate():
    total_pages=0;vertices=0;edges=0
    for entry in MANIFEST:
        path=OUT/entry['file'];root=ET.parse(path).getroot()
        for d in root.findall('diagram'):
            total_pages+=1;model=d.find('mxGraphModel');cells=model.find('root').findall('mxCell');ids=[c.get('id') for c in cells]
            assert len(ids)==len(set(ids)),f'duplicate ID {path}'
            assert all(c.get('parent','1') in ids for c in cells if c.get('id') not in ('0','1'))
            for c in cells:
                if c.get('edge')=='1':
                    edges+=1;assert c.get('source') in ids and c.get('target') in ids
                if c.get('vertex')=='1':
                    vertices+=1;geom=c.find('mxGeometry');assert geom is not None
                    assert float(geom.get('width','1'))>0 and float(geom.get('height','1'))>0,(path,c.get('id'))
                    if c.get('parent')=='1':
                        x,y,w,h=(float(geom.get(k,'0')) for k in ('x','y','width','height'))
                        assert x>=0 and y>=0 and x+w<=float(model.get('pageWidth')) and y+h<=float(model.get('pageHeight')),(path,c.get('id'),'outside page')
            assert 'data:image' not in ET.tostring(d,encoding='unicode'),'diagram must remain native shapes'
        for p in entry['pages']:
            ET.parse(OUT/p['preview'])
            for source in p['sources']: assert (ROOT/source).is_file(),source
    assert len(TABLES)==16
    assert set(ENTITY_TABLE.values())==set(TABLES)
    assert all(any(f['module']==m for f in FLOWS) for m in MODULES)
    return dict(files=len(MANIFEST),pages=total_pages,vertices=vertices,edges=edges,tables=len(TABLES),foreign_keys=len(REFS),detailed_flows=len(FLOWS),modules=len(MODULES))

def index_html(stats):
    sections=[]
    for folder in FOLDERS:
        cards=[]
        for e in MANIFEST:
            if not e['file'].startswith(folder+'/'):continue
            pages=''.join(f'<li><a href="{html.escape(p["preview"])}">{html.escape(p["title"])}</a> · <a href="{html.escape(p["preview"].replace(".svg",".png"))}">PNG</a><span>{p["width"]} × {p["height"]}</span></li>' for p in e['pages'])
            cards.append(f'<article><h3>{html.escape(MODULES[e["module"]][0] if e["module"] else "Toàn hệ thống")}</h3><a class="file" href="{html.escape(e["file"])}" download>Tải bản chỉnh sửa .drawio</a><ul>{pages}</ul></article>')
        sections.append(f'<section id="{folder}"><h2>{html.escape(folder)}</h2><div class="grid">{"".join(cards)}</div></section>')
    content='''<!doctype html><html lang="vi"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Supermarket · Bộ sơ đồ UML</title><style>
body{font-family:Segoe UI,Arial,sans-serif;color:#22354b;background:#f5f7fa;margin:0;line-height:1.6}main{max-width:1280px;margin:auto;padding:36px}header{background:#193e2e;color:white;padding:36px;border-radius:8px}h1{margin:0;font-size:30px}h2{margin-top:38px}h3{margin:0 0 8px}.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(340px,1fr));gap:18px}article{background:white;padding:20px;border:1px solid #d7dfe7;border-radius:5px}a{color:#1d5686}li{margin:10px 0}li span{font-size:11px;color:#64748b;display:block}.file{font-weight:600}.note{background:#fff5dd;padding:18px;margin:22px 0}nav a{display:block;margin:5px}footer{margin-top:40px;color:#526478}img{max-width:100%}</style><main>'''
    content+=f'<header><h1>Supermarket · Bộ sơ đồ UML</h1><p>Ngày lập: {DATE} · {stats["modules"]} nhóm chức năng · {stats["files"]} tệp draw.io · {stats["pages"]} trang sơ đồ</p></header>'
    content+='<div class="note">Mở tệp .drawio bằng diagrams.net: File → Open From → Device. Chọn trang bằng thanh tab phía dưới. Tất cả ô và đường nối đều chỉnh sửa được. SVG là bản xem nhanh vector, không cần mạng.</div>'
    content+='<nav>'+''.join(f'<a href="#{f}">{f}</a>' for f in FOLDERS)+'</nav>'
    content+=''.join(sections)+'<footer>General + UML native shapes · Mô hình theo mã nguồn, không thêm nghiệp vụ chưa triển khai · Xem README.md và coverage.json để đối chiếu.</footer></main></html>'
    (OUT/'index.html').write_text(content,encoding='utf-8')

def main():
    OUT.mkdir(parents=True,exist_ok=True)
    save(FOLDERS[0],'00-toan-he-thong',[system_activity()],kind='overview')
    for module in MODULES:
        save(FOLDERS[0],module,[overview(module)],module,'overview')
        save(FOLDERS[1],module,[activity(f) for f in FLOWS if f['module']==module],module,'detailed-activity')
    for mode,folder in [('domain',FOLDERS[2]),('database',FOLDERS[3])]:
        save(folder,'00-toan-he-thong',[relational(mode=mode)],kind=mode)
        for module in MODULES: save(folder,module,[relational(module,mode)],module,mode)
    save(FOLDERS[4],'00-thuc-the-jpa',[relational(mode='entity')],kind='entity-classes')
    save(FOLDERS[4],'00-frontend',[frontend()],kind='frontend-components')
    save(FOLDERS[4],'00-enum-vai-tro-trang-thai',[enums()],kind='enum-classes')
    save(FOLDERS[4],'00-thanh-phan-dung-chung',[common_classes()],kind='common-classes')
    for module in MODULES: save(FOLDERS[4],module,implementation(module),module,'implementation-classes')
    stats=validate()
    (OUT/'manifest.json').write_text(json.dumps(dict(date=DATE,stats=stats,diagrams=MANIFEST),ensure_ascii=False,indent=2),encoding='utf-8')
    coverage=[dict(code=f['code'],module=f['module'],title=f['title'],endpoint=f['endpoint'],
                   drawio=FOLDERS[1]+'/'+f['module']+'.drawio',page='ACT-'+f['code'],sources=module_sources(f['module'])) for f in FLOWS]
    (OUT/'coverage.json').write_text(json.dumps(coverage,ensure_ascii=False,indent=2),encoding='utf-8')
    (OUT/FOLDERS[3]/'data-dictionary.json').write_text(json.dumps(dict(tables=TABLES,foreign_keys=REFS,sources=SQL_SOURCES),ensure_ascii=False,indent=2),encoding='utf-8')
    api_coverage()
    index_html(stats)
    print(json.dumps(stats,ensure_ascii=False))

def api_coverage():
    mapping={
        'AuthController':dict(login='AUTH-01',me='AUTH-02',logout='AUTH-03'),
        'AccountController':dict(changePassword='ACC-03',forgotPassword='ACC-04',requests='ACC-05',approve='ACC-05',reject='ACC-06',accounts='ACC-01',create='ACC-01',enabled='ACC-02'),
        'AiController':dict(status='AI-01',recognize='AI-01',chat='AI-02'),
        'CatalogController':dict(categories='CAT-01',searchSkus='POS-01',byCode='POS-01',createCategory='CAT-01',updateCategory='CAT-01',deleteCategory='CAT-01',products='CAT-02',createProduct='CAT-02',updateProduct='CAT-03',addSku='CAT-04',updateSku='CAT-04',suppliers='STK-02',createSupplier='STK-02',updateSupplier='STK-02'),
        'StockController':dict(inventory='STK-01',lowStock='STK-01',min='STK-01',warehouses='STK-03',createWarehouse='STK-03',imports='STK-04',createImport='STK-04'),
        'PosController':dict(create='POS-03',pay='PAY-01 / PAY-02 / PAY-04',cancel='PAY-03',get='INV-01 / PAY-04',recent='INV-01',paymentConfig='PAY-02'),
        'ReportController':dict(summary='RPT-01',forecast='RPT-02',recommendations='RPT-03'),
    }
    rows=[]
    for owner,methods in mapping.items():
        code=JAVA_FILES[owner].read_text(encoding='utf-8')
        base=re.search(r'@RequestMapping\("([^"]+)"\)',code);base=base.group(1) if base else ''
        found={}
        annotations=list(re.finditer(r'@(Get|Post|Put|Delete)Mapping\("([^"]+)"\)',code))
        for index,match in enumerate(annotations):
            tail=code[match.end():annotations[index+1].start() if index+1<len(annotations) else len(code)]
            declaration=re.search(r'public\s+[\w<>., ]+?\s+(\w+)\(',tail)
            assert declaration,(owner,tail[:80])
            method=declaration.group(1);assert method in methods,(owner,method)
            found[method]=True
            codes=methods[method];first=codes.split(' / ')[0]
            flow_spec=next(f for f in FLOWS if f['code']==first)
            rows.append(dict(http_method=match.group(1).upper(),endpoint=base+match.group(2),
                             controller=owner+'.'+method,activity_pages=codes,
                             diagram=FOLDERS[1]+'/'+flow_spec['module']+'.drawio'))
        assert set(found)==set(methods),(owner,set(methods)-set(found))
    with (OUT/'api-coverage.csv').open('w',encoding='utf-8-sig',newline='') as file:
        writer=csv.DictWriter(file,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    return rows

if __name__=='__main__':main()
