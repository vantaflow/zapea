import re
import unittest
from html.parser import HTMLParser
from pathlib import Path

RACINE = Path(__file__).resolve().parents[2]
PAGE = RACINE / 'app/src/main/assets/telephone'
APPARENCE = RACINE / 'app/src/main/kotlin/app/zapea/tv/ecrans/Apparence.kt'
HTML, CSS, JS = ((PAGE / f'page.{e}').read_text(encoding='utf-8') for e in ('html', 'css', 'js'))


def regles(css):
    """Chaque sélecteur et ses déclarations, dans l'ordre du fichier."""
    for selecteurs, corps in re.findall(r'([^{}]+)\{([^{}]*)\}', css):
        declarations = dict(d.split(':', 1) for d in corps.split(';') if ':' in d)
        yield selecteurs.strip(), {k.strip(): v.strip() for k, v in declarations.items()}


def contraste(a, b):
    def luminance(couleur):
        voies = [int(couleur[i:i + 2], 16) / 255 for i in (1, 3, 5)]
        r, v, b = (x / 12.92 if x <= 0.03928 else ((x + 0.055) / 1.055) ** 2.4 for x in voies)
        return 0.2126 * r + 0.7152 * v + 0.0722 * b
    clair, sombre = sorted((luminance(a), luminance(b)), reverse=True)
    return (clair + 0.05) / (sombre + 0.05)


class Lecteur(HTMLParser):
    def __init__(self):
        super().__init__()
        self.balises, self.pile, self.nus = [], [], []

    def handle_starttag(self, balise, attributs):
        self.balises.append((balise, dict(attributs)))
        if balise not in ('meta', 'link', 'input'):
            self.pile.append((balise, dict(attributs)))

    def handle_endtag(self, balise):
        self.pile.pop()

    def handle_data(self, texte):
        dans = [b for b, _ in self.pile]
        traduit = any('lang' in a for b, a in self.pile if b == 'span')
        if texte.strip() and not traduit and not {'title', 'h1'} & set(dans):
            self.nus.append(texte.strip())


class Telephone(unittest.TestCase):
    def setUp(self):
        self.page = Lecteur()
        self.page.feed(HTML)

    def test_chaque_texte_existe_dans_les_deux_langues(self):
        self.assertEqual(self.page.nus, [])
        langues = [a['lang'] for b, a in self.page.balises if b == 'span' and 'lang' in a]
        self.assertEqual(langues, ['fr', 'en'] * (len(langues) // 2))

    def test_l_avertissement_est_le_premier_texte(self):
        self.assertLess(HTML.index('wifi de la maison'), HTML.index('<form'))
        self.assertIn('home Wi-Fi', HTML)

    def test_rien_d_exterieur_ni_de_dangereux(self):
        for texte in (HTML, CSS, JS):
            self.assertNotRegex(texte, r'(?i)https?:|//[a-z]+\.|innerHTML|document\.write|eval\(|@import|(?<![a-z])url\(')
        self.assertFalse([a for _, a in self.page.balises if any(k.startswith('on') or k == 'style' for k in a)])

    def test_javascript_compris_par_un_vieux_telephone(self):
        code = re.sub(r'//.*', '', JS)
        self.assertNotRegex(code, r'=>|`|\b(let|const|class|async|await|fetch)\b')

    def test_les_champs_n_apprennent_rien(self):
        champs = [a for b, a in self.page.balises if b == 'input' and a.get('type') not in ('radio', 'file')]
        self.assertTrue(champs and all(a.get('autocomplete') == 'off' for a in champs))
        self.assertTrue(all('value' not in a for a in champs))

    def test_les_couleurs_sont_celles_de_la_tele(self):
        tele = set(re.findall(r'Color\(0xFF([0-9A-F]{6})\)', APPARENCE.read_text(encoding='utf-8')))
        page = {c.upper() for c in re.findall(r'#([0-9a-fA-F]{3,8})\b', CSS)}
        self.assertEqual(page - tele, set())
        self.assertIn('17120F', page)
        self.assertIn('FF7A59', page)

    def test_chaque_texte_se_lit_sur_son_fond(self):
        """4,5 pour 1 au moins (NFR-9). Un élément sans fond à lui est posé sur celui de la page."""
        lues = dict(regles(CSS))
        fond, texte = lues['body']['background'], lues['body']['color']
        vus = []
        for selecteur, regle in lues.items():
            sur, dessus = regle.get('background', fond), regle.get('color', texte)
            if {'background', 'color'} & regle.keys():
                vus.append(selecteur)
                self.assertGreaterEqual(contraste(dessus, sur), 4.5, selecteur)
            self.assertNotIn('opacity', regle, f'{selecteur} : un texte pâli ne se mesure plus')
        self.assertGreaterEqual(len(vus), 5)
        # Un navigateur écrit les liens en bleu foncé, illisible ici.
        self.assertTrue(any(s.split(':')[0] == 'a' for s in vus), vus)

    def test_ce_qui_se_touche_est_assez_grand_et_se_voit_choisi(self):
        lues = dict(regles(CSS))
        champs = next(r for s, r in lues.items() if 'input[type="url"]' in s and 'min-height' in r)
        for regle in (champs, lues['button']):
            self.assertGreaterEqual(int(regle['min-height'].removesuffix('px')), 48)
        self.assertTrue(any(':focus' in s and 'outline' in r for s, r in lues.items()))


if __name__ == '__main__':
    unittest.main()
