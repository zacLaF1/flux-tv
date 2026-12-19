# Flux pour Fire TV

Lecteur IPTV pour Fire Stick / Android TV : télé en direct, guide horaire, films, séries,
favoris, rattrapage, enregistrement, multi-écran et alertes de connexion.

## Installer sur la Fire Stick
1. Paramètres → Ma Fire TV → À propos : clique 7 fois sur le nom de l'appareil.
2. Installe **Downloader** depuis l'Appstore.
3. Paramètres → Ma Fire TV → Options pour les développeurs → Installer des applications inconnues → active **Downloader**.
4. Dans Downloader, entre le lien du fichier `Flux-FireTV.apk` (section *Releases* de ce dépôt).

## Compiler
Chaque `push` sur `main` compile automatiquement le APK (onglet *Actions*) et le publie dans *Releases*.
En local : `gradle :app:assembleRelease` (JDK 17 + Android SDK 34).
