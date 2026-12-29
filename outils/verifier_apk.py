#!/usr/bin/env python3
"""Contrôle l'APK par liste permise : ni achat, ni publicité, ni suivi, ni sauvegarde automatique.

Usage : verifier_apk.py MANIFESTE DEPENDANCES REGLES_EXTRACTION REGLES_SAUVEGARDE RESEAU
MANIFESTE vient de l'APK lui-même (apkanalyzer manifest print), DEPENDANCES de
« gradlew :app:dependencies --configuration releaseRuntimeClasspath ».
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

A = '{http://schemas.android.com/apk/res/android}'
PAQUET = 'app.zapea.tv'
MATERIEL_FACULTATIF = ('android.hardware.touchscreen', 'android.software.leanback')
AUTORISATIONS = {
    'android.permission.INTERNET',
    # Ajoutée par Media3, pour attendre le retour du réseau.
    'android.permission.ACCESS_NETWORK_STATE',
    # Enregistrer pendant que l'application est derrière une autre (S-35).
    'android.permission.FOREGROUND_SERVICE',
    'android.permission.FOREGROUND_SERVICE_DATA_SYNC',
    'android.permission.POST_NOTIFICATIONS',
    'android.permission.WAKE_LOCK',
    # Ajoutée par androidx.core pour son propre usage.
    f'{PAQUET}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION',
}
COMPOSANTS = {
    f'{PAQUET}.MainActivity',
    f'{PAQUET}.listes.ServiceMiseAJour',
    f'{PAQUET}.enregistrement.ServiceEnregistrement',
    'androidx.startup.InitializationProvider',
    'androidx.profileinstaller.ProfileInstallReceiver',
}
# Le seul service qui reste quand l'application est derrière une autre. Android écrit son type en chiffres dans l'APK.
SERVICE_DEVANT = f'{PAQUET}.enregistrement.ServiceEnregistrement'
TRANSFERT = {'dataSync', '1', '0x1', '0x00000001'}
DOMAINES = ('root', 'file', 'database', 'sharedpref', 'external',
            'device_root', 'device_file', 'device_database', 'device_sharedpref')
GROUPES = {
    'org.jetbrains', 'org.jetbrains.kotlin', 'org.jetbrains.kotlinx', 'org.jspecify',
    *(f'androidx.{g}' for g in (
        'activity', 'annotation', 'arch.core', 'autofill', 'collection', 'compose',
        'compose.animation', 'compose.foundation', 'compose.material', 'compose.runtime',
        'compose.ui', 'concurrent', 'core', 'customview', 'emoji2', 'graphics',
        'interpolator', 'lifecycle', 'media3', 'navigationevent', 'profileinstaller', 'room', 'savedstate',
        'sqlite', 'startup', 'tracing', 'tv', 'versionedparcelable')),
}
MODULES = {
    'com.google.guava:listenablefuture',
    # Apportées par Media3, le lecteur vidéo.
    'androidx.exifinterface:exifinterface',
    'com.google.guava:failureaccess',
    'com.google.guava:guava',
}
DEPENDANCE = re.compile(r'--- ([\w.-]+):([\w.-]+)(?::| ->|$)')


def controler_manifeste(texte):
    racine = ET.fromstring(texte)
    erreurs = [f'autorisation non permise : {e.get(A + "name")}'
               for e in racine if e.tag.startswith('uses-permission') and e.get(A + 'name') not in AUTORISATIONS]
    facultatif = {e.get(A + 'name') for e in racine.iter('uses-feature') if e.get(A + 'required') == 'false'}
    erreurs += [f'matériel à déclarer facultatif : {m}' for m in MATERIEL_FACULTATIF if m not in facultatif]

    application = racine.find('application')
    if application is None:
        return erreurs + ['application absente du manifeste']
    if application.get(A + 'allowBackup') != 'false':
        erreurs.append('sauvegarde automatique non désactivée')
    if application.get(A + 'debuggable') == 'true':
        erreurs.append('version de débogage')
    erreurs += [f'attribut absent : {a}' for a in ('fullBackupContent', 'dataExtractionRules', 'banner', 'networkSecurityConfig')
                if not application.get(A + a)]
    composants = [e.get(A + 'name') for t in ('activity', 'activity-alias', 'service', 'receiver', 'provider')
                  for e in application.iter(t)]
    erreurs += [f'composant non permis : {c}' for c in composants if c not in COMPOSANTS]
    erreurs += [f'service ouvert aux autres applications : {e.get(A + "name")}' for e in application.iter('service')
                if e.get(A + 'exported') == 'true']
    for e in application.iter('service'):
        nom, genre = e.get(A + 'name'), e.get(A + 'foregroundServiceType')
        if genre is not None and (nom != SERVICE_DEVANT or genre not in TRANSFERT):
            erreurs.append(f'type de service non permis : {nom} {genre}')
    categories = {e.get(A + 'name') for e in application.iter('category')}
    erreurs += [f'entrée absente : {c}' for c in ('LEANBACK_LAUNCHER', 'LAUNCHER')
                if f'android.intent.category.{c}' not in categories]
    return erreurs


def controler_regles(texte, sections):
    racine = ET.fromstring(texte)
    erreurs = []
    for nom in sections:
        section = racine if racine.tag == nom else racine.find(nom)
        if section is None:
            erreurs.append(f'section absente : {nom}')
            continue
        if section.find('include') is not None:
            erreurs.append(f'inclusion interdite dans {nom}')
        exclus = {e.get('domain') for e in section.findall('exclude') if e.get('path') == '.'}
        erreurs += [f'domaine non exclu dans {nom} : {d}' for d in DOMAINES if d not in exclus]
    return erreurs


def controler_reseau(texte):
    """HTTP en clair est voulu (D-13) ; l'autorité d'essai ne vaut que pour la box elle-même."""
    racine = ET.fromstring(texte)
    erreurs = []
    if racine.find('.//debug-overrides') is not None:
        erreurs.append('réglage réseau de débogage')
    if racine.find('.//domain-config//domain-config') is not None:
        erreurs.append('bloc réseau imbriqué')
    for bloc in racine:
        domaines = bloc.findall('domain')
        local = (bloc.tag == 'domain-config' and bool(domaines)
                 and all(d.text == 'localhost' and d.get('includeSubdomains') == 'false' for d in domaines))
        for c in bloc.iter('certificates'):
            if c.get('overridePins') == 'true':
                erreurs.append('épingles de certificat ignorées')
            if c.get('src') != 'system' and not (local and c.get('src') == '@raw/essai_ac'):
                erreurs.append(f'autorité non permise : {c.get("src")}')
    return erreurs


def controler_dependances(texte):
    erreurs = []
    trouvees = 0
    for ligne in texte.splitlines():
        if 'FAILED' in ligne:
            erreurs.append(f'dépendance non résolue : {ligne.strip()}')
        m = DEPENDANCE.search(ligne)
        if m:
            trouvees += 1
            if m[1] not in GROUPES and f'{m[1]}:{m[2]}' not in MODULES:
                erreurs.append(f'bibliothèque non permise : {m[1]}:{m[2]}')
    if not trouvees:
        erreurs.append('aucune dépendance lue : mauvais fichier ?')
    return sorted(set(erreurs))


def main(chemins):
    if len(chemins) != 5:
        print(__doc__, file=sys.stderr)
        return 2
    manifeste, dependances, extraction, sauvegarde, reseau = (Path(c).read_text(encoding='utf-8') for c in chemins)
    erreurs = (controler_manifeste(manifeste) + controler_dependances(dependances)
               + controler_regles(extraction, ['cloud-backup', 'device-transfer'])
               + controler_regles(sauvegarde, ['full-backup-content']) + controler_reseau(reseau))
    print('\n'.join(erreurs) or 'APK conforme : aucun achat, publicité ni suivi, sauvegarde automatique exclue')
    return 1 if erreurs else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
