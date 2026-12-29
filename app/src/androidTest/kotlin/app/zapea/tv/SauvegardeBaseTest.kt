package app.zapea.tv

import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.guide.recherche
import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.sauvegarde.CauseSauvegarde
import app.zapea.coeur.sauvegarde.EchecSauvegarde
import app.zapea.coeur.sauvegarde.EcrivainSauvegarde
import app.zapea.coeur.sauvegarde.Element
import app.zapea.coeur.sauvegarde.LecteurSauvegarde
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.coeur.secrets.Relecture
import app.zapea.tv.donnees.Contenu
import app.zapea.tv.donnees.INDEX_DEPUIS
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Passage
import app.zapea.tv.donnees.Reponse
import app.zapea.tv.donnees.video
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
private const val AFFICHE = "http://serveur-invente.invalid/affiche.jpg"

/** Une sauvegarde faite sur une box, relue sur une autre dont la clé est différente. */
@RunWith(AndroidJUnit4::class)
class SauvegardeBaseTest : EssaiBase() {
    private val reglages = mapOf("langue" to "en", "delai_listes" to "12", "reprise" to "non")
    private val tables = listOf("coffre", "liste", "chaine", "marque", "reglage", "guide", "favori_titre", "position")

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

    private suspend fun titres(
        liste: Long,
        sorte: Sorte = Sorte.FILM,
    ) = donnees.films.categories(liste, sorte).flatMap { donnees.films.page(it.id, 0, 9) }

    /** Un compte et un fichier avec des films et une série, favoris et commencés. Rend le compte. */
    private suspend fun remplirDeFilms(): Long {
        val compte = donnees.ajouterListe("Compte", Acces.Xtream("x.invalid", "moi", "inventé"))
        donnees.importer(compte, sequenceOf(ChaineImportee("X", "G", "x:7"))) { InfosListe() }
        donnees.films.ranger(compte, Sorte.FILM, mapOf("5" to "Drames", "6" to "Nuit"))
        donnees.films.ranger(compte, Sorte.SERIE, mapOf("5" to "Feuilletons"))
        val (drames, nuit) = donnees.films.categories(compte, Sorte.FILM)
        donnees.films.remplir(drames.id, sequenceOf(film(1), film(2, adulte = true)))
        donnees.films.remplir(nuit.id, sequenceOf(film(3)))
        val serie = TitreImporte("s:7", "Une série", affiche = AFFICHE, sorte = Sorte.SERIE)
        val feuilletons = donnees.films.categories(compte, Sorte.SERIE).single()
        donnees.films.remplir(feuilletons.id, sequenceOf(serie))
        val fichier = donnees.ajouterListe("Fichier", Acces.Fichier)
        donnees.importer(fichier, sequenceOf(chaine("Une"))) { InfosListe() }
        val m3u = TitreImporte("m:|Film M3U", "Film M3U", groupe = "G", repere = "r", adresse = "http://x.invalid/r")
        donnees.films.remplacerM3u(fichier, listOf(m3u), 0)

        (titres(compte) + titres(compte, Sorte.SERIE) + titres(fichier)).forEach { donnees.favoris.poser(it) }
        val episode = Episode("e:71", 2, 3, "", "mkv", 0)
        val suivi = titres(compte, Sorte.SERIE).single().video(episode)
        donnees.positions.garder(titres(compte).first().video(), 60_000, 3_600_000, finie = false)
        donnees.positions.garder(suivi, 1_200_000, 2_400_000, finie = false)
        return compte
    }

    private fun film(
        numero: Int,
        adulte: Boolean = false,
    ) = TitreImporte("f:$numero", "Film $numero", "mkv", adulte, affiche = AFFICHE, annee = "2019", note = "7.1")

    private suspend fun nomsFavoris() = donnees.favoris.page(null, 0, 9).map { it.nom }

    @Test
    fun favorisEtPositionsReviennentSurUneAutreTele() =
        runBlocking {
            remplirDeFilms()
            val attendu = donnees.sauvegarde.contenu()
            assertEquals(5 to 2, attendu.titres to attendu.commences)
            val noms = listOf("Film M3U", "Une série", "Film 3", "Film 2", "Film 1")
            assertEquals(noms, nomsFavoris())
            val elements = elements()
            autreBox()
            val prete = preparer(elements)
            assertEquals(attendu, prete.contenu)
            // Rien ne se voit avant la bascule.
            assertTrue(nomsFavoris().isEmpty() && donnees.positions.commences(9).isEmpty())
            assertTrue(donnees.sauvegarde.remplacer(prete, null))
            assertEquals(attendu, donnees.sauvegarde.contenu())

            assertEquals(noms, nomsFavoris())
            val premier = donnees.favoris.page(false, 3, 1).single()
            assertEquals(listOf("2019", "7.1", "mkv"), premier.run { listOf(annee, note, conteneur) })
            // Chiffrée de nouveau, avec la clé de cette télé.
            assertEquals(AFFICHE, donnees.films.affiche(premier))
            verifierAucuneTrace(contexte, "serveur-invente")
            val (serie, film) = donnees.positions.commences(9)
            assertEquals(listOf("Une série", 2, 3, 1_200_000L), serie.run { listOf(nom, saison, episode, position) })
            assertEquals("e:71" to "s:7", serie.cle to serie.titre)
            assertEquals(AFFICHE, donnees.positions.affiche(serie))
            assertEquals("Film 1" to 60_000L, film.nom to film.position)
        }

    @Test
    fun unVerrouNeSePerdPasALaRestauration() =
        runBlocking {
            val compte = remplirDeFilms()
            Parental(donnees).choisir("0042", null)
            donnees.verrouillerCategorie(donnees.films.categories(compte, Sorte.FILM)[1].id)
            executer("UPDATE favori_titre SET verrous = '' WHERE cle = 's:7'")
            val masques = listOf("Film M3U", "", "", "", "Film 1")
            assertEquals(masques, nomsFavoris())
            // Le même titre écrit deux fois, la seconde sans rien de ce qui le protège.
            val doublons = elements().flatMap { listOfNotNull(it, (it as? Element.FilmFavori)?.sansVerrou()) }
            autreBox()
            assertTrue(donnees.sauvegarde.remplacer(preparer(doublons), null))
            assertEquals(masques, nomsFavoris())
            val caches = donnees.favoris.page(null, 1, 3)
            caches.forEach {
                assertNull(donnees.films.affiche(it))
                assertTrue(donnees.films.ferme(it.liste, it.trace))
            }
            val accord = (Parental(donnees).essayer("0042") as Reponse.Bon).accord
            assertEquals(listOf(AFFICHE), caches.map { donnees.films.affiche(it, accord) }.distinct())

            // Le catalogue revient sans la catégorie verrouillée : le film qui en venait reste fermé.
            val liste = caches.first().liste
            donnees.films.ranger(liste, Sorte.FILM, mapOf("5" to "Drames"))
            val drames = donnees.films.categories(liste, Sorte.FILM).single()
            donnees.films.remplir(drames.id, sequenceOf(film(1), film(3)))
            val (libre, ferme) = donnees.films.page(drames.id, 0, 9)
            assertTrue(donnees.films.passage(libre.video()) is Passage.Libre)
            assertEquals(Passage.Verrouille, donnees.films.passage(ferme.video()))
        }

    /** Une autre télé a pu oublier d'où venait le titre : sa ligne ne doit rien retirer à la première. */
    private fun Element.FilmFavori.sansVerrou() =
        Element.FilmFavori(cle, empreinte, nom, conteneur, false, listOf("cf:5"), affiche, annee, note, quand)

    /** Juste après une restauration, un compte n'a encore aucune catégorie : tout vient de ce qui a été gardé. */
    @Test
    fun unTitreRestaureSOuvreAvantQueLeCatalogueSoitLu() =
        runBlocking {
            remplirDeFilms()
            val elements = elements()
            autreBox()
            assertTrue(donnees.sauvegarde.remplacer(preparer(elements), null))
            val garde = donnees.favoris.page(false, 3, 1).single()
            val commence = donnees.positions.commences(9).last()
            val liste = garde.liste
            assertEquals("Film 1" to "Film 1", garde.nom to commence.nom)
            // Ni adresse, ni catégorie où la chercher ; mais on sait déjà que le code n'est pas demandé.
            assertEquals(Passage.Illisible, donnees.films.passage(garde.video()))
            assertTrue(donnees.favoris.categories(garde.liste, garde.trace).isEmpty())
            assertFalse(donnees.films.ferme(liste, garde.trace))

            donnees.films.ranger(liste, Sorte.FILM, mapOf("5" to "Drames", "6" to "Nuit"))
            val drames = donnees.films.categories(liste, Sorte.FILM).first()
            assertEquals(listOf(drames.id), donnees.favoris.categories(garde.liste, garde.trace))
            assertEquals(listOf(drames.id), donnees.positions.categories(commence))
            donnees.films.remplir(drames.id, sequenceOf(film(1), film(2, adulte = true)))
            val retrouve = donnees.films.titre(liste, garde.trace)!!
            assertEquals("Film 1", retrouve.nom)
            assertTrue(donnees.films.passage(retrouve.video()) is Passage.Libre)
            assertEquals(60_000L, donnees.positions.avancement(retrouve.video())!!.positionMs)
        }

    @Test
    fun lIndexNePartPas() =
        runBlocking {
            remplirDeFilms()
            donnees.regler(INDEX_DEPUIS, "1")
            val trouves = donnees.repertoire.chercher(recherche("film")!!)
            assertEquals(4, trouves.films.size)
            val elements = elements()
            assertTrue(elements.none { it is Element.Reglage && it.cle == INDEX_DEPUIS })
            assertTrue(donnees.sauvegarde.remplacer(preparer(elements), null))
            // Les listes ne sont plus les mêmes : la préparation en cours n'a plus d'objet.
            assertNull(donnees.reglage(INDEX_DEPUIS))
            donnees.retirerInachevees()
            assertEquals(0, donnees.repertoire.avancement(0).titres)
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
