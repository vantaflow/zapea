package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.secrets.Acces
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Un abonnement ajouté deux fois ne donne pas deux fois plus de vidéos. */
@RunWith(AndroidJUnit4::class)
class AbonnementsTest : EssaiBase() {
    private val compte = Acces.Xtream("tele.invalid", "quelquun", "code")

    private suspend fun ajouter(acces: Acces) = donnees.ajouterListe("Liste", acces)

    private suspend fun permises(liste: Long) = donnees.abonnement(liste).permises

    @Test
    fun deuxListesDuMemeAbonnementOntLeMemeNombre() =
        runBlocking {
            val suite = listOf("username" to "quelquun", "password" to "code").joinToString("&") { (a, b) -> "$a=$b" }
            val memes =
                listOf(
                    compte,
                    Acces.Xtream("http://TELE.invalid:8080/", "quelquun", "ancien code"),
                    Acces.M3u("http://tele.invalid/get.php?$suite"),
                ).map { ajouter(it) }
            val autres =
                listOf(
                    Acces.Xtream("tele.invalid", "une autre", "code"),
                    Acces.M3u("http://tele.invalid/liste.m3u"),
                    Acces.Fichier,
                    Acces.Fichier,
                ).map { ajouter(it) }
            assertEquals(1, memes.map { donnees.abonnement(it) }.toSet().size)
            assertEquals(5, (memes + autres).map { donnees.abonnement(it) }.toSet().size)
            assertEquals(List(7) { 1 }, (memes + autres).map { permises(it) })

            donnees.noterConnexions(compte, 3)
            assertEquals(listOf(3, 3, 3), memes.map { permises(it) })
            assertEquals(List(4) { 1 }, autres.map { permises(it) })
            // Ajoutée ensuite, elle sait déjà ; oublié, le nombre l'est partout.
            assertEquals(3, permises(ajouter(compte)))
            donnees.noterConnexions(compte, null)
            assertEquals(listOf(1, 1, 1), memes.map { permises(it) })
        }

    @Test
    fun changerDeCompteOublieLeNombreEtUneReponseEnRetardNeLeRendPas() =
        runBlocking {
            val une = ajouter(compte)
            val deux = ajouter(compte)
            donnees.noterConnexions(compte, 4)
            donnees.remplacerAcces(une, Acces.Xtream("tele.invalid", "une autre", "code"))
            assertEquals(listOf(1, 4), listOf(une, deux).map { permises(it) })
            donnees.noterConnexions(compte, 2)
            assertEquals(listOf(1, 2), listOf(une, deux).map { permises(it) })
        }

    /** L'empreinte change à chaque ouverture : trouvée quelque part, elle ne servirait à rien. */
    @Test
    fun lAbonnementNeLaisseAucuneTrace() =
        runBlocking {
            val utilisateur = "Quelquun${System.nanoTime()}"
            val liste = ajouter(Acces.Xtream("tele.invalid", utilisateur, "code"))
            donnees.noterConnexions(donnees.acces(liste)!!, 2)
            val avant = donnees.abonnement(liste)
            assertFalse("$avant", "$avant".contains(utilisateur))
            verifierAucuneTrace(contexte, utilisateur)
            rouvrir()
            assertNotEquals(avant, donnees.abonnement(liste))
            assertEquals(2, permises(liste))
        }

    @Test
    fun uneChaineDitSaListeTantQuElleExiste() =
        runBlocking {
            val liste = ajouter(Acces.Fichier)
            donnees.importer(liste, chaines(2))
            val chaine = donnees.chaines(liste, 0, 1).single().id
            assertEquals(liste, donnees.listeDe(chaine))
            donnees.importer(liste, chaines(1))
            assertNull(donnees.listeDe(chaine))
        }
}
