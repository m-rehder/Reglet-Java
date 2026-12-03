Referenz für `HtmlTest.readsAndWritesAsDotNet`: ins Scratchpad kopieren, `Program.cs.example` → `Program.cs`, dann
`DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1 REGLET_REFERENCE=~/Projects/Reglet dotnet run -- …/parity/html-cases.txt cases.net.txt`.
Das Programm schreibt nur die Fälle; den Abschnitt `### sample` aus dem alten `html-cases.net.txt` dahinter hängen.
Die Dateien binär zusammenfügen (Fall 9 enthält `\r`, Pythons Textmodus macht daraus `\n`).
