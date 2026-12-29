package app.zapea.tv.lecture

import app.zapea.coeur.lecture.Usage
import app.zapea.coeur.listes.Abonnement
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

private const val ATTENTE_MS = 1_000L
private const val REFUSEE = "sans place : ENREGISTREMENT"
private const val REMPLACEE = "sans place : LECTURE"

/** Comptes simulés à une, deux et quatre connexions. */
class GardienTest {
    /** Ce qui se passe, dans l'ordre. */
    private val gestes = CopyOnWriteArrayList<String>()
    private val notes = CopyOnWriteArrayList<String>()

    /** Nombre permis par l'abonnement de chaque liste. */
    private val permises = ConcurrentHashMap(mapOf(1L to 1, 2L to 2, 4L to 4))
    private val gardien = Gardien(::abonnement, { quoi, _ -> notes += quoi }, ATTENTE_MS)

    private suspend fun abonnement(liste: Long): Abonnement {
        // Comme une lecture de la base : une annulation peut tomber là.
        yield()
        return Abonnement("compte $liste", permises.getValue(liste))
    }

    private fun essai(action: suspend CoroutineScope.() -> Unit) =
        runBlocking {
            withTimeout(20_000) {
                action()
                coroutineContext.cancelChildren()
            }
        }

    /** Tient une place et le note. Sans [action], jusqu'à ce qu'on l'arrête. */
    private suspend fun tenir(
        nom: String,
        usage: Usage = Usage.LECTURE,
        liste: Long = 1,
        fermer: suspend () -> Unit = {},
        action: suspend () -> String = { awaitCancellation() },
    ): String =
        gardien.tenir(
            liste = liste,
            usage = usage,
            fermer = {
                gestes += "$nom se ferme"
                fermer()
                gestes += "$nom fermée"
            },
            sansPlace = { "sans place : $it" },
        ) {
            gestes += "$nom ouverte"
            action()
        }

    private suspend fun attendre(geste: String) {
        while (geste !in gestes) delay(5)
    }

    @Test
    fun aUneConnexionLaPremiereVideoFermeAvantLaSeconde() =
        essai {
            val une = async { tenir("une") }
            attendre("une ouverte")
            launch { tenir("deux") }
            attendre("deux ouverte")
            assertEquals(listOf("une ouverte", "une se ferme", "une fermée", "deux ouverte"), gestes.toList())
            assertEquals(REMPLACEE, une.await())
        }

    @Test
    fun unEnregistrementFaitRefuserSansRienFermerNiOuvrir() =
        essai {
            launch { tenir("ailleurs", liste = 2) }
            attendre("ailleurs ouverte")
            launch { tenir("film", Usage.ENREGISTREMENT) }
            attendre("film ouverte")
            assertEquals(REFUSEE, tenir("chaîne"))
            assertEquals(REFUSEE, tenir("autre film", Usage.ENREGISTREMENT))
            assertEquals(listOf("ailleurs ouverte", "film ouverte"), gestes.toList())
        }

    @Test
    fun aDeuxEtQuatreConnexionsLesPlacesSeComptent() =
        essai {
            listOf(2, 4).forEach { nombre ->
                val liste = nombre.toLong()
                launch { tenir("vue", liste = liste) }
                attendre("vue ouverte")
                (1..nombre).forEach {
                    launch { tenir("film $it", Usage.ENREGISTREMENT, liste) }
                    attendre("film $it ouverte")
                }
                val laissees = (1 until nombre).map { "film $it ouverte" }
                val derniere = listOf("vue se ferme", "vue fermée", "film $nombre ouverte")
                assertEquals(listOf("vue ouverte") + laissees + derniere, gestes.toList())
                assertEquals(REFUSEE, tenir("autre", liste = liste))
                assertEquals(REFUSEE, tenir("un de trop", Usage.ENREGISTREMENT, liste))
                gestes.clear()
            }
        }

    @Test
    fun annuleeEnPanneOuEnErreurElleRendSaPlaceAvantLaSuivante() =
        essai {
            val annulee = launch { tenir("annulée", Usage.ENREGISTREMENT) }
            attendre("annulée ouverte")
            annulee.cancelAndJoin()
            assertEquals("panne", tenir("en panne", Usage.ENREGISTREMENT) { "panne" })
            val erreur = runCatching { tenir("en erreur", Usage.ENREGISTREMENT) { throw IOException() } }
            assertTrue("$erreur", erreur.exceptionOrNull() is IOException)
            assertEquals("vue", tenir("dernière") { "vue" })
            val attendus =
                listOf("annulée", "en panne", "en erreur", "dernière").flatMap {
                    listOf("$it ouverte", "$it se ferme", "$it fermée")
                }
            assertEquals(attendus, gestes.toList())
        }

    /** Avant une restauration : la vidéo laisse la place, et sa dernière position est demandée avant la suite. */
    @Test
    fun arreterLesLecturesLaisseLEnregistrement() =
        essai {
            launch { tenir("film", Usage.ENREGISTREMENT, liste = 2) }
            attendre("film ouverte")
            val coupure = CompletableDeferred<Unit>()
            val vue = async { tenir("vue", liste = 2, fermer = { coupure.await() }) }
            attendre("vue ouverte")
            val arret = async { gardien.arreterLectures() }
            attendre("vue se ferme")
            delay(50)
            assertFalse(arret.isCompleted)
            coupure.complete(Unit)
            arret.await()
            assertEquals("vue fermée", gestes.last())
            // Comme remplacée par une autre vidéo : elle ne se rouvre pas, et l'écran n'accuse aucun enregistrement.
            assertEquals(REMPLACEE, vue.await())
            assertFalse("$gestes", "film se ferme" in gestes)
            gardien.arreterLectures()
            assertTrue("$notes", notes.isEmpty())
        }

    @Test
    fun touteVideoOuverteLeDitJusquASaCoupure() =
        essai {
            val dits = CopyOnWriteArrayList<Boolean>()
            launch(Dispatchers.Unconfined) { gardien.occupe.collect { dits += it } }
            assertEquals(listOf(false), dits.toList())
            for (usage in Usage.entries) {
                val coupure = CompletableDeferred<Unit>()
                val tenue = launch { tenir("$usage", usage, fermer = { coupure.await() }) }
                attendre("$usage ouverte")
                assertEquals(true, dits.last())
                tenue.cancel()
                attendre("$usage se ferme")
                assertEquals("connexion pas encore coupée", true, dits.last())
                coupure.complete(Unit)
                tenue.join()
                while (dits.last()) delay(5)
            }
            assertEquals(listOf(false, true, false, true, false), dits.toList())
        }

    @Test
    fun uneFermetureLenteFaitAttendre() =
        essai {
            val coupure = CompletableDeferred<Unit>()
            launch { tenir("une", fermer = { coupure.await() }) }
            attendre("une ouverte")
            launch { tenir("deux") }
            attendre("une se ferme")
            delay(ATTENTE_MS / 4)
            assertFalse("$gestes", "deux ouverte" in gestes)
            coupure.complete(Unit)
            attendre("deux ouverte")
            assertEquals(listOf("une fermée", "deux ouverte"), gestes.takeLast(2))
            assertTrue("$notes", notes.isEmpty())
        }

    @Test
    fun uneFermetureBloqueeNArretePasTout() =
        essai {
            launch { tenir("une", fermer = { awaitCancellation() }) }
            attendre("une ouverte")
            launch { tenir("deux") }
            attendre("deux ouverte")

            // Même sourde à toute annulation, elle ne prive pas de vidéo, et sa fin tardive ne touche pas la suivante.
            val coupure = CompletableDeferred<Unit>()
            launch { tenir("trois", fermer = { withContext(NonCancellable) { coupure.await() } }) }
            attendre("trois ouverte")
            launch { tenir("quatre") }
            attendre("quatre ouverte")
            assertFalse("$gestes", "trois fermée" in gestes)
            coupure.complete(Unit)
            attendre("trois fermée")
            delay(50)
            assertFalse("$gestes", "quatre se ferme" in gestes)
            launch { tenir("film", Usage.ENREGISTREMENT) }
            attendre("film ouverte")
            assertEquals(listOf("quatre se ferme", "quatre fermée", "film ouverte"), gestes.takeLast(3))
            assertEquals(setOf("Connexion lente à se fermer"), notes.toSet())
        }

    @Test
    fun deuxDemandesEnMemeTempsNePrennentPasLaMemePlace() =
        essai {
            val ouvertes = AtomicInteger()
            val maximum = AtomicInteger()
            val vues =
                List(20) {
                    async(Dispatchers.Default) {
                        tenir("vue $it", fermer = { ouvertes.decrementAndGet() }) {
                            val nombre = ouvertes.incrementAndGet()
                            maximum.updateAndGet { avant -> maxOf(avant, nombre) }
                            delay(1)
                            "vue"
                        }
                    }
                }
            vues.forEach { it.await() }
            assertEquals(1, maximum.get())

            val films = List(20) { async(Dispatchers.Default) { tenir("film $it", Usage.ENREGISTREMENT) } }
            while (films.count { it.isCompleted } < 19) delay(5)
            delay(50)
            assertEquals(19, films.count { it.isCompleted })
            assertEquals(1, gestes.count { it.startsWith("film") })
        }

    @Test
    fun annulerPendantLAttenteNeGardeAucunePlace() =
        essai {
            val coupure = CompletableDeferred<Unit>()
            launch { tenir("une", fermer = { coupure.await() }) }
            attendre("une ouverte")
            val film = launch { tenir("film", Usage.ENREGISTREMENT) }
            attendre("une se ferme")
            film.cancelAndJoin()
            coupure.complete(Unit)
            assertEquals("vue", tenir("deux") { "vue" })
            assertFalse("$gestes", gestes.any { it.startsWith("film") })
        }

    /** Un enregistrement oublié ferait refuser la chaîne qui suit. */
    @Test
    fun annulerANImporteQuelMomentNeGardeAucunePlace() =
        essai {
            repeat(500) { tour ->
                val film = launch(Dispatchers.Default) { tenir("film", Usage.ENREGISTREMENT) }
                repeat(tour % 25) { yield() }
                if (tour % 5 == 0) delay(1)
                film.cancelAndJoin()
                assertEquals("tour $tour", "vue", tenir("chaîne") { "vue" })
            }
        }

    @Test
    fun unEnregistrementQuiFinitNeFaitPlusRefuser() =
        essai {
            val fin = CompletableDeferred<String>()
            val coupure = CompletableDeferred<Unit>()
            launch { tenir("film", Usage.ENREGISTREMENT, fermer = { coupure.await() }) { fin.await() } }
            attendre("film ouverte")
            fin.complete("fini")
            attendre("film se ferme")
            val chaine = async { tenir("chaîne") { "vue" } }
            delay(ATTENTE_MS / 4)
            assertFalse("$gestes", "chaîne ouverte" in gestes)
            coupure.complete(Unit)
            assertEquals("vue", chaine.await())
        }

    @Test
    fun laLectureCedeeLeSaitEtNeSeRouvrePas() =
        essai {
            val vue = async { tenir("vue") }
            attendre("vue ouverte")
            launch { tenir("film", Usage.ENREGISTREMENT) }
            assertEquals(REFUSEE, vue.await())
            attendre("film ouverte")
            assertEquals(1, gestes.count { it == "vue ouverte" })
        }

    /** Une autre vidéo est peut-être déjà demandée : son écran ne doit pas recevoir la raison de l'ancienne. */
    @Test
    fun annuleePendantSaFermetureElleNeDitPlusRien() =
        essai {
            val dites = mutableListOf<Usage>()
            val coupure = CompletableDeferred<Unit>()
            val fermer: suspend () -> Unit = {
                gestes += "vue se ferme"
                coupure.await()
            }
            val vue =
                launch {
                    gardien.tenir(1, Usage.LECTURE, fermer, { dites.add(it) }) {
                        gestes += "vue ouverte"
                        awaitCancellation()
                    }
                }
            attendre("vue ouverte")
            launch { tenir("film", Usage.ENREGISTREMENT) }
            attendre("vue se ferme")
            vue.cancel()
            coupure.complete(Unit)
            attendre("film ouverte")
            vue.join()
            assertTrue("$dites", dites.isEmpty())
        }

    @Test
    fun leNombreChangePendantUneVideo() =
        essai {
            permises[1] = 2
            launch { tenir("film", Usage.ENREGISTREMENT) }
            attendre("film ouverte")
            launch { tenir("vue") }
            attendre("vue ouverte")
            // En baisse : rien n'est coupé, mais la demande suivante est refusée.
            permises[1] = 1
            assertEquals(REFUSEE, tenir("autre"))
            assertEquals(listOf("film ouverte", "vue ouverte"), gestes.toList())
            permises[1] = 2
            assertEquals("vue", tenir("autre") { "vue" })
            assertTrue("$gestes", "vue fermée" in gestes)
        }
}
