# Zapéa

Lecteur de télévision pour Android TV et box Android : gratuit, sans publicité, sans compte et sans suivi.

**Aucune chaîne n'est fournie.** L'application lira seulement les listes que vous avez le droit d'utiliser.

État : squelette, avec un écran d'essai. Pas encore utilisable pour regarder la télévision.

## Construire

Les APK sont construits par GitHub Actions (`.github/workflows/construction.yml`). Avec un JDK 17 et le SDK Android :

```
./gradlew ktlintCheck :coeur:test :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
python3 -m unittest discover -s outils/tests
```

- `coeur` : logique en Kotlin pur, sans Android.
- `app` : écrans et accès à Android.
- `outils` : contrôles de l'APK, des versions et de la signature.

La clé de signature n'est jamais dans ce dépôt.
