import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import essai_apk as e


def noeud(texte, y=0, choisi=False):
    return (f'<node text="" focused="{str(choisi).lower()}" bounds="[0,{y}][100,{y + 40}]">'
            f'<node text="{texte}" bounds="[0,{y}][100,{y + 40}]"/></node>')


class FauxAppareil:
    """Joue la box : garde le témoin entre deux versions, sauf si on demande une panne."""

    def __init__(self, perd_temoin=False, souris=True, fleches=True, entree=True, refuse_maj=False,
                 oublie_droits=False, sous_le_bord=0):
        self.perd_temoin, self.souris, self.fleches = perd_temoin, souris, fleches
        self.entree, self.refuse_maj = entree, refuse_maj
        self.version, self.temoin, self.choix, self.bas = 0, 'ABC234', None, 0
        self.descendu = 0
        self.oublie_droits, self.ecran = oublie_droits, 'bienvenue'
        # Appuis sur la flèche avant que « À propos » se voie, dans les réglages.
        self.sous_le_bord = sous_le_bord

    def __call__(self, *args):
        if args[0] == 'install':
            if self.version and self.refuse_maj:
                raise e.Echec('INSTALL_FAILED_UPDATE_INCOMPATIBLE')
            self.version += 1
            self.choix, self.bas = None, 0
            self.ecran = 'bienvenue' if self.version == 1 or self.oublie_droits else 'chaines'
            if self.version > 1 and self.perd_temoin:
                self.temoin = 'ZZZ999'
        commande = ' '.join(args)
        if 'resolve-activity' in commande:
            return 'app.zapea.tv/.MainActivity' if self.entree else 'No activity found'
        if 'DPAD_DOWN' in commande and self.fleches:
            if self.ecran == 'essais':
                self.bas += 1
            else:
                self.descendu += 1
        if 'DPAD_CENTER' in commande:
            if self.ecran == 'bienvenue':
                self.ecran = 'ajouter'
            elif self.ecran == 'essais' and self.bas > 1:
                self.choix = self.bas - 1
            elif self.ecran == 'essais':
                self.ecran = 'autre-essai'
        if 'BACK' in commande and self.ecran == 'ajouter':
            self.ecran = 'chaines'
        if 'mouse tap' in commande and self.souris:
            suites = {'chaines': 'reglages', 'reglages': 'a-propos', 'a-propos': 'essais'}
            if self.ecran in suites:
                self.ecran, self.descendu = suites[self.ecran], 0
            else:
                self.choix = (int(args[-1]) - 20) // 100
        autres = {'bienvenue': 'J’ai compris, ajouter une liste', 'ajouter': 'Compte Xtream',
                  'chaines': 'Réglages', 'reglages': 'À propos', 'a-propos': 'Écran d’essai',
                  'autre-essai': 'Essai du guide'}
        if 'cat' in args and self.ecran == 'reglages' and self.descendu < self.sous_le_bord:
            return f'<hierarchy>{noeud("Vos listes")}</hierarchy>'
        if 'cat' in args and self.ecran in autres:
            return f'<hierarchy>{noeud(autres[self.ecran])}</hierarchy>'
        if 'cat' in args:
            n = [noeud(f'Version 0.1.0 ({self.version})'), noeud(f'Témoin : {self.temoin}')]
            n += [noeud('Essai des formats', 40, self.bas == 0), noeud('Essai du guide', 60, self.bas == 1)]
            n += [noeud(f'Ligne {i}', i * 100, self.bas == i + 1) for i in range(1, 5)]
            if self.choix:
                n.append(noeud(f'Ligne {self.choix} choisie'))
            return f'<hierarchy>{"".join(n)}</hierarchy>'
        return ''


def lancer(**panne):
    return e.essayer(FauxAppareil(**panne), 'un.apk', 'deux.apk', attendre=lambda _: None)


class Essai(unittest.TestCase):
    def test_parcours_complet(self):
        self.assertEqual(lancer(), 'ABC234')

    def test_un_bouton_sous_le_bord_se_trouve_en_descendant(self):
        self.assertEqual(lancer(sous_le_bord=6), 'ABC234')
        with self.assertRaises(e.Echec):
            lancer(sous_le_bord=99)

    def test_pannes_detectees(self):
        for panne in ({'perd_temoin': True}, {'souris': False}, {'fleches': False}, {'entree': False}, {'refuse_maj': True},
                      {'oublie_droits': True}):
            with self.subTest(panne), self.assertRaises(e.Echec):
                lancer(**panne)


if __name__ == '__main__':
    unittest.main()
