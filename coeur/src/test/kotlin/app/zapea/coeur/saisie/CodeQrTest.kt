package app.zapea.coeur.saisie

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.random.Random

/** Relu par un lecteur écrit par d'autres, utilisé dans ce test seulement. */
class CodeQrTest {
    private fun relire(
        modules: Array<BooleanArray>,
        echelle: Int = 6,
        droit: Boolean = false,
    ): String? {
        val cote = (modules.size + 8) * echelle
        val points =
            IntArray(cote * cote) { i ->
                val ligne = modules.getOrNull(i / cote / echelle - 4)
                if (ligne?.getOrNull(i % cote / echelle - 4) == true) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
        val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(cote, cote, points)))
        val conseil = if (droit) DecodeHintType.PURE_BARCODE else DecodeHintType.TRY_HARDER
        return try {
            QRCodeReader().decode(image, mapOf(conseil to true)).text
        } catch (_: ReaderException) {
            null
        }
    }

    @Test
    fun `les adresses de toutes tailles sont relues`() {
        val longue = "http://255.255.255.255:65535/#123456"
        val limites = listOf("http://10.0.0.1:1/#000000", longue, "x".repeat(QR_MAX))
        val hasard = Random(3)
        val adresses =
            List(600) {
                val (a, b) = List(2) { hasard.nextInt(256) }
                "http://192.168.$a.$b:${hasard.nextInt(65_536)}/#${hasard.nextInt(100_000, 1_000_000)}"
            }
        val faux = (limites + adresses).filter { relire(codeQr(it), droit = true) != it }
        assertEquals("codes faux", emptyList<String>(), faux)
        // Un téléphone bouge : il suffit que le code soit repéré à l'une de ces distances.
        val illisibles = (limites + adresses).filter { t -> listOf(3, 4, 6, 9).none { relire(codeQr(t), it) == t } }
        assertEquals("codes introuvables", emptyList<String>(), illisibles)
    }

    @Test
    fun `une image un peu abimee est encore lue`() {
        val modules = codeQr("http://192.168.1.20:40123/#482193")
        for (y in 12..14) for (x in 12..15) modules[y][x] = !modules[y][x]
        assertEquals("http://192.168.1.20:40123/#482193", relire(modules))
    }

    @Test
    fun `un texte trop long est refuse`() {
        assertThrows(IllegalArgumentException::class.java) { codeQr("x".repeat(QR_MAX + 1)) }
    }
}
