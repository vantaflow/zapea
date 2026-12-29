package app.zapea.tv.donnees

import android.database.SQLException
import app.zapea.coeur.guide.simplifier
import app.zapea.coeur.lecture.suivant
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.CompteXtream
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.listes.cleGroupe
import app.zapea.coeur.listes.ranger
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.Chiffre
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val AFFICHE = "affiche"

/** Titres gardés au plus pour tous les comptes, et dans une seule catégorie. */
private const val TITRES_MAX = 50_000

/** Groupes d'une liste M3U : au-delà, elle est mal faite, et chacun coûte une ligne à écrire et à trier. */
private const val GROUPES_MAX = 10_000

/** Entrées de même nom, ou de même adresse, dans une liste M3U : le verrou de chacune relit toutes les autres. */
private const val EXEMPLAIRES_MAX = 100
private const val LOT_TITRES = 100
private const val LOT_PURGE = 500

/** Aucune génération à garder. */
private const val AUCUNE = -1

/** Films et séries gardés sur la box, catégorie par catégorie. */
class DonneesCatalogue internal constructor(
    private val requetes: RequetesCatalogue,
    private val coffre: Coffre,
    private val donnees: Donnees,
    private val horloge: () -> Long,
) {
    /** Une seule catégorie se remplit à la fois : la place à libérer dépend de toutes les autres. */
    private val unSeul = Mutex()
    private val ecritures = MutableStateFlow(0)

    /** Change quand des catégories ou des titres ont changé, une fois l'écriture finie. */
    val changements: StateFlow<Int> = ecritures

    suspend fun catalogue(
        liste: Long,
        sorte: Sorte,
    ): LigneCatalogue? = requetes.catalogue(liste, sorte)

    /** Films d'une liste M3U comptés mais pas gardés. */
    suspend fun surplus(liste: Long): Int = requetes.surplus(liste)

    /** Dans l'ordre du fournisseur. */
    suspend fun categories(
        liste: Long,
        sorte: Sorte,
    ): List<LigneCategorie> = requetes.categories(liste, sorte)

    suspend fun categorie(categorie: Long): LigneCategorie? = requetes.categorie(categorie)

    suspend fun nombre(categorie: Long): Int = requetes.nombre(categorie)

    /** Un titre verrouillé a sa place, mais ni nom, ni année, ni note. */
    suspend fun page(
        categorie: Long,
        depuis: Int,
        nombre: Int,
    ): List<Titre> = requetes.page(categorie, depuis, nombre)

    /** Catégories des listes actives. */
    suspend fun montrees(sorte: Sorte): List<Categorie> = requetes.montrees(sorte)

    /** Vrai s'il faut proposer films et séries : une liste active en a, ou l'on ne sait pas encore. */
    suspend fun possibles(): Boolean = requetes.possibles()

    /** Pourquoi la liste des catégories n'est pas à jour, ou nul. */
    suspend fun cause(sorte: Sorte): CauseEchec? = requetes.cause(sorte)

    /** Faux si aucun titre gardé de cette liste ne porte la marque : le code seul n'y protège alors rien. */
    suspend fun marqueDesAdultes(liste: Long): Boolean = requetes.marqueDesAdultes(liste)

    /** Place du titre dans la grille de sa catégorie, ou nulle s'il n'y est plus. */
    suspend fun rang(
        categorie: Long,
        titre: Titre,
    ): Int? = requetes.ordre(categorie, titre.cle, titre.empreinte)?.let { requetes.nombreAvant(categorie, it) }

    /** Le titre tel qu'il est maintenant, verrou compris ; nul s'il n'existe plus. [accord] : avec son vrai nom. */
    suspend fun actuel(
        titre: Titre,
        accord: Accord? = null,
    ): Titre? = requetes.actuel(titre.liste, titre.cle, titre.empreinte, accord != null)

    /** Le film, ou la série de l'épisode, qui a été commencé ; nul si sa catégorie n'est plus gardée. */
    suspend fun titreDe(commence: Commence): Titre? {
        val empreinte = if (commence.titre == commence.cle) commence.empreinte else ""
        return requetes.actuel(commence.liste, commence.titre, empreinte, false)
    }

    /**
     * Titre d'un favori ou d'un résultat de recherche, tel qu'il est maintenant au catalogue, verrou compris ; nul si
     * sa catégorie n'y est plus. Un film M3U renommé se retrouve par son adresse ; déplacé, par son nom (D-6).
     */
    suspend fun titre(
        liste: Long,
        trace: Trace,
    ): Titre? {
        requetes.actuel(liste, trace.cle, trace.empreinte, false)?.let { return it }
        if (trace.empreinte.isEmpty()) return null
        val autre = requetes.parAdresse(liste, trace.empreinte) ?: requetes.parNom(liste, trace.cle)
        return autre?.let { requetes.actuel(liste, it.cle, it.empreinte, false) }
    }

    /**
     * Vrai s'il faut le code pour ce titre, au catalogue ou non : à savoir avant de demander sa catégorie ou sa fiche
     * au fournisseur. Aussi strict que [passage].
     */
    suspend fun ferme(
        liste: Long,
        trace: Trace,
    ): Boolean = requetes.ferme(liste, trace.cle, trace.empreinte)

    /**
     * Seule porte vers l'adresse d'un film ou d'un épisode : le verrou est relu à chaque fois, et rien ne sort sans
     * [accord]. L'adresse d'un compte est construite ici, jamais enregistrée.
     */
    suspend fun passage(
        video: Video,
        accord: Accord? = null,
    ): Passage =
        withContext(Dispatchers.IO) {
            val ligne = requetes.sources(video.liste, video.titre.cle, video.titre.empreinte)
            if (accord == null && ligne?.verrouille == true) return@withContext Passage.Verrouille
            val adresse = ligne?.let { adresseDe(it, video) }
            if (adresse == null) Passage.Illisible else Passage.Libre(adresse, origineDe(video.liste))
        }

    /** Un fichier a été choisi ici par la personne : ses films peuvent être ceux de la maison. */
    private suspend fun origineDe(liste: Long): String? {
        val parFichier = donnees.acces(liste) is Acces.Fichier
        return if (parFichier) null else donnees.origine(liste)
    }

    private suspend fun adresseDe(
        ligne: LigneSources,
        video: Video,
    ): String? {
        if (ligne.adresse != null) {
            // Certaines listes ajoutent des options après « | », inconnues du lecteur.
            return coffre.lire()?.dechiffrer(ADRESSE, ligne.adresse)?.substringBefore('|')
        }
        val compte = CompteXtream(donnees.acces(video.liste) as? Acces.Xtream ?: return null)
        if (video.episode == null) return compte.video(video.titre.cle, ligne.conteneur)
        // Le verrou lu est celui de la série : un film ne peut pas servir de laissez-passer à un épisode.
        return if (video.titre.cle.startsWith(SERIE_COMPTE)) compte.video(video.episode, video.conteneur) else null
    }

    /**
     * Nulle s'il n'y en a pas, ou si le titre est verrouillé et que l'[accord] manque. Un favori garde la sienne quand
     * le catalogue ne garde plus sa catégorie.
     */
    suspend fun affiche(
        titre: Titre,
        accord: Accord? = null,
    ): String? =
        withContext(Dispatchers.IO) {
            val ligne = requetes.sources(titre.liste, titre.cle, titre.empreinte)
            if (ligne == null) return@withContext donnees.favoris.affiche(titre, accord)
            val permise = ligne.takeIf { accord != null || !it.verrouille }
            permise?.affiche?.let { coffre.lire()?.dechiffrer(AFFICHE, it) }
        }

    /** Épisodes d'une série M3U, dans l'ordre. Aucun s'ils sont verrouillés et que l'[accord] manque. */
    suspend fun episodes(
        serie: Titre,
        accord: Accord? = null,
    ): List<Episode> {
        val lignes = requetes.episodes(serie.liste, serie.cle).filter { accord != null || !it.verrouille }
        return ranger(lignes.map { Episode(it.cle, it.saison, it.episode, it.nom, it.conteneur, 0, it.empreinte) })
    }

    /**
     * Épisode qui suit [lu] dans la fiche de [serie], ou nul. Le verrou de la série est relu maintenant : verrouillée
     * depuis, elle ne propose plus rien sans l'[accord] donné pour elle.
     */
    suspend fun suivant(
        serie: Titre,
        episodes: List<Episode>,
        lu: Episode,
        accord: Accord? = null,
    ): Episode? {
        val actuelle = actuel(serie, accord) ?: return null
        return if (actuelle.verrouille && accord == null) null else episodes.suivant(lu.cle, lu.empreinte)
    }

    /** [quand] et [echec] nuls : comme si l'essai n'avait pas eu lieu. */
    suspend fun noterCatalogue(
        liste: Long,
        sorte: Sorte,
        quand: Long?,
        echec: CauseEchec?,
    ) {
        siPossible { requetes.tenterCatalogue(liste, sorte, quand, echec) }
        signaler()
    }

    suspend fun noterCategorie(
        categorie: Long,
        quand: Long?,
        echec: CauseEchec?,
    ) {
        siPossible { requetes.tenter(categorie, quand, echec) }
        signaler()
    }

    /** La dernière catégorie ouverte sera la dernière à céder sa place. */
    suspend fun toucher(categorie: Long) = siPossible { requetes.toucher(categorie, horloge()) }

    /** Catégories d'un compte, nom par identifiant. Celles qui ont disparu partent avec leurs titres. */
    suspend fun ranger(
        liste: Long,
        sorte: Sorte,
        categories: Map<String, String>,
    ) = withContext(Dispatchers.IO) {
        val lignes =
            categories.entries.mapIndexed { ordre, (cle, nom) ->
                LigneCategorie(0, liste, sorte, cle, nom.ifEmpty { cle }, verrouDe(sorte, cle), ordre)
            }
        requetes.ranger(liste, sorte, lignes, horloge())
        withContext(NonCancellable) { siPossible { oublierDisparues(liste) } }
        signaler()
    }

    /**
     * Remplit une catégorie d'un compte, par petits lots. Jamais remplie, elle montre chaque lot dès son écriture ;
     * sinon l'ancienne reste visible jusqu'à la fin. Erreur ou annulation : ce qui est lu n'est gardé, « incomplet »,
     * que s'il vaut mieux que l'ancienne. Rend le nombre de titres.
     */
    suspend fun remplir(
        categorie: Long,
        titres: Sequence<TitreImporte>,
        avancement: (Int) -> Unit = {},
    ): Int =
        withContext(Dispatchers.IO) {
            unSeul.withLock {
                val ligne = checkNotNull(requetes.categorie(categorie)) { "catégorie absente" }
                val chiffre = coffre.ecrire()
                // Restes d'un arrêt brutal : mêlés aux nouveaux titres ici, comptés nulle part ailleurs.
                requetes.restes().forEach { purger(it.id, it.generation) }
                val cible = ligne.generation + 1
                val vide = ligne.titres == 0
                if (vide) requetes.viser(categorie, cible)
                var suivi = suivre(ligne)
                var ecrits = 0
                var fini = false
                try {
                    for (lot in titres.chunked(LOT_TITRES)) {
                        currentCoroutineContext().ensureActive()
                        val gardes = lot.take(TITRES_MAX - ecrits)
                        // Chiffré hors de la transaction, pour qu'elle reste très courte.
                        val lignes = gardes.map { it.enLigne(ligne, cible, ecrits++, chiffre) }
                        if (vide) {
                            requetes.ajouterMontres(lignes, categorie, ecrits)
                        } else {
                            requetes.ajouterTitres(lignes)
                        }
                        suivi = suivi.puis { recevoir(lignes.map { it.auRepertoire() }) }
                        avancement(ecrits)
                        if (gardes.size < lot.size) throw EchecLecture(CauseEchec.TROP_GROS)
                    }
                    if (ecrits == 0) throw EchecLecture(CauseEchec.VIDE)
                    val faite = requetes.terminer(categorie, cible, ecrits, true, horloge(), null)
                    check(faite == 1) { "catégorie retirée" }
                    fini = true
                    ecrits
                } finally {
                    withContext(NonCancellable) {
                        // Coupée, elle se cherche aussi loin qu'elle a été lue, sans rien retirer.
                        suivi.puis { if (fini) finir() else vider() }
                        siPossible {
                            if (!fini) garderPartie(ligne, ecrits)
                            requetes.categorie(categorie)?.let { purger(categorie, it.generation) }
                            liberer(sauf = categorie)
                        }
                    }
                    signaler()
                }
            }
        }

    /** Nul si la recherche ne pourra pas suivre : elle attendra la lecture suivante, la catégorie, elle, se remplit. */
    private suspend fun suivre(ligne: LigneCategorie): Suivi? =
        try {
            donnees.repertoire.suivre(ligne)
        } catch (_: SQLException) {
            null
        }

    /** Nul après une panne : la suite n'est plus donnée à la recherche. */
    private suspend fun Suivi?.puis(action: suspend Suivi.() -> Unit): Suivi? =
        try {
            this?.apply { action() }
        } catch (_: SQLException) {
            null
        }

    private suspend fun garderPartie(
        ancienne: LigneCategorie,
        ecrits: Int,
    ) {
        val vide = ancienne.titres == 0
        if (vide || (!ancienne.complete && ecrits > ancienne.titres)) {
            requetes.terminer(ancienne.id, ancienne.generation + 1, ecrits, false, null, CauseEchec.COUPEE)
        }
    }

    /** Les catégories ouvertes il y a le plus longtemps cèdent leur place. */
    private suspend fun liberer(sauf: Long) {
        while (requetes.total() > TITRES_MAX) {
            val ancienne = requetes.aLiberer(sauf).firstOrNull() ?: return
            requetes.vider(ancienne.id)
            purger(ancienne.id, AUCUNE)
        }
    }

    /**
     * Films et épisodes d'une liste M3U : une catégorie par groupe, écrite à côté puis montrée d'un coup avec
     * toutes les autres. Erreur ou annulation : les anciens restent. [surplus] : comptés, mais pas gardés.
     * Rend le surplus final, avec les films des groupes de trop.
     */
    suspend fun remplacerM3u(
        liste: Long,
        films: List<TitreImporte>,
        surplus: Int,
    ): Int =
        withContext(Dispatchers.IO) {
            val chiffre = coffre.ecrire()
            val bornes = Bornes()
            val gardes = films.filter { bornes.accepte(it) }
            val groupes = gardes.groupBy { it.sorte to it.groupe }.values.take(GROUPES_MAX)
            val enTrop = surplus + films.size - groupes.sumOf { it.size }
            try {
                val categories = categoriesM3u(liste, groupes.map { it.first() })
                val montres = IntArray(groupes.size)
                val lignes =
                    sequence {
                        groupes.forEachIndexed { rang, titres ->
                            for (ligne in lignesM3u(categories[rang], titres, chiffre)) {
                                if (ligne.serie.isEmpty()) montres[rang]++
                                yield(ligne)
                            }
                        }
                    }
                for (lot in lignes.chunked(LOT_TITRES)) {
                    currentCoroutineContext().ensureActive()
                    requetes.ajouterTitres(lot)
                }
                val ecrites =
                    categories.mapIndexed { rang, une ->
                        CategorieEcrite(une.id, rang, une.generation + 1, montres[rang])
                    }
                requetes.basculer(liste, ecrites, horloge(), enTrop)
                signaler()
                siPossible { donnees.repertoire.copier(liste) }
            } finally {
                withContext(NonCancellable) { siPossible { nettoyer(liste) } }
            }
            signaler()
            enTrop
        }

    /** Une catégorie pour le groupe de chacun de ces titres. Nouvelle, elle reste cachée jusqu'à la bascule. */
    private suspend fun categoriesM3u(
        liste: Long,
        premiers: List<TitreImporte>,
    ): List<LigneCategorie> {
        // Restes d'un arrêt brutal : ils se mêleraient aux nouveaux titres.
        nettoyer(liste)
        val connues = requetes.toutesLesCategories(liste).associateBy { it.sorte to it.cle }
        val voulues =
            premiers.map {
                val cle = cleGroupe(it.groupe)
                connues[it.sorte to cle] ?: LigneCategorie(0, liste, it.sorte, cle, it.groupe, cle, ordre = -1)
            }
        val numeros = requetes.ajouterCategories(voulues.filter { it.id == 0L }).iterator()
        return voulues.map {
            if (it.id != 0L) it else LigneCategorie(numeros.next(), liste, it.sorte, it.cle, it.nom, it.verrou, -1)
        }
    }

    /**
     * Le compte n'est plus le même : ses numéros désignent d'autres titres. Plus rien ne se voit aussitôt.
     * Les verrous posés restent, et vaudront pour les catégories du nouveau compte.
     */
    internal suspend fun oublier(liste: Long) {
        withContext(Dispatchers.IO + NonCancellable) {
            requetes.retirerTout(liste)
            siPossible { oublierDisparues(liste) }
            signaler()
        }
    }

    /** La liste va être supprimée : effacer ses titres d'un coup bloquerait la base. */
    internal suspend fun purgerListe(liste: Long) {
        requetes.toutesLesCategories(liste).forEach {
            purger(it.id, AUCUNE)
            donnees.repertoire.purger(it.id)
        }
    }

    private suspend fun nettoyer(liste: Long) {
        oublierDisparues(liste)
        requetes.toutesLesCategories(liste).forEach { purger(it.id, it.generation) }
    }

    private suspend fun oublierDisparues(liste: Long) {
        requetes.toutesLesCategories(liste).filter { it.ordre < 0 }.forEach {
            purger(it.id, AUCUNE)
            donnees.repertoire.purger(it.id)
            requetes.effacerCategorie(it.id)
        }
    }

    private suspend fun purger(
        categorie: Long,
        garder: Int,
    ) {
        while (requetes.purger(categorie, garder, LOT_PURGE) == LOT_PURGE) Unit
    }

    /** Mémoire pleine : la cause est déjà rendue à l'appelant, et le prochain chargement nettoiera. */
    private inline fun siPossible(action: () -> Unit) {
        try {
            action()
        } catch (_: SQLException) {
            Unit
        }
    }

    private fun signaler() = ecritures.update { it + 1 }
}

/** Une liste mal faite peut répéter la même entrée des milliers de fois : au-delà, elle va au surplus. */
private class Bornes {
    private val exemplaires = mutableMapOf<String, Int>()
    private val groupes = mutableMapOf<String, MutableSet<String>>()

    fun accepte(titre: TitreImporte): Boolean {
        // Une série paraît une fois dans chaque groupe où elle a un épisode.
        val ou = titre.episode?.let { groupes.getOrPut(cleSerie(it.serie)) { mutableSetOf() } }
        if (ou != null && titre.groupe !in ou && ou.size >= EXEMPLAIRES_MAX) return false
        val reperes = listOfNotNull(titre.cle, titre.repere)
        if (reperes.any { (exemplaires[it] ?: 0) >= EXEMPLAIRES_MAX }) return false
        reperes.forEach { exemplaires[it] = (exemplaires[it] ?: 0) + 1 }
        ou?.add(titre.groupe)
        return true
    }
}

private fun cleSerie(nom: String) = SERIE_M3U + simplifier(nom)

/** Clé de la marque qui verrouille une catégorie d'un compte. */
private fun verrouDe(
    sorte: Sorte,
    categorie: String,
) = if (sorte == Sorte.FILM) "cf:$categorie" else "cs:$categorie"

/** Verrous de toutes ses catégories, ou de celle où il a été lu s'il n'en dit aucune. */
internal fun TitreImporte.verrousDans(categorie: LigneCategorie): String =
    verrousDe(categories.map { verrouDe(sorte, it) }.ifEmpty { listOf(categorie.verrou) })

private fun TitreImporte.enLigne(
    categorie: LigneCategorie,
    generation: Int,
    ordre: Int,
    chiffre: Chiffre,
    serie: String = "",
) = LigneTitre(
    id = 0,
    liste = categorie.liste,
    categorie = categorie.id,
    generation = generation,
    ordre = ordre,
    cle = cle,
    empreinte = repere?.let(chiffre::empreinte).orEmpty(),
    nom = episode?.titre?.ifEmpty { null } ?: nom,
    conteneur = conteneur,
    adulte = adulte,
    verrous = verrousDans(categorie),
    annee = annee,
    note = note,
    serie = serie,
    saison = episode?.saison,
    episode = episode?.numero,
    affiche = affiche?.let { chiffre.chiffrer(AFFICHE, it) },
    adresse = adresse?.let { chiffre.chiffrer(ADRESSE, it) },
)

/** Avant le premier épisode de chaque série vient la ligne qui la montre, avec la même affiche. */
private fun lignesM3u(
    categorie: LigneCategorie,
    titres: List<TitreImporte>,
    chiffre: Chiffre,
): Sequence<LigneTitre> =
    sequence {
        val generation = categorie.generation + 1
        val series = mutableSetOf<String>()
        var ordre = 0
        for (titre in titres) {
            val nomSerie = titre.episode?.serie
            val serie = nomSerie?.let(::cleSerie).orEmpty()
            if (nomSerie != null && series.add(serie)) {
                val entete = TitreImporte(cle = serie, nom = nomSerie, affiche = titre.affiche, sorte = titre.sorte)
                yield(entete.enLigne(categorie, generation, ordre++, chiffre))
            }
            yield(titre.enLigne(categorie, generation, ordre++, chiffre, serie))
        }
    }
