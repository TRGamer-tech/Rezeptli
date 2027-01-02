#!/usr/bin/env python3
"""Prueft, dass index-bauen.py sich an die robots.txt der Quellen haelt - und wann die Datei von gestern bleibt.

Laeuft gegen einen Server auf dem eigenen Rechner - keine der echten Seiten wird gefragt:

    python3 tools/index-bauen-test.py
"""
import contextlib
import io
import json
import os
import pathlib
import re
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from importlib import import_module
from unittest import mock

os.environ["no_proxy"] = "*"
sys.path.insert(0, str(pathlib.Path(__file__).parent))
bauen = import_module("index-bauen")
bauen.PAUSEN_VOR_NEUEM_VERSUCH = ()


class Quelle:
    """Ein Server mit vorgegebenen Antworten, der sich merkt, wonach er gefragt wurde."""

    def __init__(self, seiten: dict[str, str | int]) -> None:
        self.gefragt: list[str] = []
        quelle = self

        class Antwort(BaseHTTPRequestHandler):
            def do_GET(self) -> None:
                quelle.gefragt.append(self.path)
                inhalt = seiten.get(self.path, 404)
                self.send_response(inhalt if isinstance(inhalt, int) else 200)
                self.end_headers()
                if isinstance(inhalt, str):
                    self.wfile.write(inhalt.replace("HOST", quelle.host).encode())

            def log_message(self, *_: object) -> None:
                pass

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Antwort)
        self.host = f"http://127.0.0.1:{self.server.server_port}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def angaben(self, *sitemaps: str) -> dict:
        return {
            "id": "test",
            "muster": re.compile("/rezept/"),
            "sitemaps": [self.host + pfad for pfad in sitemaps],
            "pause": 0,
        }

    def lesen(self, *sitemaps: str) -> tuple[list[str], "bauen.Ausfall"]:
        ausfall = bauen.Ausfall()
        gefunden = bauen.eintraege(self.angaben(*sitemaps), ausfall, bauen.Erlaubnis())
        self.server.shutdown()
        return [titel for _, titel, _ in gefunden], ausfall


def sitemap(*titel: str) -> str:
    return "<urlset>" + "".join(f"<url><loc>HOST/rezept/{t}</loc></url>" for t in titel) + "</urlset>"


INDEX = "<sitemapindex><sitemap><loc>HOST/a.xml</loc></sitemap><sitemap><loc>HOST/b.xml</loc></sitemap></sitemapindex>"


class RobotsTest(unittest.TestCase):
    def test_laesst_weg_was_untersagt_ist(self) -> None:
        quelle = Quelle({
            "/robots.txt": "User-agent: *\nDisallow: /b.xml",
            "/sitemap.xml": INDEX,
            "/a.xml": sitemap("roesti"),
            "/b.xml": sitemap("gulasch"),
        })
        titel, ausfall = quelle.lesen("/sitemap.xml")

        self.assertEqual(titel, ["Roesti"])
        self.assertNotIn("/b.xml", quelle.gefragt)
        self.assertFalse(ausfall.absage, "Ein einzelnes Unterverzeichnis ist nicht die ganze Quelle")

    def test_eine_untersagte_quelle_ist_eine_absage(self) -> None:
        quelle = Quelle({"/robots.txt": "User-agent: *\nDisallow: /", "/sitemap.xml": sitemap("roesti")})
        titel, ausfall = quelle.lesen("/sitemap.xml")

        self.assertEqual(titel, [])
        self.assertTrue(ausfall.absage, "Sonst reichte der Index die alte Datei weiter")
        self.assertEqual(quelle.gefragt, ["/robots.txt"])

    def test_ohne_robots_ist_alles_erlaubt(self) -> None:
        for code in (404, 403):
            titel, ausfall = Quelle({"/robots.txt": code, "/sitemap.xml": sitemap("roesti")}).lesen("/sitemap.xml")
            self.assertEqual(titel, ["Roesti"])
            self.assertEqual(ausfall.gruende, [])

    def test_ein_serverfehler_ist_keine_erlaubnis_aber_auch_keine_absage(self) -> None:
        for code in (500, 503, 429):
            quelle = Quelle({"/robots.txt": code, "/sitemap.xml": sitemap("roesti")})
            titel, ausfall = quelle.lesen("/sitemap.xml")

            self.assertEqual(titel, [])
            self.assertEqual(quelle.gefragt, ["/robots.txt"])
            self.assertTrue(ausfall.gruende)
            self.assertFalse(ausfall.absage, "Die letzte Datei der Quelle soll weiter gelten")

    def test_fragt_jeden_host_nur_einmal(self) -> None:
        quelle = Quelle({
            "/robots.txt": "",
            "/sitemap.xml": INDEX,
            "/a.xml": sitemap("roesti"),
            "/b.xml": sitemap("gulasch"),
        })
        titel, _ = quelle.lesen("/sitemap.xml")

        self.assertEqual(titel, ["Gulasch", "Roesti"])
        self.assertEqual(quelle.gefragt.count("/robots.txt"), 1)

    def test_regeln_gelten_wie_in_der_app(self) -> None:
        regeln = bauen.Regeln(
            "User-agent: GPTBot\nUser-agent: CCBot\nDisallow: /\n\n"
            "User-agent: *\nCrawl-delay: 1,5\nDisallow: /*?*\nDisallow: /de/\nAllow: /de/rezepte\nDisallow: /*.pdf$"
        )
        faelle = {
            "https://a.ch/sitemap.xml": True,
            "https://a.ch/sitemap.xml?page=2": False,
            "https://a.ch/de/shop": False,
            "https://a.ch/de/rezepte/1": True,
            "https://a.ch/buch.pdf": False,
            "https://a.ch/buch.pdf.html": True,
        }
        for url, erwartet in faelle.items():
            self.assertEqual(regeln.erlaubt(url), erwartet, url)
        self.assertEqual(regeln.abstand, 1.5)
        self.assertFalse(bauen.Regeln("User-agent: *\n\nUser-agent: Rezeptli\nDisallow: /").erlaubt("https://a.ch/x"))

    def test_wartet_keine_stunden(self) -> None:
        quelle = Quelle({"/robots.txt": "User-agent: *\nCrawl-delay: 3600", "/sitemap.xml": sitemap("roesti")})
        titel, ausfall = quelle.lesen("/sitemap.xml")

        self.assertEqual(titel, [])
        self.assertIn("Abstand", ausfall.gruende[0])


class DateiVonGesternTest(unittest.TestCase):
    """Ein ganzer Lauf fuer eine Quelle, von der gestern fuenf Rezepte online standen."""

    def lauf(self, seiten: dict[str, str | int]) -> dict:
        gestern = time.strftime("%Y-%m-%d", time.gmtime(time.time() - 86_400))
        quelle = Quelle({
            "/sitemap.xml": INDEX,
            "/index/manifest.json": json.dumps({"quellen": {"test": {"stand": gestern}}}),
            "/index/test.tsv.gz": "\n".join(f"HOST/rezept/{nummer}\tGestern\t" for nummer in range(5)),
            **seiten,
        })
        with tempfile.TemporaryDirectory() as ordner, mock.patch.multiple(
            bauen,
            quellen=lambda: [quelle.angaben("/sitemap.xml")],
            AUSGABE=pathlib.Path(ordner),
            VEROEFFENTLICHT=f"{quelle.host}/index",
        ), contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            bauen.main()
            quelle.server.shutdown()
            return json.loads((pathlib.Path(ordner) / "manifest.json").read_text(encoding="utf-8"))

    def test_bleibt_wenn_neben_dem_untersagten_ein_verzeichnis_ausfaellt(self) -> None:
        manifest = self.lauf({"/robots.txt": "User-agent: *\nDisallow: /b.xml", "/a.xml": 503})

        self.assertEqual(manifest["quellen"]["test"]["eintraege"], 5)
        self.assertIn("503", manifest["quellen"]["test"]["grund"])

    def test_bleibt_nicht_nur_weil_etwas_untersagt_ist(self) -> None:
        manifest = self.lauf({"/robots.txt": "User-agent: *\nDisallow: /b.xml", "/a.xml": sitemap("roesti")})

        self.assertEqual(manifest["quellen"]["test"]["eintraege"], 1, "Sonst stuende die Quelle eine Woche still")
        self.assertNotIn("grund", manifest["quellen"]["test"])

    def test_bleibt_nicht_wenn_die_quelle_alles_untersagt(self) -> None:
        for untersagt in ("Disallow: /sitemap.xml", "Disallow: /a.xml\nDisallow: /b.xml"):
            manifest = self.lauf({"/robots.txt": f"User-agent: *\n{untersagt}"})

            self.assertEqual(manifest["quellen"], {})
            self.assertIn("robots.txt untersagt", manifest["ausgefallen"]["test"][0])


if __name__ == "__main__":
    unittest.main()
