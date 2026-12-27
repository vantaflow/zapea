#!/usr/bin/env python3
"""Contrôle que le numéro de version augmente toujours.

Usage : verifier_version.py version.properties [--etiquette apk-N] [--codes N N+1]
"""
import argparse
import sys
from pathlib import Path


def lire(texte):
    lignes = (l.strip() for l in texte.splitlines())
    return dict(l.split('=', 1) for l in lignes if '=' in l and not l.startswith('#'))


def controler(texte, etiquette=None, codes=None):
    valeurs = lire(texte)
    try:
        numero, dernier = int(valeurs['numero']), int(valeurs['dernierNumeroRemis'])
    except (KeyError, ValueError):
        return ['numero ou dernierNumeroRemis absent ou illisible']
    erreurs = []
    if numero <= dernier:
        erreurs.append(f'numéro {numero} : doit dépasser le dernier remis, {dernier}')
    if etiquette is not None and etiquette != f'apk-{numero}':
        erreurs.append(f'étiquette « {etiquette} » : « apk-{numero} » attendue')
    if codes is not None and codes != [numero, numero + 1]:
        erreurs.append(f'numéros des APK {codes} : {[numero, numero + 1]} attendus')
    return erreurs


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('fichier')
    p.add_argument('--etiquette')
    p.add_argument('--codes', nargs=2, type=int)
    a = p.parse_args()
    erreurs = controler(Path(a.fichier).read_text(encoding='utf-8'), a.etiquette, a.codes)
    print('\n'.join(erreurs) or 'version conforme')
    return 1 if erreurs else 0


if __name__ == '__main__':
    sys.exit(main())
