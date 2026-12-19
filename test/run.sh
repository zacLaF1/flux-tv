#!/bin/bash
# Joue l'appli sur une Fire TV virtuelle et prend une capture après chaque étape.
mkdir -p shots
k() { adb shell input keyevent "$1"; sleep "${2:-1.5}"; }
rep() { for i in $(seq 1 "$2"); do adb shell input keyevent "$1"; sleep "${3:-0.35}"; done; }
shot() { adb exec-out screencap -p > "shots/$1.png"; echo "capture $1"; }

adb install -r Flux-FireTV.apk
adb logcat -c
adb shell pm grant xyz.flux.tv android.permission.POST_NOTIFICATIONS 2>/dev/null || true
# guillemets simples : sinon le « | » est pris comme un tuyau par le shell de l'appareil
adb shell "am start -n xyz.flux.tv/.MainActivity --es test_xtream 'http://10.0.2.2:8899|u|p'"
sleep 30;                         shot 01-demarrage-ecran-tele
k KEYCODE_DPAD_CENTER 7;          shot 02-ok-chaine-qui-joue-derriere
k KEYCODE_DPAD_CENTER 4;          shot 03-2e-ok-plein-ecran
k KEYCODE_DPAD_DOWN 7;            shot 04-zap-chaine-suivante
k KEYCODE_DPAD_RIGHT 2;           shot 05-infos-rattrapage
k KEYCODE_BACK 1;                 shot 06-infos-fermees
k KEYCODE_MENU 2;                 shot 07-options-a-droite
k KEYCODE_DPAD_DOWN 0.5; k KEYCODE_DPAD_DOWN 0.5
k KEYCODE_DPAD_CENTER 2;          shot 07b-format-image
k KEYCODE_DPAD_DOWN 0.5
k KEYCODE_DPAD_CENTER 3;          shot 07c-image-remplie
k KEYCODE_MENU 2; rep KEYCODE_DPAD_DOWN 3 0.5
k KEYCODE_DPAD_CENTER 2;          shot 07d-qualite
k KEYCODE_BACK 1
k KEYCODE_BACK 3;                 shot 08-retour-guide-meme-chaine
rep KEYCODE_DPAD_DOWN 25;         shot 09-25-fois-en-bas-reste-dans-le-guide
rep KEYCODE_DPAD_LEFT 8;          shot 10-categories-a-gauche
# monte jusqu'à la barre du haut, puis redescend : boutons, puis champ « Catégorie »
rep KEYCODE_DPAD_UP 40 0.2;       shot 11-barre-du-haut
k KEYCODE_DPAD_DOWN 1;            shot 12-boutons
k KEYCODE_DPAD_DOWN 1;            shot 13-champ-categorie
adb shell input text "que"; sleep 2
shot 14-recherche-que-trouve-quebec
k KEYCODE_ENTER 1.5;              shot 14b-clavier-ferme
k KEYCODE_DPAD_DOWN 1
k KEYCODE_DPAD_CENTER 3;          shot 15-categorie-quebec
k KEYCODE_DPAD_DOWN 1
k KEYCODE_DPAD_CENTER 7;          shot 16-autre-chaine
k KEYCODE_DPAD_CENTER 4;          shot 17-plein-ecran
k KEYCODE_BACK 3;                 shot 18-retour-guide-meme-categorie
k KEYCODE_BACK 4;                 shot 19-2e-retour-accueil
k KEYCODE_BACK 1;                 shot 20-barre-du-haut-accueil
rep KEYCODE_DPAD_RIGHT 2 0.6
k KEYCODE_DPAD_CENTER 4;          shot 21-films
rep KEYCODE_DPAD_DOWN 6 0.4;      shot 22-films-en-bas-reste-dans-la-grille
rep KEYCODE_DPAD_UP 6 0.4
k KEYCODE_DPAD_CENTER 3;          shot 23-fiche-film
k KEYCODE_DPAD_CENTER 10;         shot 24-lecture-film
k KEYCODE_BACK 3;                 shot 25-retour-apres-film
k KEYCODE_BACK 1
rep KEYCODE_DPAD_UP 10 0.2
k KEYCODE_DPAD_RIGHT 1
k KEYCODE_DPAD_CENTER 3;          shot 26-series
k KEYCODE_DPAD_CENTER 4;          shot 27-fiche-serie
k KEYCODE_BACK 1
rep KEYCODE_DPAD_UP 10 0.2
rep KEYCODE_DPAD_LEFT 12 0.2
rep KEYCODE_DPAD_RIGHT 6 0.4
k KEYCODE_DPAD_CENTER 5;          shot 28-multi-ecran
k KEYCODE_BACK 3
rep KEYCODE_DPAD_UP 10 0.2
rep KEYCODE_DPAD_LEFT 12 0.2
k KEYCODE_DPAD_CENTER 3;          shot 29-accueil
k KEYCODE_BACK 1
rep KEYCODE_DPAD_RIGHT 7 0.4
k KEYCODE_DPAD_CENTER 3;          shot 30-etat-connexion
k KEYCODE_BACK 1
k KEYCODE_DPAD_RIGHT 1
k KEYCODE_DPAD_CENTER 6;          shot 31-mise-a-jour
rep KEYCODE_DPAD_RIGHT 12 0.2
k KEYCODE_DPAD_CENTER 3;          shot 32-reglages
k KEYCODE_DPAD_DOWN 2;            shot 33-reglages-mise-a-jour-contenu
# un réglage qui change ne doit pas déplacer la manette ni la page
k KEYCODE_DPAD_DOWN 1; k KEYCODE_DPAD_DOWN 1.5
k KEYCODE_DPAD_RIGHT 1; k KEYCODE_DPAD_DOWN 0.6; k KEYCODE_DPAD_DOWN 0.6
shot 33b-avant-changement
k KEYCODE_DPAD_CENTER 1.5;        shot 33c-apres-changement-meme-place
k KEYCODE_DPAD_CENTER 1.5;        shot 33d-2e-changement-meme-place
k KEYCODE_DPAD_LEFT 1; k KEYCODE_DPAD_UP 0.8; k KEYCODE_DPAD_UP 1
k KEYCODE_DPAD_UP 1
k KEYCODE_DPAD_RIGHT 1
k KEYCODE_DPAD_DOWN 1
k KEYCODE_DPAD_CENTER 2;          shot 34-fenetre-abonnement
rep KEYCODE_DPAD_LEFT 4; rep KEYCODE_DPAD_UP 4; rep KEYCODE_DPAD_DOWN 8
shot 35-manette-reste-dans-la-fenetre
k KEYCODE_BACK 1
# ---- Catégories à garder : on garde seulement Québec ----
k KEYCODE_DPAD_LEFT 1
k KEYCODE_DPAD_DOWN 1; k KEYCODE_DPAD_DOWN 1.5; shot 36-reglages-categories-a-garder
k KEYCODE_DPAD_RIGHT 1
k KEYCODE_DPAD_CENTER 4;          shot 37-fenetre-categories
k KEYCODE_DPAD_UP 1; rep KEYCODE_DPAD_RIGHT 2 0.5
k KEYCODE_DPAD_CENTER 1.5;        shot 38-tout-decoche
k KEYCODE_DPAD_DOWN 1
k KEYCODE_DPAD_CENTER 1.5;        shot 39-quebec-coche
k KEYCODE_DPAD_UP 1; rep KEYCODE_DPAD_LEFT 3 0.4
k KEYCODE_DPAD_CENTER 10;         shot 40-enregistre
rep KEYCODE_DPAD_UP 15 0.2; rep KEYCODE_DPAD_LEFT 12 0.2; k KEYCODE_DPAD_RIGHT 1
k KEYCODE_DPAD_CENTER 8;          shot 41-tele-seulement-quebec
# ---- mauvaise connexion : la qualité doit baisser toute seule sans que l'image reste figée ----
adb shell am force-stop xyz.flux.tv; sleep 2
adb shell "am start -n xyz.flux.tv/.MainActivity --es test_xtream 'http://10.0.2.2:8899|u|p'"
sleep 35
k KEYCODE_1 6;                    shot 50-super-ecran-fhd-bonne-connexion
k KEYCODE_INFO 1;                 shot 51-infos-qualite-bonne-connexion
curl -s "http://127.0.0.1:8899/__ctl?kbps=900"; echo " -> connexion lente (0,9 Mb/s)"
sleep 40;                         shot 52-connexion-lente-40s
sleep 40;                         shot 53-connexion-lente-80s
sleep 40; k KEYCODE_INFO 1;       shot 54-connexion-lente-120s-infos
curl -s "http://127.0.0.1:8899/__ctl?kbps=0"; echo " -> connexion normale"
curl -s "http://127.0.0.1:8899/__ctl?down=1"; echo " -> serveur en panne"
sleep 45;                         shot 55-serveur-en-panne-alerte
curl -s "http://127.0.0.1:8899/__ctl?down=0"; echo " -> serveur revenu"
sleep 45; k KEYCODE_INFO 1;       shot 56-serveur-revenu
adb logcat -d -s FluxQualite:I > shots/qualite-intelligente.txt
[ -s shots/qualite-intelligente.txt ] || echo "AUCUN changement de qualité détecté" >> shots/qualite-intelligente.txt
adb logcat -d -v time -s FluxVitesse:I > shots/vitesse.txt
adb logcat -d -v time > shots/logcat-complet.txt
grep -E "FATAL|AndroidRuntime: |E/AndroidRuntime|ANR in xyz.flux.tv|xyz.flux.tv.*(Exception|Error)|Input dispatching timed out" shots/logcat-complet.txt > shots/erreurs.txt || echo "Aucune erreur" > shots/erreurs.txt
cp test/mock.log shots/serveur-de-test.txt 2>/dev/null || true
echo "Terminé"
