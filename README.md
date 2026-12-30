# BJ Zähler – Blackjack-Trainer (Android)

Ein Blackjack-Tisch auf dem Handy zum Üben von Kartenzählen (Hi-Lo) und Basic Strategy. Karten tippen, sagen oder von der Kamera erkennen lassen. Die App zählt mit, zeigt Score (Running Count) und realen Score (True Count) an und sagt jedem Spieler, was er tun muss.

> Für Training und Heimspiele mit Freunden.

## Download
**APK (immer die neueste Version):** https://github.com/DMM51/BLACKJACKZ-HLER/releases/latest/download/BJ-Zaehler.apk

Den Link auf dem Handy öffnen und die Datei installieren. Beim ersten Mal fragt Android, ob Installationen aus dieser Quelle erlaubt sind. Neue Versionen lassen sich über die alte installieren, der Spielstand bleibt erhalten.

## So spielst du
1. Unter ⚙ die **Anzahl Plätze** (1–7), die **Decks**, die **Schneidkarte** und den **Grundeinsatz** (1 Einheit, z. B. 5 Fr.) wählen.
2. Die **Anleitung oben auf dem Tisch** sagt immer, was jetzt dran ist:
   1. **Einsatz:** «Wenig setzen» (Minimum) oder «Mehr setzen: 3 × 5 Fr. = 15 Fr.», je nach realem Score.
   2. **Austeilen:** für welchen Platz die nächste Karte ist. Die Auswahl springt selbst weiter wie im Casino: jeder Platz, Dealer (offene Karte), jeder Platz die zweite.
   3. **Versicherung:** nur wenn der Dealer ein Ass zeigt, nehmen oder nicht (ab realem Score +3).
   4. **Jeder Platz spielt:** Ziehen, Stehen, Verdoppeln oder Splitten, mit Hand («Hart 16 gegen 10») und dem nächsten Schritt.
   5. **Dealer:** zweite Karte aufdecken, ziehen bis 17.
   6. **Abrechnen:** gewonnen (1 zu 1), Blackjack (3 zu 2), unentschieden oder verloren, und der Einsatz für die nächste Runde.
3. Karten eingeben – drei Wege, alle zählen gleich und gehen der Reihe nach an die Plätze:
   - **Tippen:** grosse Tasten 2–9, 10 (auch Bube, Dame, König) und A.
   - **Sagen** 🎤: «sieben», «Bube», «Ass» … Die Karten zählen schon während du sprichst.
   - **Kamera** 📷 (zuschaltbar): Das Kamerabild erscheint oben, erkannte Karten bekommen einen Rahmen (grün = gezählt) und werden automatisch eingetragen.

| Oben | Funktion |
|---|---|
| Balken | Shoe: wie viel ausgeteilt ist, gelber Strich = Schneidkarte, «Schneidkarte in 42 Karten» |
| 🎤 | Spracheingabe ein/aus |
| 📷 | Kamera ein/aus |
| 💰 | Einsatz-Tabelle (auch: Zählstand antippen) |
| ⟲ | Neu mischen (Score 0) |
| ⚙ | Decks, Schneidkarte, Plätze, Grundeinsatz, Tipps |

| Unten | Funktion |
|---|---|
| ↶ Zurück | letzten Schritt zurücknehmen (Karte, Split, Korrektur, ganze Runde) |
| Split | Paar teilen (rechte Hand zuerst) |
| Weiter ➜ | Spieler steht → nächster Platz |
| Neue Runde | Tisch abräumen, Score bleibt; nach der Schneidkarte: neu mischen |

## Korrigieren
- **Falsche Karte antippen** → richtigen Wert antippen (fertig) oder 🗑 löschen. Nur diese Karte ändert sich, nichts springt weiter. Bei eingeschalteter Spracheingabe kannst du den richtigen Wert auch sagen.
- **Leeren Platz antippen:** spielt mit (gold) oder frei (gestrichelt).
- **Platz mit Karten antippen** (oder lange drücken): die nächste Karte geht dorthin, z. B. wenn eine Karte fehlt.

## Spracheingabe 🎤
Die Karten zählen, während du sprichst: Jede Karte ist sofort da, die zuletzt gesagte nach einer kurzen Pause. Am Ende des Satzes gleicht die App mit dem Endergebnis ab und korrigiert selbst, falls sich etwas geändert hat (z. B. «neun, zehn», das die Erkennung zuerst als «neunzehn» schreibt). Für das Ass geht «Ass» oder «eins». Alles andere (Weiter, Split, Neue Runde) bleibt per Knopf. Solange die Spracheingabe an ist, ist der Medienton stumm.

## Schneidkarte
Die Schneidkarte bestimmt, wie viel vom Shoe ausgeteilt wird, bevor neu gemischt wird (½, ⅔, ¾ oder ⅚). Für einzelne Casinos gibt es keine veröffentlichten Werte; in Europa ist meist ½ bis ⅔ üblich, in den USA ⅔ bis ¾. Grundeinstellung: ⅔. Ist sie erreicht, wird der Balken rot, die Anleitung sagt «letzte Runde», und nach «Neue Runde» fragt die App, ob neu gemischt wird. Steht am Tisch eine Mischmaschine statt einer Schneidkarte, bringt Zählen nichts.

## Tipps
Unter jedem Platz steht der richtige Zug: **Ziehen, Stehen, Verdoppeln, Splitten**. Zeigt der Dealer ein Ass, kommt die **Versicherung** dazu. Die Tipps werden nach jeder Karte mit dem neuen realen Score neu berechnet. Kippt ein Tipp, weil ein anderer Spieler gezogen hat (z. B. 16 gegen 10: von Stehen auf Ziehen), blinkt das Schild kurz, und oben steht «Score geändert → Platz 1: ZIEHEN». In ⚙:
- **«Nur der Zug»** oder **«Zug + Handwert»** (zusätzlich Handwert und Markierung «TC» bei Abweichungen nach realem Score)
- **Deutsch** oder **English** (Hit, Stand, Double Down, Split, Insurance)

## Einsatz
Einsatz = realer Score minus 1 Einheiten, mindestens 1:

| Realer Score | Einsatz |
|---|---|
| unter +3 | 1 Einheit (Minimum) |
| +3 | 2 Einheiten |
| +4 | 3 Einheiten |
| +5 | 4 Einheiten |
| +6 | 5 Einheiten |

Bei neu gemischtem Shoe hat das Casino etwa 0,5 % Vorteil. Jeder Punkt realer Score bringt etwa +0,5 %, ab +1 ist es ausgeglichen.

## Strategie-Regeln
Basic Strategy für 4–8 Decks: Der Dealer steht auf Soft 17, Verdoppeln nach Split ist erlaubt, Surrender gibt es nicht. Dazu kommen die Illustrious-18-Abweichungen nach realem Score, z. B. 16 gegen 10 stehen ab TC > 0 oder 12 gegen 3 stehen ab TC +2. Versicherung ab TC +3. Jedes Feld der Strategietabelle ist durch Tests abgesichert.

## Projektaufbau
- `core/PlayGame.kt` – Tisch, Plätze, Hände, Austeil-Reihenfolge, Split, Rückgängig, Ergebnis
- `core/PlayGuide.kt` – Anleitung: was der Spieler jetzt tun muss
- `core/VoiceParser.kt`, `core/VoiceStream.kt`, `VoiceInput.kt` – Spracheingabe (Wörter → Karten, sofort beim Sprechen)
- `CameraInput.kt`, `CameraOverlay.kt`, `CardDetector.kt`, `core/CardFinder.kt`, `core/TableTracker.kt` – Kamera (ganze Karten finden, KI-Lesehilfe, verfolgen)
- `ShoeBar.kt` – Shoe-Balken mit Schneidkarte
- `core/Strategy.kt` – Basic Strategy und Abweichungen
- `core/CardCounter.kt` – Hi-Lo: Score, realer Score, Restdecks, Einsatz, Vorteil
- `MainActivity.kt`, `PlayTableView.kt` – Bildschirm, Tisch, Tastatur, Einstellungen
- `app/src/test` – Tests (ganze Strategietabelle, Spielablauf, Anleitung)
