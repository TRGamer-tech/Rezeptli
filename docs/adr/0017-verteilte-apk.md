# ADR 0017: Verteilt wird ein optimierter Build

**Status:** Angenommen · **Datum:** 2027-01-01

## Kontext

Auf den Telefonen lief bis Build 223 der Debug-Build. Den führt Android absichtlich langsam
aus: Er lässt sich mit dem Debugger anhalten, und dafür verzichtet das System auf die meisten
Optimierungen. Ausserdem steckte alles in der Datei, was die Bibliotheken mitbringen – auch
die paar tausend Symbole, von denen die App ein paar Dutzend zeigt.

Gemessen mit `tools/start-messen.sh`, beide Builds im selben Lauf auf demselben Emulator
(Android 14, je 15 Kaltstarts, Median):

| | Debug-Build | `verteilung` |
|---|---:|---:|
| Kaltstart, frisch installiert | 2986 ms | 861 ms |
| Kaltstart, nachdem Android die App übersetzt hat | 1043 ms | 835 ms |
| Arbeitsspeicher | 63 MB | 38 MB |
| Grösse der APK | 81 MB | 17 MB |

Ein Emulator ist kein Telefon. Die Zahlen taugen zum Vergleich der beiden Builds, nicht als
Versprechen, wie schnell die App auf einem bestimmten Gerät startet.

## Entscheidung

### Eine eigene Variante

Die Variante `verteilung` ist gebaut wie ein Release – gekürzt, optimiert, ohne Debugger –,
trägt aber Paketname, Versionszusatz und Testschlüssel des Debug-Builds
([ADR 0009](0009-testschluessel-und-versionen.md)). Sie lässt sich deshalb einfach über die
installierte App installieren; Rezepte, Plan und Vorlieben bleiben.

Die Namen im Code werden **nicht** verschleiert. Der Code ist offen, es gäbe nichts zu
verbergen, und wer einen Absturz meldet, soll etwas Lesbares schicken können.

### Nur die Prozessoren, die Telefone haben

Von den 67 MB, die nach dem Kürzen übrig waren, gehörten 63 zur Übersetzungsbibliothek von
ML Kit: viermal dieselbe, für vier Prozessoren, ungepackt. Zwei davon gibt es nur in Emulatoren
auf dem PC. Verteilt werden die beiden ARM-Fassungen, und sie liegen gepackt in der Datei.

Getrennte Dateien je Prozessor sparten noch einmal rund 6 MB. Dafür müsste man beim
Herunterladen wissen, welchen Prozessor das eigene Telefon hat – und wer danebengreift, sieht
nur „App nicht installiert“. Es bleibt bei einer Datei für alle.

### Ein Rauchtest für genau diese Datei

Die Gerätetests in `:app` laufen im Debug-Build. Ob das Kürzen etwas entfernt hat, was doch
gebraucht wird, sehen sie nicht. Das Modul `:rauchtest` bedient deshalb die fertige APK von
aussen, auf Android 8 und 15: einrichten, alle Tabs öffnen, ein Rezept anlegen, mit Timer
kochen, die App beenden und wieder starten.

Der Emulator hat einen PC-Prozessor und braucht die weggelassenen Bibliotheken. Er bekommt
dieselbe APK mit allen vier, und `tools/gleiche-apk.py` prüft, dass sonst jede Datei Byte für
Byte gleich ist.

Veröffentlicht wird die geprüfte Datei selbst, kein zweiter Bau – und erst, wenn Unit-Tests,
Gerätetests und Rauchtest grün sind. Vorher genügte der Build.

## Geprüft und verworfen

**Ein eigenes Startprofil** (Baseline Profile) sagt Android, welchen Code es vorab übersetzen
soll. Frisch installiert startet die App im Messlauf in 861 ms, fertig übersetzt in 835 ms.
Mehr als diese 26 ms wäre damit nicht zu holen.

## Folgen

- Kommt eine Bibliothek dazu, die Klassen über ihren Namen sucht, kann das Kürzen sie treffen.
  Dann scheitert der Rauchtest, und `app/proguard-rules.pro` braucht eine Regel.
- Entwickelt wird weiter mit `./gradlew assembleDebug`. Wer etwas zur Geschwindigkeit sagen
  will, misst mit `verteilung`.
