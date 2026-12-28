package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.listes.Bilan
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GestionListesTest : EssaiListes() {
    private fun m3u(vararg chaines: String) =
        chaines.joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1,${it.substringBefore('=')}\n${it.substringAfter('=')}" }

    private fun acces(chemin: String) = Acces.M3u("http://localhost:${http.port}$chemin")

    private suspend fun ajouter(
        nom: String,
        contenu: String,
    ): Long {
        reponses["/$nom"] = { texte(contenu) }
        assertTrue(importateur.ajouter(nom, acces("/$nom")) is Bilan.Reussi)
        return donnees.listes().last().id
    }

    @Test
    fun annulerPendantLEcritureNeLaisseAucuneListe() =
        runBlocking {
            reponses["/a"] = { texte(m3u("A=http://x.invalid/a")) }
            val avant = donnees.changements.value
            val ajout = launch(Dispatchers.Default, CoroutineStart.LAZY) { importateur.ajouter("Une", acces("/a")) }
            // Sans fil d'exécution propre : annule à l'instant où la ligne est écrite, avant que son numéro soit rendu.
            launch(Dispatchers.Unconfined) {
                donnees.changements.first { it != avant }
                ajout.cancel()
            }
            ajout.join()
            assertTrue(ajout.isCancelled)
            assertTrue(donnees.listes().isEmpty())
        }

    @Test
    fun douzeListesSeGerentSansSeGener() =
        runBlocking {
            val s = "http://x.invalid"
            val ids = (1..12).map { ajouter("liste$it", m3u("A$it=$s/$it/a", "B$it=$s/$it/b")) }
            ids.forEach { donnees.marquerFavori(donnees.chaines(it, 0, 1).single().id, true) }
            donnees.renommer(ids[0], "  Salon  ")
            donnees.renommer(ids[1], "   ")
            donnees.activer(ids[2], false)
            donnees.supprimer(ids[3])

            val listes = donnees.listes()
            assertEquals(ids - ids[3], listes.map { it.id })
            assertEquals(listOf("Salon", "liste2"), listes.take(2).map { it.nom })
            assertEquals(listOf(ids[2]), listes.filterNot { it.active }.map { it.id })
            (ids - ids[3]).forEach { id ->
                val n = ids.indexOf(id) + 1
                assertEquals(listOf("A$n", "B$n"), donnees.chaines(id, 0, 9).map { it.nom })
                assertEquals(listOf("A$n"), donnees.favoris(id).map { it.nom })
            }
            assertTrue(donnees.chaines(ids[3], 0, 9).isEmpty() && donnees.favoris(ids[3]).isEmpty())
        }

    @Test
    fun lesMarquesSuiventLesBonnesChaines() =
        runBlocking {
            fun adresse(
                code: String,
                n: Int,
            ) = "http://x.invalid/live/moi/$code/$n.ts"
            val noms = listOf("Un", "Deux", "Trois").mapIndexed { i, nom -> "$nom=${adresse("ancien", i + 1)}" }
            val liste = ajouter("suivi", m3u(*noms.toTypedArray()))
            val (un, deux, trois) = donnees.chaines(liste, 0, 9)
            donnees.marquer(un.id, Genre.FAVORI, true)
            donnees.marquer(deux.id, Genre.MASQUE, true)
            donnees.marquer(trois.id, Genre.VERROU, true)
            val autre = ajouter("autre", m3u("Z=http://x.invalid/z"))
            donnees.marquer(donnees.chaines(autre, 0, 1).single().id, Genre.FAVORI, true)

            // Nouveau mot de passe, ordre inversé et doublons ajoutés, tout ensemble.
            val nouvelle =
                m3u(
                    "Trois=${adresse("nouveau", 3)}",
                    "Trois=http://x.invalid/autre/3",
                    "Deux=${adresse("nouveau", 2)}",
                    "Un=http://x.invalid/autre/1",
                    "Un=${adresse("nouveau", 1)}",
                )
            reponses["/suivi"] = { texte(nouvelle) }
            verifierReussi(5, importateur.importer(liste))
            val chaines = donnees.chaines(liste, 0, 9)
            // La chaîne masquée n'est plus montrée ; le doublon d'une chaîne verrouillée l'est aussi.
            assertEquals(listOf("", "", "Un", "Un"), chaines.map { it.nom })
            assertEquals(listOf(chaines[3]), donnees.marquees(liste, Genre.FAVORI))
            assertEquals(listOf("Deux"), donnees.marquees(liste, Genre.MASQUE).map { it.nom })
            assertEquals(chaines.take(2), donnees.marquees(liste, Genre.VERROU))
            // Les autres listes gardent leurs marques.
            assertEquals(1, donnees.marquees(autre, Genre.FAVORI).size)
        }

    @Test
    fun unAjoutRateOuAnnuleNeLaisseRien() =
        runBlocking {
            assertEquals(Bilan.Echec(CauseEchec.INTROUVABLE), importateur.ajouter("Rien", acces("/absent")))
            reponses["/lent"] = { ReponseEssai(corps = Lent()) }
            val ajout = launch(Dispatchers.IO) { importateur.ajouter("Lente", acces("/lent")) }
            delay(1_000)
            assertFalse(donnees.listes().single().prete)
            ajout.cancelAndJoin()
            assertTrue(donnees.listes().isEmpty())
        }

    @Test
    fun uneCoupureEstRattrapeeAuDemarrage() =
        runBlocking {
            val bonne = ajouter("bonne", m3u("A=http://x.invalid/a"))
            donnees.ajouterListe("Inachevée", acces("/x"))
            donnees.retirerInachevees()
            assertEquals(listOf(bonne), donnees.listes().map { it.id })
        }

    @Test
    fun uneListeDemesureeEstRefuseeEtNEcraseRien() =
        runBlocking {
            val liste = ajouter("normale", m3u("A=http://x.invalid/a"))
            reponses["/normale"] = { ReponseEssai(corps = FluxFabrique(sequenceOf("#EXTM3U\n") + repetees())) }
            assertEquals(Bilan.Echec(CauseEchec.TROP_GROS), importateur.tester(acces("/normale")))
            assertEquals(1, donnees.chaines(liste, 0, 9).size)
        }

    private fun repetees() = generateSequence { "#EXTINF:,a\nudp://x\n".repeat(1_000) }.take(300)

    @Test
    fun supprimerPendantUneMiseAJourNeFaitRienRevenir() =
        runBlocking {
            val liste = ajouter("partie", m3u("A=http://x.invalid/a"))
            reponses["/partie"] = { ReponseEssai(corps = Lent()) }
            val import = launch(Dispatchers.IO) { importateur.importer(liste) }
            delay(1_000)
            import.cancelAndJoin()
            donnees.supprimer(liste)
            assertTrue(donnees.listes().isEmpty())
            assertTrue(importateur.importer(liste) is Bilan.Echec)
        }

    @Test
    fun unEchecEstNoteEtUnSuccesLEfface() =
        runBlocking {
            val liste = ajouter("etat", m3u("A=http://x.invalid/a", "B="))
            val avant = donnees.listes().single()
            assertEquals(listOf(1, 1, null), listOf(avant.chaines, avant.ignorees, avant.historique.echec))
            http.close()
            enLigne = false
            importateur.importer(liste)
            val apres = donnees.listes().single()
            assertEquals(CauseEchec.HORS_LIGNE, apres.historique.echec)
            assertEquals(avant.historique.importee, apres.historique.importee)
            assertEquals(listOf("A"), donnees.chaines(liste, 0, 9).map { it.nom })
        }
}
