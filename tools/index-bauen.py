#!/usr/bin/env python3
"""Baut den Rezeptindex, den die App laedt.

Warum es das gibt: Ohne Index muss jedes Geraet die Sitemaps der Quellen selbst
holen - bei einem Verzeichnis mit Unterverzeichnissen sind das schnell hundert
Abrufe, und zwar bei jedem Menschen, der die App installiert. Einmal zentral
gebaut sind es hundert Abrufe pro Tag fuer alle zusammen.

Das Ergebnis ist eine Datei je Quelle: `<quelle>.tsv.gz`, eine Zeile pro Rezept,
Adresse und Titel durch einen Tabulator getrennt. Dazu eine `manifest.json` mit
Baudatum und Anzahl - daran erkennt die App, ob sich ein neuer Abruf lohnt.

Die Quellenliste wird aus dem Kotlin-Katalog gelesen, damit sie nicht zweimal
gepflegt werden muss.
"""

import datetime
import gzip
import http.client
import io
import json
import os
import random
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

WURZEL = Path(__file__).resolve().parent.parent
KATALOG = WURZEL / "app/src/main/java/ch/rezeptli/app/data/web/RecipeSource.kt"
AUSGABE = WURZEL / "build/index"

UA = "Rezeptli-Index/1.0 (+https://github.com/TRGamer-tech/Rezeptli)"

MAX_UNTERVERZEICHNISSE = 12
MAX_TIEFE = 2

# Ein Server darf sich verschlucken: So lange wird vor dem zweiten und dritten Versuch gewartet.
PAUSEN_VOR_NEUEM_VERSUCH = (10, 30)

# Verlangt eine Quelle mehr Abstand als das, wird sie nicht geholt - zwoelf Verzeichnisse mit je
# einer Stunde Pause dauerten laenger, als der Auftrag laufen darf.
HOECHSTENS_ABSTAND = 60

# Der Index, der gerade veroeffentlicht ist. Faellt eine Quelle aus, kommt ihre Datei von dort.
VEROEFFENTLICHT = os.environ.get("INDEX_VORHER", "https://rezeptli.schmidtbit.ch/index").rstrip("/")

# Laenger als das wird eine alte Datei nicht weitergereicht - dann ist die Quelle nicht kurz weg,
# sondern wirklich verschwunden, und das soll jemand sehen.
HOECHSTENS_ALT_TAGE = 7

# So viele Rezepte je Quelle kommen in die Stapeldatei. Der Wischstapel braucht
# keine 320'000 Adressen - er zeigt ein paar Dutzend Karten. Frueher lud die App
# das ganze Verzeichnis aller Quellen, bevor die erste Karte erschien; das waren
# zweistellige Megabytes und Minuten am Handy.
STAPEL_JE_QUELLE = 400

LOC = re.compile(r"<loc>\s*([^<\s]+)\s*</loc>", re.I)
# Viele Sitemaps nennen zu jedem Eintrag ein Bild. Wo das so ist, kostet ein Foto
# auf der Wischkarte nichts extra - sonst muesste die App jede Seite einzeln laden.
URL_BLOCK = re.compile(r"<url>(.*?)</url>", re.I | re.S)
IMAGE_LOC = re.compile(r"<image:loc>\s*([^<\s]+)\s*</image:loc>", re.I)
PAGE_SUFFIX = re.compile(r"\.(html?|aspx)$", re.I)
TRAILING_ID = re.compile(r"-\d+$")
TRAILING_NOISE = re.compile(r"-(rezept|recipe|recette|ricetta|fid)$", re.I)


def quellen() -> list[dict]:
    """Liest id, Adressmuster, Sitemaps und Crawl-Delay aus dem Kotlin-Katalog."""
    text = KATALOG.read_text(encoding="utf-8")
    gefunden = []

    for block in re.findall(r"RecipeSource\((.*?)\n    \)", text, re.S):
        kennung = re.search(r'id\s*=\s*"([^"]+)"', block)
        muster = re.search(r'urlPattern\s*=\s*Regex\("((?:[^"\\]|\\.)*)"', block)
        sitemaps = re.findall(r'"(https://[^"]+)"', block)
        verzoegerung = re.search(r"minRequestIntervalMs\s*=\s*([\d_]+)", block)

        if kennung is None or muster is None:
            continue
        # Nur Sitemap-Adressen zaehlen, nicht die Startseite.
        sitemaps = [s for s in sitemaps if "sitemap" in s.lower() or s.endswith(".xml")]
        if not sitemaps:
            continue

        gefunden.append(
            {
                "id": kennung.group(1),
                "muster": re.compile(muster.group(1).replace("\\\\", "\\"), re.I),
                "sitemaps": sitemaps,
                "pause": int((verzoegerung.group(1) if verzoegerung else "0").replace("_", "")) / 1000,
            },
        )
    return gefunden


def holen(url: str, timeout: int = 60) -> bytes:
    anfrage = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(anfrage, timeout=timeout) as antwort:
        return antwort.read()


def voruebergehend(fehler: Exception) -> bool:
    """Lohnt sich ein neuer Versuch?

    Eine Zeitueberschreitung, eine abgerissene Verbindung oder ein Serverfehler geht oft von
    selbst vorbei. Eine Absage (403) oder eine fehlende Datei (404) nicht - und eine Absage
    beantwortet man nicht mit Nachfragen.
    """
    if isinstance(fehler, urllib.error.HTTPError):
        return fehler.code in (408, 429) or fehler.code >= 500
    return isinstance(fehler, (OSError, http.client.HTTPException, EOFError))


def laden(url: str, timeout: int = 60, pausen: tuple[int, ...] = PAUSEN_VOR_NEUEM_VERSUCH) -> str:
    for pause in (*pausen, None):
        try:
            roh = holen(url, timeout)
            if roh[:2] == b"\x1f\x8b":
                roh = gzip.GzipFile(fileobj=io.BytesIO(roh)).read()
            return roh.decode("utf-8", "replace")
        except Exception as fehler:
            if pause is None or not voruebergehend(fehler):
                raise
            print(f"    {url}: {str(fehler)[:70]} - neuer Versuch in {pause} s", file=sys.stderr)
            time.sleep(pause)
    raise AssertionError("unerreichbar")


class Untersagt(Exception):
    """Die robots.txt einer Quelle will diesen Abruf nicht."""


class Regeln:
    """Die robots.txt eines Hosts, gelesen wie in der App (RobotsRules.kt).

    Es gilt die Gruppe mit dem eigenen Namen, sonst die fuer "*". Von mehreren passenden Regeln
    gewinnt die laengste, bei Gleichstand die Erlaubnis; "*" und "$" sind Platzhalter. Der Leser
    aus der Standardbibliothek kann beides nicht: Er nimmt die erste Regel, die passt, und haelt
    "*" fuer ein Zeichen wie jedes andere.
    """

    NAMEN = ("rezeptli-index", "rezeptli", "*")

    def __init__(self, text: str = "") -> None:
        gruppen: dict[str, list[tuple[str, bool]]] = {}
        abstaende: dict[str, float] = {}
        namen: list[str] = []
        nennt_namen = False

        for zeile in text.lstrip("\ufeff").splitlines():
            feld, trenner, wert = zeile.split("#", 1)[0].partition(":")
            if not trenner:
                continue
            feld, wert = feld.strip().lower(), wert.strip()
            if feld == "user-agent":
                namen = namen if nennt_namen else []
                namen.append(wert.lower())
                gruppen.setdefault(wert.lower(), [])
            elif feld in ("allow", "disallow") and wert:
                for name in namen:
                    gruppen[name].append((wert, feld == "allow"))
            elif feld == "crawl-delay":
                try:
                    abstaende.update(dict.fromkeys(namen, float(wert.replace(",", "."))))
                except ValueError:
                    pass
            nennt_namen = feld == "user-agent"

        name = next((n for n in self.NAMEN if n in gruppen), "*")
        self._regeln = [(len(regel), erlaubt, self._muster(regel)) for regel, erlaubt in gruppen.get(name, [])]
        self.abstand = abstaende.get(name, abstaende.get("*", 0.0))

    @staticmethod
    def _muster(regel: str) -> re.Pattern:
        kern = regel.removesuffix("$")
        return re.compile(".*".join(map(re.escape, kern.split("*"))) + ("$" if kern != regel else ""), re.S)

    def erlaubt(self, url: str) -> bool:
        teile = urllib.parse.urlsplit(url)
        pfad = (teile.path or "/") + (f"?{teile.query}" if teile.query else "")
        passend = [(laenge, erlaubt) for laenge, erlaubt, muster in self._regeln if muster.match(pfad)]
        return max(passend)[1] if passend else True


class Erlaubnis:
    """Fragt jeden Host einmal je Lauf nach seiner robots.txt, bevor etwas von ihm geholt wird."""

    def __init__(self) -> None:
        self._je_host: dict[str, Regeln | Exception] = {}

    def fuer(self, url: str) -> Regeln:
        """Die Regeln zu einer Adresse - wirft, wenn sie untersagt ist oder niemand antwortet."""
        teile = urllib.parse.urlsplit(url)
        host = f"{teile.scheme}://{teile.netloc}"
        if host not in self._je_host:
            self._je_host[host] = self._holen(host)

        regeln = self._je_host[host]
        if isinstance(regeln, Exception):
            # Ein Serverfehler ist keine Erlaubnis. Die Quelle gilt als ausgefallen, und es bleibt
            # bei ihrer letzten Datei.
            raise regeln
        if not regeln.erlaubt(url):
            raise Untersagt(f"robots.txt untersagt {url}")
        if regeln.abstand > HOECHSTENS_ABSTAND:
            raise Untersagt(f"robots.txt verlangt {regeln.abstand:.0f} s Abstand")
        return regeln

    @staticmethod
    def _holen(host: str) -> Regeln | Exception:
        try:
            return Regeln(laden(f"{host}/robots.txt", pausen=PAUSEN_VOR_NEUEM_VERSUCH))
        except urllib.error.HTTPError as fehler:
            # Keine robots.txt heisst: keine Regeln. "Zu viele Anfragen" heisst etwas anderes.
            return Regeln() if 400 <= fehler.code < 500 and fehler.code != 429 else fehler
        except Exception as fehler:
            return fehler


RUBRIKEN = {"de", "fr", "it", "en", "rezepte", "rezept", "recipes", "recipe", "recettes", "recette",
            "ricette", "ricetta", "kochen", "www"}


def titel_aus_adresse(url: str) -> str:
    """Der Titel aus dem letzten brauchbaren Abschnitt der Adresse.

    Endet eine Adresse auf einer Nummer (Migusto), bliebe vom letzten Abschnitt nichts
    uebrig - dann zaehlt der Abschnitt davor. Die rohe Adresse kommt nie als Titel heraus;
    gibt es keinen brauchbaren Abschnitt, bleibt der Titel leer, und die App setzt den
    Namen der Quelle ein. Dieselbe Regel steht in der App in RecipeTitles.
    """
    pfad = urllib.parse.urlsplit(url).path
    for teil in reversed(pfad.split("/")):
        teil = urllib.parse.unquote(teil)
        teil = PAGE_SUFFIX.sub("", teil)
        teil = TRAILING_ID.sub("", teil)
        teil = TRAILING_NOISE.sub("", teil)
        woerter = [w for w in re.split(r"[-_ +]", teil) if w and not w.isdigit()]
        if len(woerter) == 1 and woerter[0].lower() in RUBRIKEN:
            continue
        if woerter:
            return " ".join(w[:1].upper() + w[1:] for w in woerter)
    return ""


class Ausfall:
    """Was beim Lesen einer Quelle schiefging - leer, wenn alles kam."""

    def __init__(self) -> None:
        self.gruende: list[str] = []
        self.untersagt: list[str] = []
        self.absage = False
        self.schweigt = False

    def merke(self, fehler: Exception, tiefe: int) -> None:
        if isinstance(fehler, Untersagt) and tiefe > 0:
            # Ein untersagtes Unterverzeichnis fehlt jeden Tag, nicht nur heute. Die Quelle sagt damit
            # nicht ab - und es ist auch kein Grund, ihre Datei von gestern zu behalten.
            self.untersagt.append(str(fehler)[:70])
            return
        self.gruende.append(str(fehler)[:70])
        self.schweigt = self.schweigt or voruebergehend(fehler)
        if isinstance(fehler, Untersagt):
            self.absage = True
        if isinstance(fehler, urllib.error.HTTPError) and fehler.code in (401, 403, 410, 451):
            self.absage = True


def eintraege(quelle: dict, ausfall: Ausfall, erlaubnis: Erlaubnis) -> list[tuple[str, str, str]]:
    """Alle Rezeptadressen einer Quelle, mit Titel und - falls vorhanden - Bild.

    Was die robots.txt untersagt, bleibt weg - auch ein einzelnes Unterverzeichnis.
    """
    gesammelt: dict[str, tuple[str, str]] = {}

    def verarbeite(url: str, tiefe: int) -> None:
        if tiefe > MAX_TIEFE:
            return
        try:
            abstand = max(quelle["pause"], erlaubnis.fuer(url).abstand)
            if tiefe and abstand:
                time.sleep(abstand)
            # Antwortet die Quelle schon einmal gar nicht, wird fuer ihre uebrigen Verzeichnisse
            # nicht auch noch je eine Minute gewartet.
            xml = laden(url, pausen=() if ausfall.schweigt else PAUSEN_VOR_NEUEM_VERSUCH)
        except Exception as fehler:
            print(f"    {url}: {str(fehler)[:70]}", file=sys.stderr)
            ausfall.merke(fehler, tiefe)
            return

        adressen = LOC.findall(xml)
        if "<sitemapindex" in xml.lower():
            kinder = [a for a in adressen if quelle["muster"].search(a)] or adressen
            for kind in kinder[:MAX_UNTERVERZEICHNISSE]:
                verarbeite(kind, tiefe + 1)
            return

        # Erst blockweise lesen, damit Bild und Adresse zusammenbleiben.
        for block in URL_BLOCK.findall(xml):
            treffer = LOC.search(block)
            if treffer is None:
                continue
            adresse = treffer.group(1)
            if not quelle["muster"].search(adresse):
                continue
            bild = IMAGE_LOC.search(block)
            gesammelt.setdefault(
                adresse, (titel_aus_adresse(adresse), bild.group(1) if bild else ""),
            )

        # Sitemaps ohne <url>-Bloecke (selten, aber es gibt sie).
        if not gesammelt:
            for adresse in adressen:
                if quelle["muster"].search(adresse):
                    gesammelt.setdefault(adresse, (titel_aus_adresse(adresse), ""))

    for sitemap in quelle["sitemaps"]:
        verarbeite(sitemap, 0)

    return sorted((adresse, titel, bild) for adresse, (titel, bild) in gesammelt.items())


class Vorher:
    """Der Index, der gerade online steht - geladen erst, wenn eine Quelle ausfaellt.

    Die Seite wird bei jedem Lauf ganz neu hochgeladen. Fehlt darin die Datei einer Quelle,
    verschwinden ihre Rezepte fuer einen Tag aus Stapel und Plan, und jedes Handy geht bei der
    Suche ihr Verzeichnis selbst durch - ausgerechnet bei einem Server, der gerade nicht mag.
    """

    def __init__(self) -> None:
        self._manifest: dict | None = None

    def manifest(self) -> dict:
        if self._manifest is None:
            try:
                self._manifest = json.loads(laden(f"{VEROEFFENTLICHT}/manifest.json"))
            except Exception as fehler:
                print(f"  Der veroeffentlichte Index ist nicht lesbar: {str(fehler)[:70]}", file=sys.stderr)
                self._manifest = {}
        return self._manifest

    def stand(self, kennung: str) -> str | None:
        """Von welchem Tag die veroeffentlichte Datei dieser Quelle stammt."""
        eintrag = self.manifest().get("quellen", {}).get(kennung)
        if eintrag is None:
            return None
        if "stand" in eintrag:
            return eintrag["stand"]
        # Aeltere Manifeste nennen nur, wann der ganze Index gebaut wurde.
        gebaut = self.manifest().get("gebautAm")
        return time.strftime("%Y-%m-%d", time.gmtime(gebaut / 1000)) if gebaut else None

    def eintraege(self, kennung: str) -> list[tuple[str, str, str]]:
        try:
            zeilen = laden(f"{VEROEFFENTLICHT}/{kennung}.tsv.gz").splitlines()
        except Exception as fehler:
            print(f"  Die letzte Datei ist nicht ladbar: {str(fehler)[:70]}", file=sys.stderr)
            return []
        teile = [(zeile.split("\t") + ["", ""])[:3] for zeile in zeilen if zeile.strip()]
        return [(adresse, titel, bild) for adresse, titel, bild in teile]


def tage_zwischen(frueher: str, spaeter: str) -> int:
    return (datetime.date.fromisoformat(spaeter) - datetime.date.fromisoformat(frueher)).days


def stapel_bauen(manifest: dict, tag: str) -> None:
    """Schreibt eine kleine Auswahl fuer den Wischstapel - jeden Tag eine andere.

    Bevorzugt werden Eintraege mit Bild: Eine Karte ohne Foto muss die App sonst
    selbst nachladen, und das dauert pro Karte rund eine Sekunde. Wo eine Quelle
    keine Bilder nennt, kommen Eintraege ohne Bild dazu - lieber eine Karte, die
    ihr Foto nachlaedt, als eine Quelle, die im Stapel gar nicht vorkommt.

    Aus dieser Auswahl schoepfen Wischstapel und Wochenplan. Frueher wurde mit dem
    festen Startwert 1 gezogen: Solange sich eine Quelle nicht aenderte, kamen Tag fuer
    Tag dieselben 400 Rezepte heraus - bei Gutekueche, ichkoche.at und Swissmilk wochenlang
    dieselben. Der Plan bot so immer wieder dasselbe an, so oft man ihn auch neu baute.

    Jetzt ist [tag] der Startwert, und jede Quelle zieht fuer sich: Ein zweiter Lauf am
    selben Tag ergibt dieselbe Datei, der naechste Tag eine neue Auswahl. Dass eine Quelle
    waechst oder ausfaellt, mischt die Auswahl der anderen nicht mehr um.
    """
    zeilen: list[str] = []

    for kennung in sorted(manifest["quellen"]):
        quelldatei = AUSGABE / f"{kennung}.tsv.gz"
        if not quelldatei.exists():
            continue

        with gzip.GzipFile(quelldatei, "rb") as datei:
            alle = [z.split("\t") for z in datei.read().decode("utf-8").split("\n") if z]

        mit_bild = [t for t in alle if len(t) >= 3 and t[2]]
        ohne_bild = [t for t in alle if not (len(t) >= 3 and t[2])]

        zufall = random.Random(f"{tag}/{kennung}")
        gewaehlt = zufall.sample(mit_bild, min(STAPEL_JE_QUELLE, len(mit_bild)))
        fehlend = STAPEL_JE_QUELLE - len(gewaehlt)
        if fehlend > 0 and ohne_bild:
            gewaehlt += zufall.sample(ohne_bild, min(fehlend, len(ohne_bild)))

        for teile in gewaehlt:
            adresse = teile[0]
            titel = teile[1] if len(teile) > 1 else ""
            bild = teile[2] if len(teile) > 2 else ""
            zeilen.append(f"{adresse}\t{titel}\t{bild}\t{kennung}")

        manifest["quellen"][kennung]["imStapel"] = len(gewaehlt)

    random.Random(tag).shuffle(zeilen)
    ziel = AUSGABE / "stapel.tsv.gz"
    with gzip.GzipFile(ziel, "wb", mtime=0) as datei:
        datei.write("\n".join(zeilen).encode("utf-8"))

    manifest["stapel"] = {"eintraege": len(zeilen), "groesseBytes": ziel.stat().st_size, "gezogenAm": tag}
    print(f"\nStapel fuer {tag}: {len(zeilen)} Rezepte, {ziel.stat().st_size // 1024} KB")


def main() -> int:
    AUSGABE.mkdir(parents=True, exist_ok=True)
    manifest = {"gebautAm": int(time.time() * 1000), "quellen": {}, "ausgefallen": {}}
    fehlgeschlagen = []
    vorher = Vorher()
    erlaubnis = Erlaubnis()

    # Der Tag in UTC - so wie der Auftrag laeuft. Wer einen anderen Tag nachbauen will,
    # gibt ihn als STAPEL_TAG mit.
    tag = os.environ.get("STAPEL_TAG") or time.strftime("%Y-%m-%d", time.gmtime())

    for quelle in quellen():
        kennung = quelle["id"]
        print(f"{kennung} ...", flush=True)
        ausfall = Ausfall()
        gefunden = eintraege(quelle, ausfall, erlaubnis)
        stand = tag

        # Kam etwas nicht durch, ist die letzte veroeffentlichte Datei besser als eine leere
        # oder halbe. Nach einer Absage nicht: Die gilt, und jemand soll sie sehen.
        if ausfall.gruende and not ausfall.absage:
            alt = vorher.stand(kennung)
            if alt is not None and tage_zwischen(alt, tag) <= HOECHSTENS_ALT_TAGE:
                bisher = vorher.eintraege(kennung)
                if len(bisher) > len(gefunden):
                    print(f"  nicht vollstaendig erreichbar - es bleibt beim Stand vom {alt}", file=sys.stderr)
                    gefunden, stand = bisher, alt

        if not gefunden:
            print(f"  keine Eintraege - Quelle wird uebersprungen", file=sys.stderr)
            fehlgeschlagen.append(kennung)
            gruende = ausfall.gruende + ausfall.untersagt
            manifest["ausgefallen"][kennung] = gruende[:1] or ["kein Rezept im Verzeichnis"]
            continue

        ziel = AUSGABE / f"{kennung}.tsv.gz"
        # mtime auf 0, damit dieselbe Eingabe dieselbe Datei ergibt.
        with gzip.GzipFile(ziel, "wb", mtime=0) as datei:
            # Adresse, Titel, Bild - durch Tabulatoren getrennt. Fehlt das Bild,
            # bleibt die dritte Spalte leer; aeltere Dateien ohne sie bleiben lesbar.
            inhalt = "\n".join(f"{adresse}\t{titel}\t{bild}" for adresse, titel, bild in gefunden)
            datei.write(inhalt.encode("utf-8"))

        mit_bild = sum(1 for _, _, bild in gefunden if bild)
        manifest["quellen"][kennung] = {
            "eintraege": len(gefunden),
            "mitBild": mit_bild,
            "groesseBytes": ziel.stat().st_size,
            # Von welchem Tag die Adressen sind. Aelter als heute heisst: Die Quelle war heute
            # nicht erreichbar, und ihre letzte Datei gilt weiter.
            "stand": stand,
        }
        if stand != tag:
            manifest["quellen"][kennung]["grund"] = ausfall.gruende[0]
        print(f"  {len(gefunden)} Eintraege ({mit_bild} mit Bild), "
              f"{ziel.stat().st_size // 1024} KB")

    stapel_bauen(manifest, tag)

    (AUSGABE / "manifest.json").write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False),
        encoding="utf-8",
    )

    gesamt = sum(e["eintraege"] for e in manifest["quellen"].values())
    print(f"\n{len(manifest['quellen'])} Quellen, {gesamt} Rezepte insgesamt.")
    if fehlgeschlagen:
        print(f"Ohne Eintraege: {', '.join(fehlgeschlagen)}", file=sys.stderr)

    # Ein Ausfall einzelner Quellen darf den Index nicht verhindern. War die Quelle nur kurz
    # weg, steht oben ihre letzte Datei. Fehlt sie ganz, schlaegt die Pruefung danach
    # (index-pruefen.py) Alarm.
    return 0 if manifest["quellen"] else 1


if __name__ == "__main__":
    sys.exit(main())
