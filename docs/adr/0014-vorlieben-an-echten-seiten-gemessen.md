# ADR 0014: Vorlieben gelten überall – gemessen an echten Rezeptseiten

**Status:** Angenommen · **Datum:** 2026-11-20

## Kontext

Gemeldet wurde: Rezepte mit Pilzen, obwohl "keine Pilze" gewählt war – allein und in der
gemeinsamen Runde. Verlangt war, es für jede Abneigung zu prüfen und zu beheben.

Die Einstufung (`RecipeClassifier`) arbeitet mit Stichworten. Ob sie etwas übersieht,
entscheidet sich nicht an ausgedachten Beispielen, sondern daran, wie die Quellen ihre
Zutaten wirklich schreiben. Die Entwicklungsumgebung erreicht die Rezeptseiten nicht; also
läuft die Messung in der CI (Aufgabe `fehler-pruefen`): `FilterAuditTest` zieht Karten aus
dem Verzeichnis, liest ihre Seiten mit den Bausteinen der App – samt robots.txt und
Wartezeiten – und schreibt auf, an welchen Wörtern jede Einstufung hängt, was verdächtig
aussieht und nicht erkannt wurde, und welche Zutatenwörter gar nichts auslösen.

Der erste Lauf (281 Seiten aus den acht deutschsprachigen Quellen, 245 davon lesbar) zeigte:
An der Erkennung von Pilzen in Zutatenlisten lag es kaum – dort fehlte ein einziger Begriff
("Parasole"). Die Meldung hatte andere, gröbere Ursachen. Bei fast jeder anderen Abneigung
gab es Lücken und Fehlalarme. Und eine der acht Quellen lieferte kein einziges Rezept.

## Entscheidung

### 1. Die Vorlieben gelten an jeder Stelle, die Rezepte vorschlägt

Drei Stellen kannten sie nicht oder nicht mehr:

- **Wischen durch die eigene Sammlung.** Dort wurde gar nicht gefiltert. Wer Rezepte einer
  anderen Person übernommen hatte (Import, gemeinsame Treffer), bekam deren Gerichte
  vorgelegt. Jetzt gilt `DietaryFilter` auch hier; vor dem Start steht, wie viele Rezepte
  deshalb draussen bleiben – sonst wäre der kleinere Stapel ein Rätsel.
- **Eine laufende Wischrunde.** Die Regeln wurden beim Start gelesen. Der Stapel bleibt aber
  liegen, wenn man zum Tab "Vorlieben" wechselt (die Navigation bewahrt jeden Tab). Wer
  mitten in der Runde etwas ausschloss, sah es danach weiter. Jetzt beobachtet der Stapel
  die Vorlieben: Bei einer Änderung, die das Essen betrifft, werden die offenen Karten nach
  den neuen Regeln neu gezogen und geprüft. Was schon gefallen hat, bleibt.
- **Der Bildschirm "Zu zweit".** Er holte die Vorlieben einmal beim Öffnen. Aus demselben
  Grund – der Bildschirm bleibt liegen – eröffnete oder betrat man die nächste Runde mit
  dem alten Stand, und das Gegenüber erfuhr von der neuen Abneigung nichts. Jetzt liest er
  mit. Die Vereinigung der Angaben beider im Dienst war in Ordnung; am echten Dienst
  nachgeprüft.

Der **Wochenplan** bleibt bei einer Änderung stehen – das war und bleibt Absicht, sonst
zieht das Antippen einer Abneigung einem die Woche unter den Füssen weg. Neu sagt die
Plan-Seite bei jeder Mahlzeit, die nicht mehr passt, dass sie nicht mehr passt; tauschen
lässt sie sich dort mit einem Tipp.

### 2. Stichworte sagen, wie sie passen müssen

Bisher traf ein Stichwort irgendwo im Wort. Deutsche Zutaten sind Zusammensetzungen, und
nicht jede meint, was in ihr steckt: An den echten Seiten wurde aus Flammkuchen ein
Lammgericht, aus Zitronenrinde Rind, aus "al dente" eine Ente, aus "garnieren" eine Niere,
aus Austernpilzen Meeresfrüchte und aus gehackten Tomaten Hackfleisch.

`WordSet` kennt deshalb vier Arten zu passen – ganzes Wort (`=ente`), Wortanfang
(`lamm*`), Wortende (`*leber`), irgendwo (`champignon`) – und Ausnahmen. Zwei
aufeinanderfolgende Wörter gelten auch als eines ("Ziegen-Frischkäse", "Crème fraîche");
eine Ausnahme, die auf ein Wortpaar passt, nimmt beide Wörter aus.

Die Listen wurden um das ergänzt, was die Seiten wirklich schreiben (Schwammerl, Funghi,
Thon, Dorade, Matjes, Truten, Hendl, Faschiertes, Cipollata, Schlagobers, Topfen …) und
gegen ein Wörterbuch deutscher Nomen auf zufällige Treffer geprüft. Die Fälle aus den
echten Seiten stehen in `RealWorldClassificationTest`.

Neu gelesen werden die Notizen zu Zutaten ("mit Speck umwickelt").

### 3. Die Zubereitung liest mit – aber nur für Bestimmtes

Die Zutatenliste einer Seite ist nicht immer vollständig. Am deutlichsten bei einer Seite
von ichkoche.at: "Gebackene Champignons" nennt als Zutaten "Pfeffer, Ehl, 2 Eier,
Emmelbroesel" – so steht es dort –, während die Zubereitung Champignons, Zwiebel und
Sardellen verarbeitet. Gezählt über 281 Seiten: Bei rund jeder fünfzigsten stand etwas
Ausgeschlossenes nur in der Zubereitung (Schmalz zum Ausbacken, Innereien für die Füllung).

Einfach alles mitzulesen wäre aber falsch. Mit denselben Listen auf die Zubereitung
angewandt, wäre ein Mehrfaches an Seiten zu Unrecht herausgefallen: "scharf anbraten" (11
Seiten), Serviervorschläge wie "dazu passt Baguette" (9), "in speckwürfelgrosse Stücke",
"wie ein Schnitzel panieren". Darum liest die Zubereitung nur mit Bedacht mit:

- **Nur Fleisch, Fisch, Meeresfrüchte und die Lebensmittel unter "Mag ich nicht"** (Pilze,
  Zwiebeln, Knoblauch, Koriander, Oliven, Aubergine, Kohl). Nicht Gluten, Milch, Eier oder
  Nüsse – dort stand fast immer ein Serviervorschlag – und nicht "scharf".
- **Nur bestimmte Wörter.** Gerichte ("Schnitzel", "Gulasch"), Geräte ("Knoblauchpresse",
  "Fischheber"), Vergleiche ("walnussgross", "lachsfarben") und Redensarten ("zergeht auf
  der Zunge") zählen nicht.
- **Nicht bei Rezepten, die sich als fleischlos ausweisen** oder auf Fleischersatz bauen:
  Dort meint "die Würstchen anbraten" den Ersatz. Die Pflanzen zählen auch dort.

Eigene Stichworte werden weiterhin nur an Titel und Zutaten geprüft: In einem langen Text
träfe ein kurzes Stichwort fast alles.

### 4. Eigene Stichworte werden grosszügig verglichen

Ein eigenes Stichwort traf nur Buchstabe für Buchstabe: "Pilze" traf keine Champignons,
"Nüsse" keine Haselnuss, "Rüebli" kein Rezept mit Karotten. Jetzt gilt (`CustomDislike`):

- Einzahl und Mehrzahl sind dasselbe.
- Schweizer und hochdeutsche Namen sind dasselbe.
- Wer eine ganze Gruppe eintippt, für die es einen Knopf gibt ("Pilze", "Fisch",
  "Geflügel"), meint die Gruppe.

### 5. Wo es keine eindeutige Antwort gibt, ist sie festgelegt

- **Bärlauch zählt zu Knoblauch.** Er schmeckt danach und heisst nicht umsonst wilder
  Knoblauch.
- **Hackfleisch ohne Tierangabe zählt als Rind und Schwein.** Wer eines davon nicht isst,
  soll kein "Gehacktes gemischt" bekommen.
- **Blumenkohl, Brokkoli und Kohlrabi zählen nicht zu "Kohl".** Gemeint sind mit der
  Abneigung die Kohlköpfe und ihr Geschmack: Weisskabis, Rotkohl, Wirz, Rosenkohl,
  Sauerkraut. Wer Blumenkohl nicht mag, trägt ihn als eigenes Stichwort ein.
- **Trüffel sind Pilze** – ausser es ist erkennbar Konfekt (Schokolade, Praliné).
- **"Scharf" hängt an Zutaten und am Titel, nicht an Notizen.** "Nach Belieben mit Chili"
  macht ein Gericht nicht scharf.

### 6. Eine Quelle, die sich nicht lesen liess

ichkoche.at stellt ein Achtel der deutschsprachigen Karten – und für 36 von 36 Seiten fand
der Leser kein Rezept. Mit aktivem Filter fiel damit jede dieser Karten nach dem Laden
still heraus. Die Seiten haben kein JSON-LD, nur Microdata, und zwar in zwei Schreibweisen,
die der Leser nicht kannte: mehrere Namen in einem `itemprop` und Werte im `content` eines
unsichtbaren `meta`-Elements. Beides wird jetzt gelesen; der nächste Lauf las 36 von 36.

### 7. Die Messung bleibt

`fehler-pruefen` ist eine Aufgabe der CI, kein Teil der täglichen Prüfung: Sie braucht das
Netz und die Seiten anderer Leute. Sie gehört gelaufen, wenn an den Stichworten gedreht
wird oder eine Quelle dazukommt. Ihr Bericht nennt auch die Seiten, aus denen sich kein
Rezept lesen liess, und was sie stattdessen enthalten.

## Folgen

- Stichworte bleiben Stichworte. Die App liest Zutatenlisten und Zubereitung, sie versteht
  keine Rezepte: Ein Gericht, das seine Pilze hinter einem Fertigprodukt versteckt
  ("Jägersauce"), kommt durch. Unverträglichkeiten werden nur an Titel und Zutaten
  geprüft; der Hinweis in der App, sich bei Allergien auf die Zutatenliste zu verlassen,
  gilt weiter.
- Die Zubereitung mitzulesen kostet Karten: Ein Rezept, das Speck nur als Möglichkeit
  nennt ("oder Würstchen"), fällt für alle heraus, die kein Schwein essen. Das ist gewollt –
  eine Karte zu wenig ist billiger als eine falsche.
- Mit aktivem Filter kommen nur deutschsprachige Quellen in den Stapel – nur dort lassen
  sich die Zutaten prüfen. Das war schon so und bleibt.
- Strenger heisst auch: Es fällt mehr heraus. "Hackfleisch" ohne Tierangabe fehlt jetzt
  allen, die Rind *oder* Schwein ausgeschlossen haben.
- Der Plan zeigt nach einer Änderung der Vorlieben Hinweise, ersetzt aber nichts von
  selbst.

## Nachtrag: Wort für Wort nachgeprüft

Die Listen wurden später noch einmal geprüft, diesmal nicht an Seiten, sondern an einer
Tabelle mit einer Zutatenzeile je Wort ("500 g Spätzli", "4 Eiklar", "1 Henderl") und dem
neutralen Titel "Gericht". 298 von 398 Zeilen waren falsch eingestuft, die meisten in die
gefährliche Richtung: Spätzli galten als glutenfrei, Pesto als frei von Milch und Nüssen.
Die Tabelle ist jetzt ein Test (`IngredientWordsTest`). Jede Änderung an einer Liste wurde
ausserdem an den 143'627 deutschen Titeln des Verzeichnisses gegengelesen; dort fallen die
Fehlalarme auf, an die niemand denkt ("Crêpestorte" enthält "pesto").

Dabei kamen Regeln dazu:

- **Der Titel nennt ein Gericht, die Zutatenliste eine Ware.** Pesto, Mayonnaise, Glace oder
  Biscuits verraten nur auf der Zutatenliste etwas. Ein selbst gemachtes Bärlauchpesto nennt
  seine Zutaten selber und kommt oft ohne Nüsse und Käse aus.
- **Vegetarisch heisst nicht ohne Milch und Ei.** "Vegetarischer Hartkäse" ist Käse. Für Milch
  und Ei zählt nur, was als vegan, pflanzlich oder Ersatz ausgeschrieben ist.
- **Was ein Name ausschliesst, steckt nicht darin.** Nach "ohne" und "statt" zählt das nächste
  Wort nicht: Ein "Tiramisu ohne Ei" soll niemandem wegen der Eier fehlen.
- **Bei Gerichten nach Fleischart entscheidet das Wort davor.** "Zucchini-Piccata" und
  "Linsenfrikadellen" sind vegetarisch, das "Thonsteak" ist Fisch; ohne nähere Angabe ist es
  Fleisch.
- **Worcestersauce zählt als Fisch**, denn sie wird aus Sardellen gemacht. Vegane und
  vegetarische bleibt erlaubt.
- **Laktosefreie Milch** wird vertragen, vegan ist sie nicht. Sagt ein Titel "glutenfrei" oder
  "low carb", entscheiden die Zutaten.

- **Jeder Teil einer Zutatenzeile zählt für sich.** "Butter oder vegane Margarine" galt als
  vegan, weil der Vermerk die ganze Zeile ausnahm; ebenso "2 Eier (oder Eiersatz)", "Milch,
  wahlweise laktosefrei" und "Poulet oder Tofu". Jetzt wird die Zeile zerlegt – an "oder",
  "bzw.", "für", "mit", am Schrägstrich, an der Klammer –, und es gilt alles zusammen: Steckt in
  einem Teil Milch, steckt Milch im Rezept. Damit fallen auch Rezepte weg, die sich anpassen
  liessen. Das ist gewollt. Den Titel zerlegt die App nicht.

Ein dritter Durchgang las die häufigsten Wörter der Titel, die als Zutat gar nichts auslösten.
Vier von fünf Titeln kommen aus Österreich, und deren Namen fehlten: Fleckerl, Backerbsen,
Biskotten und Palatschinken galten als glutenfrei, "gesalzene Erdnüssli" als frei von Nüssen.
Ware wie diese zählt nur auf der Zutatenliste, Tiere und Käse auch im Titel.

Danach noch einmal echte Seiten, und zwar jedes Wort, das nichts auslöst – auch die seltenen,
denn dort stecken die Lücken. Auf den ersten 278 Seiten fehlte unter den 450 häufigsten Wörtern
eines ("Goldbuttfilets"), auf 280 weiteren ein gutes Dutzend ("Salsicce", "Kalmarringe",
"Frischteigwaren"), auf den nächsten 240 nur noch Kleinigkeiten. Jeder Lauf zieht seither andere
Seiten. Zwei Regeln kamen dazu:

- **Wofür eine Zutat gedacht ist, steckt nicht darin.** "Öl für die Pancakes" ist nur Öl. Das
  Gericht hinter "für" zählt nicht mit, alles andere dort schon, und nach einem Doppelpunkt
  beginnt etwas Neues. Eine Backmischung "für Pancakes" bleibt, was sie ist.
- **Die häufigsten Wörter zählen auch auf Französisch und Italienisch.** Ein Rezept von dort
  bleibt in seiner Sprache, solange das Sprachmodell fehlt, und galt in der eigenen Sammlung
  dann als frei von allem. "Noix", "œufs" und "burro" sind jetzt dabei, nur als ganze Wörter
  und mit ihren Ausnahmen ("noix de muscade"). Karten aus fremdsprachigen Quellen zeigt die App
  mit aktivem Filter weiterhin nicht.

Ausnahmen nennen den ganzen Namen ("Kokosmilch", nicht "Kokos"), weil sie auch auf Wortpaare
passen: Das blosse "Kartoffel" nahm in "Kartoffel-Gnocchi" das Gluten mit heraus, "Genuss"
steckte in "salzige Nussmischung". Länger als zwei Wörter kann ein Eintrag nicht sein -
"Frutti di Mare" konnte nie treffen. `WordListsTest` liest die Listen und meldet solche
Einträge.

Auch die **eigenen Stichworte** vergleichen genauer: je kürzer, desto strenger. Fünf
Buchstaben gelten überall im Wort, vier am Anfang oder Ende, zwei nur für sich. Vorher
versteckte "Lauch" jedes Rezept mit Knoblauch und "Eier" alles mit Reis, Weizen und Fleisch.
Was gleich heisst und etwas anderes ist, steht in einer Liste (`CustomDislike`). Nennt ein
Stichwort eine Gruppe mit eigenem Knopf ("Oliven", "Eier"), entscheidet dieselbe Einstufung
wie beim Knopf. Österreichische Namen gelten wie die Schweizer: "Kartoffeln" trifft Erdäpfel.
