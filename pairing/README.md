# Rezeptli-Pairing

Der einzige Server, den Rezeptli kennt. Er tut genau eine Sache: zwei Telefonen
erlauben, dieselbe Swipe-Runde zu teilen.

## Was er speichert

- einen kurzen Code (6 Zeichen, ohne I, O, 0 und 1 - die verwechselt man beim Abtippen)
- die Karten der Runde: Titel, Quelladresse und Bildlink, sofern vorhanden
- zufaellige Kennungen der Beteiligten, die das jeweilige Geraet erzeugt
- wer welche Karte mit Ja oder Nein bewertet hat
- was die Runde sucht: wie viele Gerichte, Essen oder Getraenke
- was in dieser Runde nicht auf den Tisch darf: Ernaehrungsform, Unvertraeglichkeiten
  und Abneigungen beider Personen, **vereinigt** - ohne Vermerk, von wem welche Angabe stammt
- Zutaten und Zubereitung eines **selbst erfassten** Rezepts, sobald beide es mochten -
  und nur dann (siehe unten)

## Was er nicht speichert

Keine Konten, keine Namen, keine Fotos, keine Einkaufslisten, keine Adressen,
keine Geraetekennungen. Zutaten und Zubereitung speichert er nicht - mit der einen
Ausnahme oben. Er kennt keine E-Mail. Die Kennung einer Person ist eine Zufallszahl,
die ihr Geraet einmal erzeugt und behaelt: Sie sagt nichts ueber sie, ist aber in jeder
Runde dieselbe.

Eine Sitzung laeuft elf Stunden (`SITZUNG_STUNDEN`), und stuendlich wird geloescht, was
abgelaufen ist (`crons`). Spaetestens nach zwoelf Stunden ist sie also weg - das
versprechen App und Datenschutzseite, und ein Test haelt die beiden Zahlen zusammen.
Frueher lief der Auftrag nur einmal taeglich; eine Runde vom Abend lebte dann bis zu 36
Stunden. Wer sie eroeffnet hat, kann sie jederzeit sofort loeschen, in der App beim
Verlassen und am Ende unter den Treffern. Dann verschwinden Karten, Beteiligte, Stimmen
und hinterlegte Rezeptinhalte mit - dafuer sorgen die Fremdschluessel.

Einzelne Aufrufe werden nicht protokolliert (`invocation_logs = false`): Darin stuende
tagelang die Netzadresse des Telefons neben dem Code seiner Runde. Fehler haelt
Cloudflare bis zu sieben Tage fest. Und die Datenbank fuehrt von sich aus
Wiederherstellungspunkte (Time Travel: 7 Tage im Gratis-, 30 im Bezahltarif), die sich
nicht abschalten lassen - das sagt auch die Datenschutzseite.

## Warum Titel und Angaben ueberhaupt den Server sehen

Rezept-Kennungen sind auf jedem Geraet andere. Damit zwei Personen ueber
dieselben Rezepte abstimmen koennen, muss die Runde selbst geteilt werden - der
Titel ist das Mindeste, damit die zweite Person weiss, worueber sie entscheidet.
Seit Fassung 2 kommen die Karten zuerst aus den **gespeicherten Rezepten beider**;
deren Titel gehen also fuer die Dauer der Runde an den Dienst.

Dasselbe gilt fuer das, was nicht auf den Tisch darf: Soll "kein Fisch" der einen
Person auch fuer die andere gelten, muss das zweite Telefon davon erfahren. Eine
Unvertraeglichkeit ist eine Angabe zur Gesundheit - deshalb steht sie ohne Namen,
ohne Zuordnung zu einer Person und nur bis zum Ablauf der Sitzung dort.

Das ist eine bewusste Abweichung vom sonstigen Grundsatz, dass nichts das Geraet
verlaesst. Sie gilt nur fuer eine laufende gemeinsame Runde, und die App sagt es
vor dem Start deutlich.

## Warum der Inhalt eines selbst erfassten Treffers den Server sieht

Ein Rezept aus dem Web holt sich die andere Person selbst von seiner Adresse. Ein
selbst erfasstes hat keine: Es steht nur auf dem Telefon, auf dem es eingetippt
wurde. Beide konnten sich darauf einigen - aber nur eine Person konnte es kochen.

Deshalb hinterlegt die App Zutaten, Zubereitung, Portionen, Zeit und Schlagworte
eines solchen Rezepts beim Dienst, **sobald es ein gemeinsamer Treffer ist**. Die
Grenzen zieht die Datenbank in derselben Anweisung, die speichert:

- nur fuer Karten ohne Quelladresse,
- nur wenn beide Ja gesagt haben,
- nur vom Geraet, das die Karte beigesteuert hat,
- nur wenn nicht mehr gewischt wird (`frage` oder `beendet`),
- hoechstens 32 KB, ohne Foto.

Was nicht gemocht wurde, verlaesst das Telefon also nie. Der Inhalt haengt an der
Sitzung und wird mit ihr geloescht.

## Ablauf (Fassung 2)

| Zustand | Was passiert |
|---|---|
| `lobby` | Eine Person eroeffnet und bekommt sofort den Code. Die zweite tritt bei. Wer eroeffnet hat, legt Anzahl, Art (Essen, Getraenke, beides) und Quelle fest; die andere Person sieht es mit. |
| `sammeln` | Beide Geraete steuern Karten bei, die zu den vereinigten Angaben passen. Der Dienst mischt sie abwechselnd zu einem Stapel; ein Rezept, das beide kennen, liegt nur einmal darin. Fehlt ein Beitrag, geht es eine Minute nach dem ersten ohne ihn weiter (`fristRestMs` zaehlt herunter). |
| `laeuft` | Beide wischen denselben Stapel in derselben Reihenfolge. Jede Stimme kommt sofort an. Sind genug Treffer da, endet die Runde fuer beide. |
| `frage` | Der Stapel ist durch, das Ziel nicht erreicht. Wer eroeffnet hat, entscheidet: mit neuen Rezepten weiter oder aufhoeren. |
| `beendet` | Die Treffer stehen fest (`endeGrund`: `ziel`, `leer`, `gastgeber` oder `verlassen`). |

Hat niemand ein passendes gespeichertes Rezept, geht es ohne Rueckfrage mit neuen
weiter - es gibt dann nichts, wozwischen zu waehlen waere.

Welche Rezepte Treffer sind, nennt der Dienst erst, wenn nicht mehr gewischt wird.
Waehrend der Runde gibt es nur die Zahl: Am einzelnen Treffer liesse sich sonst
ablesen, wie die andere Person gerade gewischt hat.

## Schnittstelle

### Fassung 2

| Methode | Pfad | Zweck |
|---|---|---|
| `POST` | `/v2/sitzung` | Runde eroeffnen, liefert den Code |
| `POST` | `/v2/sitzung/{code}/beitreten` | Beitreten oder zurueckkehren; `angabenErgaenzen: true` traegt in der Lobby Angaben nach |
| `POST` | `/v2/sitzung/{code}/einstellungen` | Anzahl, Art, Quelle - nur wer eroeffnet hat, nur in der Lobby |
| `POST` | `/v2/sitzung/{code}/start` | Lobby schliessen - nur wer eroeffnet hat, nur zu zweit |
| `POST` | `/v2/sitzung/{code}/beitrag` | Karten zur laufenden Runde beisteuern |
| `POST` | `/v2/sitzung/{code}/stimmen` | Stimmen senden; `mag: null` nimmt eine zurueck |
| `POST` | `/v2/sitzung/{code}/weiter` | Nach der Frage mit neuen Rezepten weitermachen |
| `POST` | `/v2/sitzung/{code}/beenden` | Aufhoeren und behalten, was gefunden wurde |
| `POST` | `/v2/sitzung/{code}/schliessen` | Sofort loeschen - nur wer eroeffnet hat |
| `POST` | `/v2/sitzung/{code}/inhalt` | Zutaten und Zubereitung eines eigenen, selbst erfassten Treffers hinterlegen |
| `GET`  | `/v2/sitzung/{code}/inhalt?teilnehmer=…&rezept=…` | Den hinterlegten Inhalt eines Treffers holen; `inhalt: null`, solange noch nichts da ist |
| `GET`  | `/v2/sitzung/{code}?teilnehmer=…&stand=…&runde=…` | Stand; nur fuer Beteiligte |

Jede Antwort ist der aktuelle Stand aus Sicht der anfragenden Person. Der Stapel
haengt nur dran, wenn das Geraet ihn noch nicht hat (`runde` bzw. `kenntRunde`
weicht ab); hat sich seit `stand` nichts getan, kommt nur `unveraendert`.

### Fassung 1 (fuer Apps, die noch nicht aktualisiert sind)

| Methode | Pfad | Zweck |
|---|---|---|
| `POST` | `/sitzung` | Runde eroeffnen, liefert den Code |
| `POST` | `/sitzung/{code}/beitreten` | Beitreten, liefert die Rezepte |
| `POST` | `/sitzung/{code}/stimmen` | Stimmen senden, wiederholbar |
| `GET`  | `/sitzung/{code}` | Stand und - wenn alle fertig sind - die Treffer |
| `POST` | `/sitzung/{code}/schliessen` | Sofort beenden, nur der Gastgeber |
| `GET`  | `/gesundheit` | Lebt der Dienst? Welche Fassungen spricht er? |

Trifft eine App auf eine Runde der anderen Fassung, antwortet der Dienst mit
`426` - "bitte aktualisieren" statt einer Runde, die nur halb funktioniert.

## Wie viele Karten eine Person mitbringt

Beginnt die Runde mit den gespeicherten Rezepten, bringt jedes Telefon seine **ganze
Sammlung** mit - soweit sie zu den Angaben beider passt. Frueher waren es hoechstens
60 je Telefon, und der Dienst schnitt bei 80 still ab: Wer mehr gespeichert hatte, sah
nur einen Ausschnitt und wurde danach schon nach neuen Rezepten gefragt.

Jetzt nimmt der Dienst bis zu 500 Karten je Person und Runde an (`MAX_BEITRAG`). Eine
grosse Sammlung geht in mehreren Zuegen in die Datenbank (`KARTEN_JE_ZUG`); erst der
letzte vermerkt den Beitrag und laesst die Runde beginnen. Bricht es vorher ab, schickt
das Telefon alles noch einmal - was schon liegt, kommt kein zweites Mal hinein.

Neue Rezepte kommen weiter in kleinen Stapeln (in der App: zwoelf Karten je Telefon,
bei hohen Zielen mehr). Stimmen liest der Dienst hoechstens 200 je Anfrage; die App
schickt sie nach einem Funkloch deshalb in Portionen.

## Warum eine Runde nicht ewig auf Karten wartet

Schickte ein Telefon seine Karten nie - Funkloch, App geschlossen, Akku leer -,
blieb die Runde im Zustand `sammeln` stehen, bis jemand sie von Hand beendete.
Jetzt laeuft mit dem ersten Beitrag eine Frist von einer Minute. Ist sie um, baut
der Dienst den Stapel aus dem, was da ist; kam gar nichts Passendes, geht es wie
sonst mit neuen Rezepten weiter.

Der Dienst hat dafuer keinen Wecker. Er prueft die Frist, wenn ein Telefon nach
dem Stand fragt - und das tun beide ohnehin alle paar Sekunden, solange sie warten.
Wie bei allen Uebergaengen steht die Bedingung im `WHERE` einer einzigen Anweisung:
Fragen beide im selben Augenblick, baut nur eine Anfrage den Stapel.

## Warum der Dienst entscheidet, wann Schluss ist

Die Runde soll aufhoeren, sobald genug Treffer da sind. Das kann kein einzelnes
Telefon wissen - es kennt nur die eigenen Stimmen. Also zaehlt der Dienst.

Jede dieser Entscheidungen (Stapel steht, Ziel erreicht, Stapel durch) ist eine
einzige SQL-Anweisung mit ihrer Bedingung im `WHERE` und laeuft im selben Stapel
wie die Aenderung, die sie ausloest. D1 fuehrt einen Stapel am Stueck aus; zwei
Telefone, die im selben Augenblick senden, koennen den Zustand so nicht in
verschiedene Richtungen schieben. Die Anweisungen stehen in `src/queries.ts`.

## Warum der Dienst mitzaehlt, statt nachzuzaehlen

Um zu wissen, wie weit eine Runde ist, las der Dienst nach jeder Stimme alle Karten und
alle Stimmen. Verrechnet werden gelesene Zeilen, und der Gratistarif erlaubt fuenf
Millionen am Tag. Gemessen in der lokalen Laufzeit:

| Runde | vorher | jetzt |
|---|---|---|
| 60 Karten, 3 Treffer | 13'149 | 2'324 |
| 200 Karten, 3 Treffer | 40'142 | 4'456 |
| 1000 Karten, ganz durchgewischt | 22'289'575 | 100'433 |

Jetzt fuehren drei Zaehler mit: Karten der Runde, Entscheidungen je Person, Treffer. Sie
gelten fuer genau einen Stand (`zaehler_stand` = `stand_nr`). Passt er nicht, hat jemand
geschrieben, der sie nicht kennt, und es wird einmal von Grund auf nachgezaehlt. Die
Tests vergleichen die Zaehler nach jeder einzelnen Anfrage mit der Datenbank.

## Grenzen

- Ein Rumpf ueber zwei Megabyte wird mit `413` abgewiesen.
- Je Anschluss und Minute lassen sich zwanzig Runden eroeffnen und je sechzigmal
  beitreten und Karten beisteuern, danach kommt `429`. Wischen und Nachfragen werden nie
  gebremst. Zwei Telefone hinter einem Anschluss kommen auch dann nicht an die Grenze,
  wenn beide einen gescheiterten Beitrag alle zweieinhalb Sekunden wiederholen.

Das ist eine Bremse, keine Mauer: Gezaehlt wird je Cloudflare-Standort und Minute. Wer
geduldig ist, kann das Tageskontingent trotzdem aufbrauchen - nur nicht mehr in Sekunden.

## Was eine Aenderung nicht brechen darf

Mit dem Zusammenfuehren wird der Dienst sofort veroeffentlicht, die Apps auf den
Telefonen bleiben, wie sie sind. Darum:

- Kein Feld einer Antwort verschwindet, neue Felder einer Anfrage sind freiwillig. Ein
  Test spielt eine ganze Runde mit genau den Anfragen, die App 1.2.0 schickt.
- Die Datenbank wird zuerst migriert. Bis der neue Dienst steht, laeuft der bisherige
  auf dem neuen Schema - eine Migration darf ihm nichts wegnehmen, was er braucht.

## Entwickeln

Gebraucht wird Node ab Version 22.19 (das verlangt Wrangler 4).

```bash
cd pairing
npm install
npm run migrate:lokal   # Schema in die lokale Datenbank
npm run dev             # Dienst lokal starten
npm test                # beide Pruefungen
```

`tests/treffer_test.py` laeuft gegen SQLite mit dem echten Schema und liest die
Treffer-Abfrage woertlich aus `src/queries.ts`. Damit kann die geprueefte Abfrage
nicht von der ausgefuehrten abweichen.

`tests/ablauf_test.mjs` startet den Dienst lokal in derselben Laufzeit wie bei
Cloudflare (workerd ueber Miniflare, echte D1-Datenbank, echte Migrationen) und
spielt mit zwei gedachten Telefonen ganze Runden durch: Lobby, vereinigte
Angaben, gleicher Stapel fuer beide, Zuruecknehmen, Ende beim Ziel, die Frage
nach dem Weitermachen, die Frist fuer fehlende Beitraege, die Uebergabe eines
selbst erfassten Treffers samt allem, was dabei abgewiesen werden muss, das Loeschen nach
Ablauf, die Grenzen, die gelesenen Zeilen je Stimme - und dass die alte Fassung und
installierte Apps weiterlaufen.
