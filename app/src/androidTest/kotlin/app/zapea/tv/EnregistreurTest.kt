package app.zapea.tv

import android.system.ErrnoException
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.enregistrement.PAQUET
import app.zapea.coeur.enregistrement.nomPartie
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Inscrit
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Passage
import app.zapea.tv.enregistrement.Depart
import app.zapea.tv.enregistrement.Ecriture
import app.zapea.tv.enregistrement.Enregistreur
import app.zapea.tv.enregistrement.Fin
import app.zapea.tv.enregistrement.Ordre
import app.zapea.tv.enregistrement.Relue
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.lecture.EnCours
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.lecture.VideoEcrite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Le vrai enregistreur, sur un faux fournisseur et le vrai dossier de l'application. Aucun écran. */
@RunWith(AndroidJUnit4::class)
class EnregistreurTest : EssaiListes() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val reseau = MutableStateFlow(true)
    private val gardien = Gardien({ donnees.abonnement(it) }, { quoi, erreur -> journal.noter(quoi, erreur) })
    private val dossier = DossierLarge(contexte)
    private val video = videoDEssai(contexte)
    private val veilles = AtomicInteger()
    private var permis = true

    /** Ce qui arrive pendant la préparation, dès que la notification et son bouton existent. */
    private var pendant: () -> Unit = {}
    private val enregistreur by lazy { nouveau() }
    private var liste = 0L

    /** Débuts des noms de fichiers à effacer. */
    private val noms = CopyOnWriteArrayList<String>()

    private fun nouveau(dureeMaxMs: Long = 60_000) =
        Enregistreur(
            donnees = donnees,
            gardien = gardien,
            enLigne = reseau,
            portee = portee,
            noter = journal::noter,
            veiller = {
                veilles.incrementAndGet()
                pendant()
                permis
            },
            dossiers = { listOf(dossier) },
            rythme = Rythme(listOf(50, 50, 50), refusMs = 50, silenceMs = 5_000),
            dureeMaxMs = dureeMaxMs,
        )

    @After
    fun nettoyer() {
        finir(portee)
        dossier.nettoyer(noms)
        // Le journal ne dit ni la chaîne, ni l'adresse, ni le nom d'un fichier.
        val dit = journal.lire()
        assertFalse(dit, listOf("Une", "localhost", "/a", "zapea-", "http").any { it in dit })
    }

    private fun essai(action: suspend () -> Unit) =
        runBlocking {
            liste = donnees.ajouterListe("Liste", Acces.Fichier)
            importer("Une")
            withTimeout(60_000) { action() }
        }

    private suspend fun importer(nom: String) {
        val adresse = "http://localhost:${http.port}/a|User-Agent=x"
        donnees.importer(liste, sequenceOf(ChaineImportee(nom, "G", "m:|$nom", "rUne", adresse)))
    }

    private suspend fun chaine(): Chaine = donnees.chaines(liste, 0, 1).single()

    /** Pas « demarrer » : sans argument, ce serait celle de la classe mère, qui prépare le faux fournisseur. */
    private suspend fun lancer(
        lequel: Enregistreur = enregistreur,
        accord: Accord? = null,
        jusqua: Long? = null,
    ): Depart = lequel.demarrer(Ordre(chaine(), dossier, accord, jusqua))

    private suspend fun commencer(lequel: Enregistreur = enregistreur): EnCours {
        val depart = lancer(lequel)
        assertTrue("${(depart as? Depart.Refuse)?.cause}", depart is Depart.Commence)
        noms += nom((depart as Depart.Commence).id)
        return lequel.enCours.value!!
    }

    private suspend fun nom(id: Long): String = (enregistrement(id) as Passage.Enregistre).nom

    private suspend fun enregistrement(id: Long): Passage = donnees.enregistrements.passage(id, accordPour(id))

    /** Le nom d'un fichier verrouillé demande le code, comme tout le reste. */
    private suspend fun accordPour(id: Long): Accord? {
        if (!donnees.enregistrements.enregistrement(id)!!.verrouille) return null
        donnees.regler("parental_code", null)
        return Parental(donnees).choisir("0042", null)
    }

    private suspend fun fin(lequel: Enregistreur = enregistreur): Fin {
        val fin = lequel.derniere.first { it != null }!!
        lequel.actif.first { !it }
        return fin
    }

    private fun sansFin(octets: ByteArray = video) = ReponseEssai(corps = ChaineSansFin(octets))

    private fun VideoEcrite.lire(nombre: Int): ByteArray {
        val lus = ByteArray(nombre)
        var place = 0
        while (place < nombre) {
            val pris = lire(0, place.toLong(), lus, place, nombre - place)
            if (pris < 0) return lus.copyOf(place)
            place += pris
        }
        return lus
    }

    /** Fichiers de cet enregistrement encore ouverts ici : ce qu'Android regarde quand une clé s'en va. */
    private fun ouverts(nom: String): Int =
        File("/proc/self/fd").list().orEmpty().count {
            try {
                nom in Os.readlink("/proc/self/fd/$it")
            } catch (_: ErrnoException) {
                false
            }
        }

    @Test
    fun ilEcritCeQuiArriveEtSArreteALaDemande() =
        essai {
            reponses["/a"] = { sansFin() }
            val enCours = commencer()
            assertTrue(enCours.concerne(chaine()))
            assertTrue(enregistreur.actif.value)
            val ecrite = enCours.video.await()!!
            assertArrayEquals(video, ecrite.lire(video.size))
            assertEquals(CauseFin.DEJA_EN_COURS, (lancer() as Depart.Refuse).cause)
            assertEquals(1, http.demandes)

            enregistreur.arreter()
            val fin = fin()
            assertEquals(listOf(enCours.id, CauseFin.ARRETE, true), listOf(fin.id, fin.cause, fin.gardee))
            assertNull(enregistreur.enCours.value)
            assertNull(ecrite.suiteDe(0))
            val garde = donnees.enregistrements.enregistrement(enCours.id)!!
            assertEquals(listOf("Une", CauseFin.ARRETE), listOf(garde.chaine, garde.cause))
            // Terminé, il se relit en entier, et la place est libre.
            val passage = donnees.enregistrements.passage(enCours.id) as Passage.Enregistre
            Relue(dossier, passage.nom, passage.parties, passage.coutures).use {
                assertEquals(garde.octets, it.octets)
                assertArrayEquals(video, it.lire(video.size))
            }
            val suivant = FauxEnregistrement(gardien, liste)
            assertTrue(suivant.accorde())
            suivant.finir()
            assertEquals(1, veilles.get())
        }

    private suspend fun refus(accord: Accord? = null): Depart {
        val annonces = CopyOnWriteArrayList<EnCours>()
        val guet = portee.launch { enregistreur.enCours.collect { if (it != null) annonces += it } }
        val depart = lancer(accord = accord)
        // Dès la réponse : un nouvel essai peut suivre.
        assertFalse(enregistreur.actif.value)
        delay(200)
        guet.cancel()
        assertTrue(annonces.isEmpty())
        return depart
    }

    @Test
    fun unRefusSansConnexionNeCoupePasLImage() =
        essai {
            reponses["/a"] = { sansFin() }
            dossier.libre = 699_999_999
            assertEquals(CauseFin.PLACE, (refus() as Depart.Refuse).cause)
            dossier.parti = true
            assertEquals(CauseFin.SUPPORT, (refus() as Depart.Refuse).cause)
            dossier.parti = false
            dossier.libre = 10_000_000_000
            permis = false
            assertEquals(CauseFin.ANDROID, (refus() as Depart.Refuse).cause)
            permis = true

            donnees.marquer(chaine().id, Genre.VERROU, true)
            assertEquals(Depart.Code, refus())
            val disparue = chaine()
            donnees.importer(liste, sequenceOf(ChaineImportee("Autre", "G", "m:|Autre", "rAutre", "http://x.invalid")))
            val depart = enregistreur.demarrer(Ordre(disparue, dossier))
            assertEquals(CauseFin.ABSENTE, (depart as Depart.Refuse).cause)

            assertEquals(0, http.demandes)
            assertTrue(donnees.enregistrements.inacheves().isEmpty())
            assertNull(enregistreur.derniere.value)
        }

    /** Le bouton existe avant l'enregistrement : appuyer aussitôt ne doit pas le laisser tourner des heures. */
    @Test
    fun arreterPendantLaPreparationNEstPasPerdu() =
        essai {
            reponses["/a"] = { sansFin() }
            // La première raison compte : une personne, ou Android qui n'accorde plus de temps.
            listOf(CauseFin.ARRETE, CauseFin.DUREE).forEach { cause ->
                pendant = {
                    enregistreur.arreter(cause)
                    enregistreur.arreter(CauseFin.CONNEXION)
                }
                assertEquals(cause, (refus() as Depart.Refuse).cause)
                val fin = enregistreur.derniere.value!!
                assertEquals(listOf(cause, false), listOf(fin.cause, fin.gardee))
                assertNull(donnees.enregistrements.enregistrement(fin.id))
            }
            assertEquals(0, http.demandes)
            assertTrue(donnees.enregistrements.inacheves().isEmpty())
            // Rien n'en reste pour le suivant.
            pendant = {}
            commencer()
            delay(500)
            assertNotNull(enregistreur.enCours.value)
            enregistreur.arreter()
            enregistreur.actif.first { !it }
        }

    @Test
    fun verrouilleeElleSEnregistreAvecLeCodeEtSansSonNom() =
        essai {
            reponses["/a"] = { sansFin() }
            val accord = Parental(donnees).choisir("0042", null)!!
            donnees.marquer(chaine().id, Genre.VERROU, true)
            val depart = lancer(accord = accord) as Depart.Commence
            val passage = donnees.enregistrements.passage(depart.id, accord) as Passage.Enregistre
            noms += passage.nom
            val lu = donnees.enregistrements.enregistrement(depart.id)!!
            assertEquals(listOf("", null, true), listOf(lu.chaine, lu.titre, lu.verrouille))
            assertEquals(Passage.Verrouille, donnees.enregistrements.passage(depart.id))
            enregistreur.arreter()
            assertEquals(CauseFin.ARRETE, fin().cause)
        }

    /** Refusé sans rien attendre, refusé une fois la connexion prise, ou commencé : toujours une vraie réponse. */
    @Test
    fun demarrerRendToujoursUnDepart() =
        essai {
            reponses["/a"] = { if (http.demandes == 1) texte("<html></html>") else sansFin() }
            // Le type est écrit : une aide qui rendrait autre chose ne se compilerait plus.
            val apresLaConnexion: Depart = lancer()
            val premier: Depart = lancer()
            val sansAttendre: Depart = lancer()
            val rendus: List<Any> = listOf(apresLaConnexion, premier, sansAttendre)
            assertTrue("$rendus", rendus.all { it is Depart })
            assertEquals(CauseFin.FORMAT, (apresLaConnexion as Depart.Refuse).cause)
            noms += nom((premier as Depart.Commence).id)
            assertEquals(CauseFin.DEJA_EN_COURS, (sansAttendre as Depart.Refuse).cause)
            enregistreur.arreter()
            enregistreur.actif.first { !it }
        }

    /** Refusé une fois la connexion prise : la vidéo ne finit qu'après l'annonce, pour que le direct puisse revenir. */
    @Test
    fun unContenuRefuseNeLaisseRien() =
        essai {
            val entete = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n"
            val refuses =
                mapOf(
                    CauseFin.FMP4 to "$entete#EXT-X-MAP:URI=\"i.mp4\"\n1.m4s",
                    CauseFin.PROTEGE to "$entete#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"\n1.ts",
                    CauseFin.FORMAT to "<html></html>",
                )
            refuses.forEach { (cause, contenu) ->
                reponses["/a"] = { texte(contenu) }
                val annonces = CopyOnWriteArrayList<EnCours>()
                val restee = CopyOnWriteArrayList<Boolean>()
                val guet =
                    portee.launch {
                        enregistreur.enCours.collect {
                            if (it != null) {
                                annonces += it
                                launch { restee += it.video.await() != null || enregistreur.enCours.value != null }
                            }
                        }
                    }
                assertEquals(cause, (lancer() as Depart.Refuse).cause)
                delay(200)
                guet.cancel()
                assertEquals(listOf(false), restee.toList())
                assertNull(donnees.enregistrements.enregistrement(annonces.single().id))
                val fin = enregistreur.derniere.value!!
                assertEquals(listOf(cause, false), listOf(fin.cause, fin.gardee))
            }
        }

    @Test
    fun laListeMiseAJourNArreteRien() =
        essai {
            val coupee = video.copyOf(500 * PAQUET)
            val renommee = CountDownLatch(1)
            val finie =
                object : InputStream() {
                    override fun read(): Int = -1.also { renommee.await(20, TimeUnit.SECONDS) }
                }
            reponses["/a"] = {
                val premiere = ReponseEssai(corps = SequenceInputStream(coupee.inputStream(), finie))
                if (http.demandes == 1) premiere else sansFin()
            }
            val enCours = commencer()
            // Renommée, avec un nouveau numéro : seule son adresse la reconnaît, et la reconnexion la retrouve.
            importer("Une nouvelle")
            renommee.countDown()
            val ecrite = enCours.video.await()!!
            assertTrue(enCours.concerne(chaine()))
            while (ecrite.suiteDe(0) == null) delay(50)
            assertEquals(coupee.size.toLong(), ecrite.suiteDe(0))
            assertNotNull(enregistreur.enCours.value)

            // Une coupure se note sans attendre la fin.
            suspend fun notees() = (donnees.enregistrements.passage(enCours.id) as Passage.Enregistre).coutures

            while (notees().isEmpty()) delay(100)
            assertEquals(listOf(coupee.size.toLong()), notees())
            enregistreur.arreter()
            assertEquals(CauseFin.ARRETE, fin().cause)
        }

    @Test
    fun unVerrouPoseEnRouteArreteALaProchaineConnexion() =
        essai {
            reponses["/a"] = {
                // Le verrou est posé avant que la première réponse finisse.
                runBlocking { donnees.marquer(chaine().id, Genre.VERROU, true) }
                ReponseEssai(corps = video.inputStream())
            }
            val depart = lancer() as Depart.Commence
            val fin = fin()
            assertEquals(CauseFin.VERROUILLEE, fin.cause)
            noms += nom(depart.id)
            assertEquals(1, http.demandes)
            assertTrue(fin.gardee)
            assertEquals("", donnees.enregistrements.enregistrement(depart.id)!!.chaine)
        }

    @Test
    fun ilSArreteALHeureEtAuPlusTard() =
        essai {
            reponses["/a"] = { sansFin() }
            val court = nouveau(dureeMaxMs = 1_500)
            commencer(court)
            assertEquals(CauseFin.DUREE, fin(court).cause)
            val prevu = lancer(jusqua = System.currentTimeMillis() + 1_500) as Depart.Commence
            noms += nom(prevu.id)
            assertEquals(CauseFin.ARRETE, fin().cause)
        }

    /** Android ferme de force une application dont un seul fichier reste ouvert sur la clé. */
    @Test
    fun laCleQuiPartFermeToutAussitot() =
        essai {
            reponses["/a"] = { sansFin() }
            val enCours = commencer()
            val ecrite = enCours.video.await()!!
            ecrite.lire(video.size)
            val nom = noms.single()
            assertTrue("${ouverts(nom)}", ouverts(nom) > 0)
            // Une autre clé ne le concerne pas.
            enregistreur.libererSupport("/storage/0000-0000")
            enregistreur.libererSupport(dossier.repere.dropLast(1))
            delay(300)
            assertNotNull(enregistreur.enCours.value)

            val debut = System.nanoTime()
            enregistreur.libererSupport(File(dossier.repere).parent!!)
            while (ouverts(nom) > 0) delay(10)
            val duree = (System.nanoTime() - debut) / 1_000_000
            assertTrue("$duree ms", duree < 1_000)
            val fin = fin()
            assertEquals(listOf(CauseFin.SUPPORT, true), listOf(fin.cause, fin.gardee))
            // De retour, ce qui était écrit se relit.
            val passage = donnees.enregistrements.passage(enCours.id) as Passage.Enregistre
            Relue(dossier, passage.nom, passage.parties, passage.coutures).use {
                assertArrayEquals(video, it.lire(video.size))
            }
        }

    /** Fini depuis peu, ses fichiers sont encore ouverts pour l'écran : ils se ferment aussi. */
    @Test
    fun laCleRetireeJusteApresLaFinNeGardeAucunFichier() =
        essai {
            reponses["/a"] = { sansFin() }
            commencer()
            enregistreur.arreter()
            fin()
            val nom = noms.single()
            assertTrue(ouverts(nom) > 0)
            enregistreur.libererSupport(dossier.repere)
            while (ouverts(nom) > 0) delay(10)
        }

    /** Comme si Android avait fermé l'application de force : la ligne est restée sans fin. */
    private suspend fun laisserInacheve(octets: Int): Inscrit {
        val inscrit = donnees.enregistrements.inscrire(chaine().id, "Titre", dossier.repere)!!
        noms += inscrit.nom
        if (octets > 0) {
            Ecriture(dossier, inscrit.nom, 1_000L * PAQUET) { 0L }.use { it.ecrire(video, 0, octets) }
        } else {
            dossier.creer(nomPartie(inscrit.nom, 1)).close()
        }
        donnees.enregistrements.noter(inscrit.id, 1, minOf(octets, 188).toLong(), emptyList())
        return inscrit
    }

    @Test
    fun tuePuisRouvertIlSeRelit() =
        essai {
            val inscrit = laisserInacheve(video.size)
            rouvrir()
            val neuf = nouveau()
            neuf.reparer()
            val fin = neuf.derniere.value!!
            assertEquals(listOf(inscrit.id, CauseFin.INTERROMPU, true), listOf(fin.id, fin.cause, fin.gardee))
            // Les fichiers en disent plus que la base : trois parties, et tous leurs octets.
            val garde = donnees.enregistrements.enregistrement(inscrit.id)!!
            assertEquals(listOf(CauseFin.INTERROMPU, video.size.toLong()), listOf(garde.cause, garde.octets))
            val passage = donnees.enregistrements.passage(inscrit.id) as Passage.Enregistre
            assertEquals(3, passage.parties)
            Relue(dossier, passage.nom, passage.parties, passage.coutures).use {
                assertArrayEquals(video, it.lire(video.size))
            }
        }

    @Test
    fun laCleAbsenteALOuvertureEstLaRaison() =
        essai {
            val inscrit = laisserInacheve(1_880)
            val vide = laisserInacheve(0)
            dossier.parti = true
            enregistreur.reparer()
            val lus = listOf(inscrit, vide).map { donnees.enregistrements.enregistrement(it.id)!!.cause }
            assertEquals(listOf(CauseFin.SUPPORT, CauseFin.SUPPORT), lus)
            assertEquals(CauseFin.SUPPORT, enregistreur.derniere.value!!.cause)
        }

    @Test
    fun reparerEffaceCeQuiEstVideEtLaisseCeluiQuiTourne() =
        essai {
            val vide = laisserInacheve(0)
            reponses["/a"] = { sansFin() }
            val enCours = commencer()
            enregistreur.reparer()
            assertNull(donnees.enregistrements.enregistrement(vide.id))
            assertFalse(File(dossier.repere, nomPartie(vide.nom, 1)).exists())
            assertNull(donnees.enregistrements.enregistrement(enCours.id)!!.cause)
            assertNotNull(enregistreur.enCours.value)
            enregistreur.arreter()
            enregistreur.actif.first { !it }
        }
}
