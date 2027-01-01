#!/usr/bin/env python3
"""Prueft, dass sich zwei APKs nur in den nativen Bibliotheken unterscheiden.

Aufruf: tools/gleiche-apk.py fuer-telefone.apk fuer-den-emulator.apk

Der Rauchtest laeuft in einem Emulator mit PC-Prozessor, verteilt wird eine APK fuer
ARM-Telefone. Damit der Test etwas ueber die verteilte Datei aussagt, muss alles andere
Byte fuer Byte gleich sein: Code, Ressourcen, Manifest.
"""
import sys
import zipfile


def inhalt(pfad):
    with zipfile.ZipFile(pfad) as apk:
        return {
            e.filename: (e.CRC, e.file_size)
            for e in apk.infolist()
            # Die Unterschrift gilt der ganzen Datei und ist darum immer verschieden.
            if not e.filename.startswith(("lib/", "META-INF/"))
        }


def main():
    telefon, emulator = sys.argv[1:3]
    a, b = inhalt(telefon), inhalt(emulator)
    anders = sorted(n for n in a.keys() | b.keys() if a.get(n) != b.get(n))
    if anders or "classes.dex" not in a:
        print("Die APKs unterscheiden sich in:", ", ".join(anders[:20]) or "kein Code gefunden", file=sys.stderr)
        sys.exit(1)
    with zipfile.ZipFile(telefon) as apk:
        bibliotheken = sorted({n.split("/")[1] for n in apk.namelist() if n.startswith("lib/")})
    if any(b.startswith("x86") for b in bibliotheken) or not bibliotheken:
        print("Unerwartete Bibliotheken fuer Telefone:", bibliotheken, file=sys.stderr)
        sys.exit(1)
    print(f"Gleich bis auf die Bibliotheken: {len(a)} Dateien. Fuer Telefone: {', '.join(bibliotheken)}.")


if __name__ == "__main__":
    main()
