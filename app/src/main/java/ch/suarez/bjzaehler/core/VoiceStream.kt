package ch.suarez.bjzaehler.core

/**
 * Karten zählen, während gesprochen wird: Die Spracherkennung liefert laufend Zwischenergebnisse
 * ("sieben", "sieben acht", "sieben acht zehn" …) und am Ende das Endergebnis.
 *
 * - Zwischenergebnis: alle Karten ausser der letzten gelten sofort (die letzte kann sich noch
 *   ändern, z. B. "neun" → "neunzehn" = 9 und 10).
 * - Kurze Pause ([flush]): auch die letzte Karte gilt.
 * - Endergebnis: gilt; was vorher anders gezählt wurde, wird zurückgenommen und richtig gezählt.
 *
 * Liefert jeweils, wie viele der zuletzt gezählten Karten zurückzunehmen und welche neu zu zählen sind.
 */
class VoiceStream {

    data class Step(val undo: Int, val add: List<Rank>) {
        val isEmpty: Boolean get() = undo == 0 && add.isEmpty()

        companion object {
            val NONE = Step(0, emptyList())
        }
    }

    private val counted = ArrayList<Rank>()
    private var pending: Rank? = null

    /** Karten dieses Satzes, die schon gezählt sind. */
    val countedSoFar: List<Rank> get() = counted

    val hasPending: Boolean get() = pending != null

    fun partial(text: String): Step {
        val p = VoiceParser.parse(text)
        pending = p.lastOrNull()
        val stable = p.dropLast(1)
        // gleicher Anfang wie schon gezählt und nur kürzer (letzte Karte noch offen): nichts tun
        val k = prefix(stable)
        if (k == stable.size) return add(stable.drop(k))
        return sync(stable)
    }

    fun flush(): Step {
        val p = pending ?: return Step.NONE
        pending = null
        counted += p
        return Step(0, listOf(p))
    }

    fun final(text: String): Step {
        val s = sync(VoiceParser.parse(text))
        counted.clear()
        pending = null
        return s
    }

    /** Neuer Satz ohne Abgleich (z. B. nach einem Fehler der Erkennung). */
    fun reset() {
        counted.clear()
        pending = null
    }

    private fun prefix(target: List<Rank>): Int {
        var k = 0
        while (k < counted.size && k < target.size && counted[k] == target[k]) k++
        return k
    }

    private fun add(extra: List<Rank>): Step {
        if (extra.isEmpty()) return Step.NONE
        counted += extra
        return Step(0, extra)
    }

    private fun sync(target: List<Rank>): Step {
        val k = prefix(target)
        val undo = counted.size - k
        repeat(undo) { counted.removeAt(counted.lastIndex) }
        val extra = target.drop(k)
        counted += extra
        return Step(undo, extra)
    }
}
