import json
import unittest
from pathlib import Path

RACINE = Path(__file__).resolve().parents[2]
SCHEMAS = RACINE / 'app/schemas/app.zapea.tv.donnees.Base'
INTERDITS = ('fallbackToDestructiveMigration', 'android.util.Log', 'println(', 'printStackTrace')


class Donnees(unittest.TestCase):
    def test_ni_effacement_automatique_ni_journal_d_android(self):
        for dossier in ('app/src/main', 'coeur/src/main'):
            for f in (RACINE / dossier).rglob('*.kt'):
                texte = f.read_text(encoding='utf-8')
                self.assertEqual([i for i in INTERDITS if i in texte], [], f)

    def test_un_seul_endroit_ouvre_une_connexion(self):
        trouves = [f.name for f in (RACINE / 'app/src/main').rglob('*.kt') if 'openConnection' in f.read_text(encoding='utf-8')]
        self.assertEqual(trouves, ['Telechargement.kt'])

    def test_les_secrets_sont_des_blocs_chiffres(self):
        schema = json.loads(max(SCHEMAS.glob('*.json'), key=lambda f: int(f.stem)).read_text(encoding='utf-8'))
        genres = {(t['tableName'], c['columnName']): c['affinity']
                  for t in schema['database']['entities'] for c in t['fields']}
        for colonne in (('coffre', 'cle'), ('liste', 'acces'), ('liste', 'guide'), ('chaine', 'adresse'),
                        ('chaine', 'logo'), ('chaine', 'relecture_source')):
            self.assertEqual(genres[colonne], 'BLOB', colonne)


if __name__ == '__main__':
    unittest.main()
