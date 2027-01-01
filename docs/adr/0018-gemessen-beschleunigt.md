# ADR 0018: Zuerst gemessen, dann beschleunigt

**Status:** Angenommen · **Datum:** 2027-01-02

## Kontext

Die App war an mehreren Stellen spürbar träge: beim Antippen eines Filters, beim Tippen in der
Web-Suche, vor der ersten Wischkarte und vor allem beim Bauen und Ändern des Wochenplans. Bevor
etwas geändert wurde, entstand für jeden Verdacht eine Messung mit realistischen Mengen: den
veröffentlichten Verzeichnissen der Quellen (rund 310'000 Titel), den 4400 Karten der
Stapeldatei und Sammlungen mit 500 und 2000 Rezepten in einer echten SQLite-Datenbank.

## Was sich geändert hat

Gemessen auf einem Server. Ein Telefon ist langsamer – die Verhältnisse zählen, nicht die
Millisekunden.

| | vorher | nachher | |
|---|---:|---:|---:|
| Filter antippen, 500 Rezepte | 445 ms | 2.4 ms | 185× |
| Filter antippen, 2000 Rezepte | 2145 ms | 5.2 ms | 417× |
| Web-Suche, sechs grosse Quellen | 417 ms | 3.7 ms | 115× |
| Web-Suche, drei Standardquellen | 41 ms | 0.9 ms | 47× |
| Erster Wischstapel nach dem Start | 781 ms | 80 ms | 10× |
| Zählen, wie weit die eigenen Rezepte reichen (2000) | 1604 ms | 233 ms | 7× |
| Sicherung mit 300 Rezepten in 2000 einlesen | 2582 ms | 386 ms | 7× |

Beim Wochenplan wartet man auf fremde Seiten, nicht auf die App. Nachgestellt mit acht
Anbietern, 0.3 bis 3 Sekunden je Seite, jede achte Seite scheitert:

| | vorher | nachher |
|---|---:|---:|
| Erster Plan | 12.8 s, 40 Seiten | 5.0 s, 44 Seiten |
| Neu bauen | 11.9 s, 40 Seiten | 2.4 s, 25 Seiten |
| Mahlzeit tauschen nach einem Neustart | 12.8 s, 40 Seiten | sofort, keine Seite |
| Ein Anbieter antwortet gar nicht | 25.6 s | 6.0 s |

## Wie

- **Einmal statt immer wieder.** Titel werden einmal zum Suchen vorbereitet, ein Rezept einmal
  eingeschätzt, eine Seite einmal geladen. Gemerkt wird, was sich nicht ändert – und verworfen,
  sobald sich das Rezept oder die Vorlieben ändern. Ist etwas ungeklärt, gilt das Rezept als
  unpassend.
- **Nur, was man braucht.** Der Stapel mischt zuerst und schätzt dann nur die Karten ein, die er
  zeigt. Der Plan hört auf zu laden, sobald genug Auswahl da ist.
- **Zusammen statt einzeln.** Rezepte werden in Stücken gelesen, nicht eines nach dem anderen.
- **Nicht auf dem Hauptfaden.** Seiten zerlegen, Rezepte einschätzen, Pläne rechnen: Währenddessen
  lässt sich weiter tippen und wischen.

Schneller zu sein darf nichts am Ergebnis ändern. Alte und neue Fassung wurden an 268'000 Titeln,
4000 Rezepten, 546 Suchen und 60 Plänen verglichen und ergaben Byte für Byte dasselbe. Wo es
ging, blieb der Vergleich als Test im Projekt: Die alte, einfache Fassung steht im Test und sagt,
was herauskommen muss.

## Geprüft und gelassen

- Einen Plan aus 500 Kandidaten zu rechnen dauert 16 ms, eine Mahlzeit zu tauschen 1 ms.
- Eine Rezeptseite mit 300 KB zu lesen dauert 6 ms.
- Die Datenbank braucht keinen weiteren Index: Die langsamste Suche über 2000 Rezepte dauert
  50 ms.

Zum Start der App siehe [ADR 0017](0017-verteilte-apk.md).

## Folgen

- Wer etwas beschleunigen will, misst vorher und nachher mit denselben Daten – und abwechselnd,
  denn der erste Durchgang ist fast immer langsamer.
- Jede Stelle, die ein Rezept schreibt, muss `updatedAt` setzen. Daran hängt, ob eine gemerkte
  Einschätzung noch gilt.
