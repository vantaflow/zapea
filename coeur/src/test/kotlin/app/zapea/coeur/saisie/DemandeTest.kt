package app.zapea.coeur.saisie

import app.zapea.coeur.secrets.Acces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class DemandeTest {
    private fun lire(texte: String) = lireDemande(texte.toByteArray(Charsets.ISO_8859_1).inputStream())

    private fun refus(texte: String) = assertThrows(texte.take(60), Refus::class.java) { lire(texte) }.etat

    @Test
    fun `une requete ordinaire est lue`() {
        val enTetes = "Host: 192.168.1.2:80\r\nX-Code:  482193 \r\nContent-Length: 12\r\n\r\n"
        val demande = lire("POST /liste HTTP/1.1\r\n$enTetes")
        assertEquals("POST" to "/liste", demande.methode to demande.chemin)
        assertEquals("482193", demande.enTete("x-code"))
        assertEquals(12, demande.longueur())
    }

    @Test
    fun `toute requete mal formee est refusee`() {
        val debut = "GET / HTTP/1.1\r\n"
        listOf(
            "",
            "\u0000\u0001\u0002\r\n\r\n",
            "GET /\r\n\r\n",
            "GET / HTTP/2.0\r\n\r\n",
            "GET http://x.invalid/ HTTP/1.1\r\n\r\n",
            "GET /../a HTTP/1.1\r\n\r\n",
            "GET /a%2e HTTP/1.1\r\n\r\n",
            "${debut}sans deux points\r\n\r\n",
            "${debut}Host : a\r\n\r\n",
            "$debut suite: a\r\n\r\n",
            "${debut}Host: a\r\nhost: b\r\n\r\n",
            "${debut}Content-Length: 1\r\nContent-Length: 1\r\n\r\n",
            "${debut}Transfer-Encoding: chunked\r\n\r\n",
            "${debut}Host: a\r\n",
        ).forEach { assertEquals(it, 400, refus(it)) }
    }

    @Test
    fun `les tailles sont bornees`() {
        val debut = "GET / HTTP/1.1\r\n"
        assertEquals(431, refus("GET /" + "a".repeat(5_000)))
        assertEquals(431, refus(debut + "A: b\r\n".repeat(66)))
        assertEquals(431, refus(debut + "A: " + "b".repeat(9_000)))
        assertEquals(431, refus(debut + ("A: " + "b".repeat(6_000) + "\r\n").repeat(3)))
    }

    @Test
    fun `la longueur du corps doit etre un nombre raisonnable`() {
        fun longueur(texte: String) = lire("POST /a HTTP/1.1\r\n$texte\r\n\r\n")
        assertEquals(411, assertThrows(Refus::class.java) { longueur("A: b").longueur() }.etat)
        listOf("-1", "abc", "1.5", "9".repeat(30), "").forEach {
            assertEquals(it, 400, assertThrows(Refus::class.java) { longueur("Content-Length: $it").longueur() }.etat)
        }
    }

    @Test
    fun `seule notre page peut envoyer`() {
        fun vient(enTetes: String) = lire("GET / HTTP/1.1\r\n$enTetes\r\n\r\n").vientDe("192.168.1.2:4000")
        assertTrue(vient("Host: 192.168.1.2:4000"))
        assertTrue(vient("Host: 192.168.1.2:4000\r\nOrigin: http://192.168.1.2:4000"))
        listOf("http://192.168.1.2:4001", "http://ailleurs.invalid", "null", "").forEach {
            assertFalse(it, vient("Host: 192.168.1.2:4000\r\nOrigin: $it"))
        }
        assertFalse(vient("Host: ailleurs.invalid"))
        assertFalse(vient("A: b"))
    }

    @Test
    fun `les champs envoyes deviennent un acces`() {
        val m3u = lireFormulaire("type=M3U&adresse=x.invalid%2Fl%3Fa%3D%C3%A9+b") as Acces.M3u
        assertEquals("http://x.invalid/l?a=é b", m3u.adresse)
        val xtream = lireFormulaire("type=XTREAM&serveur=x.invalid&utilisateur=moi&code=a%26b%2B") as Acces.Xtream
        assertEquals(listOf("x.invalid", "moi", "a&b+"), listOf(xtream.serveur, xtream.utilisateur, xtream.motDePasse))
    }

    @Test
    fun `les champs douteux sont refuses`() {
        listOf(
            "",
            "type=M3U",
            "type=AUTRE&adresse=a",
            "type=M3U&adresse=%zz",
            "type=M3U&adresse=a%00b",
            "type=M3U&adresse=a%0Ab",
            "type=M3U&adresse=a&adresse=b",
            "type=M3U&adresse=a&inconnu=b",
            "type=XTREAM&serveur=a&utilisateur=b",
            "type=XTREAM&serveur=a&utilisateur=b&code=" + "c".repeat(501),
        ).forEach { assertNull(it, lireFormulaire(it)) }
    }

    @Test
    fun `seules les adresses de la maison sont proposees, cable d'abord`() {
        fun ip(texte: String) = InetAddress.getByName(texte)
        val cartes =
            listOf(
                Carte("p2p0", listOf(ip("192.168.49.1"))),
                Carte("rmnet0", listOf(ip("10.1.1.1")), directe = true),
                Carte("rmnet_data1", listOf(ip("10.1.1.2"))),
                Carte("tun0", listOf(ip("10.8.0.2")), directe = true),
                Carte("wlan0", listOf(ip("fe80::1"), ip("192.168.1.20"))),
                Carte("br0", listOf(ip("172.16.0.5"))),
                Carte("eth0", listOf(ip("192.168.1.10"))),
                Carte("eth1", listOf(ip("192.168.2.10")), active = false),
                Carte("eth2", listOf(ip("203.0.113.5"))),
            )
        val attendues = listOf("192.168.1.10", "192.168.1.20", "172.16.0.5", "192.168.49.1")
        assertEquals(attendues, adressesLocales(cartes).map { it.hostAddress })
        assertEquals(emptyList<InetAddress>(), adressesLocales(emptyList()))
    }
}
