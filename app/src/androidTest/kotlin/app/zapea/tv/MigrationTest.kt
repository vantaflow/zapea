package app.zapea.tv

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.guide.cleGuide
import app.zapea.coeur.guide.recherche
import app.zapea.coeur.guide.simplifier
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.Chiffre
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.donnees.Avancement
import app.zapea.tv.donnees.CODE_PARENTAL
import app.zapea.tv.donnees.EnveloppeKeystore
import app.zapea.tv.donnees.LANGUE
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Passage
import app.zapea.tv.donnees.Reponse
import app.zapea.tv.donnees.empreinteNeuve
import app.zapea.tv.donnees.video
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val NOM = "essai.db"
private const val HEURE = 3_600_000L

/** Chaque base sortie dans une version installable doit s'ouvrir avec la version d'aujourd'hui, sans rien perdre. */
@RunWith(AndroidJUnit4::class)
class MigrationTest : EssaiBase() {
    private val maintenant = System.currentTimeMillis() / HEURE * HEURE
    private val cle = ByteArray(32) { (it * 7).toByte() }
    private val chiffre = Chiffre(cle)

    private fun JSONArray.textes() = List(length()) { getString(it) }

    private fun JSONObject.liste(nom: String) = optJSONArray(nom) ?: JSONArray()

    /** La base telle que cette version l'a créée, avec ses index, ses déclencheurs et sa signature. */
    private fun creer(version: Int): SQLiteDatabase {
        donnees.fermer()
        contexte.deleteDatabase(NOM)
        val chemin = contexte.getDatabasePath(NOM).apply { parentFile!!.mkdirs() }
        val essais = InstrumentationRegistry.getInstrumentation().context.assets
        val texte = essais.open("app.zapea.tv.donnees.Base/$version.json").use { it.readBytes().decodeToString() }
        val schema = JSONObject(texte).getJSONObject("database")
        val base = SQLiteDatabase.openOrCreateDatabase(chemin, null)
        val tables = schema.getJSONArray("entities")
        for (i in 0 until tables.length()) {
            val table = tables.getJSONObject(i)
            val nom = table.getString("tableName")
            val index = table.liste("indices")
            val ordres = List(index.length()) { index.getJSONObject(it).getString("createSql") }
            (listOf(table.getString("createSql")) + ordres).forEach { base.execSQL(it.replace("\${TABLE_NAME}", nom)) }
            table.liste("contentSyncTriggers").textes().forEach(base::execSQL)
        }
        schema.getJSONArray("setupQueries").textes().forEach(base::execSQL)
        base.version = version
        return base
    }

    private fun SQLiteDatabase.ajouter(
        table: String,
        vararg champs: Pair<String, Any?>,
    ) {
        val valeurs = ContentValues()
        champs.forEach { (nom, valeur) ->
            when (valeur) {
                null -> valeurs.putNull(nom)
                is ByteArray -> valeurs.put(nom, valeur)
                is Long -> valeurs.put(nom, valeur)
                is Int -> valeurs.put(nom, valeur)
                else -> valeurs.put(nom, valeur.toString())
            }
        }
        insertOrThrow(table, null, valeurs)
    }

    private fun SQLiteDatabase.liste(
        id: Long,
        nom: String,
        acces: Acces,
    ) = ajouter(
        "liste",
        "id" to id,
        "nom" to nom,
        "type" to acces.type.name,
        "acces" to chiffre.chiffrer("acces", acces.enTexte()),
        "generation" to 3,
        "guide" to chiffre.chiffrer("guide", "http://exemple.invalid/guide.xml"),
        "fuseau" to "Europe/Paris",
        "active" to 1,
        "importee" to maintenant,
        "tentative" to maintenant,
        "echec" to null,
        "chaines" to 3,
        "ignorees" to 1,
    )

    private fun SQLiteDatabase.chaine(
        ordre: Int,
        nom: String,
        verrouillee: Boolean = false,
    ) = ajouter(
        "chaine",
        "liste" to 1L,
        "generation" to 3,
        "ordre" to ordre,
        "nom" to nom,
        "nom_simple" to simplifier(nom),
        "groupe" to "Info",
        "cle" to "m:|$nom",
        "empreinte" to chiffre.empreinte("r$nom"),
        "adresse" to chiffre.chiffrer("adresse", "http://exemple.invalid/$nom.ts"),
        "numero" to ordre + 1,
        "logo" to chiffre.chiffrer("logo", "http://exemple.invalid/$nom.png"),
        "tvg" to "",
        "canal" to cleGuide("", nom),
        "relecture" to null,
        "relecture_jours" to 0,
        "relecture_source" to null,
        "favorite" to if (nom == "Une") 1 else 0,
        "masquee" to 0,
        "verrouillee" to if (verrouillee) 1 else 0,
    )

    private fun SQLiteDatabase.marque(
        genre: Genre,
        nom: String,
    ) = ajouter(
        "marque",
        "liste" to 1L,
        "genre" to genre.name,
        "cle" to "m:|$nom",
        "empreinte" to chiffre.empreinte("r$nom"),
    )

    private fun SQLiteDatabase.programme(
        titre: String,
        heure: Int,
    ) = ajouter(
        "programme",
        "numero" to 1L,
        "debut" to maintenant + heure * HEURE,
        "fin" to maintenant + (heure + 1) * HEURE,
        "titre" to titre,
        "resume" to "Résumé",
    )

    private fun SQLiteDatabase.remplir() {
        ajouter("coffre", "id" to 1, "cle" to EnveloppeKeystore(alias).proteger(cle))
        liste(1, "Ma liste", Acces.M3u("http://exemple.invalid/liste.m3u"))
        liste(2, "Mon compte", Acces.Xtream("http://exemple.invalid", "quelquun", "invente"))
        chaine(0, "Une")
        chaine(1, "Deux", verrouillee = true)
        chaine(2, "Trois")
        marque(Genre.FAVORI, "Une")
        marque(Genre.VERROU, "Deux")
        ajouter("reglage", "cle" to CODE_PARENTAL, "valeur" to empreinteNeuve("1234"))
        ajouter("reglage", "cle" to LANGUE, "valeur" to "en")
        val zeros = listOf("programmes", "ignores", "octets").map { it to 0 }.toTypedArray()
        val dates = arrayOf("importe" to maintenant, "tentative" to maintenant, "echec" to null)
        ajouter("guide", "id" to 1L, "liste" to 1L, "rang" to 0, "adresse" to null, "generation" to 1, *dates, *zeros)
        ajouter("canal", "guide" to 1L, "generation" to 1, "cle" to cleGuide("", "Une"), "numero" to 1L)
        programme("Le grand soir", 0)
    }

    private suspend fun trouves(texte: String): List<String?> {
        val trouvailles = donnees.guides.chercher(recherche(texte)!!, maintenant + 1)
        return trouvailles.lus.map { it.programme?.titre }
    }

    private suspend fun films(texte: String): List<String> {
        val lus = donnees.repertoire.chercher(recherche(texte)!!)
        return lus.films.map { it.nom }
    }

    @Test
    fun laBaseDeLaVersion020SOuvreIntacte() =
        runBlocking {
            creer(1).use { it.remplir() }
            ouvrir(EnveloppeKeystore(alias))

            val listes = donnees.listes()
            assertEquals(listOf("Ma liste", "Mon compte"), listes.map { it.nom })
            assertEquals(listOf(TypeListe.M3U, TypeListe.XTREAM), listes.map { it.type })
            assertTrue(listes.all { it.prete && it.active && !it.aRessaisir && it.chaines == 3 && it.ignorees == 1 })
            assertEquals("http://exemple.invalid/liste.m3u", (donnees.acces(1) as Acces.M3u).adresse)
            assertEquals("invente", (donnees.acces(2) as Acces.Xtream).motDePasse)
            assertEquals(listOf("http://exemple.invalid/guide.xml"), donnees.guide(1)!!.adresses)

            val chaines = donnees.chaines(1, 0, 9)
            assertEquals(listOf("Une", "", "Trois"), chaines.map { it.nom })
            assertEquals("http://exemple.invalid/Une.ts", donnees.adresse(chaines[0].id))
            assertEquals("http://exemple.invalid/Une.png", donnees.details(chaines[0].id)!!.logo)
            assertEquals(listOf("Une"), donnees.favoris(1).map { it.nom })
            assertEquals(Passage.Verrouille, donnees.passage(chaines[1].id))
            assertEquals("en", donnees.reglage(LANGUE))
            val reponse = Parental(donnees).essayer("1234")
            assertTrue("$reponse", reponse is Reponse.Bon)
            assertEquals(listOf("Deux"), donnees.verrous((reponse as Reponse.Bon).accord).map { it.nom })

            assertEquals(listOf("Le grand soir"), trouves("grand soir"))
            // Les déclencheurs de l'index sont revenus : un programme ajouté se trouve aussi.
            executer("INSERT INTO programme (numero, debut, fin, titre) VALUES (1, 5, 6, 'La petite nuit')")
            assertEquals(listOf("La petite nuit"), trouves("petite nuit"))
        }

    @Test
    fun leNombreDeVideosPermisesEstInconnuPuisGarde() =
        runBlocking {
            creer(1).use { it.remplir() }
            ouvrir(EnveloppeKeystore(alias))
            assertEquals(1, donnees.abonnement(2).permises)
            donnees.noterConnexions(donnees.acces(2)!!, 2)
            assertEquals(2, donnees.abonnement(2).permises)
            rouvrir()
            assertEquals(listOf(1, 2), listOf(1L, 2L).map { donnees.abonnement(it).permises })
        }

    @Test
    fun unEnregistrementSeGarde() =
        runBlocking {
            creer(1).use { it.remplir() }
            ouvrir(EnveloppeKeystore(alias))
            val (une, deux) = donnees.chaines(1, 0, 2)
            val libre = donnees.enregistrements.inscrire(une.id, "Le grand soir", "/mnt/essai")!!.id
            val ferme = donnees.enregistrements.inscrire(deux.id, "Le grand soir", "/mnt/essai")!!.id
            donnees.enregistrements.noter(libre, 1, 188, emptyList(), CauseFin.ARRETE)
            rouvrir()
            val lus = listOf(libre, ferme).map { donnees.enregistrements.enregistrement(it)!! }
            assertEquals(listOf("Une", ""), lus.map { it.chaine })
            assertEquals(listOf("Le grand soir", null), lus.map { it.titre })
            assertEquals(listOf(CauseFin.ARRETE, null), lus.map { it.cause })
            assertEquals(Passage.Verrouille, donnees.enregistrements.passage(ferme))
        }

    /** Room remet les déclencheurs de l'index après la migration : sans eux, rien d'ajouté ne se trouverait. */
    @Test
    fun leRepertoireEtLesFavorisServentAussitot() =
        runBlocking {
            creer(1).use { it.remplir() }
            ouvrir(EnveloppeKeystore(alias))
            donnees.films.ranger(2, Sorte.FILM, mapOf("5" to "Drames"))
            val drames = donnees.films.categories(2, Sorte.FILM).single()
            assertNull(drames.indexee)
            val affiche = "http://exemple.invalid/a.jpg"
            donnees.films.remplir(drames.id, sequenceOf(TitreImporte("f:1", "Un été inventé", affiche = affiche)))
            val film = donnees.films.page(drames.id, 0, 9).single()
            assertTrue(donnees.favoris.poser(film))
            rouvrir()
            assertEquals(listOf("Un été inventé"), films("ete inv"))
            val favori = donnees.favoris.page(null, 0, 9).single()
            assertEquals("Un été inventé" to film.trace, favori.nom to favori.trace)
            assertEquals(affiche, donnees.favoris.affiche(favori))
            // Un titre renommé quitte aussi l'index sous son ancien nom.
            donnees.films.remplir(drames.id, sequenceOf(TitreImporte("f:1", "Un hiver")))
            assertTrue(films("ete inv").isEmpty())
            assertEquals(listOf("Une"), donnees.favoris(1).map { it.nom })
        }

    @Test
    fun lesNouvellesTablesServentAussitotEtUneMiseAJourNePerdRien() =
        runBlocking {
            creer(1).use { it.remplir() }
            ouvrir(EnveloppeKeystore(alias))
            donnees.films.ranger(2, Sorte.FILM, mapOf("5" to "Drames"))
            val drames = donnees.films.categories(2, Sorte.FILM).single()
            assertEquals(1, donnees.films.remplir(drames.id, sequenceOf(TitreImporte("f:1", "Un film"))))
            rouvrir()
            val film = donnees.films.page(drames.id, 0, 9).single()
            assertEquals("Un film", film.nom)
            donnees.positions.garder(film.video(), 600_000, 3_600_000, finie = false)
            rouvrir()
            assertEquals(Avancement(600_000, 3_600_000, vu = false), donnees.positions.avancement(film.video()))
            assertEquals(listOf("Une"), donnees.favoris(1).map { it.nom })
        }
}
