# prep.py <folder with css.cs as Js.cs>: patches CssChecks so that Js can keep the HTML it lays out
import glob,os,re
import sys
T=os.environ['REGLET_REFERENCE']+'/tests/Reglet.CompatibilityTests/'; J=sys.argv[1]+'/' # the folder with css.cs as Js.cs
s=open(T+'CssChecks.cs',encoding='utf-8-sig').read()
s=s.replace('        using var output = new MemoryStream();\n        var result = new HtmlPdfWriter()','        Cap.Add(html); using var output = new MemoryStream();\n        var result = new HtmlPdfWriter()')
assert 'Cap.Add' in s
open(J+'CssChecks.cs','w',encoding='utf-8').write(s)
others=[p for p in sorted(glob.glob(T+'*.cs')) if os.path.basename(p)!='CssChecks.cs']
print(''.join('<Compile Include="%s" />'%p for p in [J+'Js.cs',J+'CssChecks.cs']+others))  # the Compile items for ref.csproj (AssemblyName Reglet.CompatibilityTests, StartupObject Js)
