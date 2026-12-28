import json
import re
import unittest
from pathlib import Path

RACINE = Path(__file__).resolve().parents[2]
SCHEMAS = RACINE / 'app/schemas/app.zapea.tv.donnees.Base'
# Écrans, sélection, place dans la liste, bouton de sortie. Un ajout se relit avant d'être inscrit ici.
ATTENDUS = {'EcranEssai.kt': 2, 'Navigation.kt': 2, 'EcranTele.kt': 4, 'Composants.kt': 1}
INTERDITS = ('fallbackToDestructiveMigration', 'android.util.Log', 'println(', 'printStackTrace')


class Donnees(unittest.TestCase):
    def test_ni_effacement_automatique_ni_journal_d_android(self):
        for dossier in ('app/src/main', 'coeur/src/main'):
            for f in (RACINE / dossier).rglob('*.kt'):
                texte = f.read_text(encoding='utf-8')
                self.assertEqual([i for i in INTERDITS if i in texte], [], f)

    def test_android_ne_garde_que_neuf_valeurs_sans_secret(self):
        """Ce qui est « saveable » sort de l'application : jamais un mot de passe, un code ou une adresse."""
        gardes = {}
        for f in (RACINE / 'app/src/main').rglob('*.kt'):
            texte = f.read_text(encoding='utf-8')
            if re.search(r'rememberSaveable|onSaveInstanceState|SavedStateHandle', texte):
                gardes[f.name] = len(re.findall(r'\brememberSaveable\b *[({]', texte))
        self.assertEqual(gardes, ATTENDUS)

    def test_deux_endroits_seulement_ouvrent_une_connexion_et_controlent_les_redirections(self):
        trouves = [f.name for f in (RACINE / 'app/src/main').rglob('*.kt') if 'openConnection' in f.read_text(encoding='utf-8')]
        self.assertEqual(sorted(trouves), ['SourcesVideo.kt', 'Telechargement.kt'])
        for f in (RACINE / 'app/src/main').rglob('*.kt'):
            if f.name in trouves:
                texte = f.read_text(encoding='utf-8')
                self.assertIn('instanceFollowRedirects = false', texte)
                self.assertIn('redirectionPermise(', texte)

    def test_une_seule_porte_vers_l_adresse_d_une_chaine(self):
        def fichiers(motif):
            return sorted(f.name for f in (RACINE / 'app/src/main').rglob('*.kt') if motif in f.read_text(encoding='utf-8'))
        self.assertEqual(fichiers('.passage('), ['Zappeur.kt'])
        self.assertEqual(fichiers('lecteur.ouvrir('), ['CatalogueEssais.kt', 'Zappeur.kt'])
        self.assertEqual(fichiers('BonCode('), ['Parental.kt'])
        self.assertEqual(fichiers('parental_code'), ['Parental.kt'])
        donnees = (RACINE / 'app/src/main/kotlin/app/zapea/tv/donnees/Donnees.kt').read_text(encoding='utf-8')
        self.assertEqual(donnees.count('adresseDe('), 2)

    def test_aucun_titre_d_une_chaine_masquee_ou_verrouillee(self):
        texte = (RACINE / 'app/src/main/kotlin/app/zapea/tv/donnees/BaseGuide.kt').read_text(encoding='utf-8')
        self.assertIn('WHERE c.masquee = 0', texte)
        requetes = [r for r in texte.split('@Query(') if 'p.titre' in r]
        self.assertEqual(len(requetes), 3)
        for requete in requetes:
            if 'CASE WHEN c.verrouillee THEN' in requete:
                self.assertIn('c.masquee = 0', requete)
            else:
                self.assertIn('$DU_GUIDE', requete)
                self.assertIn('c.verrouillee = 0', requete)

    def test_les_secrets_sont_des_blocs_chiffres(self):
        schema = json.loads(max(SCHEMAS.glob('*.json'), key=lambda f: int(f.stem)).read_text(encoding='utf-8'))
        genres = {(t['tableName'], c['columnName']): c['affinity']
                  for t in schema['database']['entities'] for c in t['fields']}
        for colonne in (('coffre', 'cle'), ('liste', 'acces'), ('liste', 'guide'), ('chaine', 'adresse'),
                        ('chaine', 'logo'), ('chaine', 'relecture_source'), ('guide', 'adresse'),
                        ('titre', 'affiche'), ('titre', 'adresse')):
            self.assertEqual(genres[colonne], 'BLOB', colonne)


if __name__ == '__main__':
    unittest.main()
