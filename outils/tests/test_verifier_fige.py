import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import verifier_fige as v

SHA = 'a' * 40


class Fige(unittest.TestCase):
    def test_action_figee_acceptee(self):
        self.assertEqual(v.controler_workflow(f'      - uses: actions/checkout@{SHA} # v1\n'), [])

    def test_action_par_etiquette_refusee(self):
        for ref in ('v4', 'main', 'A_FIGER', SHA[:12]):
            with self.subTest(ref):
                self.assertTrue(v.controler_workflow(f'      - uses: actions/checkout@{ref}\n'))

    def test_action_sans_reference_refusee(self):
        self.assertTrue(v.controler_workflow('      - uses: actions/checkout\n'))

    def test_valeur_a_relever_refusee(self):
        self.assertTrue(v.controler_workflow('env:\n  GITLEAKS_SHA256: A_FIGER\n'))

    def test_versions_exactes_acceptees(self):
        self.assertEqual(v.controler_catalogue('[versions]\nkotlin = "2.2.0"\nbom = "2025.01.00"\nksp = "2.2.20-2.0.4"\n'), [])

    def test_version_flottante_refusee(self):
        for x in ('2.+', 'latest.release', '[1.0,2.0)', 'A_FIGER', '1.0-SNAPSHOT', '1.0-alpha01', '2.2.20-'):
            with self.subTest(x):
                self.assertTrue(v.controler_catalogue(f'[versions]\nkotlin = "{x}"\n'))


if __name__ == '__main__':
    unittest.main()
