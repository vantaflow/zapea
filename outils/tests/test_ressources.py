import re
import struct
import sys
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

RACINE = Path(__file__).resolve().parents[2]
RES = RACINE / 'app/src/main/res'
sys.path.insert(0, str(RACINE / 'outils'))
import verifier_apk as v


def textes(dossier):
    racine = ET.parse(RES / dossier / 'strings.xml').getroot()
    return {e.get('name'): e.text for e in racine if e.get('translatable') != 'false'}


class Ressources(unittest.TestCase):
    def test_memes_textes_et_memes_valeurs_dans_les_deux_langues(self):
        fr, en = textes('values'), textes('values-en')
        self.assertEqual(fr.keys(), en.keys())
        for cle in fr:
            with self.subTest(cle):
                self.assertEqual(*(sorted(re.findall(r'%\d\$[sd]', t[cle])) for t in (fr, en)))

    def test_chaque_bibliotheque_permise_a_sa_licence(self):
        licences = RACINE / 'app/src/main/assets/licences'
        lignes = set((licences / 'composants.txt').read_text(encoding='utf-8').splitlines())
        self.assertEqual((v.GROUPES | v.MODULES) - lignes, set())
        texte = (licences / 'apache-2.0.txt').read_text(encoding='utf-8')
        self.assertIn('Version 2.0, January 2004', texte)
        self.assertIn('END OF TERMS AND CONDITIONS', texte)

    def test_chaque_image_video_et_fichier_binaire_a_son_origine(self):
        origines = (RACINE / 'ressources/ORIGINES.md').read_text(encoding='utf-8')
        connus = set(re.findall(r'^\| `([^`]+)` \|', origines, re.M))
        suffixes = {'.png', '.webp', '.jpg', '.svg', '.ts', '.mkv', '.mp4', '.avi', '.mp3', '.ogg', '.wav', '.ttf', '.otf', '.jar', '.zapea'}
        presents = {f.relative_to(RACINE).as_posix() for d in ('app/src', 'coeur/src', 'gradle', 'ressources')
                    for f in (RACINE / d).rglob('*') if f.suffix.lower() in suffixes}
        self.assertEqual(presents, connus)

    def test_dimensions_des_images(self):
        for chemin, taille in (('drawable-xhdpi/banniere.png', (320, 180)), ('mipmap-xxxhdpi/icone.png', (192, 192))):
            with self.subTest(chemin):
                self.assertEqual(struct.unpack('>II', (RES / chemin).read_bytes()[16:24]), taille)

    def test_rien_ne_part_en_sauvegarde_automatique(self):
        lire = lambda n: (RES / 'xml' / n).read_text(encoding='utf-8')
        self.assertEqual(v.controler_regles(lire('regles_extraction.xml'), ['cloud-backup', 'device-transfer']), [])
        self.assertEqual(v.controler_regles(lire('regles_sauvegarde.xml'), ['full-backup-content']), [])
        # « file » contient les enregistrements faits sur la box : ni un compte, ni une autre télé ne les reçoivent.
        self.assertIn('file', v.DOMAINES)
        application = ET.parse(RACINE / 'app/src/main/AndroidManifest.xml').getroot().find('application')
        self.assertEqual(application.get('{http://schemas.android.com/apk/res/android}allowBackup'), 'false')

    def test_seuls_le_reseau_et_l_enregistrement_sont_demandes(self):
        racine = ET.parse(RACINE / 'app/src/main/AndroidManifest.xml').getroot()
        android = '{http://schemas.android.com/apk/res/android}'
        demandees = [e.get(android + 'name') for e in racine if e.tag.startswith('uses-permission')]
        self.assertEqual(demandees, [f'android.permission.{p}' for p in (
            'INTERNET', 'ACCESS_NETWORK_STATE', 'FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_DATA_SYNC',
            'POST_NOTIFICATIONS', 'WAKE_LOCK')])
        devant = [(e.get(android + 'name'), e.get(android + 'foregroundServiceType')) for e in racine.iter('service')
                  if e.get(android + 'foregroundServiceType')]
        self.assertEqual(devant, [('.enregistrement.ServiceEnregistrement', 'dataSync')])

    def test_un_seul_reglage_reseau_celui_que_l_on_controle(self):
        fichiers = [f.relative_to(RACINE).as_posix() for f in (RACINE / 'app/src').rglob('securite_reseau*.xml')]
        self.assertEqual(fichiers, ['app/src/main/res/xml/securite_reseau.xml'])
        application = ET.parse(RACINE / 'app/src/main/AndroidManifest.xml').getroot().find('application')
        nom = '{http://schemas.android.com/apk/res/android}networkSecurityConfig'
        self.assertEqual(application.get(nom), '@xml/securite_reseau')
        self.assertEqual([m.as_posix() for m in (RACINE / 'app/src').rglob('AndroidManifest.xml')],
                         [(RACINE / 'app/src/main/AndroidManifest.xml').as_posix()])

    def test_reseau(self):
        self.assertEqual(v.controler_reseau((RES / 'xml/securite_reseau.xml').read_text(encoding='utf-8')), [])


if __name__ == '__main__':
    unittest.main()
