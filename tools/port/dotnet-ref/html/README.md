Reference for `HtmlTest.readsAndWritesAsDotNet`: copy to the scratchpad, `Program.cs.example` → `Program.cs`, then
`DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1 REGLET_REFERENCE=~/Projects/Reglet dotnet run -- …/parity/html-cases.txt cases.net.txt`.
The program writes only the cases; append the `### sample` section from the old `html-cases.net.txt` after them.
Join the files in binary mode (case 9 contains `\r`, Python's text mode turns it into `\n`).
