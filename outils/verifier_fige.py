#!/usr/bin/env python3
"""Refuse toute action GitHub sans empreinte de commit et toute version flottante.

Usage : verifier_fige.py [racine du dépôt]
"""
import re
import sys
from pathlib import Path

A_REMPLIR = 'A_FIGER'
ACTION = re.compile(r'^\s*(?:-\s*)?uses:\s*(\S+)', re.M)
FIGEE = re.compile(r'[\w./-]+@[0-9a-f]{40}')
VERSION = re.compile(r'^([\w-]+)\s*=\s*"([^"]*)"', re.M)
# KSP porte aussi la version de Kotlin : 2.2.20-2.0.4.
EXACTE = re.compile(r'\d+(\.\d+)*(-\d+(\.\d+)*)?')


def controler_workflow(texte):
    erreurs = [f'action non figée : {a}' for a in ACTION.findall(texte) if not FIGEE.fullmatch(a)]
    if A_REMPLIR in texte:
        erreurs.append('valeur à relever encore présente')
    return erreurs


def controler_catalogue(texte):
    versions = texte.split('[versions]', 1)[-1].split('\n[', 1)[0]
    return [f'version non exacte : {n} = {v}' for n, v in VERSION.findall(versions) if not EXACTE.fullmatch(v)]


def main(racine):
    erreurs = []
    for f in sorted((racine / '.github/workflows').glob('*.yml')):
        erreurs += [f'{f.name} : {e}' for e in controler_workflow(f.read_text(encoding='utf-8'))]
    erreurs += controler_catalogue((racine / 'gradle/libs.versions.toml').read_text(encoding='utf-8'))
    print('\n'.join(erreurs) or 'actions et versions figées')
    return 1 if erreurs else 0


if __name__ == '__main__':
    sys.exit(main(Path(sys.argv[1] if len(sys.argv) > 1 else '.')))
