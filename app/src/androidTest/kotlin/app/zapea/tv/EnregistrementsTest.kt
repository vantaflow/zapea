package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.enregistrement.estNomDePartie
import app.zapea.coeur.enregistrement.nomPartie
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Enregistrement
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Passage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val DOSSIER = "/mnt/essai"

/** Ce que la base garde d'un enregistrement, et le verrou qui le suit. Aucun fichier ici. */
@RunWith(AndroidJUnit4::class)
class EnregistrementsTest : EssaiBase() {
    private val enregistrements get() = donnees.enregistrements

    /** « nom/groupe » ou « nom/groupe/adresse ». */
    private suspend fun importer(
        liste: Long,
        vararg chaines: String,
    ) = donnees.importer(
        liste,
        chaines.asSequence().map { texte ->
            val (nom, groupe) = texte.split('/')
            val adresse = texte.split('/').getOrNull(2) ?: "a:$nom"
            ChaineImportee(nom, groupe, "m:|$nom", "r$adresse", adresse)
        },
    )

    private suspend fun nouvelle(vararg chaines: String): Long =
        donnees.ajouterListe("Liste", Acces.Fichier).also { importer(it, *chaines) }

    /** Par sa place : le nom d'une chaîne verrouillée ne se lit pas. */
    private suspend fun numero(
        liste: Long,
        rang: Int,
    ): Long = donnees.chaines(liste, rang, 1).single().id

    private suspend fun inscrire(
        liste: Long,
        rang: Int,
    ): Long = enregistrements.inscrire(numero(liste, rang), "Le grand soir", DOSSIER)!!.id

    private suspend fun lire(id: Long): Enregistrement = enregistrements.enregistrement(id)!!

    private suspend fun verrouilles(ids: List<Long>): List<Boolean> = ids.map { lire(it).verrouille }

    private suspend fun accord() = Parental(donnees).choisir("1234", null)!!

    @Test
    fun ilSeSuitDuPremierOctetALaFin() =
        runBlocking {
            val chaine = numero(nouvelle("Une/Info"), 0)
            val avant = System.currentTimeMillis()
            val (id, nom) = enregistrements.inscrire(chaine, "Le grand soir", DOSSIER)!!
            assertTrue(nom, estNomDePartie(nomPartie(nom, 1)))
            assertTrue(nom, nom.endsWith("-$id"))
            val neuf = lire(id)
            assertEquals(listOf("Une", "Le grand soir", false), listOf(neuf.chaine, neuf.titre, neuf.verrouille))
            assertTrue("$neuf", neuf.debut >= avant && neuf.fin == neuf.debut && neuf.cause == null)

            enregistrements.noter(id, 1, 188_000, emptyList())
            assertEquals(188_000L, lire(id).octets)
            enregistrements.noter(id, 2, 376_000, listOf(1_880, 188_000), CauseFin.PLACE)
            // Une écriture en retard ne rouvre rien, et la première raison reste.
            enregistrements.noter(id, 9, 1, emptyList())
            enregistrements.noter(id, 9, 1, emptyList(), CauseFin.ARRETE)
            rouvrir()
            val fini = lire(id)
            assertEquals(CauseFin.PLACE, fini.cause)
            assertEquals(376_000L, fini.octets)
            assertTrue("$fini", fini.fin >= fini.debut)
            val passage = enregistrements.passage(id) as Passage.Enregistre
            assertEquals(listOf(DOSSIER, nom), listOf(passage.dossier, passage.nom))
            assertEquals(2, passage.parties)
            assertEquals(listOf(1_880L, 188_000L), passage.coutures)

            enregistrements.effacer(id)
            assertNull(enregistrements.enregistrement(id))
            assertEquals(Passage.Illisible, enregistrements.passage(id))
        }

    @Test
    fun uneChaineDisparueNeSInscritPas() =
        runBlocking {
            val liste = nouvelle("Une/Info", "Deux/Info")
            val ancienne = numero(liste, 1)
            importer(liste, "Une/Info")
            assertNull(enregistrements.inscrire(ancienne, null, DOSSIER))
            assertTrue(enregistrements.inacheves().isEmpty())
            assertNull(lire(enregistrements.inscrire(numero(liste, 0), null, DOSSIER)!!.id).titre)
        }

    @Test
    fun uneChaineVerrouilleeNaitSansNomNiPassage() =
        runBlocking {
            val liste = nouvelle("Une/Info")
            donnees.marquer(numero(liste, 0), Genre.VERROU, true)
            val id = inscrire(liste, 0)
            val lu = lire(id)
            assertEquals(listOf("", null, true), listOf(lu.chaine, lu.titre, lu.verrouille))
            assertEquals(Passage.Verrouille, enregistrements.passage(id))
            assertTrue(enregistrements.passage(id, accord()) is Passage.Enregistre)
        }

    @Test
    fun unVerrouPoseEnRouteLeFermePourDeBon() =
        runBlocking {
            // La quatrième a l'adresse de la première : le verrou les prend toutes les deux.
            val liste = nouvelle("Une/Info", "Deux/Info", "Trois/Sport", "Quatre/Autre/a:Une")
            val autre = nouvelle("Une/Info")
            val ids = List(4) { inscrire(liste, it) } + inscrire(autre, 0)
            donnees.marquer(numero(liste, 1), Genre.FAVORI, true)
            assertEquals(List(5) { false }, verrouilles(ids))
            donnees.marquer(numero(liste, 0), Genre.VERROU, true)
            assertEquals(listOf(true, false, false, true, false), verrouilles(ids))
            donnees.marquerGroupe(liste, "Sport", Genre.VERROU, true)
            assertEquals(listOf(true, false, true, true, false), verrouilles(ids))
            assertEquals(listOf("", "Deux", "", "", "Une"), ids.map { lire(it).chaine })
            assertEquals(Passage.Verrouille, enregistrements.passage(ids[2]))

            // Retirer le verrou de la chaîne, ou sa liste, ne rouvre aucun enregistrement.
            val accord = accord()
            donnees.deverrouiller(numero(liste, 0), accord)
            donnees.deverrouillerGroupe(liste, "Sport", accord)
            assertFalse(donnees.chaines(liste, 0, 9).any { it.verrouillee })
            donnees.supprimer(liste)
            rouvrir()
            assertEquals(listOf(true, false, true, true, false), verrouilles(ids))
            assertEquals("Deux", lire(ids[1]).chaine)
        }

    @Test
    fun uneMiseAJourQuiRangeLaChaineSousUnVerrouLeFermeAussi() =
        runBlocking {
            val liste = nouvelle("Une/Info", "Deux/Adulte")
            val id = inscrire(liste, 0)
            donnees.marquerGroupe(liste, "Adulte", Genre.VERROU, true)
            assertFalse(lire(id).verrouille)
            importer(liste, "Une/Adulte", "Deux/Adulte")
            assertTrue(lire(id).verrouille)
        }

    /** Application fermée de force, par exemple quand la clé s'en va : la raison se dira à l'ouverture suivante. */
    @Test
    fun ceuxQueRienNAFinisSeRetrouventALOuvertureSuivante() =
        runBlocking {
            val liste = nouvelle("Une/Info", "Deux/Info")
            val (coupe, fini) = List(2) { inscrire(liste, it) }
            enregistrements.noter(coupe, 1, 188_000, listOf(1_880))
            enregistrements.noter(fini, 1, 188, emptyList(), CauseFin.ARRETE)
            val nouvelle = lire(coupe).fin
            rouvrir()
            val reste = enregistrements.inacheves().single()
            assertEquals(coupe, reste.id)
            assertEquals(DOSSIER, reste.dossier)
            assertEquals(listOf(1L, 188_000L), listOf(reste.parties.toLong(), reste.octets))
            // Le fichier en contient plus que ce qui était noté. L'heure de la dernière nouvelle reste.
            enregistrements.clore(reste, CauseFin.SUPPORT, 2, 200_000)
            val clos = lire(coupe)
            assertEquals(CauseFin.SUPPORT, clos.cause)
            assertEquals(listOf(200_000L, nouvelle), listOf(clos.octets, clos.fin))
            assertEquals(listOf(1_880L), (enregistrements.passage(coupe) as Passage.Enregistre).coutures)
            assertTrue(enregistrements.inacheves().isEmpty())
        }

    @Test
    fun uneRaisonOuDesCouturesInconnuesNeFontPasTomberLApplication() =
        runBlocking {
            val id = inscrire(nouvelle("Une/Info"), 0)
            executer("UPDATE enregistrement SET cause = 'DEMAIN', coutures = '188,abc,,-3,376'")
            rouvrir()
            assertEquals(CauseFin.INTERROMPU, lire(id).cause)
            assertTrue(enregistrements.inacheves().isEmpty())
            assertEquals(listOf(188L, 376L), (enregistrements.passage(id) as Passage.Enregistre).coutures)
        }
}
