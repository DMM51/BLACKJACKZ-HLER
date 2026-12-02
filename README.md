# BJ Zähler – Blackjack-Kartenzähler (Android, Trainings-App)

Die Handykamera schaut schräg auf den Tisch, erkennt jede **ganze Karte** und zählt nach **Hi-Lo**. Die App zeigt Score (Running Count) und realen Score (True Count) an und sagt beides an. Für jeden Platz am Tisch (flacher Bogen wie im Casino) zeigt sie einen Zug-Vorschlag. Alles läuft offline auf dem Handy.

> Nur für Training und Heimspiele. In Casinos sind Geräte am Tisch verboten (in Nevada sogar strafbar), und Online-Casinos sperren Konten, die Zusatz-Software verwenden.

## Download
**APK (immer die neueste Version):** https://github.com/DMM51/BLACKJACKZ-HLER/releases/latest/download/BJ-Zaehler.apk

Den Link auf dem Handy öffnen und die Datei installieren. Beim ersten Mal fragt Android, ob Installationen aus dieser Quelle erlaubt sind. Neue Versionen lassen sich über die alte installieren, der Zählstand bleibt erhalten.

## Funktionen
- **Ganzkarten-Erkennung:** Die App findet den Umriss jeder Karte (4 Ecken) und gleicht die Schräglage aus. Dann liest sie die Karte als Ganzes: Ein grosses Symbol ist ein Ass, ein Bild ist Bube, Dame oder König, und eine Rückseite ist verdeckt (wird erst nach dem Aufdecken gezählt). Bei 2–10 vergleicht sie die Anordnung der Symbole mit den üblichen Anordnungen, auch etwas enger, weiter, grösser oder kleiner für andere Kartendecks. So stören zusammengewachsene Symbole oder Eck-Indizes nicht, und eine 3 wird nicht zur 4.
- **Leicht überlappende Karten:** Liegen Karten versetzt übereinander wie im Casino, zerlegt die App die Fläche an den sichtbaren Kartenecken in einzelne Karten mit bekannter Grösse. Die Kanten legt sie auf die sichtbaren Ränder. Die zuletzt hingelegte Karte liegt oben und wird ganz gelesen. Bei der Karte darunter zählt nur der sichtbare Teil, gezählt wurde sie meist schon vorher.
- **KI-Kontrolle:** Zusätzlich liest ein KI-Modell die Kartenecken. Beide Ergebnisse stimmen pro Karte ab. Weil die Ecken der ganzen Karte zugeordnet werden, zählt jede Karte genau einmal.
- **Nur echte Karten:** Jetons, Aufdrucke auf dem Tuch („BLACKJACK PAYS 3 TO 2“), Namensschilder, Zettel und Untersetzer zählen nicht. Eine Karte muss einen sauberen weissen Rand, Papier an den Seiten, einen Index in einer Ecke und eine Mindestgrösse im Bild haben. Ihre Symbole müssen wie auf einer Karte angeordnet sein. KI-Ecken ohne Kartenumriss zählen nur, wenn sie auf Kartenpapier stehen.
- **Jede Karte nur einmal:** Eine Karte zählt erst, wenn sie mehrere Bilder lang sicher gelesen wurde. Eine kurz verdeckte (Hand darüber), leicht verschobene oder kurz verlorene Karte wird nicht doppelt gezählt (gleiche Stelle und gleicher Wert in derselben Runde ergeben dieselbe Karte).
- **Bildschirm-Kontrolle:** Während die App das Livebild zählt, liest sie laufend auch das Bild auf dem Handy-Bildschirm. Abwechselnd dazu macht sie ein scharfes Foto desselben Ausschnitts (bis 4K). Normalerweise passiert das alle 1,5 Sekunden, bei ungelesenen Karten alle 0,8 Sekunden. **Erkennt das Livebild nichts, liest die App nur noch den Bildschirm**, alle 0,7 Sekunden. Findet sie dort keine Kartenumrisse, sucht die KI die Tischfläche in Teilen nach Kartenecken ab. Karten, die die Kamera nicht oder nur unsicher liest, schaut sie im Kontrollbild mit der **Lupe** an: einzeln, vergrössert und in voller Auflösung. Das Kontrollbild wird mit dem Gezählten verglichen:
  - Verpasste Karten holt die App nach (eine Karte, die nur im Kontrollbild lesbar ist, zählt nach der zweiten Sichtung).
  - Falsch gelesene Karten korrigiert sie, wenn zwei Kontrollbilder übereinstimmen.
  - Karten ohne sichtbaren Umriss (z. B. überlappend) erkennt sie an ihren zwei Ecken.
  - Was auch im Kontrollbild unklar bleibt, wird **rot** markiert und angesagt („Platz 2: Karte prüfen.“). Ein roter Kreis mit Rang („7?“) zeigt eine Karte, die nur an einer Ecke erkannt wurde. Antippen zählt sie.
- **Schräger Blick bis an die Grenzen:** Der Lagesensor misst die Neigung nach vorne und zur Seite. Die App gleicht beides anhand der Karten selbst fein ab: nach vorne bis 12° flach, zur Seite bis ±35°.
- **Automatischer Fokus** auf die Karten (neue Karten zuerst), ohne Tippen.
- **Score, realer Score, Restdecks, Einsatz-Empfehlung (TC − 1 Einheiten) und Vorteil**
- **Tisch wie im Casino:** Die Plätze liegen auf einem flachen Bogen vor dem Dealer (etwa halb so tief wie breit) und sind gleichmässig verteilt. Es gibt 1–7 Plätze. Jeder Platz bekommt einen eigenen Vorschlag: Ziehen, Stehen, Verdoppeln oder Splitten. Bei Ass des Dealers kommt dazu, ob sich eine Versicherung lohnt (TC ≥ +3). Abweichungen nach True Count (Illustrious 18) sind mit „TC“ markiert.
- **Sprachansage:** Die App sagt nur den Stand und die Vorschläge an, z. B. „Score plus 3, real plus 1,5. Platz 2: Stehen.“
- **Vorlesen zur Kontrolle (🔊 oder Zählstand antippen):** Die App liest alles vor, was auf dem Bildschirm steht. Dazu gehören die gelesenen Karten jedes Platzes, z. B. „Platz 1: König, Sechs, 16, Ziehen“.
- **Spielmodus 🃏 (ohne Kamera):** Ein Blackjack-Tisch zum Selbst-Eingeben, ganz ohne Kamera und KI. Einen Platz (oder den Dealer) antippen und die Karte auf der Tastatur drücken. Die Karte zählt sofort, und jede spielende Hand bekommt ihren Tipp: **Ziehen, Stehen, Verdoppeln, Splitten** und bei Ass des Dealers **Versicherung**, nach Basic Strategy und realem Score. Die Auswahl springt beim Austeilen in Casino-Reihenfolge weiter: jeder Platz eine Karte, dann der Dealer, dann jeder Platz die zweite. Danach bleibt sie auf der Hand, bis diese 21 hat, überkauft ist oder ➜ (Weiter) gedrückt wird. **Split** teilt ein Paar in zwei Hände. Der Dealer zeigt «zieht» oder «steht», und am Ende steht bei jeder Hand das Ergebnis. Einen Platz lange drücken macht ihn frei oder besetzt. ⏭ startet eine neue Runde (der Zählstand bleibt), ↶ nimmt alles schrittweise zurück. Der Spielmodus hat einen eigenen Zählstand.
- **Tipps einstellbar (⚙):** «Nur der Zug» zeigt nur, was richtig ist. «Zug + Handwert» zeigt zusätzlich den Handwert und markiert Abweichungen nach True Count. Die Tipps gibt es auf Deutsch oder mit den Casino-Begriffen (Hit, Stand, Double Down, Split, Insurance).
- **Karten selbst angeben:** Eine Stelle im Bild antippen, an der eine nicht erkannte Karte liegt. Dann den Wert antippen (2–9, 10/B, A). Die Karte zählt sofort und gehört zum Platz, an dem sie liegt (für den Vorschlag). Eine erkannte Karte antippen, um sie zu korrigieren oder als „Keine Karte“ zu streichen. Mit ＋ zählst du eine Karte ohne Ort, mit ↶ nimmst du die letzte zurück.

## So stellst du es auf
1. **Handy hochkant** in einen Ständer, etwa 30–60 cm über der Tischkante, Kamera **schräg nach unten** auf den Tisch (mindestens etwa 30° steil).
2. **Dunkles Tuch** (z. B. grüner Filz) als Unterlage. Auf hellen Tischen findet die App die weissen Karten nicht.
3. Karten nebeneinander oder **leicht versetzt überlappend** legen (wie im Casino). Von jeder Karte sollte mindestens etwa ein Viertel mit einer Ecke sichtbar bleiben. Ganz verdeckte Karten erkennt die App nicht.
4. In ⚙ die **Anzahl Plätze** wählen und angeben, wo das Handy steht (bei den Spielern oder beim Dealer).
5. **Plätze einrichten (nur von Hand):** ⚙ → „Plätze auf dem Tisch einrichten“. Dann die drei gelben Punkte mit dem Finger ziehen: **Dealer**, **Breite** (Bogenende) und **Tiefe** (Bogenmitte, flacher oder runder). Zum Schluss „✓ Fertig“ tippen. Die App verschiebt die Plätze nie selbst.

| Rahmen | Bedeutung |
|---|---|
| Grün | Karte gezählt |
| Gelb | Karte wird noch geprüft |
| Blau | vom Bildschirm-Scan nachgeholt oder korrigiert (die Kamera allein hatte sie nicht sicher) |
| Grau | verdeckte Karte (zählt nach dem Aufdecken) |
| Rot | unklar, auch im Kontrollbild: antippen und Rang wählen |
| Gestrichelt | nur an den Ecken erkannt (Umriss verdeckt) |
| Roter Kreis „7?“ | Hinweis: hier liegt vermutlich eine nicht erkannte Karte, antippen zählt sie |

Ist der Tisch etwa 2,5 Sekunden leer, beginnt eine neue Runde. Die App sagt dann die Einsatz-Empfehlung an.

## Bedienung
| Knopf | Funktion |
|---|---|
| 🔊 | Alles vorlesen (Kontrolle) |
| ↶ | Letzte Karte zurücknehmen |
| ＋ | Karte von Hand eintragen |
| ⏸ | Pause |
| ⟲ | Neuer Shoe (nach dem Mischen) |
| 🃏 | Spielmodus ohne Kamera (📷 führt zurück) |
| ⚙ | Decks, Plätze, Standort des Handys, Plätze einrichten, Sprachansage, Tipps, Kamera (jede Änderung gilt sofort) |

Fehlt im Kamerabild die Dealerkarte, gibt es keine Tipps. Die App zeigt dann rot «Dealer-Karte?» an der Dealer-Stelle. Antippen und den Wert wählen, dann erscheinen die Tipps.

## Strategie-Regeln
Die Regeln gelten im Kamera- und im Spielmodus gleich. Jedes Feld der Tabelle ist durch Tests abgesichert. Basic Strategy für 4–8 Decks: Der Dealer steht auf Soft 17, Verdoppeln nach Split ist erlaubt, Surrender gibt es nicht. Dazu kommen die Illustrious-18-Abweichungen, z. B. 16 gegen 10 stehen ab TC > 0 oder 12 gegen 3 stehen ab TC +2.

## Grenzen dieser Testversion
- Getestet mit synthetischen Schrägansichten, nicht mit jedem echten Kartendeck. Ungewöhnliche Kartenbilder können anders gelesen werden. Dann hilft die KI-Kontrolle, die Korrektur per Antippen und das Vorlesen.
- Sehr kleine Karten im Bild (weit weg oder sehr flach von der Seite) werden nicht sicher gelesen. Dann das Handy näher oder steiler stellen oder zoomen.
- Liegen beim Start schon Karten übereinander, ist unklar, welche oben liegt. Die App zählt dann nur, was sie unter beiden Annahmen gleich liest.
- Das Handy muss ruhig stehen.

## Projektaufbau
- `core/CardFinder.kt` – Ganzkarten-Erkennung (Umriss, Entzerrung, Lesen), ohne KI-Modell
- `core/TableView.kt` – Schräglage: Bildpunkte → Tisch-Koordinaten, Feinabgleich der Neigung
- `core/Fusion.kt` – Ganzkarte + KI-Eckenlesung zusammenführen
- `core/TableTracker.kt` – Karten verfolgen, jede genau einmal zählen, Kontrollbild einarbeiten
- `core/TableLayout.kt` – halbrunder Tisch mit Plätzen
- `core/Round.kt`, `core/Strategy.kt` – Hände, Vorschläge
- `core/PlayGame.kt`, `PlayActivity.kt`, `PlayTableView.kt` – Spielmodus (Tisch, Plätze, Eingabe, Tipps)
- `core/Readout.kt` – Sätze für die Sprachausgabe
- `CardDetector.kt` – KI-Kontrolle (ONNX Runtime)
- `MainActivity.kt`, `OverlayView.kt`, `TiltSensor.kt`, `Announcer.kt` – Kamera, Anzeige, Sensor, Sprache
- `app/src/test` – Tests (Kartenerkennung auf Testbildern, Zählen, Plätze, Strategie)

## KI-Modell
Kontrolle der Kartenecken: [sroot/lgd-cards-gen4](https://huggingface.co/sroot/lgd-cards-gen4) (YOLO11s, Lizenz AGPL-3.0). Das Modell wird beim Bauen der APK automatisch heruntergeladen.
