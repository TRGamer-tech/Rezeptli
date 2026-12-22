#!/usr/bin/env python3
"""Prueft den frisch gebauten Index Quelle fuer Quelle.

Ein gruener Build-Schritt heisst nur, dass das Skript durchgelaufen ist. Er sagt
nicht, dass jede Quelle auch wirklich Rezepte geliefert hat - genau daran ist
Gutekueche lange unbemerkt vorbeigelaufen: falsche Adresse, 404, null Eintraege,
Build trotzdem gruen.

Deshalb hier die Gegenprobe: Jede Quelle, die eine Sitemap nennt, muss im
Manifest mit Eintraegen stehen. Fehlt eine, endet dieser Schritt rot und nennt
sie beim Namen.

War eine Quelle heute nur nicht erreichbar, steht im Index ihre letzte Datei. Das
ist eine Warnung, kein Fehler: Am naechsten Tag klappt es meist wieder. Dauert es
laenger als eine Woche, reicht index-bauen.py die alte Datei nicht mehr weiter -
dann fehlt die Quelle, und es wird rot.
"""
from __future__ import annotations

import json
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).parent))

from importlib import import_module

bauen = import_module("index-bauen")

MANIFEST = pathlib.Path("build/index/manifest.json")


def main() -> int:
    if not MANIFEST.exists():
        print(f"::error::{MANIFEST} fehlt - der Index wurde nicht gebaut")
        return 1

    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    gebaut = manifest.get("quellen", {})
    erwartet = [q for q in bauen.quellen() if q["sitemaps"]]

    breite = max(len(q["id"]) for q in erwartet)
    leer: list[str] = []
    alt: list[str] = []

    print(f"{'Quelle'.ljust(breite)}  Eintraege  mit Bild")
    for quelle in sorted(erwartet, key=lambda q: q["id"]):
        eintrag = gebaut.get(quelle["id"])
        anzahl = eintrag["eintraege"] if eintrag else 0
        bilder = eintrag.get("mitBild", 0) if eintrag else 0
        von_gestern = bool(eintrag) and "grund" in eintrag
        marke = "" if anzahl else "   <- nichts geliefert"
        if von_gestern:
            marke = f"   <- Stand vom {eintrag['stand']}"
            alt.append(quelle["id"])
        print(f"{quelle['id'].ljust(breite)}  {anzahl:9d}  {bilder:8d}{marke}")
        if not anzahl:
            leer.append(quelle["id"])

    gesamt = sum(e["eintraege"] for e in gebaut.values())
    print(f"\n{len(gebaut)} von {len(erwartet)} Quellen mit Inhalt, {gesamt} Rezepte insgesamt.")

    for kennung in alt:
        print(
            f"::warning::Quelle '{kennung}' war heute nicht erreichbar ({gebaut[kennung]['grund']}) - "
            f"es gilt ihr Stand vom {gebaut[kennung]['stand']}",
        )

    if leer:
        gruende = manifest.get("ausgefallen", {})
        for kennung in leer:
            grund = " / ".join(gruende.get(kennung, ["unbekannt"]))
            print(f"::error::Quelle '{kennung}' hat keine Rezepte geliefert: {grund}")
        return 1

    return 0


if __name__ == "__main__":
    sys.exit(main())
