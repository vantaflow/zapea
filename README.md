# Zapéa

Lecteur de télévision pour Android TV et box Android : gratuit, sans publicité, sans compte et sans suivi.

**Aucune chaîne n'est fournie.** L'application lit seulement les listes que vous ajoutez et que vous avez le droit d'utiliser.

État : première version en cours de vérification. Essayée sur émulateurs Android 7.1 et Android TV 14, pas encore sur une vraie box.

## Ce qu'elle fait

- Listes M3U (adresse ou fichier) et comptes Xtream, sans limite de nombre, saisis sur la télé ou depuis un téléphone.
- Lecture, zapping, numéros, reprise après une panne avec sa cause, langues, sous-titres et format d'image.
- Guide des programmes, recherche, et relecture des programmes passés si le fournisseur la propose.
- Favoris, chaînes masquées et code parental.
- Sauvegarde chiffrée, à restaurer sur une autre box.
- Tout se fait à la télécommande ou à la souris, en français ou en anglais.

Identifiants et adresses sont chiffrés sur l'appareil. L'application ne contacte que les adresses de vos listes.

## Installer

1. Ouvrir la [page des versions](https://github.com/vantaflow/zapea/releases) et prendre le fichier `zapea-….apk` de la version la plus haute.
2. L'amener sur la box : par son navigateur, ou copié sur une clé USB puis ouvert avec un gestionnaire de fichiers.
3. À la première installation, Android demande d'autoriser cette source : accepter pour l'application qui ouvre le fichier, puis revenir et choisir « Installer ».
4. Ouvrir Zapéa, puis ajouter sa liste : adresse M3U, fichier ou compte Xtream.

Pour mettre à jour, installer la nouvelle version par-dessus, sans désinstaller : listes, favoris et réglages sont gardés.

## Construire

Les APK sont construits par GitHub Actions (`.github/workflows/construction.yml`). Avec un JDK 17 et le SDK Android :

```
./gradlew ktlintCheck :coeur:test :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
python3 -m unittest discover -s outils/tests
```

- `coeur` : logique en Kotlin pur, sans Android.
- `app` : écrans, lecture, base de données et accès à Android.
- `outils` : contrôles de l'APK, des versions et de la signature.

La clé de signature n'est jamais dans ce dépôt.
