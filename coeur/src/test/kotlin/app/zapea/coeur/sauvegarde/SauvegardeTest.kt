package app.zapea.coeur.sauvegarde

import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Marque
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.listes.ecrireJson
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.Relecture
import app.zapea.coeur.secrets.TypeListe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.DeflaterOutputStream

private const val MOT = "un mot inventé"
private const val VITE = 100_000

class SauvegardeTest {
    private val etrange = "É 📺 \"guillemets\" \\ \u0000\n\r\t \uD83D seul"

    /** Le caractère nul sépare les champs d'un accès : aucun ne peut le contenir. */
    private val secret = etrange.replace("\u0000", "")
    private val base = listOf(Element.Debut(1_700_000_000_000), Element.CleEmpreintes(ByteArray(32) { it.toByte() }))

    private fun marque(
        genre: Genre,
        cle: String,
    ) = Element.Choix(Marque(genre, Trace(cle, "e$cle")))

    private fun favori(
        cle: String = "f:12",
        nom: String = "Film",
        verrous: List<String> = listOf("cf:5"),
        conteneur: String = "mkv",
        quand: Long = 1,
    ) = Element.FilmFavori(cle, "e", nom, conteneur, false, verrous, "http://x.invalid/a.jpg", "2019", "7.1", quand)

    private fun position(
        cle: String = "e:71",
        titre: String = "s:7",
        saison: Int? = 2,
        positionMs: Long = 1_200_000,
        dureeMs: Long = 2_400_000,
    ) = Element.Position(
        cle = cle,
        empreinte = "",
        titre = titre,
        nom = "Série",
        conteneur = "mkv",
        adulte = true,
        verrous = emptyList(),
        affiche = null,
        saison = saison,
        episode = 3,
        positionMs = positionMs,
        dureeMs = dureeMs,
        vu = true,
        quand = 2,
    )

    private fun tout(): List<Element> =
        base +
            listOf(
                Element.Reglage("langue", "fr"),
                Element.Code("empreinte"),
                Element.Liste("M3U", TypeListe.M3U, Acces.M3u("http://x.invalid/liste"), true),
                marque(Genre.VERROU, "g:Groupe"),
                Element.Liste("Compte", TypeListe.XTREAM, Acces.Xtream("x.invalid", "moi", secret), false),
                favori(nom = etrange, verrous = listOf("cf:5", "cs:7", "g:FR| É \uD83D")),
                position(),
                Element.Liste("Perdue", TypeListe.XTREAM, null, true),
                Element.Liste(
                    nom = etrange,
                    type = TypeListe.FICHIER,
                    acces = Acces.Fichier,
                    active = true,
                    fichier = DepuisFichier(listOf("http://x.invalid/g", ""), "Europe/Paris", 12, 3),
                ),
                Element.Chaine("", "", "m:", "", null),
                Element.Chaine(etrange, "G", "m:1", "e", "adresse", -4, "logo", "tvg", Relecture("shift", 3, "?x")),
                Element.Chaine("Deux", "G", "m:2", "e", "adresse", relecture = Relecture("default", 0)),
            ) + Genre.entries.map { marque(it, "m:$it") } + Element.Guide("http://x.invalid/guide")

    private fun ecrire(
        elements: List<Element>,
        mot: String = MOT,
    ): ByteArray {
        val sortie = ByteArrayOutputStream()
        EcrivainSauvegarde(mot, sortie, VITE).use { ecrivain ->
            elements.forEach(ecrivain::ecrire)
            ecrivain.terminer()
        }
        return sortie.toByteArray()
    }

    private fun lire(
        fichier: ByteArray,
        mot: String = MOT,
    ) = LecteurSauvegarde(mot, fichier.inputStream()).use { it.elements().toList() }

    private fun raison(action: () -> Unit) = assertThrows(EchecSauvegarde::class.java) { action() }.raison

    /** Fichier bien chiffré, au contenu choisi ligne par ligne. */
    private fun fabriquer(vararg lignes: String): ByteArray {
        val enTete = EnTete.neuf(VITE) { it.fill(1) }
        val sortie = ByteArrayOutputStream().apply { write(enTete.octets) }
        val scelle = SortieScellee(sortie, enTete.cle(MOT) {}, enTete.octets)
        DeflaterOutputStream(scelle).apply { write(lignes.joinToString("") { "$it\n" }.toByteArray()) }.finish()
        scelle.terminer()
        return sortie.toByteArray()
    }

    private val debut = """{"g":"debut","quand":1}"""
    private val empreintes = """{"g":"empreintes","cle":"${"ab".repeat(32)}"}"""

    private fun fin(lignes: Int) = """{"g":"fin","lignes":$lignes}"""

    /** Le contenu exact, champ par champ. */
    private fun textes(elements: List<Element>) = elements.map { ecrireJson(it.enChamps()) }

    @Test
    fun `tout revient a l'identique`() {
        val lus = lire(ecrire(tout()))
        assertEquals(textes(tout()), textes(lus.dropLast(1)))
        assertEquals(tout().size + 1L, (lus.last() as Element.Fin).lignes)
        assertFalse(lus.toString().contains("invalid"))
    }

    @Test
    fun `vingt mille chaines au fil de l'eau, sur plusieurs blocs`() {
        val infos = DepuisFichier(emptyList(), null, null, 0)
        val fichier = Element.Liste("F", TypeListe.FICHIER, Acces.Fichier, true, infos)
        val chaines = List(20_000) { Element.Chaine("Chaîne ${it * 7_919}", "G", "m:$it", "${it.hashCode()}", "a:$it") }
        val sauvegarde = ecrire(base + fichier + chaines)
        assertTrue(sauvegarde.size > 2 * BLOC)
        assertEquals(textes(base + fichier + chaines), textes(lire(sauvegarde).dropLast(1)))

        // Coupée au milieu : un début authentique, puis un refus, et jamais la fin.
        val vus = mutableListOf<Element>()
        val coupee = sauvegarde.copyOf(sauvegarde.size - 100)
        val lecteur = LecteurSauvegarde(MOT, coupee.inputStream())
        assertEquals(CauseSauvegarde.REFUSE, raison { lecteur.elements().forEach(vus::add) })
        assertTrue(vus.isNotEmpty() && vus.none { it is Element.Fin })
    }

    @Test
    fun `le fichier d'un autre programme se relit`() {
        val temoin = checkNotNull(javaClass.getResourceAsStream("/temoin-v1.zapea")).use { it.readBytes() }
        // Le « é » du mot de passe, écrit d'une autre façon par un autre clavier.
        val lus = lire(temoin, "mot de passe e\u0301")
        assertEquals(3_010L, (lus.last() as Element.Fin).lignes)
        assertEquals(3_000, lus.count { it is Element.Chaine })
        val listes = lus.filterIsInstance<Element.Liste>()
        assertEquals(listOf("Compte", "Fichier 📺"), listes.map { it.nom })
        assertEquals("inventé", (listes[0].acces as Acces.Xtream).motDePasse)
        assertEquals(listOf("http://x.invalid/g"), listes[1].fichier!!.guides)
        assertEquals("http://x.invalid/guide.xml", lus.filterIsInstance<Element.Guide>().single().adresse)
        assertEquals(CauseSauvegarde.REFUSE, raison { lire(temoin, "mot de passe e") })
    }

    /** Une télé restée à la version 0.2.0 : les films manquent, tout le reste revient. */
    @Test
    fun `l'ancienne version relit tout le reste`() {
        val nouveaux = setOf(Element.FilmFavori::class, Element.Position::class)
        val connus = tout().filterNot { it::class in nouveaux }
        assertEquals(tout().size - 2, connus.size)
        val lus = Lecture020(MOT, ecrire(tout()).inputStream()).use { it.elements().toList() }
        assertEquals(textes(connus), textes(lus.dropLast(1)))
        // La fin compte aussi les lignes ignorées : aucune ne passe pour perdue.
        assertEquals(tout().size + 1L, (lus.last() as Element.Fin).lignes)
        // La copie est bien l'ancienne : elle ignore la ligne au lieu de la lire.
        assertEquals(null, elementDepuis020(favori().enChamps()))
        assertEquals(null, elementDepuis020(position().enChamps()))
    }

    @Test
    fun `une ligne de film hors de toute mesure est refusee`() {
        val compte = Element.Liste("Compte", TypeListe.XTREAM, null, true)

        fun refus(ligne: Element): List<CauseSauvegarde> {
            // Des deux côtés : un fichier fabriqué ne passe pas par l'écriture.
            val lignes = listOf(ecrireJson(compte.enChamps()), ecrireJson(ligne.enChamps()), fin(5))
            val fichier = fabriquer(debut, empreintes, *lignes.toTypedArray())
            return listOf(raison { ecrire(base + compte + ligne) }, raison { lire(fichier) })
        }
        val refusees =
            listOf(
                favori(cle = "x:1"),
                favori(cle = ""),
                favori(quand = -1),
                favori(verrous = listOf("cf:5", "m:1")),
                favori(verrous = listOf("cf:5\u001Fcs:7")),
                position(titre = "autre"),
                position(saison = -1),
                position(saison = 10_000),
                position(positionMs = -1),
                position(dureeMs = 24 * 3_600_000L + 1),
            )
        val attendu = List(2) { CauseSauvegarde.REFUSE }
        refusees.forEachIndexed { i, ligne -> assertEquals("refus $i", attendu, refus(ligne)) }
        val demesurees =
            listOf(
                favori(nom = "x".repeat(1_001)),
                favori(cle = "m:" + "x".repeat(70_000)),
                favori(conteneur = "x".repeat(11)),
                favori(verrous = List(1_001) { "cf:$it" }),
            )
        val trop = List(2) { CauseSauvegarde.TROP_GROS }
        demesurees.forEachIndexed { i, ligne -> assertEquals("démesure $i", trop, refus(ligne)) }
        // Sans liste, un titre ne serait à personne.
        assertEquals(CauseSauvegarde.REFUSE, raison { ecrire(base + favori()) })
        assertEquals(CauseSauvegarde.REFUSE, raison { ecrire(base + position()) })
        val trop100000 = List(100_001) { favori(cle = "f:$it") }
        assertEquals(CauseSauvegarde.TROP_GROS, raison { ecrire(base + compte + trop100000) })
        assertEquals(4, lire(ecrire(base + compte + position(dureeMs = 0, saison = null))).size - 1)
    }

    /** Un verrou qui ne peut pas s'écrire ne se perd pas en silence : le titre part sans aucun, donc fermé. */
    @Test
    fun `des verrous impossibles a ecrire ferment le titre`() {
        val bons = listOf("cf:5", "g:FR| Films")
        assertEquals(bons, verrousAEcrire(bons))
        val long = "g:" + "x".repeat(70_000)
        val mauvais = listOf(List(1_001) { "cf:$it" }, bons + "autre", bons + "g:a\u001Fb", bons + long)
        mauvais.forEach { assertEquals(emptyList<String>(), verrousAEcrire(it)) }
    }

    @Test
    fun `mauvais mot de passe, en-tete change ou fichier etranger`() {
        val fichier = ecrire(base)
        assertEquals(CauseSauvegarde.REFUSE, raison { lire(fichier, "$MOT ") })
        assertEquals(CauseSauvegarde.REFUSE, raison { lire(fichier, "") })
        val sel = fichier.copyOf().also { it[20]++ }
        assertEquals(CauseSauvegarde.REFUSE, raison { lire(sel) })
        listOf(ByteArray(0), fichier.copyOf(29), "#EXTM3U\n".repeat(20).toByteArray()).forEach {
            assertEquals(CauseSauvegarde.ETRANGER, raison { lire(it) })
        }
        assertThrows(IllegalArgumentException::class.java) { ecrire(base, "7lettre") }
    }

    @Test
    fun `iterations hors limites et format plus recent sont refuses sans calcul`() {
        val fichier = ecrire(base)

        fun refus(modifier: (ByteBuffer) -> Unit): CauseSauvegarde {
            val piege = fichier.copyOf().also { modifier(ByteBuffer.wrap(it)) }
            val lecteur = LecteurSauvegarde(MOT, ByteArrayInputStream(piege)) { throw AssertionError("clé calculée") }
            return raison { lecteur.elements().toList() }
        }
        listOf(0, -1, 99_999, 2_000_001, Int.MAX_VALUE).forEach { nombre ->
            assertEquals("$nombre", CauseSauvegarde.REFUSE, refus { it.putInt(10, nombre) })
        }
        listOf<Short>(2, Short.MAX_VALUE).forEach { format ->
            assertEquals(CauseSauvegarde.PLUS_RECENT, refus { it.putShort(8, format) })
        }
        assertEquals(CauseSauvegarde.ETRANGER, refus { it.putShort(8, 0) })
        assertTrue(100_000 in ITERATIONS_PERMISES && 2_000_000 in ITERATIONS_PERMISES)
    }

    @Test
    fun `ce qui est inconnu est ignore`() {
        val lignes =
            arrayOf(
                debut,
                """{"g":"futur","x":[1,{"y":null}]}""",
                """{"g":"empreintes","cle":"${"ab".repeat(32)}","futur":true}""",
                """{"g":"liste","nom":"A","type":"M3U","active":true}""",
                """{"g":"marque","genre":"FUTUR","cle":"m:1","empreinte":""}""",
                fin(6),
            )
        assertEquals(4, lire(fabriquer(*lignes)).size)
    }

    @Test
    fun `un contenu incoherent est refuse`() {
        val liste = """{"g":"liste","nom":"A","type":"M3U","active":true}"""
        val verrou = """{"g":"marque","genre":"VERROU","cle":"m:1","empreinte":""}"""
        val chaine = """{"g":"chaine","nom":"A","groupe":"","cle":"m:1","empreinte":""}"""
        val cas =
            mapOf(
                "vide" to emptyArray(),
                "sans fin" to arrayOf(debut, empreintes),
                "mauvais compte" to arrayOf(debut, empreintes, fin(4)),
                "après la fin" to arrayOf(debut, empreintes, fin(3), debut),
                "sans début" to arrayOf(empreintes, fin(2)),
                "deux débuts" to arrayOf(debut, debut, empreintes, fin(4)),
                "sans clé" to arrayOf(debut, fin(2)),
                "deux clés" to arrayOf(debut, empreintes, empreintes, fin(4)),
                "clé courte" to arrayOf(debut, """{"g":"empreintes","cle":"ab"}""", fin(3)),
                "verrou sans code" to arrayOf(debut, empreintes, liste, verrou, fin(5)),
                "marque sans liste" to arrayOf(debut, empreintes, """{"g":"code","empreinte":"x"}""", verrou, fin(5)),
                "chaîne hors fichier" to arrayOf(debut, empreintes, liste, chaine, fin(5)),
                "champ absent" to arrayOf(debut, empreintes, """{"g":"guide"}""", fin(4)),
                "mauvais type" to arrayOf(debut, empreintes, """{"g":"guide","adresse":3}""", fin(4)),
                "accès d'un autre type" to
                    arrayOf(debut, empreintes, liste.replace("\"active\"", "\"acces\":\"FICHIER\",\"active\""), fin(4)),
                "pas du JSON" to arrayOf(debut, empreintes, "rien", fin(4)),
                "pas un objet" to arrayOf(debut, empreintes, "[]", fin(4)),
            )
        cas.forEach { (nom, lignes) ->
            val resultat = runCatching { lire(fabriquer(*lignes)) }
            val erreur = resultat.exceptionOrNull() as? EchecSauvegarde
            assertEquals(nom, CauseSauvegarde.REFUSE, erreur?.raison)
        }
        assertEquals(3, lire(fabriquer(debut, empreintes, fin(3))).size)
    }

    @Test
    fun `une ligne demesuree est refusee des deux cotes`() {
        val geante = "x".repeat(1_100_000)
        assertEquals(CauseSauvegarde.TROP_GROS, raison { ecrire(base + Element.Guide(geante)) })
        val ligne = """{"g":"guide","adresse":"$geante"}"""
        assertEquals(CauseSauvegarde.TROP_GROS, raison { lire(fabriquer(debut, empreintes, ligne, fin(4))) })
    }

    @Test
    fun `des valeurs hors de toute mesure sont refusees`() {
        val fichier = """{"g":"liste","nom":"A","type":"FICHIER","active":true,"guides":[],"ignorees":0}"""
        val long = "x".repeat(1_001)
        val chaine = """{"g":"chaine","nom":"$long","groupe":"","cle":"m:1","empreinte":""}"""
        assertEquals(CauseSauvegarde.TROP_GROS, raison { lire(fabriquer(debut, empreintes, fichier, chaine, fin(5))) })
        val guide = """{"g":"guide","adresse":"${"x".repeat(70_001)}"}"""
        assertEquals(CauseSauvegarde.TROP_GROS, raison { lire(fabriquer(debut, empreintes, guide, fin(4))) })
        val jours = """{"g":"chaine","nom":"A","groupe":"","cle":"m:1","empreinte":"","mode":"shift","jours":-1}"""
        assertEquals(CauseSauvegarde.REFUSE, raison { lire(fabriquer(debut, empreintes, fichier, jours, fin(5))) })
    }

    @Test
    fun `des lignes inconnues sans fin s'arretent a la demande`() {
        val lignes = arrayOf(debut) + Array(5_000) { """{"g":"futur"}""" }
        var appels = 0
        val fichier = fabriquer(*lignes).inputStream()
        val lecteur = LecteurSauvegarde(MOT, fichier) { if (++appels > 1_000) throw InterruptedException() }
        assertThrows(InterruptedException::class.java) { lecteur.elements().toList() }
    }

    @Test
    fun `l'ecriture suit les memes regles que la lecture`() {
        assertEquals(CauseSauvegarde.REFUSE, raison { ecrire(base.drop(1)) })
        assertEquals(CauseSauvegarde.REFUSE, raison { ecrire(base.take(1)) })
        val liste = Element.Liste("A", TypeListe.M3U, null, true)
        assertEquals(CauseSauvegarde.REFUSE, raison { ecrire(base + liste + marque(Genre.VERROU, "m:1")) })
        assertEquals(CauseSauvegarde.TROP_GROS, raison { ecrire(base + List(501) { liste }) })
    }

    @Test
    fun `le sel est neuf a chaque fois, et sans terminer rien ne se relit`() {
        val sels = List(3) { ecrire(base).slice(14 until 30) }
        assertEquals(3, sels.toSet().size)
        assertNotEquals(ecrire(base).drop(30), ecrire(base).drop(30))
        val sortie = ByteArrayOutputStream()
        EcrivainSauvegarde(MOT, sortie, VITE).use { ecrivain -> base.forEach(ecrivain::ecrire) }
        assertEquals(CauseSauvegarde.REFUSE, raison { lire(sortie.toByteArray()) })
    }

    @Test
    fun `le calcul de la cle s'arrete a la demande`() {
        var pas = 0
        assertThrows(InterruptedException::class.java) {
            EcrivainSauvegarde(MOT, ByteArrayOutputStream()) { if (++pas == 3) throw InterruptedException() }
        }
        assertEquals(3, pas)
    }
}
