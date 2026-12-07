package ch.suarez.bjzaehler.core

/**
 * Merkt sich die Tipps und meldet, wo sich ein Tipp geändert hat, obwohl die Karten dieser Hand
 * gleich geblieben sind – also weil sich der Zählstand geändert hat (z. B. ein anderer Spieler
 * hat gezogen). So kann die Anzeige den Wechsel sichtbar machen.
 */
class TipWatch {

    private var last: Map<Target, Pair<List<Rank>, Move>> = emptyMap()
    private var lastInsurance: Boolean? = null

    data class Change(val target: Target, val from: Move, val to: Move)

    /** Neue Tipps übernehmen; zurück kommen die Hände, deren Tipp nur wegen des Zählstands gewechselt hat. */
    fun update(g: PlayGame): List<Change> {
        val now = HashMap<Target, Pair<List<Rank>, Move>>()
        for (t in g.tips()) {
            val m = t.advice?.move ?: continue
            if (t.outcome != null) continue
            now[t.target] = t.cards to m
        }
        val out = ArrayList<Change>()
        for ((target, cur) in now) {
            val old = last[target] ?: continue
            if (old.first != cur.first || old.second == cur.second) continue
            if (cur.second == Move.BUST || cur.second == Move.BLACKJACK) continue
            out += Change(target, old.second, cur.second)
        }
        last = now
        return out.sortedBy { it.target.seat * 10 + it.target.hand }
    }

    /** Versicherung hat gewechselt (ja ↔ nein)? Liefert den neuen Wert, sonst null. */
    fun insuranceChange(g: PlayGame): Boolean? {
        val ins = g.insurance
        val old = lastInsurance
        lastInsurance = ins
        return if (ins != null && old != null && ins != old) ins else null
    }
}
