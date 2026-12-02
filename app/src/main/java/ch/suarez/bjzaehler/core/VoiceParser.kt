package ch.suarez.bjzaehler.core

/** Ein gesprochener Befehl. */
sealed class VoiceCmd {
    data class Card(val rank: Rank) : VoiceCmd()
    data class Seat(val n: Int) : VoiceCmd()
    object Next : VoiceCmd()
    object Done : VoiceCmd()
    object Split : VoiceCmd()
    object Undo : VoiceCmd()
    object Dealer : VoiceCmd()
}

/**
 * Wandelt erkannte Sprache in Befehle um: Kartenwerte ("sieben", "7", "Bube", "Ass"),
 * mehrere hintereinander ("sieben acht zehn" oder "78"), dazu "weiter", "fertig", "Split",
 * "zurück", "Dealer" und "Platz 3".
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

    private val seatNumbers = mapOf(
        "eins" to 1, "einer" to 1, "zwei" to 2, "zwo" to 2, "drei" to 3, "vier" to 4,
        "fuenf" to 5, "funf" to 5, "sechs" to 6, "sieben" to 7,
    )

    private val next = setOf("weiter", "stehen", "steh", "stehe", "stand", "naechster", "naechste", "stopp", "stop", "bleiben", "bleibe", "next")
    private val done = setOf("fertig", "ende", "done", "finish")
    private val split = setOf("split", "splitten", "splitte", "splitt", "teilen", "teile")
    private val undo = setOf("zurueck", "rueckgaengig", "undo", "falsch")
    private val dealer = setOf("dealer", "dieler", "diller", "bank", "croupier")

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

    fun parse(text: String): List<VoiceCmd> {
        val toks = normalize(text)
        val out = ArrayList<VoiceCmd>()
        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            // "Platz 3" / "Platz drei"
            if (t == "platz" && i + 1 < toks.size) {
                val n = toks[i + 1].toIntOrNull() ?: seatNumbers[toks[i + 1]]
                if (n != null && n in 1..PlayGame.MAX_SEATS) {
                    out += VoiceCmd.Seat(n)
                    i += 2
                    continue
                }
            }
            when {
                t in next -> out += VoiceCmd.Next
                t in done -> out += VoiceCmd.Done
                t in split -> out += VoiceCmd.Split
                t in undo -> out += VoiceCmd.Undo
                t in dealer -> out += VoiceCmd.Dealer
                t.all { it.isDigit() } -> digits(t).forEach { out += VoiceCmd.Card(it) }
                else -> cards[t]?.let { out += VoiceCmd.Card(it) }
            }
            i++
        }
        return out
    }
}
