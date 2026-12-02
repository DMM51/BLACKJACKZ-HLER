package ch.suarez.bjzaehler.core

/**
 * Wandelt erkannte Sprache in Karten um: "sieben", "7", "Bube", "Dame", "König", "Ass",
 * auch mehrere hintereinander ("sieben acht zehn" oder "78"). Andere Wörter werden ignoriert.
 */
object VoiceParser {

    private val cards = mapOf(
        "zwei" to Rank.TWO, "zwo" to Rank.TWO, "two" to Rank.TWO,
        "drei" to Rank.THREE, "three" to Rank.THREE,
        "vier" to Rank.FOUR, "four" to Rank.FOUR,
        "fuenf" to Rank.FIVE, "funf" to Rank.FIVE, "five" to Rank.FIVE,
        "sechs" to Rank.SIX, "six" to Rank.SIX,
        "sieben" to Rank.SEVEN, "siebn" to Rank.SEVEN, "seven" to Rank.SEVEN,
        "acht" to Rank.EIGHT, "eight" to Rank.EIGHT,
        "neun" to Rank.NINE, "nine" to Rank.NINE,
        "zehn" to Rank.TEN, "ten" to Rank.TEN,
        "bube" to Rank.TEN, "buben" to Rank.TEN, "jack" to Rank.TEN,
        "dame" to Rank.TEN, "queen" to Rank.TEN,
        "koenig" to Rank.TEN, "konig" to Rank.TEN, "king" to Rank.TEN,
        "bild" to Rank.TEN,
        "ass" to Rank.ACE, "as" to Rank.ACE, "ace" to Rank.ACE, "eins" to Rank.ACE, "elf" to Rank.ACE,
    )

    fun normalize(text: String): List<String> {
        val s = text.lowercase()
            .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            // Ziffern und Buchstaben trennen ("7er" → "7 er")
            .replace(Regex("(?<=\\d)(?=\\p{L})|(?<=\\p{L})(?=\\d)"), " ")
            .replace(Regex("[^a-z0-9 ]"), " ")
        return s.split(' ').filter { it.isNotBlank() }
    }

    /** Ziffernfolge in Karten: "10" = Zehn, "11"/"1" = Ass, sonst einzelne Ziffern ("78" → 7, 8). */
    private fun digits(tok: String): List<Rank> {
        if (tok == "10") return listOf(Rank.TEN)
        if (tok == "11" || tok == "1") return listOf(Rank.ACE)
        val out = ArrayList<Rank>()
        var i = 0
        while (i < tok.length) {
            if (tok.startsWith("10", i)) {
                out += Rank.TEN
                i += 2
                continue
            }
            when (val d = tok[i] - '0') {
                1 -> out += Rank.ACE
                in 2..9 -> out += Rank.ofPips(d)!!
            }
            i++
        }
        return out
    }

    /** Alle Karten im Satz, in der gesagten Reihenfolge. */
    fun parse(text: String): List<Rank> {
        val out = ArrayList<Rank>()
        for (t in normalize(text)) {
            if (t.all { it.isDigit() }) out += digits(t) else cards[t]?.let { out += it }
        }
        return out
    }
}
