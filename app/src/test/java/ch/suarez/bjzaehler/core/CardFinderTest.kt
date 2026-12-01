package ch.suarez.bjzaehler.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/**
 * Ganzkarten-Erkennung auf synthetischen Schrägansichten (Lochkamera, 28–62° Neigung):
 * jede Karte wird als ganze Karte gefunden und richtig gelesen.
 */
class CardFinderTest {
    private data class Gt(val rank: Int, val x: Float, val y: Float)

    private fun scene(n: String): Triple<ArgbImage, Float, List<Gt>> {
        // javax.imageio fehlt im Android-Klassenpfad, ist aber in der Test-JVM vorhanden -> per Reflexion
        val io = Class.forName("javax.imageio.ImageIO")
        val img = io.getMethod("read", java.io.InputStream::class.java).invoke(null, javaClass.getResourceAsStream("/scenes/scene_$n.jpg"))!!
        val w = img.javaClass.getMethod("getWidth").invoke(img) as Int
        val h = img.javaClass.getMethod("getHeight").invoke(img) as Int
        val px = img.javaClass.getMethod(
            "getRGB", Int::class.java, Int::class.java, Int::class.java, Int::class.java, IntArray::class.java, Int::class.java, Int::class.java,
        ).invoke(img, 0, 0, w, h, null, 0, w) as IntArray
        val json = javaClass.getResourceAsStream("/scenes/scene_$n.json")!!.bufferedReader().readText()
        val tilt = Regex("\"tilt\": ([0-9.]+)").find(json)!!.groupValues[1].toFloat()
        val cards = Regex("\"rank\": (\\d+), \"suit\": \"\\w\", \"tx\": [-0-9.e]+, \"ty\": [-0-9.e]+, \"x\": ([-0-9.e]+), \"y\": ([-0-9.e]+)")
            .findAll(json).map { Gt(it.groupValues[1].toInt(), it.groupValues[2].toFloat(), it.groupValues[3].toFloat()) }.toList()
        return Triple(ArgbImage(w, h, px), tilt, cards)
    }

    private fun expected(r: Int): Rank? = when (r) {
        0 -> null
        1 -> Rank.ACE
        in 2..10 -> Rank.ofPips(r)
        else -> Rank.TEN
    }

    @Test
    fun findsAndReadsWholeCards() {
        var total = 0
        var found = 0
        var right = 0
        var wrong = 0
        for (n in listOf("005", "014", "031")) {
            val (img, pitch, gts) = scene(n)
            // Sensor absichtlich 6° daneben: der Feinabgleich muss das ausgleichen
            val cards = CardFinder().find(img, TableView.of(img.w, img.h, pitch + 6f))
            for (g in gts) {
                total++
                val c = cards.firstOrNull { hypot(it.quad.center.x - g.x, it.quad.center.y - g.y) < it.longSide * 0.45f } ?: continue
                found++
                val want = expected(g.rank)
                if (want == null) {
                    if (c.read.side == CardSide.DOWN) right++ else wrong++
                } else if (c.read.rank?.valueClass == want.valueClass) {
                    right++
                } else if (c.read.rank != null && c.read.conf >= Fusion.MIN_VOTE) {
                    wrong++
                }
            }
            // keine erfundenen Karten
            for (c in cards) assertTrue(gts.any { hypot(c.quad.center.x - it.x, c.quad.center.y - it.y) < c.longSide * 0.6f })
        }
        assertTrue("gefunden $found von $total", found >= total * 0.9)
        assertTrue("richtig $right von $found", right >= found * 0.85)
        assertEquals("sicher falsch gelesen", 0, wrong)
    }
}
