package app.zapea.tv

import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.sauvegarde.CauseSauvegarde
import app.zapea.coeur.sauvegarde.EchecSauvegarde
import app.zapea.coeur.sauvegarde.EcrivainSauvegarde
import app.zapea.coeur.sauvegarde.Element
import app.zapea.coeur.sauvegarde.LecteurSauvegarde
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.coeur.secrets.Relecture
import app.zapea.tv.donnees.Contenu
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Passage
import app.zapea.tv.donnees.Reponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

private const val MOT = "un mot inventé"

/** Une sauvegarde faite sur une box, relue sur une autre dont la clé est différente. */
@RunWith(AndroidJUnit4::class)
class SauvegardeBaseTest : EssaiBase() {
    private val reglages = mapOf("langue" to "en", "delai_listes" to "12", "reprise" to "non")
    private val tables = listOf("coffre", "liste", "chaine", "marque", "reglage", "guide")

    private fun chaine(
        nom: String,
        groupe: String = "G",
        serveur: String = "http://x.invalid",
    ) = ChaineImportee(nom, groupe, "m:|$nom", "$serveur/$nom", "$serveur/moi/code/$nom", 7, tvg = "$nom.tv")

    /** Une liste par adresse, un compte et un fichier, avec toutes les sortes de marques. */
    private suspend fun remplir() {
        val m3u = donnees.ajouterListe("Adresse", Acces.M3u("http://x.invalid/liste"))
        donnees.importer(m3u, sequenceOf(chaine("Une"), chaine("Deux"))) { InfosListe() }
        donnees.marquerFavori(donnees.chaines(m3u, 0, 1).single().id, true)
        val compte = donnees.ajouterListe("Compte", Acces.Xtream("x.invalid", "moi", "inventé"))
        donnees.importer(compte, sequenceOf(ChaineImportee("X", "G", "x:7"))) { InfosListe() }
        donnees.activer(compte, false)

        val fichier = donnees.ajouterListe("Fichier", Acces.Fichier)
        val revue = Relecture("append", 3, "?utc={utc}")
        val passee = ChaineImportee("Été", "H", "m:|Été", "r", "http://x.invalid/ete", 3, relecture = revue)
        val siennes = sequenceOf(passee, chaine("Verrouillée"), chaine("Masquée"), chaine("Zoom"))
        val infos = InfosListe(listOf("http://x.invalid/g"), "Europe/Paris", 2)
        donnees.importer(fichier, siennes) { infos }
        val lues = donnees.chaines(fichier, 0, 9)
        Parental(donnees).choisir("0042", null)
        donnees.marquer(lues[1], Genre.VERROU, true)
        donnees.marquer(lues[2], Genre.MASQUE, true)
        donnees.marquer(lues[3], Genre.ZOOM, true)
        donnees.marquerGroupe(fichier, "Futur", Genre.VERROU, true)
        donnees.guides.ajouter("http://x.invalid/guide.xml")
        reglages.forEach { (cle, valeur) -> donnees.regler(cle, valeur) }
        donnees.regler("vues", "propre à cette box")
    }

    private suspend fun elements(): List<Element> {
        val elements = mutableListOf<Element>()
        donnees.sauvegarde.exporter(elements::add)
        return elements
    }

    /** Autre box : base vide et nouvelle clé. */
    private fun autreBox() {
        donnees.fermer()
        ouvrirNeuve()
    }

    private suspend fun preparer(elements: List<Element>) = donnees.sauvegarde.preparer(elements.asSequence())

    /** Contenu exact des tables, lu par une autre connexion. */
    private fun copie(): Map<String, List<String>> {
        val chemin = contexte.getDatabasePath("essai.db").path
        return SQLiteDatabase.openDatabase(chemin, null, SQLiteDatabase.OPEN_READWRITE).use { base ->
            tables.associateWith { table ->
                base.rawQuery("SELECT * FROM $table", null).use { curseur ->
                    List(curseur.count) {
                        curseur.moveToNext()
                        (0 until curseur.columnCount).joinToString("|") { i ->
                            val octets = curseur.getType(i) == android.database.Cursor.FIELD_TYPE_BLOB
                            if (octets) curseur.getBlob(i).contentToString() else curseur.getString(i).orEmpty()
                        }
                    }
                }
            }
        }
    }

    @Test
    fun toutRevientSurUneAutreBox() =
        runBlocking {
            remplir()
            val attendu = donnees.sauvegarde.contenu()
            assertEquals(Contenu(3, 1, 1, 2, 1, true), attendu)
            val fichier = ByteArrayOutputStream()
            EcrivainSauvegarde(MOT, fichier, 100_000).use { ecrivain ->
                donnees.sauvegarde.exporter(ecrivain::ecrire)
                ecrivain.terminer()
            }
            autreBox()
            val prete =
                LecteurSauvegarde(MOT, fichier.toByteArray().inputStream()).use {
                    donnees.sauvegarde.preparer(it.elements())
                }
            assertEquals(attendu, prete.contenu)
            // Rien ne se voit avant la bascule.
            assertTrue(donnees.listes().none { it.prete })
            assertEquals(Contenu(), donnees.sauvegarde.contenu())
            assertTrue(donnees.sauvegarde.remplacer(prete, null))
            donnees.retirerInachevees()

            assertEquals(attendu, donnees.sauvegarde.contenu())
            val listes = donnees.listes()
            assertEquals(listOf("Adresse", "Compte", "Fichier"), listes.map { it.nom })
            assertEquals(listOf(true, false, true), listes.map { it.active })
            assertTrue(listes.all { it.prete && !it.aRessaisir })
            assertEquals("inventé", (donnees.acces(listes[1].id) as Acces.Xtream).motDePasse)
            reglages.forEach { (cle, valeur) -> assertEquals(cle, valeur, donnees.reglage(cle)) }
            assertNull(donnees.reglage("vues"))

            val chaines = donnees.chaines(listes[2].id, 0, 9)
            assertEquals(listOf("Été", "", "Zoom"), chaines.map { it.nom })
            assertEquals(4, listes[2].chaines)
            assertEquals(2, listes[2].ignorees)
            assertEquals("Europe/Paris", donnees.guide(listes[2].id)!!.fuseau)
            assertEquals("http://x.invalid/ete", (donnees.passage(chaines[0].id) as Passage.Libre).adresse)
            assertEquals("append", chaines[0].relecture)
            assertEquals(Passage.Verrouille, donnees.passage(chaines[1].id))
            assertEquals(listOf("Zoom"), donnees.marquees(listes[2].id, Genre.ZOOM).map { it.nom })
            assertTrue(Parental(donnees).essayer("0042") is Reponse.Bon)
            val guide = donnees.guides.suivis().first { it.liste == null }
            assertEquals("http://x.invalid/guide.xml", donnees.guides.source(guide.id)!!.adresse)
        }

    @Test
    fun lesMarquesRetrouventLeursChainesApresUnNouvelImport() =
        runBlocking {
            remplir()
            val elements = elements()
            autreBox()
            assertTrue(donnees.sauvegarde.remplacer(preparer(elements), null))
            rouvrir()
            val (m3u, _, fichier) = donnees.listes().map { it.id }
            // Seule l'adresse n'a pas changé : il faut la clé des empreintes de l'autre box.
            val renommee =
                ChaineImportee("Nouveau nom", "G", "m:|Nouveau nom", "http://x.invalid/Une", "http://x.invalid/1")
            donnees.importer(m3u, sequenceOf(chaine("Autre"), renommee)) { InfosListe() }
            assertEquals(listOf("Nouveau nom"), donnees.marquees(m3u, Genre.FAVORI).map { it.nom })

            val cachee =
                ChaineImportee("Rebaptisée", "G", "m:|Rebaptisée", "http://x.invalid/Verrouillée", "http://x.invalid/2")
            val future = chaine("Future", "Futur", "http://y.invalid")
            donnees.importer(fichier, sequenceOf(cachee, future, chaine("Libre"))) { InfosListe() }
            assertEquals(listOf("", "", "Libre"), donnees.chaines(fichier, 0, 9).map { it.nom })
        }

    @Test
    fun unFichierRefuseOuCoupeNeChangeRien() =
        runBlocking {
            remplir()
            val elements = elements()
            val avant = copie()
            val coupee =
                sequence {
                    yieldAll(elements)
                    throw EchecSauvegarde(CauseSauvegarde.REFUSE)
                }
            assertThrows(EchecSauvegarde::class.java) { runBlocking { donnees.sauvegarde.preparer(coupee) } }
            assertEquals(avant, copie())
            donnees.sauvegarde.abandonner(preparer(elements))
            assertEquals(avant, copie())

            // Application arrêtée entre les deux temps : le démarrage suivant efface ce qui était préparé.
            preparer(elements)
            rouvrir()
            assertEquals(3, donnees.listes().count { it.prete })
            donnees.retirerInachevees()
            assertEquals(avant, copie())
        }

    @Test
    fun unePannePendantLaBasculeNeChangeRien() =
        runBlocking {
            remplir()
            val prete = preparer(elements())
            val accord = (Parental(donnees).essayer("0042") as Reponse.Bon).accord
            val avant = copie()
            executer("CREATE TRIGGER panne BEFORE INSERT ON coffre BEGIN SELECT RAISE(ABORT, 'panne'); END")
            assertThrows(SQLException::class.java) {
                runBlocking { donnees.sauvegarde.remplacer(prete, accord) }
            }
            assertEquals(avant, copie())
            executer("DROP TRIGGER panne")
            assertTrue(donnees.sauvegarde.remplacer(prete, accord))
        }

    @Test
    fun unVerrouDemandeLeCodeDeCetteBox() =
        runBlocking {
            remplir()
            val sansVerrou = elements().filterNot { it is Element.Choix || it is Element.Code }
            val prete = preparer(sansVerrou)
            val avant = copie()
            assertFalse(donnees.sauvegarde.remplacer(prete, null))
            // Un nouveau code ne remplace pas celui qui existe, même avec l'accord.
            val accord = (Parental(donnees).essayer("0042") as Reponse.Bon).accord
            assertFalse(donnees.sauvegarde.remplacer(prete, accord, "1111"))
            assertEquals(avant, copie())
            assertEquals(2, donnees.nombreVerrous())

            assertTrue(donnees.sauvegarde.remplacer(prete, accord))
            donnees.retirerInachevees()
            assertEquals(Contenu(listes = 3, guides = 1), donnees.sauvegarde.contenu())
        }

    /** Comme après un retour à une version plus ancienne, qui ne connaît pas tout ce que la base contient. */
    @Test
    fun desValeursInconnuesNEmpechentPasDOuvrir() =
        runBlocking {
            remplir()
            val m3u = donnees.listes().first().id
            executer("UPDATE liste SET echec = 'CAUSE_FUTURE' WHERE id = $m3u")
            executer("INSERT INTO marque SELECT liste, 'GENRE_FUTUR', cle, empreinte FROM marque WHERE liste = $m3u")
            executer("UPDATE liste SET type = 'TYPE_FUTUR' WHERE nom = 'Compte'")
            rouvrir()
            val lues = donnees.listes()
            assertEquals(3, lues.size)
            assertNotNull(lues.first().historique.echec)
            assertEquals(3, donnees.sauvegarde.contenu().listes)
            val favori = donnees.favoris(m3u).single()
            donnees.formatImage(favori.id)
            donnees.importer(m3u, sequenceOf(chaine("Une"))) { InfosListe() }
            assertEquals(listOf("Une"), donnees.favoris(m3u).map { it.nom })
            assertTrue(copie().getValue("marque").any { "GENRE_FUTUR" in it })
        }

    @Test
    fun abandonnerTropTardNEffaceRien() =
        runBlocking {
            remplir()
            val prete = preparer(elements())
            val accord = (Parental(donnees).essayer("0042") as Reponse.Bon).accord
            assertTrue(donnees.sauvegarde.remplacer(prete, accord))
            donnees.sauvegarde.abandonner(prete)
            donnees.retirerInachevees()
            assertEquals(3, donnees.listes().count { it.prete })
            assertEquals(1, donnees.sauvegarde.contenu().favoris)
        }

    @Test
    fun unCodeSansVerrouEstProtegeAussi() =
        runBlocking {
            Parental(donnees).choisir("0042", null)
            val elements = elements().filterNot { it is Element.Code } + Element.Code("empreinte d'un autre")
            assertFalse(donnees.sauvegarde.remplacer(preparer(elements), null))
            assertTrue(Parental(donnees).essayer("0042") is Reponse.Bon)
        }

    @Test
    fun uneBoxNeuvePeutChoisirUnNouveauCode() =
        runBlocking {
            remplir()
            val elements = elements()
            autreBox()
            assertTrue(donnees.sauvegarde.remplacer(preparer(elements), null, "1234"))
            val parental = Parental(donnees)
            assertTrue(parental.essayer("0042") is Reponse.Faux)
            assertTrue(parental.essayer("1234") is Reponse.Bon)
            assertEquals(2, donnees.nombreVerrous())
        }

    @Test
    fun uneMiseAJourEnRetardNeFaitRienRevenir() =
        runBlocking {
            remplir()
            val ancienne = donnees.listes().first().id
            val accord = (Parental(donnees).essayer("0042") as Reponse.Bon).accord
            assertTrue(donnees.sauvegarde.remplacer(preparer(elements()), accord))
            assertThrows(IllegalStateException::class.java) {
                runBlocking { donnees.importer(ancienne, sequenceOf(chaine("Retard"))) { InfosListe() } }
            }
            assertNull(donnees.acces(ancienne))
            assertEquals(3, donnees.listes().count { it.prete })
            donnees.retirerInachevees()
            assertEquals(3, donnees.listes().size)
            assertNotNull(donnees.acces(donnees.listes().first().id))
        }

    @Test
    fun uneGrandeListeParFichierRevientEnEntier() =
        runBlocking {
            val liste = donnees.ajouterListe("Grande", Acces.Fichier)
            donnees.importer(liste, chaines(20_000)) { InfosListe() }
            val elements = elements()
            autreBox()
            assertTrue(donnees.sauvegarde.remplacer(preparer(elements), null))
            val revenue = donnees.listes().single()
            assertEquals(20_000, revenue.chaines)
            assertEquals(listOf("Chaîne 1", "Chaîne 2"), donnees.chaines(revenue.id, 0, 2).map { it.nom })
            assertEquals("Chaîne 20000", donnees.chaines(revenue.id, 19_999, 1).single().nom)
        }
}
