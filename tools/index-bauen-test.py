#!/usr/bin/env python3
"""Prueft, dass index-bauen.py sich an die robots.txt der Quellen haelt.

Laeuft gegen einen Server auf dem eigenen Rechner - keine der echten Seiten wird gefragt:

    python3 tools/index-bauen-test.py
"""
import os
import pathlib
import re
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from importlib import import_module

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

    def lesen(self, *sitemaps: str) -> tuple[list[str], "bauen.Ausfall"]:
        ausfall = bauen.Ausfall()
        angaben = {
            "id": "test",
            "muster": re.compile("/rezept/"),
            "sitemaps": [self.host + pfad for pfad in sitemaps],
            "pause": 0,
        }
        gefunden = bauen.eintraege(angaben, ausfall, bauen.Erlaubnis())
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
        self.assertTrue(ausfall.absage)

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


if __name__ == "__main__":
    unittest.main()
