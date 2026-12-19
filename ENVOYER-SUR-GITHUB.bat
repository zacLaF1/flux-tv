@echo off
setlocal
title Flux - Envoi sur GitHub
cd /d "%~dp0"

echo ==================================================
echo   Envoi de Flux pour Fire TV sur GitHub
echo   Depot : https://github.com/zacLaF1/flux-tv
echo ==================================================
echo.

where git >nul 2>nul
if errorlevel 1 (
  echo Git n'est pas installe sur ce PC.
  echo La page de telechargement va s'ouvrir. Installe-le avec les options par defaut,
  echo puis relance ce fichier.
  start "" "https://git-scm.com/download/win"
  pause
  exit /b 1
)

if not exist ".git" (
  git init -q -b main
)

git config user.name >nul 2>nul || git config user.name "zacLaF1"
git config user.email >nul 2>nul || git config user.email "zacLaF1@users.noreply.github.com"

git add -A
git commit -q -m "Flux pour Fire TV" >nul 2>nul
git branch -M main

git remote remove origin >nul 2>nul
git remote add origin https://github.com/zacLaF1/flux-tv.git

echo Envoi en cours... (une fenetre GitHub peut s'ouvrir pour te connecter)
echo.
git push -u origin main --force
if errorlevel 1 (
  echo.
  echo *** L'envoi a echoue. Verifie que tu es connecte au bon compte GitHub
  echo *** et que le depot flux-tv existe, puis relance ce fichier.
  pause
  exit /b 1
)

echo.
echo ==================================================
echo   C'est envoye!
echo   GitHub compile maintenant le .apk (environ 5 minutes).
echo   L'onglet Actions va s'ouvrir pour suivre la compilation.
echo ==================================================
start "" "https://github.com/zacLaF1/flux-tv/actions"
pause
