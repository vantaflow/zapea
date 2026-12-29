import json
import re
import unittest
from pathlib import Path

RACINE = Path(__file__).resolve().parents[2]
SCHEMAS = RACINE / 'app/schemas/app.zapea.tv.donnees.Base'
# Écrans, écran principal montré, sélection, place dans la liste. Un ajout se relit avant d'être inscrit ici.
ATTENDUS = {'EcranEssai.kt': 2, 'Navigation.kt': 3, 'EcranTele.kt': 2, 'Composants.kt': 1, 'EcranFilms.kt': 1}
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
        self.assertEqual(fichiers('.passage('), ['Enregistreur.kt', 'Projecteur.kt', 'Zappeur.kt'])
        self.assertEqual(fichiers('lecteur.ouvrir('), ['CatalogueEssais.kt', 'Projecteur.kt', 'Zappeur.kt'])
        # Ce qui s'enregistre ne se regarde que par la chaîne à l'écran, qui relit son verrou.
        self.assertEqual(fichiers('lecteur.suivre('), ['Zappeur.kt'])
        self.assertEqual(fichiers('BonCode('), ['Parental.kt'])
        self.assertEqual(fichiers('parental_code'), ['Parental.kt'])
        donnees = (RACINE / 'app/src/main/kotlin/app/zapea/tv/donnees/Donnees.kt').read_text(encoding='utf-8')
        self.assertEqual(donnees.count('adresseDe('), 2)

    def test_aucune_video_sans_place_du_gardien(self):
        """Un abonnement dépassé peut être bloqué : une seule porte compte les connexions vidéo (D-39)."""
        textes = {f.name: f.read_text(encoding='utf-8') for f in (RACINE / 'app/src/main').rglob('*.kt')}
        construits = [nom for nom, texte in textes.items() if re.search(r'(?<!class )\bGardien\(', texte)]
        self.assertEqual(construits, ['Zapea.kt'])
        ouvrent = {nom for nom, texte in textes.items() if '.passage(' in texte or 'donnees.adresse(' in texte}
        self.assertEqual(ouvrent, {'EcranSuite.kt', 'Enregistreur.kt', 'Projecteur.kt', 'Zappeur.kt'})
        for nom in ouvrent:
            self.assertIn('gardien.tenir(', textes[nom], nom)
        # Le journal ne dit ni la liste, ni l'abonnement.
        gardien = textes['Gardien.kt']
        self.assertEqual(set(re.findall(r'\bnoter\((.*?)\)', gardien)), {'LENTE, null'})
        self.assertIn('private const val LENTE = "Connexion lente à se fermer"\n', gardien)

    def test_un_enregistrement_ne_dit_ni_nom_ni_adresse(self):
        """Notification et journal se lisent sans code. Le nom n'y vient que d'une requête qui masque les verrouillées."""
        principal = RACINE / 'app/src/main/kotlin/app/zapea/tv'
        textes = {f.name: f.read_text(encoding='utf-8') for f in principal.rglob('*.kt')}
        self.assertEqual([n for n, t in textes.items() if 'Notification.Builder(' in t], ['ServiceEnregistrement.kt'])
        service = textes['ServiceEnregistrement.kt']
        for interdit in ('.nom', '.adresse', '.titre', 'noter('):
            self.assertNotIn(interdit, service)
        # Un seul nom, relu par la requête qui masque ; l'avis de fin, qui reste affiché, n'en a aucun.
        self.assertIn('val lu = donnees.enregistrements.enregistrement(id)\n', service)
        self.assertEqual(re.findall(r'(\S+)\.chaine\b', service), ['lu?'])
        self.assertNotIn('.chaine', service.split('suspend fun annoncerFin(')[1])
        self.assertNotIn('nomMontrable(', service.split('suspend fun annoncerFin(')[1])
        self.assertIn('combine(donnees.marquages, donnees.changements)', service)
        # La toute première chose : tout ce qui la précède peut la mettre en retard, et Android fermerait l'application.
        corps = service.split('override fun onStartCommand(')[1].split('): Int {')[1]
        lignes = [x.strip() for x in corps.splitlines() if x.strip() and not x.strip().startswith('//')]
        self.assertEqual(lignes[0], 'val permis = passerDevant()')
        for f in (principal / 'enregistrement').glob('*.kt'):
            for dit in re.findall(r'(?<!\.)\bnoter\((.*)', f.read_text(encoding='utf-8')):
                self.assertRegex(dit, r'^(COUPEE, erreur|FINIE \+ cause\.name, null|NON_\w+, e)\)$', f.name)
            for texte in re.findall(r'const val (?:COUPEE|FINIE|NON_\w+) = (.*)', f.read_text(encoding='utf-8')):
                self.assertNotIn('$', texte, f.name)

    def test_sur_la_box_un_enregistrement_reste_dans_le_dossier_prive(self):
        """Jusqu'à Android 10, un explorateur de fichiers lit sans code tout le reste (DC-26)."""
        externes = {}
        for f in (RACINE / 'app/src/main').rglob('*.kt'):
            texte = f.read_text(encoding='utf-8')
            if re.search(r'(?i)external(files|cache|media)|externalstoragedirectory|publicdirectory', texte):
                externes[f.name] = texte
        self.assertEqual(list(externes), ['Dossiers.kt'])
        liste = externes['Dossiers.kt'].split('fun dossiersApp(')[1].split('\n)\n')[0].split('    )\n')[0]
        self.assertRegex(liste, r'prive = contexte\.filesDir,\s+externes = contexte\.getExternalFilesDirs\(null\)')
        self.assertIn('retirable = Environment::isExternalStorageRemovable', liste)
        self.assertIn('emulee = Environment::isExternalStorageEmulated', liste)
        # Ce dossier est dans « file », que rien ne sauvegarde : voir test_ressources.

    def test_le_nom_d_un_enregistrement_se_masque_dans_la_requete(self):
        texte = (RACINE / 'app/src/main/kotlin/app/zapea/tv/donnees/BaseEnregistrements.kt').read_text(encoding='utf-8')
        requetes = [r.split('suspend fun')[0] for r in texte.split('@Query(')[1:]]
        lues = [r for r in requetes if 'SELECT' in r and 'INSERT' not in r and re.search(r'\b(chaine|titre)\b', r)]
        self.assertEqual(len(lues), 1)
        self.assertIn("CASE WHEN verrouille THEN '' ELSE chaine END AS chaine", lues[0])
        self.assertIn('CASE WHEN verrouille THEN NULL ELSE titre END AS titre', lues[0])
        self.assertNotRegex(texte, r'SELECT (e\.)?\* FROM enregistrement')
        # Rien ne retire le verrou d'un enregistrement.
        self.assertNotRegex(texte, r'SET ((?!WHERE)[^"])*\bverrouille = (?!1 )')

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

    def test_films_et_series_passent_par_un_seul_verrou(self):
        donnees = RACINE / 'app/src/main/kotlin/app/zapea/tv/donnees'
        requetes = (donnees / 'BaseCatalogue.kt').read_text(encoding='utf-8').split('@Query(')
        # Ce qui sort du nom, de l'affiche ou de l'adresse d'un titre calcule son verrou dans la même requête.
        sensibles = [r for r in requetes[1:] if re.search(r'SELECT[^;]*\b[tv]\.(nom|affiche|adresse)\b', r)]
        self.assertEqual(len(sensibles), 4)
        # L'adresse et l'affiche demandent la règle la plus stricte, qui contient l'autre.
        sources = [r for r in sensibles if 'suspend fun sources(' in r]
        self.assertEqual(len(sources), 1)
        for requete in sensibles:
            regle = '$PASSAGE_VERROUILLE' if requete in sources else '$TITRE_VERROUILLE'
            self.assertIn(f'{regle} AS verrouille', requete)
        stricte = requetes[0].split('internal const val PASSAGE_VERROUILLE =')[1].split('\n\n')[0]
        self.assertRegex(stricte, r'^\s*"\(\$TITRE_VERROUILLE OR EXISTS ')
        self.assertIn('AND $POSITION_VERROUILLEE)', stricte)
        acces = (donnees / 'DonneesCatalogue.kt').read_text(encoding='utf-8')
        self.assertEqual(acces.count('adresseDe('), 2)
        self.assertEqual(acces.count('requetes.sources('), 2)
        for f in (RACINE / 'app/src/main/kotlin/app/zapea/tv/ecrans').rglob('*.kt'):
            texte = f.read_text(encoding='utf-8')
            for ligne in texte.splitlines():
                if 'testTag(' in ligne or 'selection.de(' in ligne or 'noter(' in ligne:
                    self.assertNotRegex(ligne, r'\.cle\b|\btitre\.nom|\$titre\b', f)

    def test_la_position_d_un_film_est_protegee_comme_lui(self):
        dossier = RACINE / 'app/src/main/kotlin/app/zapea/tv/donnees'
        requetes = (dossier / 'BasePositions.kt').read_text(encoding='utf-8').split('@Query(')[1:]
        # « sue » lit le nom et l'affiche pour les recopier : une seule écriture s'en sert, dans la même transaction.
        recopie = [r for r in requetes if 'suspend fun sue(' in r]
        self.assertEqual(len(recopie), 1)
        self.assertEqual((dossier / 'DonneesPositions.kt').read_text(encoding='utf-8').count('sue('), 0)
        sensibles = [r for r in requetes if r not in recopie and re.search(r'\b[pv]\.(nom|affiche)\b', r)]
        self.assertEqual(len(sensibles), 2)
        for requete in sensibles:
            self.assertIn('$POSITION_VERROUILLEE AS verrouille', requete)

    def test_un_film_se_lit_par_sa_fiche_et_ne_laisse_pas_son_nom(self):
        principal = RACINE / 'app/src/main/kotlin/app/zapea/tv'
        construits = [f.name for f in principal.rglob('*.kt') if re.search(r'(?<!class )\bVideo\(', f.read_text(encoding='utf-8'))]
        self.assertEqual(sorted(construits), ['BaseCatalogue.kt', 'BasePositions.kt'])
        projecteur = (principal / 'lecture/Projecteur.kt').read_text(encoding='utf-8')
        # L'adresse n'est jamais gardée d'une ouverture à l'autre : elle ne sert qu'à l'appel qui ouvre.
        self.assertEqual(projecteur.count('.adresse'), 1)
        self.assertIn('origine = passage.origine', projecteur)

    def test_les_secrets_sont_des_blocs_chiffres(self):
        schema = json.loads(max(SCHEMAS.glob('*.json'), key=lambda f: int(f.stem)).read_text(encoding='utf-8'))
        genres = {(t['tableName'], c['columnName']): c['affinity']
                  for t in schema['database']['entities'] for c in t['fields']}
        for colonne in (('coffre', 'cle'), ('liste', 'acces'), ('liste', 'guide'), ('chaine', 'adresse'),
                        ('chaine', 'logo'), ('chaine', 'relecture_source'), ('guide', 'adresse'),
                        ('titre', 'affiche'), ('titre', 'adresse'), ('position', 'affiche')):
            self.assertEqual(genres[colonne], 'BLOB', colonne)


if __name__ == '__main__':
    unittest.main()
