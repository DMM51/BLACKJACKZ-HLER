package ch.suarez.bjzaehler.core

/** Art des Schritts (für die Farbe in der Anzeige). */
enum class GuideTone { BET_LOW, BET_HIGH, DEAL, INSURANCE_YES, INSURANCE_NO, MOVE, DEALER, RESULT, SHUFFLE }

/**
 * Was der Spieler jetzt tun muss.
 * @param step  kurze Überschrift, z. B. "4 · PLATZ 2"
 * @param main  die Anweisung, z. B. "STEHEN – keine Karte mehr"
 * @param hint  Zusatz in kleiner Schrift (Hand, Grund, nächster Schritt)
 */
data class Guide(val step: String, val main: String, val hint: String?, val tone: GuideTone, val move: Move? = null)

/**
 * Anleitung für den Spieler, Schritt für Schritt durch die Runde:
 * 1 Einsatz → 2 Austeilen → 3 Versicherung (nur bei Ass) → 4 jeder Platz spielt → 5 Dealer → 6 Abrechnen.
 */
object PlayGuide {

    /** Einsatz als Text: "2 Einheiten" oder mit Grundeinsatz "2 × 5 Fr. = 10 Fr." */
    fun betText(units: Int, unitFr: Int): String = when {
        unitFr > 0 && units == 1 -> "$unitFr Fr."
        unitFr > 0 -> "$units × $unitFr Fr. = ${units * unitFr} Fr."
        units == 1 -> "1 Einheit"
        else -> "$units Einheiten"
    }

    /** Ab diesem realen Score empfiehlt die App mehr als das Minimum. */
    const val RAISE_FROM = 3

    /**
     * @param voice  Spracheingabe aktiv: Karten werden gesagt statt eingegeben
     */
    fun of(g: PlayGame, en: Boolean = false, unitFr: Int = 0, voice: Boolean = false): Guide {
        var gd = build(g, en, unitFr)
        // Schneidkarte gekommen: laufende Runde ist die letzte vor dem Mischen
        if (g.cutReached && !g.isTableEmpty && gd.tone != GuideTone.RESULT) {
            gd = gd.copy(hint = listOfNotNull(gd.hint, "Schneidkarte da: letzte Runde").joinToString(" · "))
        }
        if (!voice) return gd
        return gd.copy(main = spoken(gd.main), hint = gd.hint?.let { spoken(it) })
    }

    /** Anweisung für die Spracheingabe: Karten sagen statt eingeben (alles andere bleibt per Knopf). */
    private fun spoken(s: String): String = s.replace("eingeben", "sagen")

    private fun build(g: PlayGame, en: Boolean, unitFr: Int): Guide {
        val c = g.counter
        val tc = c.trueCount
        val units = c.betUnits
        val tcText = "Realer Score ${Fmt.signed1(tc)}"

        // Schneidkarte war da: neu mischen statt setzen
        if (g.isTableEmpty && g.cutReached) {
            return Guide("NEU MISCHEN", "Schneidkarte war da: neu mischen (⟲)", "Danach fängt der Score wieder bei 0 an", GuideTone.SHUFFLE)
        }

        // 1 · Einsatz
        if (g.isTableEmpty) {
            return if (units <= 1) {
                Guide("1 · EINSATZ", "Wenig setzen: ${betText(1, unitFr)}", "$tcText · mehr setzen erst ab +$RAISE_FROM", GuideTone.BET_LOW)
            } else {
                Guide("1 · EINSATZ", "Mehr setzen: ${betText(units, unitFr)}", "$tcText · Vorteil ${Fmt.signed1(c.edgePercent)} %", GuideTone.BET_HIGH)
            }
        }

        // 2 · Austeilen
        g.nextDealTarget()?.let { t ->
            val who = if (t.isDealer) "den Dealer (offen)" else "Platz ${t.seat + 1}"
            return Guide("2 · AUSTEILEN", "Karte für $who eingeben", "Reihenfolge: jeder Platz, Dealer, jeder Platz", GuideTone.DEAL)
        }

        // 6 · Abrechnen
        if (g.dealerDone) return result(g, unitFr)

        val t = g.target

        // 3 · Versicherung: bevor jemand spielt, wenn der Dealer ein Ass zeigt
        val ins = g.insurance
        if (ins != null && !g.anyActed && t == g.firstToAct()) {
            val then = g.tips().firstOrNull { it.target == t }?.advice?.let { "Danach Platz ${t.seat + 1}: ${it.move.word(en).uppercase()}" }
            val word = if (en) (if (ins) "INSURANCE" else "NO INSURANCE") else null
            return if (ins) {
                Guide("3 · VERSICHERUNG", word ?: "Versicherung nehmen (halber Einsatz)", listOfNotNull("Dealer zeigt Ass · $tcText", then).joinToString(" · "), GuideTone.INSURANCE_YES)
            } else {
                Guide("3 · VERSICHERUNG", word ?: "Keine Versicherung nehmen", listOfNotNull("lohnt sich erst ab realem Score +3", then).joinToString(" · "), GuideTone.INSURANCE_NO)
            }
        }

        // 5 · Dealer
        if (t.isDealer) {
            val v = g.dealerValue
            return when {
                g.allBusted -> Guide("5 · DEALER", "Alle Spieler überkauft", "Der Dealer zieht nicht mehr · ⏭ neue Runde", GuideTone.DEALER)
                g.dealer.size <= 1 -> Guide("5 · DEALER", "Dealer deckt die zweite Karte auf", "Karte eingeben · der Dealer zieht bis 17", GuideTone.DEALER)
                else -> Guide("5 · DEALER", "Dealer zieht (${Readout.handValue(v)}, unter 17)", "Nächste Dealer-Karte eingeben", GuideTone.DEALER)
            }
        }

        // 4 · Spieler am Zug
        val hs = g.hands(t.seat)
        val h = hs.getOrNull(t.hand)
        val name = "4 · PLATZ ${t.seat + 1}" + if (hs.size > 1) " · HAND ${t.hand + 1}" else ""
        if (h == null || h.cards.isEmpty()) {
            return Guide(name, "Spielt diese Runde nicht mit", "➜ zum nächsten Platz", GuideTone.MOVE)
        }
        if (h.cards.size == 1) {
            return Guide(name, "Zweite Karte für diese Hand eingeben", "Nach dem Teilen bekommt jede Hand eine zweite Karte", GuideTone.MOVE)
        }
        val a = g.tips().firstOrNull { it.target == t }?.advice
            ?: return Guide(name, "Karte eingeben", null, GuideTone.MOVE)
        val word = a.move.word(en).uppercase()
        val hand = a.hand.replace(" vs ", " gegen ")
        val (main, next) = when (a.move) {
            Move.HIT -> "$word – noch eine Karte nehmen" to "gezogene Karte eingeben"
            Move.STAND -> "$word – keine Karte mehr" to "dann ➜ zum nächsten Platz"
            Move.DOUBLE -> "$word – Einsatz verdoppeln, genau eine Karte" to "Karte eingeben, dann ➜"
            Move.SPLIT -> "$word – zweiten Einsatz setzen, Paar teilen" to "Split drücken"
            Move.BLACKJACK -> "BLACKJACK! Nichts mehr zu tun" to "zahlt 3 zu 2 · ➜ zum nächsten Platz"
            Move.BUST -> "${word} – Einsatz verloren" to "➜ zum nächsten Platz"
        }
        val hint = listOfNotNull(
            hand.takeIf { a.move != Move.BLACKJACK && a.move != Move.BUST },
            a.note,
            next,
        ).joinToString(" · ")
        return Guide(name, main, hint, GuideTone.MOVE, a.move)
    }

    private fun result(g: PlayGame, unitFr: Int): Guide {
        val tips = g.tips().filter { it.outcome != null }
        val next = if (g.cutReached) {
            "Schneidkarte war da: ⏭ und dann neu mischen (⟲)"
        } else {
            "⏭ neue Runde · nächster Einsatz: ${betText(g.counter.betUnits, unitFr)}"
        }
        if (tips.size == 1) {
            val main = when (tips[0].outcome!!) {
                Outcome.BLACKJACK -> "Blackjack – Gewinn 3 zu 2"
                Outcome.WIN -> "Gewonnen – Gewinn 1 zu 1"
                Outcome.PUSH -> "Unentschieden – Einsatz zurück"
                Outcome.LOSE -> "Verloren – Einsatz weg"
            }
            return Guide("6 · ABRECHNEN", main, next, GuideTone.RESULT)
        }
        val won = tips.count { it.outcome == Outcome.WIN || it.outcome == Outcome.BLACKJACK }
        val push = tips.count { it.outcome == Outcome.PUSH }
        val lost = tips.count { it.outcome == Outcome.LOSE }
        val main = listOfNotNull(
            if (won > 0) "$won gewonnen" else null,
            if (push > 0) "$push unentschieden" else null,
            if (lost > 0) "$lost verloren" else null,
        ).joinToString(", ").ifEmpty { "Runde vorbei" }
        return Guide("6 · ABRECHNEN", "$main – auszahlen", "Gewinn 1 zu 1 · Blackjack 3 zu 2 · $next", GuideTone.RESULT)
    }
}
