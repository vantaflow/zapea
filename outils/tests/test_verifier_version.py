import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import verifier_version as v


def texte(numero=3, dernier=2, nom='0.1.0'):
    return f'# commentaire\nnumero={numero}\nnom={nom}\ndernierNumeroRemis={dernier}\n'


class Version(unittest.TestCase):
    def test_numero_plus_grand_accepte(self):
        self.assertEqual(v.controler(texte()), [])

    def test_numero_egal_ou_plus_petit_refuse(self):
        self.assertTrue(v.controler(texte(2, 2)))
        self.assertTrue(v.controler(texte(1, 2)))

    def test_numero_illisible_refuse(self):
        self.assertTrue(v.controler(texte('trois')))
        self.assertTrue(v.controler('nom=0.1.0\n'))

    def test_etiquette(self):
        self.assertEqual(v.controler(texte(), etiquette='apk-3'), [])
        for e in ('apk-4', 'v3', 'apk-03', ''):
            with self.subTest(e):
                self.assertTrue(v.controler(texte(), etiquette=e))

    def test_numeros_des_deux_apk(self):
        self.assertEqual(v.controler(texte(), codes=[3, 4]), [])
        self.assertTrue(v.controler(texte(), codes=[3, 3]))
        self.assertTrue(v.controler(texte(), codes=[4, 5]))


if __name__ == '__main__':
    unittest.main()
