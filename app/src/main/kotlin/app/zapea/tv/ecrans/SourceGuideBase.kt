package app.zapea.tv.ecrans

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import app.zapea.coeur.guide.Cadre
import app.zapea.coeur.guide.Case
import app.zapea.coeur.guide.Motif
import app.zapea.coeur.guide.Position
import app.zapea.coeur.guide.Programme
import app.zapea.coeur.guide.SourceGuide
import app.zapea.coeur.lecture.Disponible
import app.zapea.coeur.lecture.disponible
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees

private const val PAGE = 100
private const val PAGES_MAX = 5
private const val LIGNES_PAR_BLOC = 20
private const val TRANCHE = 6 * 3_600_000L
private const val BLOCS_MAX = 16

/** Chaînes montrées dans la grille : favoris ([liste] nulle), liste entière ([groupe] nul), ou groupe. */
data class Etendue(
    val liste: Long?,
    val groupe: String?,
)

private data class Morceau(
    val lignes: Int,
    val tranche: Long,
)

/** Vrai guide, lu par petits morceaux autour de ce qui est visible. */
@Stable
class SourceGuideBase(
    private val donnees: Donnees,
    val etendue: Etendue,
    override val nombre: Int,
    private val verrouillee: String,
    private val horloge: () -> Long = System::currentTimeMillis,
) : SourceGuide {
    private val pages = mutableStateMapOf<Int, List<Chaine>>()
    private val morceaux = mutableStateMapOf<Morceau, Map<Long, List<Programme>>>()

    fun chaine(ligne: Int): Chaine? = pages[ligne / PAGE]?.getOrNull(ligne % PAGE)

    override fun nom(ligne: Int): String {
        val chaine = chaine(ligne) ?: return "…"
        return if (chaine.verrouillee) verrouillee else chaine.nom
    }

    /** Un programme à cheval sur deux tranches est dans les deux. */
    override fun programmes(
        ligne: Int,
        debut: Long,
        fin: Long,
    ): List<Programme>? {
        val chaine = chaine(ligne) ?: return null
        val lus = tranches(debut, fin).map { morceaux[Morceau(ligne / LIGNES_PAR_BLOC, it)] ?: return null }
        return lus.flatMap { it[chaine.id].orEmpty() }.distinctBy { it.debut }
    }

    override fun motif(
        ligne: Int,
        debut: Long,
        fin: Long,
    ): Motif {
        val chaine = chaine(ligne) ?: return Motif.ATTENTE
        val lue = tranches(debut, fin).all { Morceau(ligne / LIGNES_PAR_BLOC, it) in morceaux }
        return when {
            chaine.verrouillee -> Motif.MASQUE
            lue -> Motif.ABSENT
            else -> Motif.ATTENTE
        }
    }

    override fun aRevoir(
        ligne: Int,
        case: Case,
    ): Boolean {
        val chaine = chaine(ligne) ?: return false
        val programme = case.programme ?: return false
        val jours = chaine.relectureJours
        return disponible(chaine.relecture, jours, programme.debut, programme.fin, horloge()) == Disponible.OUI
    }

    private fun tranches(
        debut: Long,
        fin: Long,
    ) = Math.floorDiv(debut, TRANCHE)..Math.floorDiv(fin - 1, TRANCHE)

    /** Lit ce qui manque autour de la fenêtre, et oublie le plus ancien. */
    suspend fun charger(
        position: Position,
        cadre: Cadre,
    ) {
        if (nombre == 0) return
        val premiere = position.premiereLigne
        val derniere = minOf(nombre - 1, premiere + cadre.lignes - 1)
        val pagesUtiles = (premiere / PAGE)..(derniere / PAGE)
        pagesUtiles.filter { it !in pages }.forEach { pages[it] = lirePage(it) }
        val de = maxOf(cadre.debut, position.fenetre - cadre.duree)
        val a = minOf(cadre.fin, position.fenetre + 2 * cadre.duree)
        val blocs = (premiere / LIGNES_PAR_BLOC)..(derniere / LIGNES_PAR_BLOC)
        val utiles = blocs.flatMap { bloc -> tranches(de, a).map { Morceau(bloc, it) } }
        utiles.filter { it !in morceaux }.forEach { morceaux[it] = lireMorceau(it) }
        if (morceaux.size > BLOCS_MAX) morceaux.keys.filter { it !in utiles }.forEach(morceaux::remove)
        if (pages.size > PAGES_MAX) pages.keys.filter { it !in pagesUtiles }.forEach(pages::remove)
    }

    private suspend fun lirePage(page: Int): List<Chaine> =
        if (etendue.liste == null) {
            donnees.pageFavoris(page * PAGE, PAGE)
        } else {
            donnees.chaines(etendue.liste, page * PAGE, PAGE, etendue.groupe)
        }

    private suspend fun lireMorceau(morceau: Morceau): Map<Long, List<Programme>> {
        val premiere = morceau.lignes * LIGNES_PAR_BLOC
        val chaines = (premiere until premiere + LIGNES_PAR_BLOC).mapNotNull { chaine(it)?.id }
        val debut = morceau.tranche * TRANCHE
        return donnees.guides.programmes(chaines, debut, debut + TRANCHE)
    }
}
