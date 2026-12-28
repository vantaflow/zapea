package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.essai.guideXmltv
import app.zapea.coeur.essai.heure
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.GuideSuivi
import app.zapea.tv.donnees.Parental
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.listes.Bilan
import app.zapea.tv.listes.BilanGuides
import app.zapea.tv.listes.Delais
import app.zapea.tv.listes.Guides
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.listes.Occupation
import app.zapea.tv.listes.Telechargement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val HEURE = 3_600_000L

/** Du téléchargement à la base, sur un faux fournisseur. */
@RunWith(AndroidJUnit4::class)
class GuideImportTest : EssaiListes() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val depart = System.currentTimeMillis() / HEURE * HEURE
    private var maintenant = depart
    private val base get() = "http://localhost:${http.port}"

    @After
    fun arreterGuides() = finir(portee)

    private fun guides(limite: Long = 50_000_000) =
        Guides(
            donnees = donnees,
            telechargement = Telechargement(journal::noter, limite, Delais(5_000, 10_000)),
            noter = journal::noter,
            enLigne = { enLigne },
            portee = portee,
            libre = { 1_000_000_000L },
            attenteMs = 100,
        ) { maintenant }

    /** Liste M3U qui annonce le guide « /[nom].xml ». Chaque chaîne s'écrit « nom » ou « nom=identifiant ». */
    private suspend fun liste(
        nom: String,
        vararg chaines: String,
    ): Long {
        val lignes =
            chaines.joinToString("") {
                val id = it.substringAfter('=', "")
                val titre = it.substringBefore('=')
                "#EXTINF:-1 tvg-id=\"$id\",$titre\nhttp://x.invalid/$nom/$titre\n"
            }
        reponses["/$nom"] = { texte("#EXTM3U url-tvg=\"$base/$nom.xml\"\n$lignes") }
        assertTrue(importateur.ajouter(nom, Acces.M3u("$base/$nom")) is Bilan.Reussi)
        return donnees.listes().last().id
    }

    private fun servir(
        nom: String,
        vararg ids: String,
        heures: Int = 4,
    ) {
        reponses["/$nom.xml"] = { ReponseEssai(corps = FluxFabrique(guideXmltv(ids.toList(), depart, heures))) }
    }

    private suspend fun chaine(
        liste: Long,
        rang: Int = 0,
    ): Chaine = donnees.chaines(liste, rang, 1).single()

    private suspend fun titres(chaine: Chaine): List<String> {
        val trouves = donnees.guides.programmes(listOf(chaine.id), depart, depart + 12 * HEURE)
        return trouves[chaine.id].orEmpty().map { it.titre }
    }

    private suspend fun suivi(): GuideSuivi = donnees.guides.suivis().single()

    @Test
    fun chaqueListeChargeSonGuideEtLeRattacheAuxBonnesChaines() =
        runBlocking {
            val une = liste("une", "A=a.fr", "Nom b.fr", "C=inconnue")
            val deux = liste("deux", "A=A.FR")
            servir("une", "a.fr", "b.fr", "z.fr", heures = 2)
            servir("deux", "a.fr", heures = 1)
            guides().rattraper()
            assertEquals(listOf("Émission 0 de a.fr", "Émission 1 de a.fr"), titres(chaine(une)))
            // Sans identifiant : reliée par son nom.
            assertEquals("Émission 0 de b.fr", titres(chaine(une, 1)).first())
            assertTrue(titres(chaine(une, 2)).isEmpty())
            assertEquals(listOf("Émission 0 de a.fr"), titres(chaine(deux)))
            val fiche = donnees.guides.fiche(chaine(une).id, depart + 60_000)
            assertEquals("Émission 0 de a.fr", fiche.actuel!!.programme.titre)
            assertEquals("Un résumé inventé.", fiche.actuel!!.resume)
            assertEquals("Émission 1 de a.fr", fiche.suivant!!.titre)

            donnees.supprimer(une)
            assertEquals(1, compterProgrammes())
        }

    @Test
    fun deNouveauxIdentifiantsFontReprendreLeGuideALaNouvelleAdresse() =
        runBlocking {
            val une = liste("une", "A=a.fr")
            servir("une", "a.fr", heures = 1)
            // La base note la vraie heure : celle du rattrapage ne doit pas être en retard sur elle.
            maintenant = System.currentTimeMillis() + 60_000
            val guides = guides()
            guides.rattraper()
            guides.demarrer()
            var demandes = 0
            // L'import dure plus que l'attente du guide : celui-ci repart d'abord avec l'ancienne adresse.
            reponses["/neuve"] = {
                Thread.sleep(1_500)
                texte("#EXTM3U url-tvg=\"$base/neuve.xml\"\n#EXTINF:-1 tvg-id=\"a.fr\",A\nhttp://x.invalid/une/A\n")
            }
            reponses["/neuve.xml"] = {
                demandes++
                ReponseEssai(corps = FluxFabrique(guideXmltv(listOf("a.fr"), depart, 3)))
            }
            val misesAJour = MisesAJour(donnees, importateur, portee, guides)
            assertTrue(misesAJour.ressaisir(une, Acces.M3u("$base/neuve")))
            repeat(200) { if (titres(chaine(une)).size != 3) delay(50) }
            assertEquals(3, titres(chaine(une)).size)
            assertEquals(1, demandes)
        }

    @Test
    fun leGuideSeMetAJourToutesLesVingtQuatreHeures() =
        runBlocking {
            liste("une", "A=a.fr")
            var demandes = 0
            reponses["/une.xml"] = {
                demandes++
                ReponseEssai(corps = FluxFabrique(guideXmltv(listOf("a.fr"), depart, 60)))
            }
            guides().rattraper()
            // La base note la vraie heure : seule celle du rattrapage avance.
            maintenant = System.currentTimeMillis() + 23 * HEURE
            guides().rattraper()
            assertEquals(1, demandes)
            maintenant += 2 * HEURE
            guides().rattraper()
            assertEquals(2, demandes)
        }

    @Test
    fun toutEchecGardeLAncienGuide() =
        runBlocking {
            val chaine = chaine(liste("une", "A=a.fr"))
            servir("une", "a.fr", heures = 3)
            guides().rattraper()
            val avant = titres(chaine)
            assertEquals(3, avant.size)
            val gros = guideXmltv(listOf("a.fr"), depart, 70, resume = "x".repeat(500))
            val coupe = guideXmltv(listOf("a.fr"), depart, 5).toList().dropLast(1)
            val cas =
                listOf<Pair<CauseEchec, () -> ReponseEssai>>(
                    CauseEchec.TROP_GROS to { ReponseEssai(corps = FluxFabrique(gros)) },
                    CauseEchec.COUPEE to { ReponseEssai(corps = FluxFabrique(coupe.asSequence())) },
                    CauseEchec.REFUSE to { ReponseEssai("403 Refus") },
                    CauseEchec.PAS_UNE_LISTE to { texte("<html></html>") },
                    CauseEchec.VIDE to { texte("<tv></tv>") },
                )
            cas.forEach { (cause, reponse) ->
                reponses["/une.xml"] = { reponse() }
                guides(limite = 30_000).lancer(suivi().id).join()
                assertEquals(cause, suivi().historique.echec)
                assertEquals(avant, titres(chaine))
                assertEquals(3, compterProgrammes())
            }
        }

    @Test
    fun lesDefinitionsExterieuresNeSontJamaisDemandees() =
        runBlocking {
            val chaine = chaine(liste("une", "A=a.fr"))
            var demandes = 0
            reponses["/piege"] = { texte("volé").also { demandes++ } }
            val entete = "<!DOCTYPE tv SYSTEM \"$base/piege\" [<!ENTITY p SYSTEM \"$base/piege\">]>"
            val heures = "start=\"${heure(depart)}\" stop=\"${heure(depart + HEURE)}\""
            val suite = "start=\"${heure(depart + HEURE)}\" stop=\"${heure(depart + 2 * HEURE)}\""
            reponses["/une.xml"] = {
                texte(
                    "$entete<tv><programme $heures channel=\"a.fr\"><title>Un &p;</title></programme>" +
                        "<programme $heures channel=\"a.fr\"><title>Cassé</desc></programme>" +
                        "<programme $suite channel=\"a.fr\"><title>Deux</title></programme></tv>",
                )
            }
            guides().rattraper()
            assertEquals(0, demandes)
            assertEquals(listOf("Un &p;", "Deux"), titres(chaine))
            assertEquals(1, suivi().ignores)
        }

    @Test
    fun masqueeOuVerrouilleeUneChaineNeMontreAucunProgramme() =
        runBlocking {
            val liste = liste("une", "A=a.fr", "B=a.fr")
            servir("une", "a.fr")
            guides().rattraper()
            val a = chaine(liste)
            val b = chaine(liste, 1)
            val accord = Parental(donnees).choisir("1234", null)!!
            donnees.marquer(a, Genre.VERROU, true)
            donnees.marquer(b, Genre.MASQUE, true)
            assertTrue(titres(a).isEmpty() && titres(b).isEmpty())
            assertNull(donnees.guides.fiche(a.id, depart).actuel)
            assertNull(donnees.guides.fiche(b.id, depart, accord).actuel)
            val permise = donnees.guides.fiche(a.id, depart, accord)
            assertEquals("Émission 0 de a.fr", permise.actuel!!.programme.titre)
        }

    @Test
    fun leGuideCedeLaConnexionQuandLaVideoEstRefusee() =
        runBlocking {
            val chaine = chaine(liste("une", "A=a.fr"))
            var demandes = 0
            reponses["/une.xml"] = {
                demandes++
                if (demandes == 1) ReponseEssai(corps = Lent()) else guideCourt()
            }
            val guides = guides()
            guides.lecture(Occupation.OUVERTURE)
            val rattrapage = launch(Dispatchers.Default) { guides.rattraper() }
            delay(500)
            assertEquals(0, demandes)
            guides.lecture(Occupation.IMAGE)
            attendre { demandes == 1 }
            guides.lecture(Occupation.REFUSEE)
            attendre { guides.enCours.value.isEmpty() }
            rattrapage.join()
            guides.lecture(Occupation.LIBRE)
            attendre { titres(chaine).isNotEmpty() }
            assertEquals(2, demandes)
        }

    @Test
    fun supprimerUneListeRendToutDeSuiteLaConnexionDeSonGuide() =
        runBlocking {
            val liste = liste("une", "A=a.fr")
            var demandes = 0
            reponses["/une.xml"] = { ReponseEssai(corps = Lent()).also { demandes++ } }
            val guides = guides()
            guides.lancer(suivi().id)
            attendre { demandes == 1 }
            val debut = System.nanoTime()
            assertTrue(MisesAJour(donnees, importateur, portee, guides).supprimer(liste))
            val duree = (System.nanoTime() - debut) / 1_000_000
            assertTrue("$duree ms", duree < 3_000)
            assertTrue(guides.enCours.value.isEmpty() && donnees.guides.suivis().isEmpty())
        }

    @Test
    fun unFichierNeFaitPasAppelerLaMaison() =
        runBlocking {
            var demandes = 0
            reponses["/maison.xml"] = { guideCourt().also { demandes++ } }
            val liste = "#EXTM3U url-tvg=\"$base/maison.xml\"\n#EXTINF:-1 tvg-id=\"a.fr\",A\nhttp://x.invalid/a\n"
            val bilan = importateur.ajouter("Fichier", Acces.Fichier, { liste.byteInputStream() })
            assertTrue("$bilan", bilan is Bilan.Reussi)
            guides().rattraper()
            assertEquals(0, demandes)
            assertEquals(CauseEchec.SERVEUR, suivi().historique.echec)
        }

    @Test
    fun unGuideAjouteSertAuxListesQuiNEnOntPas() =
        runBlocking {
            val liste = liste("une", "A=a.fr", "B=b.fr")
            servir("une", "a.fr")
            servir("plus", "a.fr", "b.fr", heures = 2)
            val guides = guides()
            assertEquals(BilanGuides.Reussi(4, 0), guides.tester("$base/plus.xml"))
            assertEquals(BilanGuides.Echec(CauseEchec.INTROUVABLE), guides.tester("$base/rien.xml"))
            val ajoute = donnees.guides.ajouter("$base/plus.xml")
            guides.rattraper()
            // Le guide de la liste passe d'abord ; l'autre complète.
            assertEquals(4, titres(chaine(liste)).size)
            assertEquals(2, titres(chaine(liste, 1)).size)
            verifierAucuneTrace(contexte, "plus.xml")
            guides.retirer(ajoute)
            assertTrue(titres(chaine(liste, 1)).isEmpty())
        }

    @Test
    fun uneListeAjouteeApresUnGuideYTrouveAussiSesProgrammes() =
        runBlocking {
            liste("une", "A=a.fr")
            servir("plus", "a.fr", "b.fr", heures = 2)
            donnees.guides.ajouter("$base/plus.xml")
            maintenant = System.currentTimeMillis() + 60_000
            val guides = guides()
            guides.rattraper()
            val deux = liste("deux", "B=b.fr")
            guides.rattraper()
            assertEquals(2, titres(chaine(deux)).size)
            // Absente pendant un chargement, puis de retour.
            donnees.activer(deux, false)
            // Depuis le début de l'heure, comme le guide : l'heure réelle ferait échouer l'essai à la 59e minute.
            maintenant = depart + 25 * HEURE + 60_000
            guides.rattraper()
            assertTrue(titres(chaine(deux)).isEmpty())
            donnees.activer(deux, true)
            maintenant += 60_000
            guides.rattraper()
            // Un jour plus tard, le premier programme est trop ancien pour être gardé.
            assertEquals(listOf("Émission 1 de b.fr"), titres(chaine(deux)))
        }

    @Test
    fun unGrosGuideRespecteLePlafondEtGardeLesHeuresProches() =
        runBlocking {
            val noms = List(300) { "C$it=c$it" }
            val liste = liste("une", *noms.toTypedArray())
            // Mille chaînes, dont trois cents connues : 70 000 programmes à lire, 21 000 utiles.
            val tous = List(1_000) { "c$it" }
            reponses["/une.xml"] = { ReponseEssai(corps = FluxFabrique(guideXmltv(tous, depart, 70))) }
            val debut = System.nanoTime()
            val petit =
                Guides(
                    donnees,
                    Telechargement(journal::noter, 50_000_000),
                    journal::noter,
                    { true },
                    portee,
                    { 4_500_000L },
                ) { maintenant }
            petit.rattraper()
            val duree = (System.nanoTime() - debut) / 1_000_000
            assertTrue("$duree ms : ${suivi()}", suivi().octets in 1..1_500_000 && duree < 120_000)
            listOf(0, 299).forEach { assertTrue("$it", titres(chaine(liste, it)).size >= 11) }
        }

    private fun guideCourt() = ReponseEssai(corps = FluxFabrique(guideXmltv(listOf("a.fr"), depart, 3)))

    private suspend fun attendre(voulu: suspend () -> Boolean) {
        repeat(200) {
            if (voulu()) return
            delay(50)
        }
        throw AssertionError("attente trop longue")
    }

    private suspend fun compterProgrammes(): Int = donnees.guides.compter()

    /** Deux gros guides : le premier chargé ne prend pas la place du second. */
    @Test
    fun chaqueGuideAUnePartEgaleEtDitCombienIlGarde() =
        runBlocking {
            val noms = List(100) { "C$it=c$it" }
            liste("une", *noms.toTypedArray())
            liste("deux", *noms.toTypedArray())
            val tous = List(100) { "c$it" }
            listOf("une", "deux").forEach { nom ->
                reponses["/$nom.xml"] = { ReponseEssai(corps = FluxFabrique(guideXmltv(tous, depart, 70))) }
            }
            val petit =
                Guides(donnees, Telechargement(journal::noter), journal::noter, { true }, portee, { 1_500_000L }) {
                    maintenant
                }
            petit.rattraper()
            val suivis = donnees.guides.suivis()
            assertTrue("$suivis", suivis.all { it.historique.echec == null && it.programmes > 0 })
            assertEquals(compterProgrammes(), suivis.sumOf { it.programmes })
        }
}
