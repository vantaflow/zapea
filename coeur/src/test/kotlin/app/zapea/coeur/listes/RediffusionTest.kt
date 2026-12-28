package app.zapea.coeur.listes

import app.zapea.coeur.guide.heureXmltv
import app.zapea.coeur.secrets.Acces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RediffusionTest {
    private val debut = heureXmltv("20261227190000 +0000")!!
    private val moment = Moment(debut, debut + 90 * 60_000, debut + 10 * 3_600_000)
    private val s = debut / 1_000

    private fun m3u(
        mode: String,
        source: String? = null,
        adresse: String = "http://x.invalid/1.ts",
        fuseau: String = "Europe/Paris",
    ) = relectureM3u(adresse, mode, source, moment, fuseauDe(fuseau))

    @Test
    fun `chaque facon annoncee par une liste donne son adresse`() {
        assertEquals("http://x.invalid/1.ts?utc=$s&lutc=${s + 36_000}", m3u("shift"))
        val options = m3u("shift", adresse = "http://x.invalid/1.ts?a=1|UA=b")
        assertEquals("http://x.invalid/1.ts?a=1&utc=$s&lutc=${s + 36_000}", options)
        assertEquals("http://x.invalid/1.ts?b=$s", m3u("append", "?b=\${start}"))
        assertEquals("http://x.invalid/1.ts?a&b=$s", m3u("append", "?b={utc}", "http://x.invalid/1.ts?a"))
        assertEquals("http://x.invalid/1.ts?b=$s", m3u("append", "&b={utc}"))
        assertEquals("http://y.invalid/$s-5400.ts", m3u("default", "http://y.invalid/{utc}-{duration}.ts"))
        assertNull(m3u("default"))
        assertNull(m3u("append"))
        assertNull(m3u("flussonic", "http://y.invalid"))
        assertNull(m3u("default", "file:///etc/passwd"))
    }

    @Test
    fun `chaque repere est rempli, un inconnu refuse l'adresse`() {
        fun lu(repere: String) = m3u("default", "http://y.invalid/$repere")?.substringAfterLast('/')
        assertEquals("2026-12-27_20-00-00", lu("{Y}-{m}-{d}_{H}-{M}-{S}"))
        assertEquals("20261227200000", lu("{utc:YmdHMS}"))
        assertEquals("2026-12-27:21-30", lu("\${end:Y-m-d:H-M}"))
        assertEquals("90", lu("{duration:60}"))
        assertEquals("600", lu("{offset:60}"))
        assertEquals("${s + 5_400}-${s + 36_000}", lu("{utcend}-{timestamp}"))
        listOf("{inconnu}", "{duration:0}", "{duration:x}", "{q}").forEach { assertNull(it, lu(it)) }
    }

    @Test
    fun `un compte xtream a deux ecritures, a l'heure du serveur`() {
        val compte = CompteXtream(Acces.Xtream("x.invalid:80", "a b", "c/d"))

        fun adresse(
            fuseau: String?,
            forme: Int = 0,
            depart: Long = debut,
        ) = compte.relecture("x:7", Moment(depart, depart + 61_000, depart + 100_000, forme), fuseau)
        assertEquals("http://x.invalid:80/timeshift/a%20b/c%2Fd/2/2026-12-27:20-00/7.ts", adresse("Europe/Amsterdam"))
        assertEquals("http://x.invalid:80/timeshift/a%20b/c%2Fd/2/2026-12-27:14-00/7.ts", adresse("America/New_York"))
        listOf(null, "UTC", "Pays/Inconnu").forEach { assertEquals(adresse(null), adresse(it)) }
        val suite = "stream=7&start=2026-12-27:20-00&duration=2"
        val champs = listOf("username" to "a+b", "password" to "c%2Fd").joinToString("&") { (n, v) -> "$n=$v" }
        assertEquals("http://x.invalid:80/streaming/timeshift.php?$champs&$suite", adresse("Europe/Amsterdam", 1))
        assertNull(compte.relecture("m:|Une", moment, null))
    }

    @Test
    fun `les changements d'heure sont suivis`() {
        val compte = CompteXtream(Acces.Xtream("x.invalid", "a", "b"))
        val heures =
            mapOf(
                "20260329005900 +0000" to "2026-03-29:01-59",
                "20260329010000 +0000" to "2026-03-29:03-00",
                "20261025005900 +0000" to "2026-10-25:02-59",
                "20261025020000 +0000" to "2026-10-25:03-00",
                "20261231233000 +0000" to "2027-01-01:00-30",
            )
        heures.forEach { (instant, attendue) ->
            val depart = heureXmltv(instant)!!
            val adresse = compte.relecture("x:7", Moment(depart, depart + 60_000, depart + 60_000), "Europe/Paris")
            assertEquals("http://x.invalid/timeshift/a/b/1/$attendue/7.ts", adresse)
        }
    }
}
