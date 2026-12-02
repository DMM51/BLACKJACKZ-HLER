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

/** Leicht überlappende Karten (Casino-Stil) und seitlich geneigtes Handy. */
class OverlapAndRollTest {
    private fun load(n: String): Pair<ArgbImage, Float> {
        val io = Class.forName("javax.imageio.ImageIO")
        val img = io.getMethod("read", java.io.InputStream::class.java).invoke(null, javaClass.getResourceAsStream("/scenes/scene_$n.jpg"))!!
        val w = img.javaClass.getMethod("getWidth").invoke(img) as Int
        val h = img.javaClass.getMethod("getHeight").invoke(img) as Int
        val px = img.javaClass.getMethod(
            "getRGB", Int::class.java, Int::class.java, Int::class.java, Int::class.java, IntArray::class.java, Int::class.java, Int::class.java,
        ).invoke(img, 0, 0, w, h, null, 0, w) as IntArray
        val json = javaClass.getResourceAsStream("/scenes/scene_$n.json")!!.bufferedReader().readText()
        return ArgbImage(w, h, px) to Regex("\"tilt\": ([0-9.]+)").find(json)!!.groupValues[1].toFloat()
    }

    @Test
    fun overlappingCardsAreSeparated() {
        val (img, pitch) = load("4003")
        val f = CardFinder()
        repeat(2) { f.find(img, TableView.of(img.w, img.h, pitch)) } // Kartengrösse lernen
        val cards = f.find(img, TableView.of(img.w, img.h, pitch))
        fun at(x: Float, y: Float) = cards.minByOrNull { kotlin.math.hypot(it.quad.center.x - x, it.quad.center.y - y) }
            ?.takeIf { kotlin.math.hypot(it.quad.center.x - x, it.quad.center.y - y) < it.longSide * 0.4f }
        // drei Paare, je eine Karte leicht über der anderen
        assertTrue("überlappende Karten gefunden: ${cards.count { it.group >= 0 }}", cards.count { it.group >= 0 } >= 6)
        // die oberen Karten werden ganz gelesen
        assertEquals(Rank.THREE, at(929f, 934f)?.read?.rank)
        assertEquals(Rank.TWO, at(585f, 990f)?.read?.rank)
        assertEquals(Rank.TEN, at(236f, 953f)?.read?.rank?.valueClass)
    }

    @Test
    fun rollIsCalibrated() {
        // Karten auf dem Tisch, Handy 40° geneigt und 20° zur Seite gedreht
        val truth = TableView.of(1080, 1920, 40f, rollDeg = 20f)
        val quads = listOf(Pt(-0.2f, 1.2f), Pt(0.1f, 1.0f), Pt(0.25f, 1.4f), Pt(-0.05f, 1.6f)).mapIndexed { i, c ->
            val a = i * 0.5f
            val hw = 0.0315f
            val hl = 0.044f
            val ca = kotlin.math.cos(a)
            val sa = kotlin.math.sin(a)
            Quad(
                listOf(Pt(-hw, -hl), Pt(hw, -hl), Pt(hw, hl), Pt(-hw, hl)).map { p ->
                    truth.toImage(c.x + p.x * ca - p.y * sa, c.y + p.x * sa + p.y * ca)!!
                },
            )
        }
        val cal = TableView.calibrate(TableView.of(1080, 1920, 48f), quads)
        assertEquals(20f, cal.rollDeg, 1.5f)
        assertEquals(40f, cal.pitchDeg, 1.5f)
    }
}

/** Jetons, Tischaufdruck und weisse Schilder mit Schrift dürfen nicht als Karten zählen. */
class NotACardTest {
    @Test
    fun clutterIsNotCounted() {
        for (n in listOf("8016", "8001")) {
            val io = Class.forName("javax.imageio.ImageIO")
            val img = io.getMethod("read", java.io.InputStream::class.java).invoke(null, javaClass.getResourceAsStream("/scenes/scene_$n.jpg"))!!
            val w = img.javaClass.getMethod("getWidth").invoke(img) as Int
            val h = img.javaClass.getMethod("getHeight").invoke(img) as Int
            val px = img.javaClass.getMethod(
                "getRGB", Int::class.java, Int::class.java, Int::class.java, Int::class.java, IntArray::class.java, Int::class.java, Int::class.java,
            ).invoke(img, 0, 0, w, h, null, 0, w) as IntArray
            val json = javaClass.getResourceAsStream("/scenes/scene_$n.json")!!.bufferedReader().readText()
            val pitch = Regex("\"tilt\": ([0-9.]+)").find(json)!!.groupValues[1].toFloat()
            val gts = Regex("\"x\": ([-0-9.e]+), \"y\": ([-0-9.e]+)").findAll(json).map { Pt(it.groupValues[1].toFloat(), it.groupValues[2].toFloat()) }.toList()
            val cards = CardFinder().find(ArgbImage(w, h, px), TableView.of(w, h, pitch))
            for (c in cards) {
                if (c.read.rank == null || c.read.conf < Fusion.MIN_VOTE) continue
                assertTrue("Scene $n: ${c.read.rank} bei ${c.quad.center} ist keine echte Karte", gts.any { it.dist(c.quad.center) < c.longSide * 0.6f })
            }
        }
    }
}
