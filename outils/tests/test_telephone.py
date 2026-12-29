import re
import unittest
from html.parser import HTMLParser
from pathlib import Path

PAGE = Path(__file__).resolve().parents[2] / 'app/src/main/assets/telephone'
HTML, CSS, JS = ((PAGE / f'page.{e}').read_text(encoding='utf-8') for e in ('html', 'css', 'js'))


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


if __name__ == '__main__':
    unittest.main()
