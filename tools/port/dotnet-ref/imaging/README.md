# .NET reference for `reglet-imaging`

`raster.cs.example` is the `Program.cs` (as `Jr.cs`) of a project that references every module of .NET and compiles the checks of
`tests/Reglet.CompatibilityTests` with it; `prep.py` writes copies of `RasterChecks*.cs` that hand each PDF they draw to the
program, and prints the `Compile` items.

```
Jr capture <folder>              every PDF the checks draw (about 3,850, damaged copies included)
Jr <out> <list of PDFs> <dpi>    pixels, warnings and XPS parts of each, as <name>.net and <name>-<page>.rawnet
Jr fixture <folder> <list>       the same at 72 dpi with the test font standing in: the content of raster.zip
```

`Jr.java.example` (package `com.maganati.reglet.imaging`, run on the class path) writes the same files for Java (`.java`,
`.rawjava`). `raster.zip` in `reglet-imaging/src/test/resources/raster` holds, for the PDFs below 60 KB, two of each run of
equal size: the PDF, `<name>.txt` (the hashes of pixels left out, of PNG parts replaced by `PNG`) and `<name>-<page>.raw` (the
inflated image data).
