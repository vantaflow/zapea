import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import verifier_apk as v

ANDROID = 'xmlns:android="http://schemas.android.com/apk/res/android"'
ENTREE = '<action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.{}"/>'


def manifeste(attributs='', enfants='', racine='', sauvegarde='false'):
    return f'''<manifest {ANDROID} package="app.zapea.tv">{racine}
    <uses-feature android:name="android.hardware.touchscreen" android:required="false"/>
    <uses-feature android:name="android.software.leanback" android:required="false"/>
    <application android:allowBackup="{sauvegarde}" android:fullBackupContent="@ref/1"
        android:dataExtractionRules="@ref/2" android:banner="@ref/3" android:networkSecurityConfig="@ref/4" {attributs}>
      <activity android:name="app.zapea.tv.MainActivity" android:exported="true">
        <intent-filter>{ENTREE.format("LEANBACK_LAUNCHER")}</intent-filter>
        <intent-filter>{ENTREE.format("LAUNCHER")}</intent-filter>
      </activity>{enfants}
    </application></manifest>'''


def exclusions(domaines=v.DOMAINES):
    return ''.join(f'<exclude domain="{d}" path="."/>' for d in domaines)


class Manifeste(unittest.TestCase):
    def test_manifeste_sain_accepte(self):
        self.assertEqual(v.controler_manifeste(manifeste()), [])

    def test_achat_refuse(self):
        m = manifeste(racine='<uses-permission android:name="com.android.vending.BILLING"/>')
        self.assertIn('com.android.vending.BILLING', ' '.join(v.controler_manifeste(m)))

    def test_identifiant_publicitaire_refuse(self):
        m = manifeste(racine='<uses-permission-sdk-23 android:name="com.google.android.gms.permission.AD_ID"/>')
        self.assertIn('AD_ID', ' '.join(v.controler_manifeste(m)))

    def test_internet_accepte_mais_pas_la_position(self):
        permission = '<uses-permission android:name="android.permission.{}"/>'
        self.assertEqual(v.controler_manifeste(manifeste(racine=permission.format('INTERNET'))), [])
        self.assertTrue(v.controler_manifeste(manifeste(racine=permission.format('ACCESS_FINE_LOCATION'))))

    def test_composant_inconnu_refuse(self):
        m = manifeste(enfants='<service android:name="com.suivi.Envoi"/>')
        self.assertIn('com.suivi.Envoi', ' '.join(v.controler_manifeste(m)))

    def test_service_des_mises_a_jour_accepte_mais_ferme(self):
        service = '<service android:name="app.zapea.tv.listes.ServiceMiseAJour" android:exported="{}"/>'
        self.assertEqual(v.controler_manifeste(manifeste(enfants=service.format('false'))), [])
        self.assertIn('ouvert', ' '.join(v.controler_manifeste(manifeste(enfants=service.format('true')))))

    def test_les_quatre_autorisations_d_un_enregistrement_et_pas_les_voisines(self):
        permission = '<uses-permission android:name="android.permission.{}"/>'
        permises = ('FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_DATA_SYNC', 'POST_NOTIFICATIONS', 'WAKE_LOCK')
        self.assertEqual(v.controler_manifeste(manifeste(racine=''.join(map(permission.format, permises)))), [])
        for autre in ('FOREGROUND_SERVICE_SPECIAL_USE', 'FOREGROUND_SERVICE_MICROPHONE', 'WRITE_EXTERNAL_STORAGE',
                      'MANAGE_EXTERNAL_STORAGE', 'RECEIVE_BOOT_COMPLETED', 'REQUEST_IGNORE_BATTERY_OPTIMIZATIONS'):
            with self.subTest(autre):
                self.assertIn(autre, ' '.join(v.controler_manifeste(manifeste(racine=permission.format(autre)))))

    def test_un_seul_service_reste_devant_et_pour_un_transfert_seulement(self):
        service = ('<service android:name="app.zapea.tv.{}" android:exported="{}" '
                   'android:foregroundServiceType="{}"/>')
        enregistrer = 'enregistrement.ServiceEnregistrement'
        for genre in ('dataSync', '0x1'):
            with self.subTest(genre):
                self.assertEqual(v.controler_manifeste(manifeste(enfants=service.format(enregistrer, 'false', genre))), [])
        for refuse in ((enregistrer, 'true', 'dataSync'), (enregistrer, 'false', 'dataSync|microphone'),
                       (enregistrer, 'false', '0x81'), ('listes.ServiceMiseAJour', 'false', 'dataSync')):
            with self.subTest(refuse):
                self.assertEqual(len(v.controler_manifeste(manifeste(enfants=service.format(*refuse)))), 1)

    def test_sauvegarde_automatique_refusee(self):
        self.assertTrue(v.controler_manifeste(manifeste(sauvegarde='true')))

    def test_version_de_debogage_refusee(self):
        self.assertTrue(v.controler_manifeste(manifeste('android:debuggable="true"')))

    def test_entree_tele_absente_refusee(self):
        m = manifeste().replace('LEANBACK_LAUNCHER', 'DEFAULT')
        self.assertIn('LEANBACK_LAUNCHER', ' '.join(v.controler_manifeste(m)))

    def test_ecran_tactile_exige_refuse(self):
        m = manifeste().replace('touchscreen" android:required="false"', 'touchscreen" android:required="true"')
        self.assertTrue(v.controler_manifeste(m))


class Regles(unittest.TestCase):
    def test_tout_exclu_accepte(self):
        r = f'<data-extraction-rules><cloud-backup>{exclusions()}</cloud-backup><device-transfer>{exclusions()}</device-transfer></data-extraction-rules>'
        self.assertEqual(v.controler_regles(r, ['cloud-backup', 'device-transfer']), [])
        self.assertEqual(v.controler_regles(f'<full-backup-content>{exclusions()}</full-backup-content>', ['full-backup-content']), [])

    def test_transfert_absent_refuse(self):
        r = f'<data-extraction-rules><cloud-backup>{exclusions()}</cloud-backup></data-extraction-rules>'
        self.assertIn('device-transfer', ' '.join(v.controler_regles(r, ['cloud-backup', 'device-transfer'])))

    def test_regles_vides_refusees(self):
        self.assertTrue(v.controler_regles('<full-backup-content/>', ['full-backup-content']))

    def test_domaine_oublie_refuse(self):
        r = f'<full-backup-content>{exclusions(v.DOMAINES[1:])}</full-backup-content>'
        self.assertIn(v.DOMAINES[0], ' '.join(v.controler_regles(r, ['full-backup-content'])))

    def test_inclusion_refusee(self):
        r = f'<full-backup-content>{exclusions()}<include domain="file" path="a"/></full-backup-content>'
        self.assertTrue(v.controler_regles(r, ['full-backup-content']))


class Reseau(unittest.TestCase):
    BASE = '<base-config cleartextTrafficPermitted="true"/>'
    LOCAL = ('<domain-config cleartextTrafficPermitted="true"><domain includeSubdomains="false">localhost</domain>'
             '<trust-anchors><certificates src="@raw/essai_ac"/></trust-anchors></domain-config>')

    def controler(self, contenu):
        return v.controler_reseau(f'<network-security-config>{contenu}</network-security-config>')

    def test_autorite_d_essai_limitee_a_la_box_acceptee(self):
        self.assertEqual(self.controler(self.BASE + self.LOCAL), [])
        self.assertEqual(self.controler(self.BASE), [])

    def test_certificats_ajoutes_par_l_utilisateur_refuses(self):
        self.assertTrue(self.controler('<base-config><trust-anchors><certificates src="user"/></trust-anchors></base-config>'))

    def test_autorite_d_essai_ailleurs_refusee(self):
        for domaine in ('exemple.org', 'localhost.exemple.org'):
            with self.subTest(domaine):
                self.assertTrue(self.controler(self.LOCAL.replace('localhost', domaine)))
        self.assertTrue(self.controler(self.LOCAL.replace('includeSubdomains="false"', 'includeSubdomains="true"')))
        self.assertTrue(self.controler('<base-config><trust-anchors><certificates src="@raw/essai_ac"/></trust-anchors></base-config>'))

    def test_bloc_imbrique_refuse(self):
        autre = '<domain-config><domain includeSubdomains="false">exemple.org</domain></domain-config>'
        self.assertTrue(self.controler(self.LOCAL.replace('<trust-anchors>', autre + '<trust-anchors>')))

    def test_reglage_de_debogage_et_epingles_ignorees_refuses(self):
        self.assertTrue(self.controler(self.BASE + '<debug-overrides/>'))
        self.assertTrue(self.controler(self.LOCAL.replace('src=', 'overridePins="true" src=')))


class Dependances(unittest.TestCase):
    SAINES = '''releaseRuntimeClasspath - Runtime classpath.
+--- project :coeur
|    \\--- org.jetbrains.kotlin:kotlin-stdlib:2.2.0 (*)
+--- androidx.tv:tv-material:1.0.0
|    \\--- androidx.compose.ui:ui -> 1.8.0
'''

    def test_dependances_saines(self):
        self.assertEqual(v.controler_dependances(self.SAINES), [])

    def test_publicite_androidx_refusee(self):
        t = self.SAINES + '\\--- androidx.privacysandbox.ads:ads-adservices:1.0.0\n'
        self.assertIn('androidx.privacysandbox.ads', ' '.join(v.controler_dependances(t)))

    def test_bibliotheque_inconnue_refusee(self):
        for d in ('com.android.billingclient:billing:7.0.0', 'com.google.firebase:firebase-analytics:22.0.0', 'com.exemple:inconnue -> 1.0', 'com.google.zxing:core:3.5.3'):
            with self.subTest(d):
                self.assertTrue(v.controler_dependances(self.SAINES + f'\\--- {d}\n'))

    def test_dependance_non_resolue_refusee(self):
        self.assertTrue(v.controler_dependances(self.SAINES + '\\--- androidx.tv:tv-material:9 FAILED\n'))

    def test_liste_vide_refusee(self):
        self.assertTrue(v.controler_dependances(''))


if __name__ == '__main__':
    unittest.main()
