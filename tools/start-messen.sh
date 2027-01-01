#!/usr/bin/env bash
# Misst, wie lange Rezeptli zum Starten braucht - fuer eine oder mehrere APKs nacheinander.
#
# Aufruf (ein Geraet oder Emulator muss laufen):
#   tools/start-messen.sh pfad/a.apk pfad/b.apk
#
# ACHTUNG: entfernt die installierte App samt ihren Daten. Nur auf einem Testgeraet benutzen.
#
# Gemessen wird der Kaltstart bis zum ersten gezeichneten Bild (TotalTime von "am start -W"),
# je zweimal: frisch installiert, und nachdem Android die App anhand ihres Nutzungsprofils
# uebersetzt hat. Das tut ein Telefon von selbst, nachts am Ladekabel.
set -euo pipefail

paket=ch.rezeptli.app.debug
start="$paket/ch.rezeptli.app.presentation.MainActivity"
laeufe="${LAEUFE:-15}"

kaltstarts() {
  for _ in $(seq "$laeufe"); do
    adb shell am force-stop "$paket"
    sleep 1
    adb shell am start -W -n "$start" | tr -d '\r' | sed -n 's/^TotalTime: //p'
  done | sort -n | awk '{w[NR]=$1} END {printf "Median %d ms (schnellster %d, langsamster %d, %d Starts)", w[int((NR+1)/2)], w[1], w[NR], NR}'
}

for apk in "$@"; do
  echo "## $(basename "$apk"), $(du -m "$apk" | cut -f1) MB"
  adb uninstall "$paket" >/dev/null 2>&1 || true
  adb install "$apk" >/dev/null
  # Der allererste Start legt Datenbank und Einstellungen an und zaehlt nicht mit.
  adb shell am start -W -n "$start" >/dev/null
  sleep 5
  echo "- frisch installiert: $(kaltstarts)"
  # Das Profil schreibt Android erst einige Sekunden nach dem Start auf die Platte.
  sleep 20
  adb shell cmd package compile -f -m speed-profile "$paket" >/dev/null
  echo "- nach der Uebersetzung: $(kaltstarts)"
  echo "- Speicher: $(adb shell dumpsys meminfo "$paket" | tr -d '\r' | awk '/TOTAL PSS:/ {printf "%d MB", $3/1024; exit} /^ *TOTAL +[0-9]/ {printf "%d MB", $2/1024; exit}')"
done
