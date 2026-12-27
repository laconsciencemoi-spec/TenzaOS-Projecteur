# TenzaOS Projecteur

L'accueil TenzaOS pour projecteur et télé Android : ville néon, tuiles en verre, sons, et aucune publicité ni traceur.

![Accueil, ambiance Aube cyan](images/accueil_aube_cyan.jpg)
![Accueil, ambiance Crépuscule néon](images/accueil_crepuscule_neon.jpg)

*Images dessinées par les tests, avec des applis d'exemple.*

## Installer

Télécharge le fichier `.apk` de la [dernière version](../../releases/latest) et ouvre-le sur l'appareil (Android 5 ou plus récent). Appuie ensuite sur Accueil et choisis « TenzaOS Projecteur ».

À partir de la version 1.2, TenzaOS signale les nouvelles versions et les installe lui-même : **Atelier > Système > Rechercher des mises à jour**.

## Ce que l'appli envoie sur Internet

Elle demande à GitHub, deux fois par jour au plus, s'il existe une nouvelle version. Si la météo ou « Continuer à regarder » est activé, elle contacte aussi le service météo et les serveurs d'affiches. Rien d'autre.

## Compiler

JDK 17, Android SDK 36 et Gradle 9.5.1 :

```
gradle :app:assembleDebug
gradle :app:testDebugUnitTest
```

Sous Windows, deux tests de `PictureMemoryTest`, repris du projet d'origine, échouent.

## Origine et licence

TenzaOS Projecteur est une version modifiée de [L2TvLauncher](https://github.com/LeanBitLab/L2TvLauncher), de LeanBitLab. Le projet d'origine et cette version sont sous licence [GPL-3.0](LICENSE). L'historique complet d'origine est conservé dans ce dépôt.

Modifié en décembre 2026 : décor, ambiances, tuiles, sons, logo, mode de secours, mises à jour et textes français.

- Police : [Inter](https://rsms.me/inter/), licence SIL Open Font 1.1.
- Sons (`app/src/main/res/raw/`) : créés avec [ElevenLabs](https://elevenlabs.io), offre gratuite. Ils suivent les conditions d'ElevenLabs et non la GPL ; ne les utilise pas pour un usage commercial.
- Le nom et le logo Tenza ne sont pas couverts par la GPL.
