package app.zapea.tv.donnees

import app.zapea.coeur.guide.Recherche
import app.zapea.coeur.guide.simplifier
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Lignes du répertoire, toutes listes comprises. Au-delà, la place prise n'a plus de borne. */
private const val LIGNES_MAX = 400_000

/** Réponses lues par demande, puis montrées, films et séries à part. Le verrou de chacune se calcule. */
private const val CANDIDATS = 200
private const val MONTRES = 30

/** Moins que les 999 valeurs permises par requête sur les anciens Android. */
private const val LOT = 500

/** [partiel] : d'autres titres répondent sans doute, la recherche est à préciser. */
class TitresTrouves(
    val films: List<TitreTrouve>,
    val series: List<TitreTrouve>,
    val partiel: Boolean,
)

/** Titres où chercher : ceux des catégories déjà ouvertes, ou de toutes une fois la recherche complète préparée. */
class DonneesRepertoire internal constructor(
    private val requetes: RequetesRepertoire,
    private val horloge: () -> Long,
) {
    /**
     * Un titre verrouillé n'y est pas, même masqué, et rien ne le laisse deviner (DC-28). Ceux qui commencent par le
     * texte cherché d'abord, puis par ordre alphabétique ; un titre rangé partout ne paraît qu'une fois.
     */
    suspend fun chercher(recherche: Recherche): TitresTrouves =
        withContext(Dispatchers.Default) {
            val precises = recherche.demandes.map { requetes.chercher(it, CANDIDATS) }
            // Un titre verrouillé n'y est déjà plus : il ne décide pas de la suite.
            val rien = precises.all { it.isEmpty() }
            val lues = if (rien) recherche.repli.map { requetes.chercher(it, CANDIDATS) } else precises
            val texte = recherche.mots.joinToString(" ")
            val rangs = lues.flatten().distinctBy { it.liste to it.cle }.map { simplifier(it.nom) to it }
            val ordre = compareBy<Pair<String, TitreTrouve>> { !it.first.startsWith(texte) }.thenBy { it.first }
            val (films, series) = rangs.sortedWith(ordre).map { it.second }.partition { it.sorte == Sorte.FILM }
            val partiel = lues.any { it.size >= CANDIDATS } || films.size > MONTRES || series.size > MONTRES
            TitresTrouves(films.take(MONTRES), series.take(MONTRES), partiel)
        }

    /** [depuis] : début du passage en cours. */
    suspend fun avancement(depuis: Long): AvancementIndex = requetes.avancement(depuis, horloge())

    /** Catégorie à lire ensuite, films et séries mêlés, ou nulle s'il n'en reste aucune. */
    suspend fun suivante(
        depuis: Long,
        sautees: Collection<Long>,
    ): LigneCategorie? = requetes.suivante(depuis, horloge(), sautees.toList())

    /** Avant de donner les titres d'une catégorie. */
    internal suspend fun suivre(categorie: LigneCategorie): Suivi =
        Suivi(requetes, requetes.connues(categorie.id), place()) { requetes.noter(categorie.id, horloge()) }

    private suspend fun place() = maxOf(0, LIGNES_MAX - requetes.compter())

    /**
     * Toute une liste M3U, juste après son import : ses titres viennent d'y recevoir leurs verrous. D'un bloc, et non
     * catégorie par catégorie : elle peut en avoir des milliers.
     */
    internal suspend fun copier(liste: Long) {
        val suivi = Suivi(requetes, requetes.connuesDeListe(liste), place()) { requetes.noterListe(liste, horloge()) }
        var apres = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val lues = requetes.aCopier(liste, apres, LOT)
            suivi.recevoir(lues.map { it.enLigne(liste) })
            apres = lues.lastOrNull()?.rang ?: break
        }
        suivi.finir()
    }

    /** Finit les copies qu'un arrêt a coupées. */
    internal suspend fun rattraper() = requetes.aRecopier().forEach { copier(it) }

    /** Par lots : l'effacer avec sa catégorie bloquerait la base. */
    internal suspend fun purger(categorie: Long) {
        while (requetes.purger(categorie, LOT) == LOT) Unit
    }
}

/**
 * Met le répertoire d'accord avec ce qu'une lecture apporte. Sans [finir], rien n'est retiré : une réponse coupée
 * n'efface rien.
 */
internal class Suivi(
    private val requetes: RequetesRepertoire,
    connues: List<Long>,
    private var place: Int,
    private val noter: suspend () -> Unit,
) {
    /** Lignes d'avant que cette lecture n'a pas encore revues. */
    private val restantes = connues.toMutableSet()
    private val attente = mutableListOf<LigneRepertoire>()
    private var vide = true

    /** Des titres n'ont pas trouvé de place. */
    var plein = false
        private set

    suspend fun recevoir(lignes: List<LigneRepertoire>) {
        if (lignes.isNotEmpty()) vide = false
        attente += lignes
        while (attente.size >= LOT) ecrire(LOT)
    }

    /** Écrit ce qui attend encore. */
    suspend fun vider() {
        if (attente.isNotEmpty()) ecrire(attente.size)
    }

    private suspend fun ecrire(nombre: Int) {
        val lot = attente.take(nombre)
        val neuves = requetes.suivre(lot, restantes, place)
        if (neuves > place) plein = true
        place -= minOf(neuves, place)
        attente.subList(0, nombre).clear()
    }

    /** Tout a été lu : ce qui n'a pas été revu n'existe plus. Une réponse vide, elle, n'efface rien. */
    suspend fun finir() {
        vider()
        if (!vide) restantes.chunked(LOT).forEach { requetes.retirer(it) }
        if (!plein) noter()
    }
}

private fun LigneCopie.enLigne(liste: Long) = LigneRepertoire(0, liste, categorie, cle, empreinte, nom, adulte, verrous)

internal fun LigneTitre.auRepertoire() = LigneRepertoire(0, liste, categorie, cle, empreinte, nom, adulte, verrous)

/** Titre d'un compte, reçu pour la seule recherche. */
internal fun TitreImporte.auRepertoire(categorie: LigneCategorie) =
    LigneRepertoire(0, categorie.liste, categorie.id, cle, "", nom, adulte, verrousDans(categorie))
