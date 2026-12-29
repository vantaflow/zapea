package app.zapea.tv.ecrans

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LISIBLE = 4.5f

/** Un contour n'est pas un texte : trois suffisent à le voir. */
private const val VISIBLE = 3f
private const val LARGEUR_TELE = 960f

class ContrasteTest {
    private val c = SALON

    /** La vidéo derrière peut être toute blanche ou toute noire. */
    private val images = listOf(Color.White, Color.Black)

    private fun contraste(
        a: Color,
        b: Color,
    ): Float {
        val (clair, sombre) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (clair + 0.05f) / (sombre + 0.05f)
    }

    private fun verifier(
        quoi: String,
        dessus: Color,
        fond: Color,
        minimum: Float = LISIBLE,
    ) {
        val lu = contraste(dessus, fond)
        assertTrue("$quoi : $lu", lu >= minimum)
    }

    @Test
    fun `les textes et la selection se lisent sur chaque fond`() {
        val textes = mapOf("texte" to c.texte, "doux" to c.texteDoux, "discret" to c.texteDiscret, "accent" to c.accent)
        val voiles = images.map { c.voile.compositeOver(it) }
        (listOf(c.fond, c.panneau) + voiles).forEach { fond ->
            textes.forEach { (nom, couleur) -> verifier(nom, couleur, fond) }
            verifier("contour", c.contour, fond, VISIBLE)
        }
        val pastilles = images.map { c.pastille.compositeOver(it) }
        (listOf(c.bouton, c.choisi) + pastilles).forEach { fond ->
            verifier("texte", c.texte, fond)
            verifier("doux", c.texteDoux, fond)
            verifier("contour", c.contour, fond, VISIBLE)
        }
        // Cœur d'un favori, sur son affiche.
        pastilles.forEach { verifier("cœur", c.accent, it, VISIBLE) }
        // Exemple d'un champ vide, puis icône d'une ligne choisie.
        verifier("discret sur bouton", c.texteDiscret, c.bouton)
        verifier("sur le corail", c.surAccent, c.accent)
        verifier("sur le blanc", c.surActif, c.actif)
    }

    @Test
    fun `chaque teinte porte des initiales et une carte lisibles`() {
        assertEquals(10, c.teintes.distinct().size)
        c.teintes.forEach { teinte ->
            verifier("initiales sur $teinte", c.texte, teinte)
            val carte = teinte.copy(alpha = PART_DE_TEINTE).compositeOver(c.panneau)
            verifier("texte de carte", c.texte, carte)
            verifier("détail de carte", c.texteDoux, carte)
            verifier("progression", c.accent, carte, VISIBLE)
        }
    }

    @Test
    fun `un nom garde sa teinte, un verrou n'en a pas`() {
        assertEquals(c.teinte("Boréale"), c.teinte("Boréale"))
        assertTrue(c.voisine("Boréale") != c.teinte("Boréale"))
        listOf(c.teinte(""), c.voisine(""), c.carte("")).forEach { assertEquals(c.bouton, it) }
    }

    /** Pire endroit de chaque texte : là où le dégradé laisse le plus voir l'image. */
    @Test
    fun `les textes de l'accueil se lisent sur n'importe quelle image`() {
        fun part(points: Float) = (GRAND.contenu.value + points) / LARGEUR_TELE

        images.forEach { image ->
            val bout = fond(SOUS_LES_TEXTES.opacite(part(GRAND.texte.value)), image)
            verifier("titre", c.texte, bout)
            verifier("résumé", c.texteDoux, bout)
            // Tuile, nom de 170 points au plus, puis « En direct ».
            verifier("en direct", c.accent, fond(SOUS_LES_TEXTES.opacite(part(320f)), image))
            verifier("petit écran", c.accent, fond(PARTOUT.opacite(1f), image))
        }
    }

    /** Sans vidéo, l'heure est posée sur les couleurs de la chaîne, au plus vif, ondes comprises. */
    @Test
    fun `l'heure se lit sur les couleurs de la chaine`() {
        c.teintes.forEach { teinte ->
            val ciel = teinte.copy(alpha = CIEL).compositeOver(c.fond)
            val halo = teinte.copy(alpha = HALO).compositeOver(ciel)
            verifier("heure sur $teinte", c.texte, c.texte.copy(alpha = ONDE).compositeOver(halo))
        }
    }

    @Test
    fun `la liste se lit par-dessus n'importe quelle image`() {
        images.forEach { image ->
            // Fin des lignes, débord compris : nom, programme, attente, puis « En cours ».
            val bout = fond(SOUS_LA_LISTE.opacite(447f / LARGEUR_TELE), image)
            listOf(c.texte, c.texteDoux, c.texteDiscret, c.accent).forEach { verifier("$it", it, bout) }
        }
        // La ligne choisie, encore choisie quand le menu est ouvert, puis sa barre.
        verifier("sur le corail", c.surAccent, c.accent)
        verifier("sur la ligne au repos", c.texte, c.choisi)
        verifier("barre", c.surAccent, c.surAccent.copy(alpha = 0.25f).compositeOver(c.accent), VISIBLE)
    }

    /** Pire endroit de chaque ligne : son bord du haut, où le dégradé commence à laisser voir l'image. */
    @Test
    fun `le bandeau se lit sur n'importe quelle image`() {
        fun opacite(depuisLeBas: Float) = SOUS_LE_BANDEAU.opacite(1f - depuisLeBas / 540f)

        images.forEach { image ->
            // Marge, seconde ligne, écart, puis la tuile et ses deux textes.
            val dessus = fond(opacite(27f + 18f + 11f + 48f), image)
            verifier("titre", c.texte, dessus)
            verifier("petite ligne", c.texteDoux, dessus)
            val suite = fond(opacite(27f + 18f), image)
            verifier("suite", c.texteDoux, suite)
            verifier("heure revue", c.accent, suite)
        }
        // La moitié haute de l'écran n'est pas touchée.
        assertEquals(0f, SOUS_LE_BANDEAU.opacite(0.5f), 0f)
    }

    @Test
    fun `le message d'une chaine sans image se lit sur sa lueur`() {
        c.teintes.forEach { teinte ->
            val lueur = teinte.copy(alpha = LUEUR).compositeOver(c.fond)
            verifier("message sur $teinte", c.texteDoux, lueur)
        }
    }

    /** Pages, films et réglages : l'heure, l'état des listes et les textes sont posés dessus. */
    @Test
    fun `les textes se lisent sur le halo d'une page`() {
        c.teintes.forEach { teinte ->
            val fond = teinte.copy(alpha = HALO_DE_PAGE).compositeOver(c.fond)
            listOf(c.texte, c.texteDoux, c.texteDiscret, c.accent).forEach { verifier("$it sur $teinte", it, fond) }
        }
    }

    /** Case à venir, part déjà passée de celle en cours, puis celle que l'on a choisie. */
    @Test
    fun `chaque case du guide se lit`() {
        listOf(c.case, c.choisi).forEach { fond ->
            verifier("programme", c.texte, fond)
            verifier("programme passé", c.texteDoux, fond)
        }
        verifier("case choisie", c.surAccent, c.accent)
        verifier("repère", c.accent, c.fond, VISIBLE)
    }

    /** La fiche d'un film a le fond de l'accueil : ses textes s'arrêtent avant l'affiche. */
    @Test
    fun `la fiche d'un film se lit sur ses couleurs`() {
        val bout = SOUS_LES_TEXTES.opacite((GRAND.contenu.value + LARGEUR_DE_FICHE.value) / LARGEUR_TELE)
        c.teintes.forEach { teinte ->
            val vif = teinte.copy(alpha = HALO).compositeOver(teinte.copy(alpha = CIEL).compositeOver(c.fond))
            val fond = c.fond.copy(alpha = bout).compositeOver(vif)
            listOf(c.texte, c.texteDoux, c.accent).forEach { verifier("$it sur $teinte", it, fond) }
        }
    }

    @Test
    fun `le titre d'un film se lit sur son affiche`() {
        images.forEach { image ->
            // Une seule ligne, au-dessus de la barre.
            listOf(0.66f, 0.8f, 1f).forEach { verifier("titre à $it", c.texte, fond(SOUS_LE_TITRE.opacite(it), image)) }
        }
    }

    private fun fond(
        opacite: Float,
        image: Color,
    ) = c.fond.copy(alpha = opacite).compositeOver(image)

    @Test
    fun `un degrade suit ses points`() {
        val degrade = Degrade(0f to 1f, 0.5f to 0.8f, 1f to 0f)
        val lues = listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { degrade.opacite(it) }
        listOf(1f, 0.9f, 0.8f, 0.4f, 0f).zip(lues).forEach { (voulue, lue) -> assertEquals(voulue, lue, 0.001f) }
    }

    @Test
    fun `un telephone debout a ses propres mesures`() {
        assertEquals(GRAND, mesuresPour(960))
        assertEquals(PETIT, mesuresPour(411))
        // Quatre chaînes et six films entiers, la suivante coupée par le bord.
        listOf(GRAND to LARGEUR_TELE, PETIT to 411f).forEach { (mesures, largeur) ->
            val place = largeur - mesures.contenu.value
            val ecart = mesures.ecart.value
            val rangees = listOf(mesures.chaines to mesures.largeurChaine, mesures.films to mesures.largeurFilm)
            rangees.forEach { (entieres, carte) ->
                assertTrue(entieres * (carte.value + ecart) < place)
                assertTrue((entieres + 1) * (carte.value + ecart) - ecart > place)
            }
        }
    }
}
