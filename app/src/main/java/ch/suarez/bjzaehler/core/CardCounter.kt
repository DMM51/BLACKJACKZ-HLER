package ch.suarez.bjzaehler.core

import kotlin.math.floor
import kotlin.math.max

/** Ein gezählter Eintrag (Karte von der Kamera oder manuelle Eingabe). */
data class CountEntry(
    val id: Long,
    val label: String,
    val value: Int,
    val fromCamera: Boolean,
)

/**
 * Hi-Lo-Zähler: Running Count, True Count, Restdecks, Einsatz- und Vorteil-Schätzung.
 */
class CardCounter(decks: Int = 6) {

    var decks: Int = decks.coerceIn(MIN_DECKS, MAX_DECKS)
        set(value) {
            field = value.coerceIn(MIN_DECKS, MAX_DECKS)
        }

    private val entries = ArrayList<CountEntry>()
    private var nextId = 1L

    val runningCount: Int get() = entries.sumOf { it.value }
    val cardsSeen: Int get() = entries.size

    /** Geschätzte Restdecks (mindestens ein halbes Deck, damit der True Count nicht explodiert). */
    val decksRemaining: Double get() = max((decks * 52 - cardsSeen) / 52.0, 0.5)

    val trueCount: Double get() = runningCount / decksRemaining

    /** Restdecks auf halbe Decks gerundet (so schätzt man sie am Tisch). */
    val decksRemainingHalf: Double get() = max(0.5, kotlin.math.round(decksRemaining * 2.0) / 2.0)

    /** Empfohlene Einsatz-Einheiten: True Count (abgerundet) minus 1, mindestens 1. */
    val betUnits: Int get() = max(1, floor(trueCount).toInt() - 1)

    /** Grobe Schätzung des Spielervorteils in Prozent (ca. −0,5 % + 0,5 % pro True-Count-Punkt). */
    val edgePercent: Double get() = -0.5 + 0.5 * trueCount

    fun add(label: String, value: Int, fromCamera: Boolean): CountEntry {
        val e = CountEntry(nextId++, label, value, fromCamera)
        entries += e
        return e
    }

    fun addRank(rank: Rank, fromCamera: Boolean): CountEntry =
        add(rank.label, rank.hiLo, fromCamera)

    /** Korrigiert eine bereits gezählte Karte (z. B. wenn die Kamera sie zuerst falsch gelesen hat). */
    fun correct(id: Long, rank: Rank): Boolean {
        val i = entries.indexOfFirst { it.id == id }
        if (i < 0) return false
        entries[i] = entries[i].copy(label = rank.label, value = rank.hiLo)
        return true
    }

    fun undo(): CountEntry? = if (entries.isEmpty()) null else entries.removeAt(entries.lastIndex)

    /** Eintrag entfernen (z. B. "war keine Karte"). */
    fun remove(id: Long): Boolean = entries.removeAll { it.id == id }

    fun entry(id: Long): CountEntry? = entries.firstOrNull { it.id == id }

    /** Entfernten Eintrag (mit derselben ID) wieder aufnehmen – für Rückgängig. */
    fun reinsert(e: CountEntry) {
        if (entries.none { it.id == e.id }) entries += e
        if (e.id >= nextId) nextId = e.id + 1
    }

    /** Jüngster Eintrag mit diesem Wert, dessen ID nicht in [exclude] ist (für alte Spielstände ohne IDs). */
    fun lastId(label: String, exclude: Set<Long> = emptySet()): Long? =
        entries.lastOrNull { it.label == label && it.id !in exclude }?.id

    fun last(): CountEntry? = entries.lastOrNull()

    fun resetShoe() {
        entries.clear()
    }

    fun recent(n: Int): List<CountEntry> = entries.takeLast(n)

    /** Kompaktes Speicherformat für SharedPreferences. */
    fun serialize(): String = buildString {
        append(decks)
        append('|')
        entries.joinTo(this, ";") { "${it.label},${it.value},${if (it.fromCamera) 1 else 0},${it.id}" }
    }

    fun restore(data: String?) {
        entries.clear()
        if (data.isNullOrBlank()) return
        val parts = data.split('|', limit = 2)
        parts[0].toIntOrNull()?.let { decks = it }
        if (parts.size < 2 || parts[1].isBlank()) return
        for (item in parts[1].split(';')) {
            val f = item.split(',')
            if (f.size < 3) continue
            val v = f[1].toIntOrNull() ?: continue
            val id = f.getOrNull(3)?.toLongOrNull()
            if (id != null && entries.none { it.id == id }) {
                entries += CountEntry(id, f[0], v, f[2] == "1")
                if (id >= nextId) nextId = id + 1
            } else {
                add(f[0], v, f[2] == "1")
            }
        }
    }

    companion object {
        const val MIN_DECKS = 1
        const val MAX_DECKS = 8
    }
}
