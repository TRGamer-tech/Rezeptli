# ADR 0016: Woraus die Woche entsteht

**Status:** Angenommen · **Datum:** 2026-12-22

## Kontext

Rückmeldung aus dem Alltag: Der Wochenplan schlägt zu Beliebiges vor und nimmt einem damit
wenig Entscheidung ab. Gewünscht war, den Zufall lenken zu können – bereits Gespeichertes,
häufig Gekochtes oder ganz Neues. Und wischen wollte man auch durch die eigenen Rezepte.

Beides gab es nur halb. Der Plan mischte Eigenes und Neues ohne Unterschied. Durch die
eigene Sammlung wischen ging, aber nur über einen Knopf im Tab *Rezepte*; der Tab *Wischen*
kannte nur Neues. Und wie oft ein Gericht gekocht wurde, wusste die App gar nicht – nur,
wann zuletzt.

## Entscheidung

### Eine Auswahl, nicht mehrere Schalter

`RecipeChoice` hat vier Werte: *Gemischt*, *Häufig gekocht*, *Meine Rezepte*, *Nur Neues*.
Gewählt wird genau einer. Einzeln schaltbare Herkünfte wären mächtiger, aber die Auswahl soll
das Entscheiden abkürzen und nicht selbst zur Entscheidung werden.

Sie steht im Profil und damit an drei Orten, die dasselbe ändern: in der Rückfrage vor dem
Neubauen, in den Vorlieben – und sie gilt auch beim Tauschen einer Mahlzeit. Die Rückfrage kommt
überall, wo sich die Woche neu bauen lässt: auf der Plan-Seite und in den Vorlieben, wo anfangs
ein Tipp genügte, um den bestehenden Plan zu ersetzen. Wer noch nichts gespeichert hat, wird nicht
gefragt.

### Die Auswahl geht vor, aufgefüllt wird mit Ansage

Der Generator arbeitet die Auswahl in Stufen ab (`tierOf`): häufig Gekochtes, dann übriges
Gespeichertes, dann Neues. Innerhalb einer Stufe gilt die Abwechslung aus
[ADR 0012](0012-abwechslung-im-plan.md): Was in den letzten zwei Wochen gekocht wurde, kommt
zuletzt. Bei *Häufig gekocht* entscheidet sonst allein, wie oft; Stimmung, Küche und Zufall
wählen nur noch zwischen gleich oft Gekochtem.

Der Plan merkt sich drei Wochen lang, was er schon vorgeschlagen hat, und bringt es erst
wieder, wenn Neues fehlt. Für die eigene Sammlung sind es fünf Tage. Drei Wochen hätten ein
Lieblingsgericht, das nur geplant und nie gekocht wurde, hinter alles selten Gekochte gestellt.

Eine eigene Sammlung ist endlich. Vier gekochte Gerichte reichen nicht für zehn Mahlzeiten,
und eine halb leere Woche hilft niemandem. Darum wird aufgefüllt – aber nicht still: Die
Rückfrage sagt vorher, für wie viele Mahlzeiten die Auswahl reicht und womit der Rest gefüllt
wird, und jede Karte im Plan sagt, ob das Gericht neu, gespeichert oder schon gekocht ist.
*Nur Neues* füllt nie mit Bekanntem auf; dort ist der Vorrat gross genug.

Reicht die eigene Sammlung, wird nichts aus dem Netz geladen. Der Plan steht dann sofort,
auch offline.

### Gezählt wird, was als gekocht vermerkt ist

Rezepte bekommen einen Zähler (`cookCount`, Datenbank-Version 8). Was schon einen Vermerk
hat, beginnt bei eins; mehr lässt sich nachträglich nicht wissen. Zwei Vermerke innerhalb von
vier Stunden sind dieselbe Mahlzeit (Kochmodus und Liste) und zählen einmal. Der Zähler geht
mit in die Exportdatei.

"Häufig gekocht" heisst deshalb: schon gekocht, das Häufigste zuerst. Eine Schwelle ("ab
dreimal") hätte die Auswahl in den ersten Wochen leer gelassen.

### Eigene Karten im selben Stapel

Der Tab *Wischen* stellt dieselbe Frage, vorgewählt bleibt Neues. Eigene Karten liegen im
selben Stapel wie die aus dem Verzeichnis, brauchen aber weder Netz noch Prüfung noch Foto.
Was gefallen hat, kommt mit einem Tipp in den Wochenplan – ohne das hätte eine Runde durch
die eigenen Rezepte kein Ergebnis.

Nach dem Behalten beginnt die nächste Runde nicht mehr von selbst: Behalten und Einplanen
schliessen sich nicht aus, und mit dem Neustart wäre das eine nach dem anderen nicht gegangen.

### "Losgehts" bleibt in Sicht

Mit der dritten Frage rutschte der Startknopf im Tab *Wischen* unter den Bildschirmrand. Er
steht deshalb fest unten, die Fragen rollen darüber. Alle drei sind vorbelegt: Wer nichts
ändern will, tippt einmal.

## Folgen

- *Gemischt* verhält sich wie bisher und bleibt die Vorgabe.
- Beim Umbau der Rangliste fiel ein Absturz auf: Der Zufall gehörte zum Vergleich und fiel bei
  jedem Vergleich neu. Java bricht ein so widersprüchliches Sortieren ab einigen Dutzend
  Einträgen manchmal ab – mit vollem Vorrat bei rund jedem dreizehnten Neubau. Jetzt bekommt
  jedes Gericht seine Punkte einmal, bevor sortiert wird.
- Die Runde durch die eigenen Rezepte im Tab *Rezepte* gibt es weiterhin: Dort lässt sich
  nach Schlagworten und Zeit eingrenzen.
- Der Zähler wird mit der Zeit besser. Direkt nach dem Update kennt er höchstens "einmal".

## Nachtrag: worauf man beim Planen wartet

Das Verzeichnis kennt nur Titel und Bild, also holt der Plan die Rezeptseiten selbst. Bisher
waren das bei jedem Neubau vierzig, und er wartete auf die langsamste – auch wenn noch genug
Ungezeigtes vom letzten Mal dalag. Nach einem Neustart der App war alles Geladene vergessen:
Schon der erste Tausch holte vierzig Seiten für eine einzige Mahlzeit.

- **Zuerst der Vorrat.** Geladen wird nur, was auf zweieinhalb unverbrauchte Gerichte je Mahlzeit
  fehlt. Unverbraucht heisst: passend, nicht eben erst gezeigt, verworfen oder gekocht. Der Vorrat
  liegt als Datei im Cache (`PlanStockFile`), höchstens 160 Rezepte und sieben Tage lang. Android
  darf ihn löschen; dann dauert es einmal länger.
- **Aufhören, sobald es reicht.** Seiten zählen, wie sie eintreffen. Nach zwanzig Sekunden genügt
  eine volle Woche, nach dreissig, was da ist: Wer sehr streng auswählt, bekommt sie auch nach
  der letzten Seite nicht voll. Eine Seite, die zwölf Sekunden lang nicht kommt, wird aufgegeben.
- **Nichts war umsonst.** Wer vorher weggeht, findet das Geladene beim nächsten Mal im Vorrat.
- **Niemand hält die anderen auf.** Zwölf Abrufe zugleich, höchstens zwei je Quelle – wie beim
  Prüfen neuer Karten. Wer nicht antwortet, blockiert nur seine eigenen Seiten.

| Zehn Mahlzeiten | vorher | nachher |
|---|---|---|
| erster Plan | 12,8 s, 40 Seiten | 5,0 s, 44 Seiten |
| neu gebaut | 11,9 s, 40 Seiten | 2,4 s, 25 Seiten |
| ein Tausch nach einem Neustart | 12,8 s, 40 Seiten | sofort, keine Seite |
| erster Plan, eine Quelle antwortet nie | 25,6 s, 40 Seiten | 6,0 s |

Gemessen ist das mit gedachter Zeit, nicht am Telefon: acht Quellen zu je sechzig Seiten, 0,3 bis
3 Sekunden je Seite, jede achte fällt aus. Vorher ein Lauf, nachher der Median aus sechzig. Das
Laden des Verzeichnisses ist nicht dabei. Was davon bleiben muss, hält `PlanLoadingTest` fest.

Weil das Laden aufhört, sobald es reicht, kommen Quellen, die langsam antworten, etwas seltener
in den Plan. Das ist der Preis dafür, nicht auf sie zu warten.
