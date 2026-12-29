# Origine des images, vidéos et autres fichiers

Aucune chaîne, aucun lien vers un contenu et aucune œuvre d'un tiers. `outils/tests/test_ressources.py` refuse un fichier absent de cette liste.

| Fichier | Contenu | Origine | Licence |
|---|---|---|---|
| `ressources/icone.svg` | icône | dessinée pour Zapéa | celle du projet |
| `ressources/banniere.svg` | bannière | dessinée pour Zapéa | celle du projet |
| `app/src/main/res/mipmap-xxxhdpi/icone.png` | icône | tirée de `icone.svg` | celle du projet |
| `app/src/main/res/drawable-xhdpi/banniere.png` | bannière | tirée de `banniere.svg`, texte dessiné en image | celle du projet |
| `app/src/main/assets/essais/aac.ts` | mire de l'écran d'essai, image et son AAC | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/main/assets/essais/ac3.ts` | mire de l'écran d'essai, image et son AC-3 | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/main/assets/essais/eac3.ts` | mire de l'écran d'essai, image et son E-AC-3 | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/main/assets/essais/h264.ts` | mire de l'écran d'essai, image H.264 | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/main/assets/essais/h264-entrelace.ts` | mire de l'écran d'essai, image H.264 entrelacée | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/main/assets/essais/hevc.ts` | mire de l'écran d'essai, image HEVC | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/main/assets/essais/mp2.ts` | mire de l'écran d'essai, image et son MP2 | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/main/assets/essais/mpeg2.ts` | mire de l'écran d'essai, image MPEG-2 | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/main/assets/essais/mpeg2-entrelace.ts` | mire de l'écran d'essai, image MPEG-2 entrelacée | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/main/assets/essais/sous-titres.mkv` | mire et sous-titres | fabriquée par `outils/fabriquer_essais.sh` avec FFmpeg | celle du projet |
| `app/src/androidTest/assets/essais/pistes.mkv` | mire, deux sons et deux sous-titres ; tests seulement | fabriquée par `outils/fabriquer_pistes.sh` avec FFmpeg | celle du projet |
| `app/src/androidTest/assets/essais/film.mkv` | deux minutes de mire et de bips, H.264 et AAC ; tests seulement | fabriquée par `outils/fabriquer_films.sh` avec FFmpeg | celle du projet |
| `app/src/androidTest/assets/essais/film.mp4` | deux minutes de mire et de bips, H.264 et AAC ; tests seulement | fabriquée par `outils/fabriquer_films.sh` avec FFmpeg | celle du projet |
| `app/src/androidTest/assets/essais/film.avi` | deux minutes de mire et de bips, H.264 et MP3 ; tests seulement | fabriquée par `outils/fabriquer_films.sh` avec FFmpeg | celle du projet |
| `coeur/src/test/resources/temoin-v1.zapea` | sauvegarde aux données inventées ; tests seulement | fabriquée par `outils/fabriquer_temoin.mjs` | celle du projet |
| `gradle/wrapper/gradle-wrapper.jar` | lanceur de Gradle ; construction seulement | projet Gradle | Apache 2.0 |

La licence du projet n'est pas encore choisie.

- **Icônes de l'application** : vingt-sept tracés écrits dans `app/src/main/kotlin/app/zapea/tv/ecrans/Icones.kt`, dessinés pour Zapéa. Licence : celle du projet.
- **Textes** : écrits pour Zapéa, en français et en anglais.
- **Bibliothèques** : liste et licence dans `app/src/main/assets/licences`, lisibles dans l'application (Réglages, À propos). `outils/verifier_apk.py` refuse toute autre bibliothèque.
- **Polices** : celles d'Android, aucune n'est fournie.
