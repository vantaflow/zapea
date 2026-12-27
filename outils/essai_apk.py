#!/usr/bin/env python3
"""Essaie les deux APK signés sur l'appareil branché : installation, flèches, souris, mise à jour.

Usage : essai_apk.py VERSION_N.apk VERSION_N+1.apk
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PAQUET = 'app.zapea.tv'
ECRAN = '/sdcard/ecran.xml'
VERSION = re.compile(r'Version \S+ \((\d+)\)')
TEMOIN = re.compile(r'(?:Témoin|Marker) ?: (\S+)')
CHOIX = re.compile(r'(?:Ligne|Line) (\d+) (?:choisie|selected)')
ESSAIS = 15
COMPRIS = r'(?:J’ai compris, ajouter une liste|I understand, add a list)'
ESSAI = r'(?:Écran d’essai|Test screen)'
LISTES = r'(?:Vos listes|Your lists)'


class Echec(Exception):
    pass


def adb(*args):
    r = subprocess.run(['adb', *args], capture_output=True, text=True, timeout=180, check=False)
    if r.returncode:
        raise Echec(f'adb {args[0]} : {(r.stderr or r.stdout).strip()}')
    return r.stdout


def lire_ecran(appareil):
    appareil('shell', 'uiautomator', 'dump', ECRAN)
    racine = ET.fromstring(appareil('exec-out', 'cat', ECRAN))
    return [(n.get('text', ''), n.get('bounds', '')) for n in racine.iter('node')]


def attendre_texte(appareil, motif, attendre, valeur=None):
    for _ in range(ESSAIS):
        try:
            for texte, _bornes in lire_ecran(appareil):
                m = motif.fullmatch(texte)
                if m and valeur in (None, m[1]):
                    return m[1]
        except (Echec, ET.ParseError):
            pass  # écran en cours de changement : on relit
        attendre(1)
    raise Echec(f'texte absent de l\'écran : {motif.pattern} {valeur or ""}')


def centre(appareil, motif):
    for texte, bornes in lire_ecran(appareil):
        if re.fullmatch(motif, texte):
            g, h, d, b = map(int, re.findall(r'\d+', bornes))
            return (g + d) // 2, (h + b) // 2
    raise Echec(f'élément absent de l\'écran : {motif}')


def cliquer(appareil, motif):
    x, y = centre(appareil, motif)
    appareil('shell', 'input', 'mouse', 'tap', str(x), str(y))


def aller_aux_essais(appareil, attendre, premiere_fois):
    if premiere_fois:
        attendre_texte(appareil, re.compile(f'({COMPRIS})'), attendre)
        appareil('shell', 'input', 'keyevent', 'DPAD_CENTER')
        attendre_texte(appareil, re.compile('(Compte Xtream|Xtream account)'), attendre)
        appareil('shell', 'input', 'keyevent', 'BACK')
    # Après la mise à jour, l'écran de bienvenue ne doit pas revenir : la base a été gardée.
    attendre_texte(appareil, re.compile(f'({LISTES})'), attendre)
    cliquer(appareil, LISTES)
    attendre_texte(appareil, re.compile(f'({ESSAI})'), attendre)
    cliquer(appareil, ESSAI)


def ouvrir(appareil, categorie):
    nom = f'android.intent.category.{categorie}'
    trouve = appareil('shell', 'cmd', 'package', 'resolve-activity', '--brief',
                      '-a', 'android.intent.action.MAIN', '-c', nom, PAQUET)
    if f'{PAQUET}/' not in trouve:
        raise Echec(f'entrée d\'accueil absente : {categorie}')
    appareil('shell', 'am', 'start', '-W', '-a', 'android.intent.action.MAIN', '-c', nom, '-n', f'{PAQUET}/.MainActivity')


def essayer(appareil, premiere, seconde, attendre=time.sleep):
    appareil('install', premiere)
    for categorie in ('LEANBACK_LAUNCHER', 'LAUNCHER'):
        ouvrir(appareil, categorie)
    aller_aux_essais(appareil, attendre, premiere_fois=True)
    avant = int(attendre_texte(appareil, VERSION, attendre))
    temoin = attendre_texte(appareil, TEMOIN, attendre)

    appareil('shell', 'input', 'keyevent', 'DPAD_DOWN')
    appareil('shell', 'input', 'keyevent', 'DPAD_CENTER')
    choisie = attendre_texte(appareil, CHOIX, attendre)
    visee = '3' if choisie != '3' else '2'
    cliquer(appareil, f'(?:Ligne|Line) {visee}')
    attendre_texte(appareil, CHOIX, attendre, visee)

    appareil('install', '-r', seconde)
    ouvrir(appareil, 'LAUNCHER')
    aller_aux_essais(appareil, attendre, premiere_fois=False)
    attendre_texte(appareil, VERSION, attendre, str(avant + 1))
    apres = attendre_texte(appareil, TEMOIN, attendre)
    if apres != temoin:
        raise Echec(f'témoin perdu à la mise à jour : {temoin} puis {apres}')
    return temoin


def main(chemins):
    if len(chemins) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    try:
        print(f'essai réussi, témoin conservé : {essayer(adb, *chemins)}')
    except Echec as e:
        print(f'ÉCHEC : {e}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
