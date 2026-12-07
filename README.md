# BJ Zähler – Blackjack-Trainer (Android)

Ein Blackjack-Tisch auf dem Handy zum Üben von Kartenzählen (Hi-Lo) und Basic Strategy. Die Karten gibst du selbst ein. Die App zählt mit, zeigt Score (Running Count) und realen Score (True Count) an und sagt jedem Spieler, was er tun muss. Ohne Kamera, ohne Internet.

> Für Training und Heimspiele mit Freunden.

## Download
**APK (immer die neueste Version):** https://github.com/DMM51/BLACKJACKZ-HLER/releases/latest/download/BJ-Zaehler.apk

Den Link auf dem Handy öffnen und die Datei installieren. Beim ersten Mal fragt Android, ob Installationen aus dieser Quelle erlaubt sind. Neue Versionen lassen sich über die alte installieren, der Spielstand bleibt erhalten.

## So spielst du
1. Unter ⚙ die **Anzahl Plätze** (1–7), die **Decks** und den **Grundeinsatz** (1 Einheit, z. B. 5 Fr.) wählen.
2. Die **Anleitung oben auf dem Tisch** sagt immer, was jetzt dran ist (darunter der Dealer, dann die Plätze im flachen Bogen):
   1. **Einsatz:** «Wenig setzen» (Minimum) oder «Mehr setzen: 3 × 5 Fr. = 15 Fr.», je nach realem Score.
   2. **Austeilen:** für welchen Platz die nächste Karte eingegeben wird. Die Auswahl springt selbst weiter wie im Casino: jeder Platz, Dealer (offene Karte), jeder Platz die zweite.
   3. **Versicherung:** nur wenn der Dealer ein Ass zeigt, nehmen oder nicht (ab realem Score +3).
   4. **Jeder Platz spielt:** Ziehen, Stehen, Verdoppeln oder Splitten, mit Hand («Hart 16 gegen 10») und dem nächsten Schritt.
   5. **Dealer:** zweite Karte aufdecken, ziehen bis 17.
   6. **Abrechnen:** gewonnen (1 zu 1), Blackjack (3 zu 2), unentschieden oder verloren, und der Einsatz für die nächste Runde.
3. Karten eingeben: auf der Tastatur drücken (2–9, 10/B, A) **oder ansagen** (🎤). Die Karte geht an den gelb markierten Platz und zählt sofort.

## Spracheingabe 🎤
🎤 antippen (der Knopf wird gelb), dann einfach die Karten sagen: «sieben», «zehn», «Bube», «Dame», «König», «Ass». Mehrere hintereinander gehen auch («sieben acht zehn»). Für das Ass geht «Ass» oder «eins». Macht die Erkennung aus «neun, zehn» ein «neunzehn» (19), zählt die App trotzdem richtig 9 und 10. Oben rechts steht kurz, was gehört und was gezählt wurde. Die Karten gehen der Reihe nach an die spielenden Plätze, dann an den Dealer, dann die zweite Runde, wie beim Tippen. Alles andere (➜, Split, ⏭ …) bleibt per Knopf.

Die App hört zu, bis 🎤 wieder angetippt wird. Solange sie zuhört, ist der Medienton stumm, sonst piept Android bei jedem Satz. Sie nutzt die Spracherkennung des Handys und probiert selbst mehrere Wege durch (online, jeden installierten Erkennungsdienst, offline); der funktionierende wird gemerkt. Geht keiner, zeigt sie die Fehlercodes an.

## Plätze
- **Leeren Platz kurz antippen:** spielt mit (gold) oder frei (gestrichelt).
- **Platz mit Karten antippen:** öffnet «Platz N korrigieren». Dort nur die Karten dieses Platzes ändern: Karte antippen, dann den richtigen Wert drücken (oder sagen), 🗑 löscht sie, «+» legt eine dazu. Die Reihenfolge und die anderen Plätze bleiben, wie sie sind; ↶ nimmt auch Korrekturen zurück. «Hier weiter» macht den Platz zum aktuellen. Den Dealer korrigiert man genauso.
- **Platz lange drücken:** direkt auswählen (die nächste Karte geht dorthin).
- **Split:** Die rechte Hand bekommt zuerst ihre zweite Karte, dann die linke. Danach spielt der Spieler zuerst rechts, dann links.

| Knopf | Funktion |
|---|---|
| Split | Paar in zwei Hände teilen |
| ➜ | Weiter zum nächsten Platz (Spieler steht) |
| 🎤 | Spracheingabe ein/aus |
| 💰 | Einsatz-Tabelle (auch: Zählstand antippen) |
| ↶ | Schritt zurück (Karte, Split oder ganze Runde) |
| ⏭ | Neue Runde, der Zählstand bleibt |
| ⟲ | Neuer Shoe nach dem Mischen (Zählstand 0) |
| ⚙ | Decks, Plätze, Grundeinsatz, Tipps |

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
- `core/VoiceParser.kt`, `VoiceInput.kt` – Spracheingabe (Wörter → Karten, Android-Spracherkennung)
- `core/Strategy.kt` – Basic Strategy und Abweichungen
- `core/CardCounter.kt` – Hi-Lo: Score, realer Score, Restdecks, Einsatz, Vorteil
- `MainActivity.kt`, `PlayTableView.kt` – Bildschirm, Tisch, Tastatur, Einstellungen
- `app/src/test` – Tests (ganze Strategietabelle, Spielablauf, Anleitung)
