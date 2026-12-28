package app.zapea.coeur.listes

import app.zapea.coeur.secrets.Acces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AbonnementTest {
    private fun compte(
        serveur: String,
        utilisateur: String = "Moi",
        motDePasse: String = "a",
    ) = repereAbonnement(Acces.Xtream(serveur, utilisateur, motDePasse))

    /** Lien d'un fournisseur ; coupé, pour ne pas ressembler à un vrai dans le dépôt. */
    private fun lien(
        page: String,
        utilisateur: String = "Moi",
    ) = repereAbonnement(Acces.M3u("$page?user" + "name=$utilisateur&pass" + "word=a&type=m3u_plus"))

    @Test
    fun `le meme compte se reconnait, quelle que soit l'ecriture du serveur`() {
        val attendu = compte("http://tele.invalid")
        assertNotNull(attendu)
        listOf(
            "tele.invalid",
            "https://tele.invalid",
            "http://tele.invalid:8080",
            " TELE.invalid:80/sous/ ",
            "http://tele.invalid/player_api.php?a=b",
            "tele.invalid/x?vers=http://autre.invalid",
        ).forEach { assertEquals(it, attendu, compte(it)) }
        assertEquals("mot de passe changé", attendu, compte("tele.invalid", motDePasse = "b"))
    }

    @Test
    fun `une liste et le lien du meme compte se reconnaissent`() {
        val attendu = compte("tele.invalid")
        assertNotNull(attendu)
        assertEquals(attendu, lien("http://tele.invalid:8080/get.php"))
        assertEquals(attendu, lien("https://Tele.invalid/telecharger/liste.m3u"))
        assertEquals(compte("tele.invalid", "moi & toi"), lien("http://tele.invalid/get.php", "moi+%26+toi"))
    }

    @Test
    fun `un autre utilisateur ou un autre serveur est un autre abonnement`() {
        val mien = compte("tele.invalid")
        assertNotEquals(mien, compte("tele.invalid", "Toi"))
        assertNotEquals("majuscules comprises", mien, compte("tele.invalid", "moi"))
        assertNotEquals(mien, compte("autre.invalid"))
        assertNotEquals(mien, lien("http://tele.invalid/get.php", "Toi"))
        assertNotEquals(compte("[2001:db8::1]:80"), compte("[2001:db8::2]:80"))
    }

    @Test
    fun `une autre liste se reconnait a son adresse, un fichier a rien`() {
        val adresse = repereAbonnement(Acces.M3u("http://tele.invalid/a.m3u"))
        assertNotNull(adresse)
        assertEquals(adresse, repereAbonnement(Acces.M3u(" http://tele.invalid/a.m3u#debut ")))
        assertNotEquals(adresse, repereAbonnement(Acces.M3u("http://tele.invalid/b.m3u")))
        assertNull(repereAbonnement(Acces.Fichier))
    }

    @Test
    fun `deux abonnements sont egaux par leur cle, et n'en disent rien`() {
        val deux = Abonnement("cle-secrete", 2)
        assertEquals(deux, Abonnement("cle-secrete", 1))
        assertEquals(deux.hashCode(), Abonnement("cle-secrete", 1).hashCode())
        assertNotEquals(deux, Abonnement("autre", 2))
        assertFalse("$deux", "$deux".contains("secrete"))
    }
}
