package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.ouvrirBase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val DELAI_MS = 5_000L

@RunWith(AndroidJUnit4::class)
class ImportTest : EssaiBase() {
    private suspend fun listePrete(): Long {
        val liste = donnees.ajouterListe("Ma liste", Acces.M3u("adresse"))
        donnees.importer(liste, chaines(300, "Ancienne"))
        return liste
    }

    private suspend fun premiere(liste: Long) = donnees.chaines(liste, 0, 1).single()

    @Test
    fun pendantUnImportFavorisEtLecturesNAttendentPas() =
        runBlocking {
            val liste = listePrete()
            val enCours = CountDownLatch(1)
            val reprendre = CountDownLatch(1)
            val source =
                chaines(1_000, "Nouvelle").onEachIndexed { i, _ ->
                    if (i == 450) {
                        enCours.countDown()
                        reprendre.await(60, TimeUnit.SECONDS)
                    }
                }
            val import = async(Dispatchers.IO) { donnees.importer(liste, source) }
            assertTrue(enCours.await(60, TimeUnit.SECONDS))
            withTimeout(DELAI_MS) {
                assertEquals("Ancienne 1", premiere(liste).nom)
                donnees.marquerFavori(premiere(liste).id, true)
                assertEquals(listOf("Ancienne 1"), donnees.favoris(liste).map { it.nom })
            }
            reprendre.countDown()
            assertEquals(1_000, import.await())
            assertEquals("Nouvelle 1", premiere(liste).nom)
            assertEquals(listOf("Nouvelle 1"), donnees.favoris(liste).map { it.nom })
            assertEquals(1_000, restantes(liste))
        }

    @Test
    fun uneErreurUneAnnulationOuUneListeVideGardentLAncienne() =
        runBlocking {
            val liste = listePrete()
            assertThrows(IllegalStateException::class.java) {
                runBlocking { donnees.importer(liste, chaines(900).onEachIndexed { i, _ -> check(i < 700) }) }
            }
            assertEquals(0, donnees.importer(liste, emptySequence()))
            val commence = CountDownLatch(1)
            val lente =
                chaines(100_000).onEach {
                    commence.countDown()
                    Thread.sleep(1)
                }
            val import = launch(Dispatchers.IO) { donnees.importer(liste, lente) }
            assertTrue(commence.await(60, TimeUnit.SECONDS))
            import.cancelAndJoin()

            assertEquals("Ancienne 1", premiere(liste).nom)
            assertEquals(300, restantes(liste))
        }

    @Test
    fun dixMilleChainesSontImporteesEtRelues() =
        runBlocking {
            val liste = donnees.ajouterListe("Grande liste", Acces.Fichier)
            assertEquals(10_000, donnees.importer(liste, chaines(10_000)))
            assertEquals("Chaîne 9991", donnees.chaines(liste, 9_990, 10).first().nom)
        }

    @Test
    fun retirerUnFavoriNeToucheQueLui() =
        runBlocking {
            val liste = listePrete()
            val deux = donnees.chaines(liste, 0, 2)
            deux.forEach { donnees.marquerFavori(it.id, true) }
            donnees.marquerFavori(deux[0].id, false)
            assertEquals(listOf(deux[1].id), donnees.favoris(liste).map { it.id })
        }

    @Test
    fun leModeQuiPermetDeLirePendantUneEcritureEstActif() {
        val base = ouvrirBase(contexte, "mode.db")
        val sqlite = base.openHelper.writableDatabase
        sqlite.query("PRAGMA journal_mode").use {
            it.moveToFirst()
            assertEquals("wal", it.getString(0))
        }
        base.close()
        contexte.deleteDatabase("mode.db")
    }

    /** Lignes réellement présentes : rien ne doit rester des anciens imports. */
    private fun restantes(liste: Long): Int =
        runBlocking {
            val base = ouvrirBase(contexte, "essai.db")
            base.requetes().compter(liste).also { base.close() }
        }
}
