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
LIGNE = re.compile(r'(?:Ligne|Line) \d+')
ESSAIS = 15
COMPRIS = r'(?:J’ai compris, ajouter une liste|I understand, add a list)'
ESSAI = r'(?:Écran d’essai|Test screen)'
REGLAGES = r'(?:Réglages|Settings)'
A_PROPOS = r'(?:À propos|About)'


class Echec(Exception):
    pass


def adb(*args):
    r = subprocess.run(['adb', *args], capture_output=True, text=True, timeout=180, check=False)
    if r.returncode:
        raise Echec(f'adb {args[0]} : {(r.stderr or r.stdout).strip()}')
    return r.stdout


def noeuds(appareil):
    appareil('shell', 'uiautomator', 'dump', ECRAN)
    return list(ET.fromstring(appareil('exec-out', 'cat', ECRAN)).iter('node'))


def lire_ecran(appareil):
    return [(n.get('text', ''), n.get('bounds', '')) for n in noeuds(appareil)]


def descendre_aux_lignes(appareil, attendre):
    """Appuie sur la flèche du bas jusqu'à ce qu'une ligne ait la main : des boutons la précèdent."""
    for _ in range(ESSAIS):
        appareil('shell', 'input', 'keyevent', 'DPAD_DOWN')
        attendre(1)
        try:
            choisis = [n for n in noeuds(appareil) if n.get('focused') == 'true']
        except (Echec, ET.ParseError):
            continue  # écran en cours de changement
        if any(LIGNE.fullmatch(t.get('text', '')) for n in choisis for t in n.iter('node')):
            return
    raise Echec('la flèche du bas n\'atteint aucune ligne')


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


def descendre_au_bouton(appareil, motif, attendre):
    """Attend un bouton ; s'il est sous le bord de l'écran, descend jusqu'à lui comme avec la télécommande."""
    for essai in range(ESSAIS):
        try:
            if any(re.fullmatch(motif, texte) for texte, _bornes in lire_ecran(appareil)):
                return
        except (Echec, ET.ParseError):
            pass  # écran en cours de changement : on relit
        if essai > 1:
            appareil('shell', 'input', 'keyevent', 'DPAD_DOWN')
        attendre(1)
    raise Echec(f'bouton introuvable, même en descendant : {motif}')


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
    for bouton in (REGLAGES, A_PROPOS, ESSAI):
        descendre_au_bouton(appareil, bouton, attendre)
        cliquer(appareil, bouton)


def ouvrir(appareil, categorie):
    nom = f'android.intent.category.{categorie}'
    trouve = appareil('shell', 'cmd', 'package', 'resolve-activity', '--brief',
                      '-a', 'android.intent.action.MAIN', '-c', nom, PAQUET)
    if f'{PAQUET}/' not in trouve:
        raise Echec(f'entrée d\'accueil absente : {categorie}')
    appareil('shell', 'am', 'start', '-W', '-a', 'android.intent.action.MAIN', '-c', nom, '-n', f'{PAQUET}/.MainActivity')


def installer(appareil, apk, *options):
    """Copie d'abord le fichier. Envoyé directement, Android 7.1 se bloque 8 fois sur 50 si l'application tourne."""
    appareil('install', '--no-streaming', *options, apk)


def essayer(appareil, premiere, seconde, attendre=time.sleep):
    installer(appareil, premiere)
    for categorie in ('LEANBACK_LAUNCHER', 'LAUNCHER'):
        ouvrir(appareil, categorie)
    aller_aux_essais(appareil, attendre, premiere_fois=True)
    avant = int(attendre_texte(appareil, VERSION, attendre))
    temoin = attendre_texte(appareil, TEMOIN, attendre)

    descendre_aux_lignes(appareil, attendre)
    appareil('shell', 'input', 'keyevent', 'DPAD_CENTER')
    choisie = attendre_texte(appareil, CHOIX, attendre)
    visee = '3' if choisie != '3' else '2'
    cliquer(appareil, f'(?:Ligne|Line) {visee}')
    attendre_texte(appareil, CHOIX, attendre, visee)

    installer(appareil, seconde, '-r')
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
        try:
            print('à l\'écran :', [t for t, _bornes in lire_ecran(adb) if t], file=sys.stderr)
        except (Echec, ET.ParseError) as illisible:
            print(f'écran illisible : {illisible}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
