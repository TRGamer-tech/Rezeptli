-- Zaehler statt Nachzaehlen.
--
-- Jede Stimme und fast jedes Nachfragen las bisher alle Karten und alle Stimmen der Runde, um
-- zu wissen, wie weit sie ist. Bei tausend Karten waren das zwanzigtausend Zeilen je Wisch - eine
-- einzige grosse Runde las mehr, als der Gratistarif der Datenbank fuer den ganzen Tag hergibt.
--
-- Nur neue Spalten mit Vorgaben: Der bisherige Dienst schreibt und liest daran vorbei und laeuft
-- auf dieser Datenbank unveraendert weiter, bis der neue veroeffentlicht ist.

-- Wie viele Karten die laufende Runde hat.
ALTER TABLE sitzungen ADD COLUMN karten INTEGER NOT NULL DEFAULT 0;

-- Wie viele gemeinsame Treffer es in der Sitzung gibt, ueber alle Runden.
ALTER TABLE sitzungen ADD COLUMN treffer INTEGER NOT NULL DEFAULT 0;

-- Fuer welchen Stand (`stand_nr`) die Zaehler gelten. NULL oder ein anderer Stand heisst: Es hat
-- jemand geschrieben, der sie nicht kennt - der bisherige Dienst. Dann zaehlt der neue einmal
-- nach, statt mit falschen Zahlen ueber das Ende der Runde zu entscheiden.
ALTER TABLE sitzungen ADD COLUMN zaehler_stand INTEGER;

-- Wie viele Karten der laufenden Runde jemand schon entschieden hat.
ALTER TABLE teilnehmer ADD COLUMN entschieden INTEGER NOT NULL DEFAULT 0;

-- Der Primaerschluessel beginnt schon mit `code` und dient denselben Abfragen. Der zweite Index
-- kostete bloss eine Schreibzeile je Stimme - die jetzt der Zaehler braucht.
DROP INDEX IF EXISTS idx_stimmen_sitzung;
