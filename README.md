# BJ Zähler – Blackjack-Kartenzähler (Android, Trainings-App)

Die Handykamera schaut auf den Tisch und erkennt die Karten (offline, direkt auf dem Handy). Die App zählt nach **Hi-Lo** und sagt **Count** und **True Count** an. Dazu gibt sie **Zug-Vorschläge** nach Basic Strategy und den Illustrious-18-Abweichungen.

> Nur für Training und Heimspiele. In Casinos sind Geräte am Tisch verboten (in Nevada sogar strafbar), und Online-Casinos sperren Konten, die Zusatz-Software verwenden.

## Funktionen
- **KI-Kartenerkennung** (YOLO-Modell, offline auf dem Handy): erkennt jede Karte mit Rang und Farbe, auch schräg liegende; die Bildgrösse passt sich automatisch an die Kartengrösse an
- Jede Karte wird nur **einmal** gezählt: Sie muss in mehreren Bildern an derselben Stelle erkannt werden, der Rang wird per Mehrheit bestimmt und bei Bedarf korrigiert
- **Count** (Running Count), **True Count**, Restdecks, Einsatz-Empfehlung (TC − 1 Einheiten) und geschätzter Vorteil
- **Automatischer Fokus** auf die erkannten Karten (Schärfe und Belichtung)
- **Objektiv-Wahl**: Tele-Objektiv für echte Schärfe aus Distanz (Idee aus dem Projekt android-microscope)
- **Sprachansage** auf Deutsch, z. B. „Count plus 3. True Count plus 1,5. Stehen.“
- **Zug-Vorschlag** pro Hand: Ziehen, Stehen, Verdoppeln oder Splitten, dazu Versicherung ab TC +3
- Manuelle Korrektur mit +1 / 0 / −1 / Zurück
- Der Zählstand bleibt gespeichert, bis du „Neuer Shoe“ drückst

## Installation

### Weg A: Android Studio (PC oder Mac)
1. Ordner entpacken und in Android Studio mit **Open** öffnen
2. Warten, bis Gradle fertig synchronisiert ist (lädt beim ersten Mal das Nötige herunter)
3. Handy per USB anschliessen (Entwickleroptionen → USB-Debugging an) und auf **Run ▶** tippen

### Weg B: APK von GitHub bauen lassen (ohne PC-Setup)
1. Projekt in ein GitHub-Repository hochladen
2. Unter **Actions → „APK bauen“** läuft der Build automatisch
3. Unter dem fertigen Lauf **BJ-Zaehler-APK** herunterladen, entpacken und `app-debug.apk` auf dem Handy installieren (Installation aus unbekannten Quellen erlauben)

## So stellst du es auf
- **Handy fest montieren** (Halter oder Stativ), etwa 30–50 cm über dem Tisch. Wenn sich das Handy bewegt, können Karten doppelt gezählt werden.
- Der Blick sollte von der Spielerseite kommen, sodass die Karten **aufrecht** im Bild liegen.
- **Dealer-Karten oben** über der gestrichelten Linie, **Spieler-Karten unten**. Die Linie kannst du unter Optionen verschieben.
- Karten einer Hand **überlappend** legen (wie im Casino), verschiedene Hände mit Abstand.
- Gutes Licht hilft, bei Bedarf den Knopf **Licht** verwenden. Mit dem Schieberegler unten zoomst du.

## Bedienung
| Element | Funktion |
|---|---|
| Grüner Rahmen | Karte wurde gezählt |
| Gelber Rahmen | Karte wird noch geprüft |
| Auf Count/True Count tippen | Sofortige Ansage |
| +1 / 0 / −1 | Karte von Hand zählen (falls die Kamera eine verpasst) |
| Zurück | Letzten Eintrag entfernen |
| Neuer Shoe | Zählstand auf 0 (nach dem Mischen) |
| Pause | Kamera zählt nicht mit |
| Optionen | Decks (1–8), Objektiv (Haupt/Tele/Weitwinkel), Plätze, Sprachansage, Vorschlag ansagen, Dealer-Zone |

### Mehrere Spieler
Unter Optionen „Spielerplätze“ auf 2–7 stellen und „Plätze antippen“ wählen. Dann im Kamerabild nacheinander dort tippen, wo die Karten von Platz 1, 2, 3 … liegen. Jede Hand gehört zum nächstgelegenen Platz. Bei „Mein Platz“ deinen Platz wählen: Nur dieser Vorschlag wird angesagt.

Ist der Tisch etwa 2,5 Sekunden leer, beginnt automatisch eine neue Runde.

## Strategie-Regeln
Basic Strategy für 4–8 Decks: Dealer steht auf Soft 17, Verdoppeln nach Split erlaubt, keine Surrender-Option. Dazu kommen die **Illustrious 18**, zum Beispiel 16 gegen 10 stehen ab TC > 0 oder 12 gegen 3 stehen ab TC +2. Weicht der Vorschlag wegen des True Counts von der Basic Strategy ab, steht das dabei („Abweichung: TC …“).

## Grenzen dieser Testversion
- Gedacht für **echte Karten**. Abgefilmte Bildschirme (z. B. Live-Streams) erkennt die KI nicht zuverlässig.
- Karten müssen zwischen den zwei feinen weissen Linien liegen (Erkennungsbereich). Kleine Karten: mit dem Zoom-Regler näher heran.
- Das Handy muss ruhig liegen, sonst können Karten doppelt gezählt werden.

## Projektaufbau
- `core/` – reine Logik (Zähler, Karten-Tracking, Strategie), getestet
- `CardDetector.kt` – KI-Kartenerkennung (ONNX Runtime)
- `MainActivity.kt` – Kamera, Oberfläche
- `OverlayView.kt` – Rahmen und Labels über dem Kamerabild
- `Announcer.kt` – Sprachausgabe

## KI-Modell
Kartenerkennung: [sroot/lgd-cards-gen4](https://huggingface.co/sroot/lgd-cards-gen4) (YOLO11s, 52 Karten, Lizenz AGPL-3.0). Das Modell wird beim Bauen der APK automatisch heruntergeladen.
