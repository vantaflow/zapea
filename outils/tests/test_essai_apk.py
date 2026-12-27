import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import essai_apk as e


def noeud(texte, y=0):
    return f'<node text="{texte}" bounds="[0,{y}][100,{y + 40}]"/>'


class FauxAppareil:
    """Joue la box : garde le témoin entre deux versions, sauf si on demande une panne."""

    def __init__(self, perd_temoin=False, souris=True, fleches=True, entree=True, refuse_maj=False):
        self.perd_temoin, self.souris, self.fleches = perd_temoin, souris, fleches
        self.entree, self.refuse_maj = entree, refuse_maj
        self.version, self.temoin, self.choix, self.bas = 0, 'ABC234', None, 0

    def __call__(self, *args):
        if args[0] == 'install':
            if self.version and self.refuse_maj:
                raise e.Echec('INSTALL_FAILED_UPDATE_INCOMPATIBLE')
            self.version += 1
            self.choix, self.bas = None, 0
            if self.version > 1 and self.perd_temoin:
                self.temoin = 'ZZZ999'
        commande = ' '.join(args)
        if 'resolve-activity' in commande:
            return 'app.zapea.tv/.MainActivity' if self.entree else 'No activity found'
        if 'DPAD_DOWN' in commande and self.fleches:
            self.bas += 1
        if 'DPAD_CENTER' in commande and self.bas:
            self.choix = self.bas
        if 'mouse tap' in commande and self.souris:
            self.choix = (int(args[-1]) - 20) // 100
        if 'cat' in args:
            n = [noeud(f'Version 0.1.0 ({self.version})'), noeud(f'Témoin : {self.temoin}')]
            n += [noeud(f'Ligne {i}', i * 100) for i in range(1, 5)]
            if self.choix:
                n.append(noeud(f'Ligne {self.choix} choisie'))
            return f'<hierarchy>{"".join(n)}</hierarchy>'
        return ''


def lancer(**panne):
    return e.essayer(FauxAppareil(**panne), 'un.apk', 'deux.apk', attendre=lambda _: None)


class Essai(unittest.TestCase):
    def test_parcours_complet(self):
        self.assertEqual(lancer(), 'ABC234')

    def test_pannes_detectees(self):
        for panne in ({'perd_temoin': True}, {'souris': False}, {'fleches': False}, {'entree': False}, {'refuse_maj': True}):
            with self.subTest(panne), self.assertRaises(e.Echec):
                lancer(**panne)


if __name__ == '__main__':
    unittest.main()
