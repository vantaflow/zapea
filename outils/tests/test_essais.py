import hashlib
import unittest
from pathlib import Path

RACINE = Path(__file__).resolve().parents[2]
ESSAIS = RACINE / 'app/src/main/assets/essais'
NOMS = {'h264.ts', 'hevc.ts', 'mpeg2.ts', 'h264-entrelace.ts', 'mpeg2-entrelace.ts',
        'aac.ts', 'mp2.ts', 'ac3.ts', 'eac3.ts', 'sous-titres.mkv'}

PISTES = '327308507d16af64f5539c4c7e79251e821b0d57764a56f21af528ed5c961963'
FILMS = {'film.mkv': '92047646d4782124b58b32d0786db74f87f982affee09b15eb7dab26e4460739',
         'film.mp4': '62c6ab453151643361e33b683a869780f4dbe09511619597ff4b3b217a872aff',
         'film.avi': '149cd8a14a0aabc4189be5291fa228c7106809fdceb7f1c6bb17005b439773e6'}


class Essais(unittest.TestCase):
    def test_les_dix_fichiers_ont_l_empreinte_relevee(self):
        attendues = dict(reversed(l.split()) for l in (RACINE / 'outils/essais.sha256').read_text().splitlines())
        self.assertEqual(attendues.keys(), NOMS)
        obtenues = {f.name: hashlib.sha256(f.read_bytes()).hexdigest() for f in ESSAIS.iterdir()}
        self.assertEqual(obtenues, attendues)

    def test_la_video_a_deux_langues_est_celle_fabriquee_et_reste_hors_de_l_application(self):
        video = RACINE / 'app/src/androidTest/assets/essais/pistes.mkv'
        self.assertEqual(hashlib.sha256(video.read_bytes()).hexdigest(), PISTES)

    def test_les_trois_films_sont_ceux_fabriques_et_restent_hors_de_l_application(self):
        dossier = RACINE / 'app/src/androidTest/assets/essais'
        obtenus = {f.name: hashlib.sha256(f.read_bytes()).hexdigest() for f in dossier.glob('film.*')}
        self.assertEqual(obtenus, FILMS)
        self.assertLessEqual(sum(f.stat().st_size for f in dossier.iterdir()), 4_000_000)

    def test_taille_totale_limitee(self):
        self.assertLessEqual(sum(f.stat().st_size for f in ESSAIS.iterdir()), 8_000_000)

    def test_media3_reste_dans_le_dossier_lecture(self):
        for f in (RACINE / 'app/src/main/kotlin').rglob('*.kt'):
            if 'androidx.media3' in f.read_text(encoding='utf-8'):
                self.assertEqual(f.parent.name, 'lecture', f)


if __name__ == '__main__':
    unittest.main()
