package ch.suarez.bjzaehler.core

/**
 * Wandelt erkannte Sprache in Karten um: "sieben", "7", "Bube", "Dame", "König", "Ass", "1",
 * auch mehrere hintereinander ("sieben acht zehn" oder "78"). Andere Wörter werden ignoriert.
 *
 * Schnell gesprochen schreibt die Spracherkennung "neun, zehn" oft als "neunzehn" bzw. "19".
 * Solche Zehner (13–19) werden wieder in zwei Karten zerlegt: 19 = 9 und 10.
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
        "ass" to Rank.ACE, "as" to Rank.ACE, "asse" to Rank.ACE, "ace" to Rank.ACE,
        "eins" to Rank.ACE, "ains" to Rank.ACE, "elf" to Rank.ACE,
        // ähnlich klingend / Mundart
        "fier" to Rank.FOUR, "fuer" to Rank.FOUR, "zen" to Rank.TEN, "neu" to Rank.NINE,
        "zweier" to Rank.TWO, "dreier" to Rank.THREE, "vierer" to Rank.FOUR, "fuenfer" to Rank.FIVE,
        "sechser" to Rank.SIX, "siebner" to Rank.SEVEN, "siebener" to Rank.SEVEN, "achter" to Rank.EIGHT,
        "neuner" to Rank.NINE, "zehner" to Rank.TEN,
    )

    /** "dreizehn" … "neunzehn" = zwei Karten (3 und 10 … 9 und 10). */
    private val teens = mapOf(
        "dreizehn" to Rank.THREE, "vierzehn" to Rank.FOUR, "fuenfzehn" to Rank.FIVE, "funfzehn" to Rank.FIVE,
        "sechzehn" to Rank.SIX, "sechszehn" to Rank.SIX, "siebzehn" to Rank.SEVEN, "siebenzehn" to Rank.SEVEN,
        "achtzehn" to Rank.EIGHT, "neunzehn" to Rank.NINE,
    )

    fun normalize(text: String): List<String> {
        val s = text.lowercase()
            .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            // Ziffern und Buchstaben trennen ("7er" → "7 er")
            .replace(Regex("(?<=\\d)(?=\\p{L})|(?<=\\p{L})(?=\\d)"), " ")
            .replace(Regex("[^a-z0-9 ]"), " ")
        return s.split(' ').filter { it.isNotBlank() }
    }

    /**
     * Ziffernfolge in Karten, von links: "10" = Zehn, "13"–"19" = Karte und Zehn
     * (so schreibt die Erkennung "neun zehn"), sonst "1" = Ass und einzelne Ziffern ("78" → 7, 8).
     */
    private fun digits(tok: String): List<Rank> {
        val out = ArrayList<Rank>()
        var i = 0
        while (i < tok.length) {
            val d = tok[i] - '0'
            val next = if (i + 1 < tok.length) tok[i + 1] - '0' else -1
            when {
                d == 1 && next == 0 -> {
                    out += Rank.TEN
                    i += 2
                }
                d == 1 && next in 3..9 -> {
                    out += Rank.ofPips(next)!!
                    out += Rank.TEN
                    i += 2
                }
                d == 1 -> {
                    out += Rank.ACE
                    i++
                }
                d in 2..9 -> {
                    out += Rank.ofPips(d)!!
                    i++
                }
                else -> i++
            }
        }
        return out
    }

    /** Alle Karten im Satz, in der gesagten Reihenfolge. */
    fun parse(text: String): List<Rank> {
        val out = ArrayList<Rank>()
        for (t in normalize(text)) {
            when {
                t.all { it.isDigit() } -> out += digits(t)
                t in teens -> {
                    out += teens.getValue(t)
                    out += Rank.TEN
                }
                else -> cards[t]?.let { out += it }
            }
        }
        return out
    }
}
