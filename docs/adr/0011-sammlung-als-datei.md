# ADR 0011: Die Sammlung als Datei – Export und Import

**Status:** Angenommen · **Datum:** 2026-11-20

## Kontext

Die Rezepte lagen nur in der Datenbank der App. Wer das Telefon wechselte oder die App neu
installieren musste, fing bei null an. Gewünscht war, die Rezepte exportieren und
importieren zu können.

## Entscheidung

### Eine Datei, die man auch ohne die App lesen kann

Der Export ist ein gewöhnliches ZIP:

```
rezepte.json      alle Rezepte der Sammlung, lesbares JSON mit deutschen Feldnamen
fotos/1.jpg …     die eigenen Fotos
```

Kein eigenes Binärformat, keine Datenbankkopie: Die Rezepte gehören der Person, die sie
gesammelt hat. Sie soll sie auch in zehn Jahren mit einem Texteditor öffnen können. Das
Format trägt eine Versionsnummer; eine Datei aus einer neueren App wird abgelehnt statt halb
verstanden.

Mit gehen die Rezepte aus "Meine Rezepte" samt Zutaten, Schritten, Timern, Schlagworten,
Quelle und dem Vermerk "zuletzt gekocht" (und wie oft). **Nicht** mit gehen Wochenplan, Einkaufsliste und
Vorlieben – das ist der Stand einer Woche auf einem Telefon, keine Sammlung. Fotos, die im
Netz liegen (bei Rezepten aus dem Web), bleiben eine Adresse: Sie mitzunehmen hiesse,
fremde Bilder zu kopieren.

### Der Dateidialog von Android, keine Speicher-Berechtigung

Wohin die Datei kommt und welche gelesen wird, wählt die Person im Dateidialog des
Telefons. Android gibt der App genau diese eine Datei frei. Die App braucht dafür keine
Berechtigung und sieht sonst nichts vom Speicher.

### Einlesen fügt hinzu, es ersetzt nichts

Ein Rezept gibt es schon, wenn es dieselbe Quelladresse hat – oder, bei selbst erfassten,
denselben Titel und dieselben Zutaten. Solche werden übergangen. Damit lässt sich dieselbe
Datei gefahrlos zweimal einlesen, und ein Rezept, das seit dem Export bearbeitet wurde, wird
nicht überschrieben. Die App sagt danach, wie viele dazugekommen sind und wie viele es
schon gab.

### Die Datei kann von irgendwoher kommen

Eine Exportdatei ist fremde Eingabe, auch wenn sie meist die eigene ist:

- **Namen aus dem Archiv werden nie zu Pfaden.** Jedes Foto bekommt beim Ablegen einen Namen,
  den die App vergibt. Ein Eintrag `fotos/../../databases/…` ist damit wirkungslos.
- **Als Foto zählt nur, was wie ein Bild anfängt** (JPEG, PNG, GIF, WebP, HEIF).
- **Alles hat eine Obergrenze** – der Text, jedes Foto, die Fotos zusammen, fremde Einträge,
  die Länge jedes Felds. Ein Archiv kann beim Auspacken beliebig gross werden; ein
  übergrosser Eintrag bricht das Einlesen ab, statt den Speicher zu füllen.
- **Adressen müssen ins Web zeigen.** Eine Quelle `javascript:…` oder ein Foto
  `file:///…` wird verworfen.
- Scheitert das Einlesen, bleibt nichts zurück: Schon abgelegte Fotos werden wieder
  weggeräumt. Scheitert das Schreiben, bleibt keine halbe Datei liegen – sie sähe aus wie
  eine Sicherung und wäre keine.

## Folgen

- Die Datei ist nicht verschlüsselt. Wer sie hat, kann die Rezepte lesen. Das steht so in
  der Datenschutzerklärung.
- Der Export ist kein Abbild des Telefons. Für "alles genau so wie vorher" bräuchte es auch
  den Wochenplan – das steht unter "Geplant".

## Nachtrag: Vorlieben und Nährwerte in der Datei

Gewünscht war, dass auch die Vorlieben mitgehen. Die Datei bekam dafür ein Feld, keine neue
Version: `vorlieben` neben `rezepte`, mit denselben deutschen Feldnamen wie die Seite in der
App (Ernährung, Unverträglichkeiten, Abneigungen, Personen, Kochtage, Läden, Budget …) und
dem gewählten Aussehen. Eine ältere App überliest das Feld und bekommt die Rezepte.

Drei Entscheidungen dazu:

- **Hinaus mit Schalter, an als Vorgabe.** Die Vorlieben enthalten Persönliches – den
  Vornamen und was jemand nicht verträgt. Wer umzieht, will sie mitnehmen; wer seine Rezepte
  jemandem gibt, vielleicht nicht. Der Schalter steht direkt über "Exportieren".
- **Herein nur nach Rückfrage.** Rezepte kommen dazu, Vorlieben würden ersetzen. Stammt die
  Datei von jemand anderem, verlöre man die eigene Unverträglichkeit, ohne es zu merken –
  und die schliesst Rezepte aus. Darum fragt die App, und wer den Dialog wegtippt, behält
  die eigenen. Gleichen die Vorlieben der Datei den eigenen, wird nicht gefragt.
- **Dieselben Grenzen wie beim Antippen.** Was die Datei behauptet, läuft durch dieselben
  Regeln wie die Bedienung: höchstens eine Ernährungsform, höchstens drei Läden und nur aus
  dem gewählten Land, höchstens drei Stimmungen, eigene Stichworte geprüft und begrenzt.
  Ob die Einrichtung schon gelaufen ist, reist nicht mit – das ist Sache des Telefons.

Eine Datei darf jetzt auch nur Vorlieben enthalten: Wer ausschliesslich mit dem Wochenplan
kocht, hat vielleicht nie ein Rezept in die Sammlung gelegt.

Ausserdem stehen bei jedem Rezept, sofern die Quelle sie nennt, `kcalProPortion` und
`eiweissProPortion`. Geschätzte Werte werden nicht geschrieben – die rechnet die App nach
dem Einlesen neu (siehe ADR 0013).

## Nachtrag: eine Sicherung, auf die man sich verlassen kann

Eine Durchsicht fand mehrere Wege, auf denen aus einer guten Sicherung eine schlechte wurde.
Seither gilt:

- **Fotos liegen verkleinert in der App** – höchstens 2048 Pixel lang, als JPEG. Vorher schrieb
  der Export auch Fotos in die Datei, die das Einlesen danach ablehnte: eines ab 25 Megabyte,
  alle zusammen ab zwei Gigabyte. Ein einziges Foto mit voller Auflösung genügte, und die ganze
  Datei war wertlos. Grosse Fotos von früher verkleinert der Export beim Schreiben; was er
  trotzdem weglassen muss, sagt die Meldung danach. Gelesen werden Fotos bis 64 Megabyte, damit
  Sicherungen aus Version 1.2 nicht verloren sind.
- **Einlesen ersetzt weiterhin nichts – mit zwei Ausnahmen.** Steht ein Rezept nur im
  Wochenplan, so wie die Webseite es nennt, tritt die eigene Fassung aus der Datei an seine
  Stelle. Auf einem neuen Telefon ist das der Normalfall, denn der erste Plan entsteht, bevor
  man zum Einlesen kommt. Und fehlt die Datei eines Fotos auf dem Telefon – Androids eigene
  Sicherung nimmt Fotos nicht mit –, kommt es aus der Exportdatei zurück.
- **Export und Einlesen laufen zu Ende**, auch wenn man den Bildschirm dabei verlässt.
- **Reicht der Platz auf dem Telefon nicht, kommt gar nichts an** statt Rezepte ohne Fotos.

Fotos, die zu keinem Rezept mehr gehören, räumt die App höchstens einmal am Tag weg – aber nur,
wenn sie älter als ein Tag sind, und nie, wenn die Datenbank leer ist oder sich nicht lesen
lässt.
