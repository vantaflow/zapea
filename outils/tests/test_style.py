import re
import unittest
from pathlib import Path

RACINE = Path(__file__).resolve().parents[2]
ARGUMENTS = r'(?:\((?:[^()]|\([^()]*\))*\))?'
CHAINE = re.compile(rf'(?:\w+{ARGUMENTS}\??\.){{4,}}\w')


class Style(unittest.TestCase):
    """Les deux règles de ktlint le plus souvent oubliées, vérifiées sans attendre la construction en ligne."""

    def test_lignes_courtes_et_chaines_coupees(self):
        for dossier in ('app/src', 'coeur/src'):
            for f in (RACINE / dossier).rglob('*.kt'):
                for n, ligne in enumerate(f.read_text(encoding='utf-8').splitlines(), 1):
                    code = re.sub(r'"[^"]*"', '""', ligne).split('//')[0]
                    fautive = len(ligne) > 120 or (not code.startswith(('import ', 'package ')) and '(' in code
                                                   and CHAINE.search(code))
                    self.assertFalse(fautive, f'{f.relative_to(RACINE)}:{n} {ligne.strip()}')


if __name__ == '__main__':
    unittest.main()
