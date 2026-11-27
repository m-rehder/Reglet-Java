# Rewrites the permits clauses of the sealed model bases from the subclasses found in reglet-core.
import os, re
root = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../../reglet-core/src/main/java/io/github/mrehder/reglet')
for base in ('Block', 'Inline'):
    subs = []
    for d, _, files in os.walk(root):
        for f in files:
            src = open(os.path.join(d, f)).read()
            for m in re.finditer(r'(?:final|non-sealed|sealed) class (\w+)\s+extends ' + base + r'\b', src):
                pkg = os.path.relpath(d, root).replace(os.sep, '.')
                subs.append(m.group(1) if pkg == '.' else 'io.github.mrehder.reglet.' + pkg + '.' + m.group(1))
    p = os.path.join(root, base + '.java')
    s = open(p).read()
    s = re.sub(r'permits\s[^{]*\{', 'permits\n        ' + ',\n        '.join(sorted(subs, key=lambda x: x.split('.')[-1])) + ' {', s)
    s = re.sub(r'import io\.github\.mrehder\.reglet\.internal\.\w+;\n', '', s)
    open(p, "w").write(re.sub(r"\n{3,}", "\n\n", s))
