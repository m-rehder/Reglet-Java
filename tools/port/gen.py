"""Generates Java wither classes from compact specs (port helper, not part of the library).

Spec: dict(name, doc, pkg='', extends=None, implements=[], fields=[...], equality=True,
           ctor=True (public no-arg ctor), extra='', imports=[], final=True, visibility='public')
Field: (type, name, doc, default=None, check=None, assign=None, nonnull=False)
  check: Java statements validating `value`; assign: expression stored (default `value`).
"""
import os, sys

BASE = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../../reglet-core/src/main/java/io/github/mrehder/reglet')

def cap(n):
    return n[0].upper() + n[1:]

def gen(s):
    name = s['name']
    pkg = 'io.github.mrehder.reglet' + (('.' + s['pkg']) if s.get('pkg') else '')
    fields = [dict(zip(('type', 'name', 'doc', 'default', 'check', 'assign', 'nonnull'), f + (None,) * (7 - len(f)))) for f in s['fields']]
    imports = set(s.get('imports', []))
    if s.get('equality', True) or any(f['nonnull'] for f in fields) or 'Objects.' in (s.get('extra','') + s.get('extra_top','') + ''.join(str(f.get('check') or '') for f in fields)):
        imports.add('java.util.Objects')
    out = [f'package {pkg};', '']
    for i in sorted(imports):
        out.append(f'import {i};')
    if imports:
        out.append('')
    out.append('/** ' + s['doc'] + ' */')
    ext = f" extends {s['extends']}" if s.get('extends') else ''
    impl = ['Cloneable'] + s.get('implements', [])
    vis = s.get('visibility', 'public')
    vis = vis + ' ' if vis else ''
    out.append(f"{vis}{'final ' if s.get('final', True) else ''}class {name}{ext} implements {', '.join(impl)} {{")
    for f in fields:
        d = f' = {f["default"]}' if f['default'] else ''
        out.append(f'    private {f["type"]} {f["name"]}{d};')
    out.append('')
    if s.get('ctor', True):
        out += [f'    /** Creates an instance with default values. */', f'    public {name}() {{}}', '']
    if s.get('extra_top'):
        out.append(s['extra_top'].rstrip('\n'))
        out.append('')
    for f in fields:
        n, t = f['name'], f['type']
        out += [f'    /** {f["doc"]} */', f'    public {t} {n}() {{', f'        return {n};', '    }', '']
        out += [f'    /** Returns a copy with {{@link #{n}()}} set. */', f'    public {name} with{cap(n)}({t} value) {{']
        if f['nonnull']:
            out.append(f'        Objects.requireNonNull(value, "{n}");')
        if f['check']:
            for line in f['check'].strip().split('\n'):
                out.append('        ' + line)
        out += [f'        {name} copy = copy();', f'        copy.{n} = {f["assign"] or "value"};', '        return copy;', '    }', '']
    if s.get('extra'):
        out.append(s['extra'].rstrip('\n'))
        out.append('')
    if s.get('equality', True):
        comps = ' && '.join(f'Objects.equals({f["name"]}, other.{f["name"]})' for f in fields) or 'true'
        out += ['    @Override', '    public boolean equals(Object obj) {',
                f'        return obj instanceof {name} other && {comps};', '    }', '',
                '    @Override', '    public int hashCode() {',
                f'        return Objects.hash({", ".join(f["name"] for f in fields)});', '    }', '']
    out += [f'    private {name} copy() {{', '        try {', f'            return ({name}) super.clone();',
            '        } catch (CloneNotSupportedException e) {', '            throw new AssertionError(e);', '        }', '    }', '}', '']
    path = os.path.join(BASE, *(s.get('pkg', '').split('.') if s.get('pkg') else []), name + '.java')
    with open(path, 'w') as fh:
        fh.write('\n'.join(out))
    print('wrote', path)

if __name__ == '__main__':
    ns = {}
    exec(open(sys.argv[1]).read(), ns)
    for spec in ns['SPECS']:
        gen(spec)
