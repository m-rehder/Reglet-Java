import sys,os,re,zlib
d=sys.argv[1]; show=int(sys.argv[2]) if len(sys.argv)>2 else 6
def norm(b):
    if b[:5]!=b'%PDF-': return b
    def inf(m):
        x=m[2]
        if b'FlateDecode' in m[1]:
            try: x=zlib.decompressobj().decompress(x)
            except Exception: pass
        return re.sub(rb'/Length1? \d+',b'/Length N',m[1])+b'stream\n'+x+b'\nendstream'
    b=re.sub(rb'(<<(?:(?!stream\r?\n|endobj).)*?)stream\r?\n(.*?)\r?\nendstream',inf,b,flags=re.S)
    b=re.sub(rb'\d{10} \d{5} [nf]',b'X',b); b=re.sub(rb'startxref\s+\d+',b'',b)
    b=re.sub(rb'/(CreationDate|ModDate) ?\(.*?\)',b'',b); return re.sub(rb'/ID ?\[.*?\]',b'',b)
n=eq=we=0; out=[]
for f in sorted(os.listdir(d)):
    if not f.endswith('.net'): continue
    g=f'{d}/{f[:-4]}'; n+=1; a=norm(open(g+'.net','rb').read()); b=norm(open(g+'.java','rb').read()) if os.path.exists(g+'.java') else b'MISSING'
    r=lambda p:open(p,encoding='utf-8').read() if os.path.exists(p) else ''
    wa,wb=r(g+'.wnet'),r(g+'.wjava'); we+=wa==wb
    if wa!=wb: out.append((f+' WARN',wa,wb))
    if a==b: eq+=1; continue
    i=next((i for i,(x,y) in enumerate(zip(a,b)) if x!=y),min(len(a),len(b))); out.append((f,a[max(0,i-130):i+90],b[max(0,i-130):i+90]))
print('compared',n,'pdf equal',eq,'warnings equal',we)
for f,a,b in out[:show]: print('---',f,'\n N',repr(a)[:700],'\n J',repr(b)[:700])
