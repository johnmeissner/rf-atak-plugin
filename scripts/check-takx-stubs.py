#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
# Copyright (c) 2026 johnmeissner (rf-atak-plugin)
"""Checks takx/api-stubs against TAKX's real API source.

Usage: check-takx-stubs.py STUBS_DIR TAKX_REPO [COMMONCOMMO_DIR]

For each stand-in it finds the real type (TAKX's Platform module, or commoncommo for com.atakmap.commoncommo) and
checks the kind (class, interface, enum, annotation), every method (name, parameter types, return type), every
enum constant and every annotation element. Annotations like @Nonnull and parameter names are ignored.
"""
import os
import re
import sys

KIND = re.compile(r'\b(class|interface|enum|@interface)\s+(\w+)')


def strip(src):
    src = re.sub(r'/\*.*?\*/', ' ', src, flags=re.S)
    src = re.sub(r'//[^\n]*', ' ', src)
    src = re.sub(r'"(?:\\.|[^"\\])*"', '""', src)
    src = re.sub(r'@\w+(\.\w+)*(\s*\([^()]*(\([^()]*\)[^()]*)*\))?', lambda m: '' if not m.group(0).startswith('@interface') else m.group(0), src)
    return re.sub(r'\s+', ' ', src)


def simple(t):
    t = re.sub(r'<.*>', '', t).strip()
    t = t.replace('final ', '').strip()
    return t.split('.')[-1]


def methods(body):
    out = set()
    for m in re.finditer(r'([\w.<>\[\], ?]+?)\s+(\w+)\s*\(([^()]*)\)\s*(?:throws [\w., ]+)?\s*(?:default [^;{]+)?[;{]', body):
        ret, name, params = m.group(1).split()[-1], m.group(2), m.group(3)
        if re.search(r"\b(new|return|throw)\s*$", m.group(1)):
            continue
        if name in ('if', 'for', 'while', 'switch', 'catch', 'return', 'new', 'synchronized') or ret in ('new', 'return', 'else', 'throw'):
            continue
        ps = []
        for p in [x.strip() for x in params.split(',') if x.strip()]:
            toks = p.replace('final ', '').split()
            ps.append(simple(' '.join(toks[:-1])) if len(toks) > 1 else simple(toks[0]))
        out.add((simple(ret), name, tuple(ps)))
    return out


def ctors(body, cls):
    out = set()
    for m in re.finditer(r'\b' + cls + r'\s*\(([^()]*)\)\s*(?:throws [\w., ]+)?\s*\{', body):
        ps = []
        for p in [x.strip() for x in m.group(1).split(',') if x.strip()]:
            toks = p.replace('final ', '').split()
            ps.append(simple(' '.join(toks[:-1])))
        out.add(tuple(ps))
    return out


def enum_constants(body, name):
    m = re.search(r'enum\s+' + name + r'\s*\{(.*?)(;|\})', body)
    if not m:
        return set()
    return {re.match(r'\s*(\w+)', c).group(1) for c in m.group(1).split(',') if re.match(r'\s*(\w+)', c)}


def main():
    stubs, takx = sys.argv[1], sys.argv[2]
    commo = sys.argv[3] if len(sys.argv) > 3 else None
    roots = [os.path.join(takx, 'Platform/src/main/java')]
    bad = 0
    checked = 0
    for dirpath, _, files in os.walk(stubs):
        for f in files:
            if not f.endswith('.java'):
                continue
            rel = os.path.relpath(os.path.join(dirpath, f), stubs)
            real = None
            for r in roots + ([commo] if commo else []):
                p = os.path.join(r, rel)
                if os.path.exists(p):
                    real = p
            if real is None:
                if rel.startswith('com/atakmap/commoncommo/') and not commo:
                    print('skip %s (no commoncommo source given)' % rel)
                    continue
                print('MISSING %s: no such type in TAKX' % rel)
                bad += 1
                continue
            s, r = strip(open(os.path.join(dirpath, f)).read()), strip(open(real).read())
            name = f[:-5]
            sk = [k for k, n in KIND.findall(s) if n == name]
            rk = [k for k, n in KIND.findall(r) if n == name]
            if sk[:1] != rk[:1]:
                print('KIND %s: stand-in is %s, TAKX has %s' % (rel, sk[:1], rk[:1]))
                bad += 1
            rm = methods(r)
            for m in methods(s):
                if m[1] == name:
                    continue
                if m not in rm:
                    print('METHOD %s: %s %s(%s) not in TAKX' % (rel, m[0], m[1], ', '.join(m[2])))
                    bad += 1
                checked += 1
            for c in ctors(s, name):
                if c not in ctors(r, name):
                    print('CONSTRUCTOR %s: %s(%s) not in TAKX' % (rel, name, ', '.join(c)))
                    bad += 1
                checked += 1
            for en in re.findall(r'enum\s+(\w+)', s):
                missing = enum_constants(s, en) - enum_constants(r, en)
                if missing:
                    print('ENUM %s: %s.%s not in TAKX' % (rel, en, sorted(missing)))
                    bad += 1
                checked += 1
    print('%d checks, %d problems' % (checked, bad))
    sys.exit(1 if bad else 0)


main()
