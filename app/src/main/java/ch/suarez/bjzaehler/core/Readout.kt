package ch.suarez.bjzaehler.core

/** Kurze Texte für die Anzeige und den Screenreader (Deutsch). */
object Readout {

    /** "soft 17" oder "16" */
    fun handValue(v: HandValue): String = if (v.soft && v.total < 21) "soft ${v.total}" else "${v.total}"

    fun insurance(ins: Boolean, en: Boolean = false): String = when {
        en -> if (ins) "Insurance." else "No insurance."
        else -> if (ins) "Versicherung: ja." else "Versicherung: nein."
    }
}
