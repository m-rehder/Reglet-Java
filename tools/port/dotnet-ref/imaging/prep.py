import glob,os,re
# prep.py <folder with raster.cs as Jr.cs and a src/ folder>
import sys
T=os.environ['REGLET_REFERENCE']+'/tests/Reglet.CompatibilityTests/'; J=sys.argv[1]+'/'; O=J+'src/'
raster=sorted(os.path.basename(p) for p in glob.glob(T+'RasterChecks*.cs'))
for n in raster:
    s=open(T+n,encoding='utf-8-sig').read()
    s=s.replace('PdfRasterizer.','Cap.').replace('PdfFile.Load(','Cap.Load(')
    s=s.replace('        if (!condition)\n        {\n            throw new InvalidOperationException(message);\n        }','')
    s=s.replace('private static double AgainstPoppler(string pdftoppm, string file, int page, PdfPageImage ours, int dpi = 50)\n    {','private static double AgainstPoppler(string pdftoppm, string file, int page, PdfPageImage ours, int dpi = 50)\n    {\n        if (pdftoppm.Length > 0) return 0;')
    s=s.replace('            File.WriteAllBytes(input, pdf);\n            using (var process','            File.WriteAllBytes(input, pdf); Cap.Add(pdf); if (pdf.Length > 0) return;\n            using (var process')
    s=s.replace('                File.WriteAllBytes(input, pdf);\n                using','                File.WriteAllBytes(input, pdf); Cap.Add(pdf); if (pdf.Length > 0) continue;\n                using')
    open(O+n,'w',encoding='utf-8').write(s)
others=[p for p in sorted(glob.glob(T+'*.cs')) if os.path.basename(p) not in raster]
inc=''.join('<Compile Include="%s" />'%p for p in [J+'Jr.cs']+[O+n for n in raster]+others)
print(inc)  # the Compile items for ref.csproj (AssemblyName Reglet.CompatibilityTests, StartupObject Jr)
