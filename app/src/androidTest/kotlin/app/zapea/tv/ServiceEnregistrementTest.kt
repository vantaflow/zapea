package app.zapea.tv

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.CODE_PARENTAL
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Parental
import app.zapea.tv.enregistrement.AVIS_EN_COURS
import app.zapea.tv.enregistrement.AVIS_FIN
import app.zapea.tv.enregistrement.Depart
import app.zapea.tv.enregistrement.Ordre
import app.zapea.tv.enregistrement.ServiceEnregistrement
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.essai.ServeurEssai
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

private const val NOM = "Chaîne à taire"

/** Le vrai service, donc la vraie application et sa vraie base : tout ce qui s'y ajoute s'efface à la fin. */
@RunWith(AndroidJUnit4::class)
class ServiceEnregistrementTest {
    private val outils = InstrumentationRegistry.getInstrumentation()
    private val contexte = outils.targetContext
    private val services get() = (contexte.applicationContext as Zapea).services
    private val donnees get() = services.donnees
    private val enregistreur get() = services.enregistreur
    private val avis = contexte.getSystemService(NotificationManager::class.java)
    private val dossier = DossierLarge(contexte)
    private val video = videoDEssai(contexte)

    /** Réponse de la chaîne. */
    @Volatile
    private var reponse = { ReponseEssai(corps = ChaineSansFin(video)) }
    private val serveur = ServeurEssai({ null }, dynamique = { reponse() }, dureeMaxMs = 120_000)
    private val avant = File(dossier.repere).list().orEmpty().toSet()
    private val faits = CopyOnWriteArrayList<Long>()
    private lateinit var scene: ActivityScenario<MainActivity>
    private var liste = 0L

    @Before
    fun preparer() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val automate: UiAutomation = outils.uiAutomation
            automate.grantRuntimePermission(contexte.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        // À l'écran : depuis Android 12, un service ne commence pas de derrière.
        scene = ActivityScenario.launch(MainActivity::class.java)
        runBlocking {
            liste = donnees.ajouterListe("Essai", Acces.Fichier)
            importer("G")
        }
    }

    @After
    fun nettoyer() {
        runBlocking {
            enregistreur.arreter()
            withTimeout(20_000) { enregistreur.actif.first { !it } }
            donnees.supprimer(liste)
            donnees.regler(CODE_PARENTAL, null)
            faits.forEach { donnees.enregistrements.effacer(it) }
        }
        dossier.nettoyer(File(dossier.repere).list().orEmpty().filter { it !in avant && it != ".nomedia" })
        avis.cancelAll()
        serveur.close()
        scene.close()
    }

    private suspend fun importer(groupe: String) {
        val adresse = "http://localhost:${serveur.port}/a"
        val sienne = ChaineImportee(NOM, groupe, "m:|$NOM", "rA", adresse)
        donnees.importer(liste, sequenceOf(sienne, ChaineImportee("B", "X", "m:|B", "rB", "b")))
    }

    private suspend fun chaine(): Chaine = donnees.chaines(liste, 0, 1).single()

    private suspend fun commencer(accord: Accord? = null) {
        val depart = withTimeout(20_000) { enregistreur.demarrer(Ordre(chaine(), dossier, accord)) }
        assertTrue("${(depart as? Depart.Refuse)?.cause}", depart is Depart.Commence)
        faits += (depart as Depart.Commence).id
    }

    private fun notification(numero: Int): Notification? =
        avis.activeNotifications.firstOrNull { it.id == numero }?.notification

    /** Tout ce que l'avis peut montrer, à l'écran comme aux autres applications qui lisent les notifications. */
    private fun textes(numero: Int): String? {
        val lue = notification(numero) ?: return null
        val cles = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT)
        return (cles.map { lue.extras.getCharSequence(it) } + lue.tickerText).filterNotNull().joinToString("|")
    }

    private suspend fun attendre(
        quoi: String,
        voulu: suspend () -> Boolean,
    ) {
        repeat(400) {
            if (voulu()) return
            delay(50)
        }
        throw AssertionError("$quoi : ${textes(AVIS_EN_COURS)} ; ${textes(AVIS_FIN)}")
    }

    /** Ce que l'application voit de ses propres services. */
    @Suppress("DEPRECATION")
    private fun devant(): Boolean {
        val android = contexte.getSystemService(ActivityManager::class.java)
        val nom = ServiceEnregistrement::class.java.name
        return android.getRunningServices(100).any { it.service.className == nom && it.foreground }
    }

    private suspend fun attendreRepos() =
        attendre("service encore là") { !devant() && notification(AVIS_EN_COURS) == null }

    private fun phrase(
        texte: Int,
        vararg valeurs: Any,
    ): String = contexte.getString(texte, *valeurs)

    private val avecNom get() = phrase(R.string.enregistrement_de, NOM)
    private val sansNom get() = phrase(R.string.enregistrement_en_cours)

    @Test
    fun lApplicationFermeeIlContinue() =
        runBlocking {
            commencer()
            attendre("avis avec le nom") { textes(AVIS_EN_COURS) == avecNom }
            assertTrue(devant())
            scene.moveToState(Lifecycle.State.DESTROYED)
            val enCours = enregistreur.enCours.value!!
            val ecrite = enCours.video.await()!!
            val depart = ecrite.direct()
            attendre("l'écriture continue") { ecrite.direct() > depart + 100_000 }
            assertTrue(devant())
            assertNotNull(notification(AVIS_EN_COURS))
            enregistreur.arreter()
            attendreRepos()
        }

    @Test
    fun arreterDepuisLaNotification() =
        runBlocking {
            commencer()
            attendre("avis") { notification(AVIS_EN_COURS) != null }
            val arret = notification(AVIS_EN_COURS)!!.actions.single()
            assertEquals(phrase(R.string.enregistrement_arreter), arret.title)
            arret.actionIntent.send()
            attendre("arrêté") { enregistreur.derniere.value?.id == faits.single() }
            assertEquals(CauseFin.ARRETE, enregistreur.derniere.value!!.cause)
            attendreRepos()
            // Demandé : il n'y a rien à expliquer.
            delay(500)
            assertNull(notification(AVIS_FIN))
        }

    @Test
    fun leNomVerrouilleNApparaitPas() =
        runBlocking {
            donnees.regler(CODE_PARENTAL, null)
            val accord = Parental(donnees).choisir("0042", null)!!
            donnees.marquer(chaine().id, Genre.VERROU, true)
            commencer(accord)
            // Le temps que le service ait relu la base.
            repeat(20) {
                assertFalse("${textes(AVIS_EN_COURS)}", textes(AVIS_EN_COURS).orEmpty().contains(NOM))
                delay(100)
            }
            assertEquals(sansNom, textes(AVIS_EN_COURS))
        }

    @Test
    fun verrouilleeEnRouteLeNomDisparait() =
        runBlocking {
            commencer()
            attendre("avis avec le nom") { textes(AVIS_EN_COURS) == avecNom }
            donnees.marquer(chaine().id, Genre.VERROU, true)
            attendre("nom retiré") { textes(AVIS_EN_COURS) == sansNom }
        }

    /** Personne n'a rien touché : c'est la liste qui a rangé la chaîne dans un groupe verrouillé. */
    @Test
    fun verrouilleeParUneMiseAJourLeNomDisparaitAussi() =
        runBlocking {
            donnees.marquerGroupe(liste, "X", Genre.VERROU, true)
            commencer()
            attendre("avis avec le nom") { textes(AVIS_EN_COURS) == avecNom }
            importer("X")
            attendre("nom retiré") { textes(AVIS_EN_COURS) == sansNom }
        }

    @Test
    fun laRaisonEstNotifiee() =
        runBlocking {
            reponse = { ReponseEssai(corps = "#EXTM3U\n#EXT-X-MAP:URI=\"a\"\nb".toByteArray().inputStream()) }
            val depart = withTimeout(20_000) { enregistreur.demarrer(Ordre(chaine(), dossier)) }
            assertEquals(CauseFin.FMP4, (depart as Depart.Refuse).cause)
            val raison = phrase(R.string.fin_fmp4)
            attendre("raison") { textes(AVIS_FIN).orEmpty().contains(raison) }
            assertFalse(textes(AVIS_FIN)!!.contains(NOM))
            attendreRepos()
        }

    /** Un appui en retard sur « Arrêter », ou un départ refusé aussitôt : le service passe devant, puis s'en va. */
    @Test
    fun sansEnregistrementLeServiceSArreteSansTomber() =
        runBlocking {
            val service = Intent(contexte, ServiceEnregistrement::class.java)
            repeat(3) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    contexte.startForegroundService(service)
                } else {
                    contexte.startService(service)
                }
            }
            delay(6_000)
            attendreRepos()
        }

    private fun commande(texte: String) {
        val sortie = outils.uiAutomation.executeShellCommand(texte)
        ParcelFileDescriptor.AutoCloseInputStream(sortie).use { it.readBytes() }
    }

    /** Android 15 compte le temps passé derrière une autre application, et ferme celle qui ne s'arrête pas à temps. */
    @Test
    fun laLimiteDAndroid15ArreteProprement() =
        runBlocking {
            assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM)
            val limite = "activity_manager data_sync_fgs_timeout_duration"
            commande("device_config put $limite 10000")
            try {
                commencer()
                commande("input keyevent KEYCODE_HOME")
                attendre("limite d'Android") { enregistreur.derniere.value?.id == faits.single() }
                assertEquals(CauseFin.DUREE, enregistreur.derniere.value!!.cause)
                attendreRepos()
                val raison = phrase(R.string.fin_duree)
                attendre("raison") { textes(AVIS_FIN).orEmpty().contains(raison) }
            } finally {
                commande("device_config delete $limite")
            }
        }
}
