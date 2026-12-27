package app.zapea.coeur.saisie

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.random.Random

/** Relu par un lecteur écrit par d'autres, utilisé dans ce test seulement. */
class CodeQrTest {
    private fun relire(modules: Array<BooleanArray>): String {
        val echelle = 6
        val cote = (modules.size + 8) * echelle
        val points =
            IntArray(cote * cote) { i ->
                val ligne = modules.getOrNull(i / cote / echelle - 4)
                if (ligne?.getOrNull(i % cote / echelle - 4) == true) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
        val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(cote, cote, points)))
        val lu = QRCodeReader().decode(image, mapOf(DecodeHintType.TRY_HARDER to true))
        assertEquals(BarcodeFormat.QR_CODE, lu.barcodeFormat)
        return lu.text
    }

    @Test
    fun `les adresses de toutes tailles sont relues`() {
        val longue = "http://255.255.255.255:65535/#123456"
        val limites = listOf("http://10.0.0.1:1/#000000", longue, "x".repeat(QR_MAX))
        val hasard = Random(3)
        val adresses =
            List(200) {
                val (a, b) = List(2) { hasard.nextInt(256) }
                "http://192.168.$a.$b:${hasard.nextInt(65_536)}/#${hasard.nextInt(100_000, 1_000_000)}"
            }
        val illisibles = (limites + adresses).filter { runCatching { relire(codeQr(it)) }.getOrNull() != it }
        assertEquals(emptyList<String>(), illisibles)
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
