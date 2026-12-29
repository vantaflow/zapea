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
            self.assertRegex(requete, r'\$DU_GUIDE|c\.masquee = 0')
            self.assertIn('c.verrouillee = 0', requete)

    def test_la_recherche_ne_sort_aucune_chaine_verrouillee(self):
        """Même sans son nom, une ligne qui vient et part au fil des lettres le livrerait (DC-28)."""
        donnees = RACINE / 'app/src/main/kotlin/app/zapea/tv/donnees'
        chaines = (donnees / 'Base.kt').read_text(encoding='utf-8').split('suspend fun chercher(')[0].split('@Query(')[-1]
        self.assertLess(chaines.index('AND x.verrouillee = 0'), chaines.index('LIMIT :nombre'))
        premieres = (donnees / 'BaseGuide.kt').read_text(encoding='utf-8').split('private const val PREMIERES =')[1]
        self.assertIn('AND c.verrouillee = 0', premieres.split('\n\n')[0])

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
        self.assertIn('FROM position p WHERE $DE_CE_TITRE AND $POSITION_VERROUILLEE)', stricte)
        self.assertIn('FROM $FAVORIS p WHERE $DE_CE_TITRE AND $POSITION_VERROUILLEE)', stricte)
        # Le doute ferme, et une catégorie purgée protège encore : les deux règles lisent aussi le répertoire.
        porte = requetes[0].split('internal const val PORTE_UN_VERROU =')[1].split('\n\n')[0]
        self.assertIn("(x.adulte = 1 OR x.verrous = '') AND $CODE_CHOISI", porte)
        positions = (donnees / 'BasePositions.kt').read_text(encoding='utf-8')
        garde = positions.split('internal const val GARDE_UN_VERROU =')[1].split('\n\n')[0]
        self.assertEqual(garde, re.sub(r'\bx\.', 'p.', porte), 'une seule façon de lire les verrous')
        for texte, regle in ((requetes[0], 'TITRE_VERROUILLE'), (positions, 'POSITION_VERROUILLEE')):
            ecrite = texte.split(f'internal const val {regle} =')[1].split('\n\n')[0]
            self.assertRegex(ecrite, r'FROM repertoire x " \+\s+"WHERE [^"]*AND \$PORTE_UN_VERROU\)')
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
        # Le nom et l'affiche d'une position, puis ceux d'un favori.
        self.assertEqual(len(sensibles), 4)
        for requete in sensibles:
            self.assertIn('$POSITION_VERROUILLEE AS verrouille', requete)

    def test_la_recherche_ne_sort_aucun_titre_verrouille(self):
        """Un titre verrouillé n'y paraît pas, même masqué : au fil des lettres, sa ligne livrerait son nom (DC-28)."""
        principal = RACINE / 'app/src/main/kotlin/app/zapea/tv'
        requetes = (principal / 'donnees/BaseRepertoire.kt').read_text(encoding='utf-8').split('@Query(')[1:]
        sortent = [r for r in requetes if re.search(r'SELECT[^;]*\bt\.nom\b', r)]
        self.assertEqual(len(sortent), 1)
        # Les verrous d'abord, la limite ensuite : le nombre de réponses ne dit rien non plus.
        verrou, limite = (sortent[0].index(x) for x in ('AND NOT $TITRE_VERROUILLE', 'LIMIT :nombre'))
        self.assertLess(verrou, limite)
        self.assertEqual(sortent[0].count('AND $GARDE_UN_VERROU)'), 2)
        # Le reste ne sert qu'à tenir le répertoire à jour, et ne quitte pas les données.
        for outil in ('semblables', 'aCopier'):
            appels = [f.name for f in principal.rglob('*.kt') if f'.{outil}(' in f.read_text(encoding='utf-8')]
            self.assertIn(appels, ([], ['DonneesRepertoire.kt']), outil)

    def test_la_preparation_de_la_recherche_passe_par_le_catalogue(self):
        """Une seule connexion à la fois, arrêtée comme les autres, et rien au journal qui dise ce qui est lu."""
        principal = RACINE / 'app/src/main/kotlin/app/zapea/tv'
        indexeur = (principal / 'listes/Indexeur.kt').read_text(encoding='utf-8')
        for interdit in ('elechargement', 'Connection', 'CompteXtream', '.acces(', 'java.net'):
            self.assertNotIn(interdit, indexeur)
        self.assertEqual(indexeur.count('catalogues.repertorier('), 1)
        dits = re.findall(r'(?<!val )\bnoter\((.*)\)', indexeur)
        self.assertEqual(set(dits), {'PANNE, e', '"Recherche : ${lu.value.connues} catégories, '
                                     '${lu.value.titres} titres, $secondes s", null'})
        catalogues = (principal / 'listes/Catalogues.kt').read_text(encoding='utf-8')
        lecture = catalogues.split('suspend fun repertorier(')[1].split('private suspend fun ficheM3u(')[0]
        self.assertIn('demander(ligne.liste, deFond = true)', lecture)
        self.assertNotRegex(lecture, r'(?<![A-Za-z])noter\(')

    def test_le_repertoire_ne_part_pas_dans_une_sauvegarde(self):
        for nom in ('app/src/main/kotlin/app/zapea/tv/donnees/DonneesSauvegarde.kt',
                    'app/src/main/kotlin/app/zapea/tv/donnees/BaseSauvegarde.kt',
                    'coeur/src/main/kotlin/app/zapea/coeur/sauvegarde/Elements.kt'):
            self.assertNotIn('repertoire', (RACINE / nom).read_text(encoding='utf-8').lower(), nom)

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
                        ('titre', 'affiche'), ('titre', 'adresse'), ('position', 'affiche'),
                        ('favori_titre', 'affiche')):
            self.assertEqual(genres[colonne], 'BLOB', colonne)


if __name__ == '__main__':
    unittest.main()
