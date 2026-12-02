package ch.suarez.bjzaehler.core

/**
 * Sätze für die Sprachausgabe ("Vorlesen" des Bildschirms) – kurz, ohne Erklärungen.
 */
object Readout {

    fun count(c: CardCounter): String =
        "Score ${Fmt.spokenInt(c.runningCount)}, real ${Fmt.spoken1(c.trueCount)}."

    fun bet(c: CardCounter): String =
        if (c.betUnits == 1) "Einsatz 1 Einheit." else "Einsatz ${c.betUnits} Einheiten."

    fun seatName(h: HandInfo, seats: Int): String {
        val base = if (seats > 1) "Platz ${h.seat + 1}" else "Hand"
        return if (h.parts > 1) "$base ${h.part + 1}" else base
    }

    fun handValue(v: HandValue): String = if (v.soft && v.total < 21) "soft ${v.total}" else "${v.total}"

    /** z. B. "Platz 2: Stehen." – mit [en] die Casino-Begriffe (Hit, Stand, …). */
    fun advice(h: HandInfo, seats: Int, en: Boolean = false): String? {
        val a = h.advice ?: return null
        return "${seatName(h, seats)}: ${a.move.word(en)}."
    }

    fun insurance(ins: Boolean, en: Boolean = false): String = when {
        en -> if (ins) "Insurance." else "No insurance."
        else -> if (ins) "Versicherung: ja." else "Versicherung: nein."
    }

    /** Alles, was auf dem Bildschirm steht – zur Kontrolle (inkl. gelesener Karten). */
    fun full(c: CardCounter, round: RoundInfo, seats: Int, en: Boolean = false): String = buildString {
        append("Score ").append(Fmt.spokenInt(c.runningCount)).append(". ")
        append("Realer Score ").append(Fmt.spoken1(c.trueCount)).append(". ")
        append(Fmt.spokenDecks(c.decksRemainingHalf)).append(" übrig. ")
        append(bet(c)).append(' ')
        append("Vorteil ").append(Fmt.spoken1(c.edgePercent)).append(" Prozent. ")
        if (round.upcard != null) {
            append("Dealer ")
            append(round.dealer.mapNotNull { it.countedRank?.spoken }.joinToString(", "))
            append(". ")
        }
        round.insurance?.let { append(insurance(it, en)).append(' ') }
        for (h in round.hands) {
            append(seatName(h, seats)).append(": ")
            append(h.ranks.joinToString(", ") { it.spoken })
            append(", ").append(handValue(h.value))
            h.advice?.let { append(", ").append(it.move.word(en)) }
            append(". ")
        }
    }.trim()
}
