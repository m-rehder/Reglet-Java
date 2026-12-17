
using System.Text; using System.Text.RegularExpressions; using System.IO.Compression; using Reglet;
internal static class Rec {
  static int n; static readonly HashSet<string> seen = new();
  static string Dir => Environment.GetEnvironmentVariable("REC_DIR")!;
  static void Save(ReadOnlySpan<byte> d) { if (d.Length > 2_000_000) return; var h = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(d)); if (seen.Add(h)) File.WriteAllBytes(Path.Combine(Dir, $"case{n++:0000}.bin"), d.ToArray()); }
  public static byte[] ToSvg(byte[] d, ICollection<string>? w = null) { Save(d); return ImageConversion.ToSvg(d, w); }
  public static byte[] ToPng(byte[] d) { Save(d); return ImageConversion.ToPng(d); }
  public static ImageConversion.Raster Decode(byte[] d) { Save(d); return ImageConversion.Decode(d); }
  static uint Crc(byte[] d) { var c = new uint[256]; for (uint i=0;i<256;i++){var x=i; for(var k=0;k<8;k++) x=(x&1)!=0?0xEDB88320u^(x>>1):x>>1; c[i]=x;} var r=0xFFFFFFFFu; foreach(var b in d) r=c[(r^b)&255]^(r>>8); return ~r; }
  static string Line(byte[] d) {
    try {
      if (ImageConversion.IsMetafile(d)) { var w = new List<string>(); string svg; try { svg = Encoding.UTF8.GetString(ImageConversion.ToSvg(d, w)); } catch (ImageException e) { return "error\t" + e.Message.Split(':')[0] + "\t" + string.Join("|", w); }
        svg = Regex.Replace(svg, "data:image/png;base64,([^\"]*)", m => { var p = Convert.FromBase64String(m.Groups[1].Value); return "png:" + (p.Length < 42 || p[12] != 'I' ? p.Length.ToString() : Pixels(p)); });
        return "svg\t" + string.Join("|", w) + "\t" + svg.Replace("\n", "~"); }
      var r = ImageConversion.Decode(d); return $"raster\t{r.Width} {r.Height} {r.HasAlpha} {r.MoreFrames} {Crc(r.Pixels):x8}".ToLowerInvariant();
    } catch (ImageException e) { return "error\t" + e.Message.Split(':')[0]; } }
  static string Pixels(byte[] p) { var l = p[33]<<24|p[34]<<16|p[35]<<8|p[36]; try { using var z = new ZLibStream(new MemoryStream(p, 41, l), CompressionMode.Decompress); var o = new MemoryStream(); z.CopyTo(o); return $"{Convert.ToHexString(p.AsSpan(16,10)).ToLowerInvariant()}:{Crc(o.ToArray()):x8}"; } catch (Exception) { return p.Length.ToString(); } }
  static int Main(string[] a) {
    if (a[0] == "dump") { Console.WriteLine(MetafileChecks.Run() + " " + ImageConversionChecks.Run()); return 0; }
    using var o = new StreamWriter(a[1]); o.NewLine = "\n";
    foreach (var f in Directory.GetFiles(a[0]).Order(StringComparer.Ordinal)) o.WriteLine(Path.GetFileName(f) + "\t" + Line(File.ReadAllBytes(f)));
    return 0; } }
