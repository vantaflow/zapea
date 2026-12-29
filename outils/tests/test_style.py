import re
import unittest
from pathlib import Path

RACINE = Path(__file__).resolve().parents[2]
ARGUMENTS = r'(?:\((?:[^()]|\([^()]*\))*\))?'
CHAINE = re.compile(rf'(?:\w+{ARGUMENTS}(?:\?|!!)?\.){{4,}}\w')


# Compose y laisse la suite d'un travail reprendre sur le fil d'où vient la donnée.
INTERDITS = r'\b(?:LaunchedEffect|rememberCoroutineScope|collectAsState|produceState)\b'

# Couleurs, tailles de texte et formes : un thème doit pouvoir les changer toutes d'un seul endroit (D-46).
APPARENCE = r'\bColor\(0x|\.sp\b|\bRoundedCornerShape\('
# Douze font vingt-quatre pixels en 1080p : en dessous, un texte ne se lit pas du canapé (NFR-9).
TAILLE_MIN = 12


class Style(unittest.TestCase):
    """Les règles de ktlint les plus souvent oubliées, vérifiées sans attendre la construction en ligne."""

    def test_lignes_courtes_et_chaines_coupees(self):
        for dossier in ('app/src', 'coeur/src'):
            for f in (RACINE / dossier).rglob('*.kt'):
                for n, ligne in enumerate(f.read_text(encoding='utf-8').splitlines(), 1):
                    code = re.sub(r'"[^"]*"', '""', ligne).split('//')[0]
                    fautive = len(ligne) > 120 or (not code.startswith(('import ', 'package ')) and ('(' in code)
                                                   and CHAINE.search(code))
                    self.assertFalse(fautive, f'{f.relative_to(RACINE)}:{n} {ligne.strip()}')

    def test_imports_dans_l_ordre(self):
        for dossier in ('app/src', 'coeur/src'):
            for f in (RACINE / dossier).rglob('*.kt'):
                lus = [x[7:] for x in f.read_text(encoding='utf-8').splitlines() if x.startswith('import ')]
                ordre = sorted(lus, key=lambda x: (x.startswith(('java.', 'javax.', 'kotlin.')), x))
                self.assertEqual(lus, ordre, f.relative_to(RACINE))

    def test_une_ligne_vide_avant_chaque_declaration_commentee(self):
        for dossier in ('app/src', 'coeur/src'):
            for f in (RACINE / dossier).rglob('*.kt'):
                lignes = f.read_text(encoding='utf-8').splitlines()
                for n, (avant, ligne) in enumerate(zip(lignes, lignes[1:]), 2):
                    if ligne.lstrip().startswith('/**') and avant.strip():
                        debut = avant.rstrip().endswith(('{', '(', ',', '->'))
                        self.assertTrue(debut, f'{f.relative_to(RACINE)}:{n} ligne vide attendue avant')

    def test_une_aide_d_essai_ne_porte_pas_le_nom_d_une_fonction_heritee(self):
        """« demarrer() » de la classe mère passe avant « demarrer(x = …) » : l'essai lisait alors Unit, sans erreur."""
        classes = {}
        for f in (RACINE / 'app/src/androidTest').rglob('*.kt'):
            texte = f.read_text(encoding='utf-8')
            entete = re.search(r'^(?:abstract |open )?class (\w+)(?:\([^)]*\))? : (\w+)\(', texte, re.M)
            nom = entete[1] if entete else f.stem
            aides = re.findall(r'^    (?:\w+ )*fun (\w+)\(([^)]*)\)', texte, re.M)
            classes[nom] = (entete[2] if entete else None, [(a, p.strip()) for a, p in aides])
        for nom, (mere, aides) in classes.items():
            while mere in classes:
                sans_parametre = {a for a, p in classes[mere][1] if not p}
                for aide, parametres in aides:
                    morceaux = [x for x in re.split(r',\s*(?=\w+:)', parametres.rstrip(', \n')) if x]
                    facultatifs = morceaux and all('=' in re.sub(r'->', '', x) for x in morceaux)
                    self.assertFalse(facultatifs and aide in sans_parametre, f'{nom}.{aide} et {mere}.{aide}()')
                mere = classes[mere][0]

    def test_les_ecrans_ne_travaillent_que_sur_le_fil_principal(self):
        """Deux fils sur le même écran le font planter à sa fermeture : tout passe par FilPrincipal.kt."""
        for f in (RACINE / 'app/src/main/kotlin').rglob('*.kt'):
            if f.name != 'FilPrincipal.kt':
                self.assertNotRegex(f.read_text(encoding='utf-8'), INTERDITS, f)

    def test_couleurs_tailles_et_formes_viennent_d_un_seul_fichier(self):
        for f in (RACINE / 'app/src/main/kotlin').rglob('*.kt'):
            if f.name != 'Apparence.kt':
                self.assertNotRegex(f.read_text(encoding='utf-8'), APPARENCE, f)

    def test_aucun_texte_sous_vingt_quatre_pixels(self):
        tailles = []
        for f in (RACINE / 'app/src/main/kotlin/app/zapea/tv').rglob('*.kt'):
            if f.parent.name in ('ecrans', 'essai'):
                lues = re.findall(r'\btaille(?:: Int)? = (\d+)|\benSp\((\d+)', f.read_text(encoding='utf-8'))
                tailles += [(int(a or b), f.name) for a, b in lues]
        self.assertGreater(len(tailles), 60)
        self.assertEqual([t for t in tailles if t[0] < TAILLE_MIN], [])


if __name__ == '__main__':
    unittest.main()
