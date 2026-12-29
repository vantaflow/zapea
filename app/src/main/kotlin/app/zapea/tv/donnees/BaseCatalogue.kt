package app.zapea.tv.donnees

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.Trace

/** Liste des catégories de films, ou de séries, d'une liste. [surplus] : films M3U comptés mais pas gardés. */
@Entity(
    tableName = "catalogue",
    primaryKeys = ["liste", "sorte"],
    foreignKeys = [
        ForeignKey(
            entity = LigneListe::class,
            parentColumns = ["id"],
            childColumns = ["liste"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
class LigneCatalogue(
    val liste: Long,
    val sorte: Sorte,
    val importee: Long?,
    val tentative: Long?,
    val echec: CauseEchec?,
    val surplus: Int = 0,
)

/** [cle] : identifiant du fournisseur, ou groupe d'une liste M3U. [verrou] : clé de la marque qui la verrouille. */
@Entity(
    tableName = "categorie",
    foreignKeys = [
        ForeignKey(
            entity = LigneListe::class,
            parentColumns = ["id"],
            childColumns = ["liste"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("liste", "sorte", "cle", unique = true)],
)
class LigneCategorie(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val liste: Long,
    val sorte: Sorte,
    val cle: String,
    val nom: String,
    val verrou: String,
    /** Place chez le fournisseur ; -1 : disparue, à effacer. */
    val ordre: Int,
    /** Chargement visible. */
    val generation: Int = 0,
    /** Titres montrés dans la grille, comptés à chaque lot : même coupée net, elle compte dans la place occupée. */
    val titres: Int = 0,
    val complete: Boolean = false,
    /** Nulle si elle est incomplète : elle est alors à reprendre. */
    val importee: Long? = null,
    val tentative: Long? = null,
    val echec: CauseEchec? = null,
    val ouverte: Long = 0,
    /** Dernière fois où tous ses titres sont entrés au répertoire de la recherche. */
    val indexee: Long? = null,
)

/** [id] change à chaque chargement : ne jamais le retenir. [cle] et [empreinte] reconnaissent le titre. */
@Entity(
    tableName = "titre",
    foreignKeys = [
        ForeignKey(
            entity = LigneCategorie::class,
            parentColumns = ["id"],
            childColumns = ["categorie"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("categorie", "generation", "serie", "ordre"), Index("liste", "cle"), Index("liste", "empreinte")],
)
class LigneTitre(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val liste: Long,
    val categorie: Long,
    val generation: Int,
    val ordre: Int,
    val cle: String,
    val empreinte: String,
    val nom: String,
    val conteneur: String,
    val adulte: Boolean,
    /** Verrous de toutes ses catégories, chacun entre deux [SEPARE], comme écrit par [verrousDe]. */
    val verrous: String,
    val annee: String?,
    val note: String?,
    /** Clé de la série M3U d'un épisode ; vide pour ce qui se montre dans la grille. */
    val serie: String,
    val saison: Int?,
    val episode: Int?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val affiche: ByteArray?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val adresse: ByteArray?,
)

/** Titre à montrer, sans aucune adresse. [nom] est vide s'il est verrouillé, mais [cle] peut encore le contenir. */
data class Titre(
    val id: Long,
    val liste: Long,
    val cle: String,
    val empreinte: String,
    val conteneur: String,
    val ordre: Int,
    val verrouille: Boolean,
    val nom: String,
    val annee: String?,
    val note: String?,
) {
    val trace: Trace get() = Trace(cle, empreinte)
    val serie: Boolean get() = cle.startsWith(SERIE_COMPTE) || cle.startsWith(SERIE_M3U)

    /** Rien d'autre : la clé d'un film M3U contient son nom, même verrouillé. */
    override fun toString(): String = "Titre($id)"
}

/** Catégorie à montrer, de quelque liste active que ce soit. */
data class Categorie(
    val id: Long,
    val liste: Long,
    @ColumnInfo(name = "nom_liste") val nomListe: String,
    val nom: String,
    val titres: Int,
    val complete: Boolean,
    val importee: Long?,
    val echec: CauseEchec?,
    val verrouillee: Boolean,
    /** Faux pour un groupe de liste M3U : son verrou est aussi celui de ses chaînes. */
    @ColumnInfo(name = "de_compte") val deCompte: Boolean,
)

/**
 * Ce qui se lit : un film, ou l'[episode] d'une série. Celui d'une liste M3U est lui-même un titre, [episode] nul.
 * Se construit avec [video], pour que l'épisode vienne toujours de la fiche de sa série.
 */
data class Video(
    val liste: Long,
    /** Titre dont le verrou est relu à chaque ouverture. */
    val titre: Trace,
    val conteneur: String,
    val episode: String? = null,
    val saison: Int? = null,
    val numero: Int? = null,
) {
    /** Rien d'autre : une clé contient parfois le nom d'un titre verrouillé. */
    override fun toString(): String = "Video($liste)"
}

/** Ce qui se lit depuis la fiche de ce titre : lui-même, ou un [episode] de cette même fiche. */
fun Titre.video(episode: Episode? = null): Video =
    when {
        episode == null -> Video(liste, trace, conteneur)
        cle.startsWith(SERIE_COMPTE) -> {
            Video(liste, trace, episode.conteneur, episode.cle, episode.saison, episode.numero)
        }
        else -> {
            val sienne = Trace(episode.cle, episode.empreinte)
            Video(liste, sienne, episode.conteneur, null, episode.saison, episode.numero)
        }
    }

/** Début de la clé d'une série, d'un compte ou d'une liste M3U. */
internal const val SERIE_COMPTE = "s:"
internal const val SERIE_M3U = "sm:"

/** Adresses encore chiffrées d'un titre, avec son verrou tel qu'il est maintenant. */
class LigneSources(
    val adresse: ByteArray?,
    val affiche: ByteArray?,
    val conteneur: String,
    val verrouille: Boolean,
)

class LigneEpisode(
    val cle: String,
    val empreinte: String,
    val nom: String,
    val conteneur: String,
    val saison: Int,
    val episode: Int,
    val verrouille: Boolean,
)

/** Titre d'une liste M3U, le temps de lui rendre ses verrous. */
class LigneVerrous(
    val id: Long,
    val cle: String,
    val empreinte: String,
    val verrous: String,
)

/** Catégorie M3U écrite à côté de l'ancienne, prête à la remplacer. */
class CategorieEcrite(
    val id: Long,
    val ordre: Int,
    val generation: Int,
    val titres: Int,
)

/** Caractère qu'aucun nom ne contient : un groupe peut s'appeler « FR| Films ». En SQL : `char(31)`. */
private const val SEPARE = "\u001F"
private const val VERROUS_LUS = 200

internal fun verrousDe(cles: List<String>): String = cles.joinToString(SEPARE, SEPARE, SEPARE)

internal fun clesDe(verrous: String): List<String> = verrous.split(SEPARE).filter { it.isNotEmpty() }

internal const val CODE_CHOISI = "EXISTS (SELECT 1 FROM reglage r WHERE r.cle = '$CODE_PARENTAL')"

/**
 * Exemplaire [x] marqué adulte ou sans verrou connu, dès qu'un code existe, ou rangé dans une catégorie verrouillée.
 * Presque tous n'ont qu'une catégorie : son verrou se cherche par l'index. Seuls les autres sont comparés à chaque
 * verrou posé ; les bornes gardent alors « cf: », « cs: » et « g: ». Le code n'est lu qu'une fois.
 */
internal const val PORTE_UN_VERROU =
    "(((x.adulte = 1 OR x.verrous = '') AND $CODE_CHOISI) " +
        "OR EXISTS (SELECT 1 FROM marque m WHERE m.liste = x.liste AND m.genre = 'VERROU' " +
        "AND m.cle = substr(x.verrous, 2, length(x.verrous) - 2)) " +
        "OR (instr(substr(x.verrous, 2), char(31)) < length(x.verrous) - 1 AND EXISTS (SELECT 1 FROM marque m " +
        "WHERE m.liste = x.liste AND m.genre = 'VERROU' AND m.cle >= 'c' AND m.cle < 'h' " +
        "AND instr(x.verrous, char(31) || m.cle || char(31)) > 0)))"

/** Exemplaire montré qui porte un verrou. */
internal const val PROTEGE = "y.id = x.categorie AND y.generation = x.generation AND $PORTE_UN_VERROU"

/**
 * Seul endroit qui dit si un titre est verrouillé. Un exemplaire protégé protège tous les autres de la liste : même
 * clé, même adresse (D-6), et chaque épisode avec sa série. Le répertoire de la recherche se souvient aussi des
 * catégories qui ne sont plus chargées ; celles qui ne l'ont jamais été ne se devinent pas. Conséquence voulue : un
 * film sorti d'une catégorie verrouillée reste fermé jusqu'à la relecture de cette catégorie.
 * L'ordre des tables est imposé, et chaque recherche suit son propre index. Sans adresse, `NULLIF` arrête la seconde
 * aussitôt : un « ET » ne l'éviterait pas, SQLite en calcule les deux côtés, et relirait tous les titres.
 */
internal const val TITRE_VERROUILLE =
    "(EXISTS (SELECT 1 FROM titre x CROSS JOIN categorie y " +
        "WHERE x.liste = t.liste AND x.cle IN (t.cle, t.serie) AND $PROTEGE) " +
        "OR EXISTS (SELECT 1 FROM titre x CROSS JOIN categorie y " +
        "WHERE x.liste = t.liste AND x.empreinte = NULLIF(t.empreinte, '') AND $PROTEGE) " +
        "OR EXISTS (SELECT 1 FROM repertoire x " +
        "WHERE x.liste = t.liste AND x.cle IN (t.cle, t.serie) AND $PORTE_UN_VERROU))"

/** Les favoris, avec les mêmes colonnes qu'une position : [POSITION_VERROUILLEE] leur va mot pour mot. */
internal const val FAVORIS = "(SELECT f.*, f.cle AS titre FROM favori_titre f)"

/** Position ou favori [p] de ce titre [t], ou de sa série. */
private const val DE_CE_TITRE =
    "p.liste = t.liste AND (p.titre IN (t.cle, NULLIF(t.serie, '')) OR p.cle = t.cle " +
        "OR p.empreinte = NULLIF(t.empreinte, ''))"

/**
 * Avant de donner une adresse, plus strict encore : un film commencé ou favori garde les verrous de toutes les
 * catégories où il a été vu. Rangé ailleurs par le fournisseur, il reste fermé ici comme dans « Reprendre ».
 */
internal const val PASSAGE_VERROUILLE =
    "($TITRE_VERROUILLE OR EXISTS (SELECT 1 FROM position p WHERE $DE_CE_TITRE AND $POSITION_VERROUILLEE) " +
        "OR EXISTS (SELECT 1 FROM $FAVORIS p WHERE $DE_CE_TITRE AND $POSITION_VERROUILLEE))"

/** Seul endroit qui dit quels titres se montrent. */
internal const val TITRES_VISIBLES =
    "FROM titre t JOIN categorie k ON k.id = t.categorie AND k.generation = t.generation " +
        "JOIN liste l ON l.id = t.liste WHERE l.generation > 0 AND l.active = 1"

/** Ses exemplaires ont tous le même verrou : un seul suffit. Le « + » écarte l'index des empreintes, souvent vides. */
internal const val CE_TITRE =
    "$TITRES_VISIBLES AND t.liste = :liste AND t.cle = :cle AND +t.empreinte = :empreinte"
private const val DE_LA_GRILLE = "$TITRES_VISIBLES AND t.categorie = :categorie AND t.serie = ''"

/** Titres montrés d'une liste, avant une bascule, qui portent un de ces verrous. */
private const val VERROUILLES =
    "FROM titre x JOIN categorie z ON z.id = x.categorie AND z.generation = x.generation " +
        "WHERE x.liste = :liste AND x.verrous IN (:verrous)"
private const val DES_COMPTES = "FROM categorie k JOIN liste l ON l.id = k.liste WHERE l.type = 'XTREAM'"

@Dao
interface RequetesCatalogue {
    @Query("SELECT * FROM catalogue WHERE liste = :liste AND sorte = :sorte")
    suspend fun catalogue(
        liste: Long,
        sorte: Sorte,
    ): LigneCatalogue?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun garderCatalogue(ligne: LigneCatalogue)

    /** Le dernier succès et le surplus restent. */
    @Transaction
    suspend fun tenterCatalogue(
        liste: Long,
        sorte: Sorte,
        quand: Long?,
        echec: CauseEchec?,
    ) {
        val ligne = catalogue(liste, sorte)
        garderCatalogue(LigneCatalogue(liste, sorte, ligne?.importee, quand, echec, ligne?.surplus ?: 0))
    }

    @Query("SELECT COALESCE(SUM(surplus), 0) FROM catalogue WHERE liste = :liste")
    suspend fun surplus(liste: Long): Int

    @Query("SELECT * FROM categorie WHERE liste = :liste AND sorte = :sorte AND ordre >= 0 ORDER BY ordre")
    suspend fun categories(
        liste: Long,
        sorte: Sorte,
    ): List<LigneCategorie>

    /** Disparues comprises. */
    @Query("SELECT * FROM categorie WHERE liste = :liste ORDER BY id")
    suspend fun toutesLesCategories(liste: Long): List<LigneCategorie>

    @Query("SELECT * FROM categorie WHERE id = :id")
    suspend fun categorie(id: Long): LigneCategorie?

    @Insert
    suspend fun ajouterCategorie(categorie: LigneCategorie): Long

    @Insert
    suspend fun ajouterCategories(categories: List<LigneCategorie>): List<Long>

    @Query("UPDATE categorie SET nom = :nom, ordre = :ordre WHERE id = :id")
    suspend fun placer(
        id: Long,
        nom: String,
        ordre: Int,
    )

    @Query("DELETE FROM categorie WHERE id = :id")
    suspend fun effacerCategorie(id: Long)

    /** Une catégorie connue garde son numéro, donc ses titres ; une disparue sera effacée par lots, ensuite. */
    @Transaction
    suspend fun ranger(
        liste: Long,
        sorte: Sorte,
        recues: List<LigneCategorie>,
        quand: Long,
    ) {
        val connues = toutesLesCategories(liste).filter { it.sorte == sorte }.associateBy { it.cle }
        recues.forEach { recue ->
            val connue = connues[recue.cle]
            if (connue == null) ajouterCategorie(recue) else placer(connue.id, recue.nom, recue.ordre)
        }
        val gardees = recues.mapTo(mutableSetOf()) { it.cle }
        connues.values.filter { it.cle !in gardees }.forEach { placer(it.id, it.nom, -1) }
        garderCatalogue(LigneCatalogue(liste, sorte, quand, quand, null))
    }

    /** D'un coup, pour toute une liste M3U : catégories écrites montrées, les autres retirées, surplus noté. */
    @Transaction
    suspend fun basculer(
        liste: Long,
        ecrites: List<CategorieEcrite>,
        quand: Long,
        surplus: Int,
    ) {
        reporterVerrous(liste)
        val gardees = ecrites.mapTo(mutableSetOf()) { it.id }
        toutesLesCategories(liste).filter { it.id !in gardees }.forEach { placer(it.id, it.nom, -1) }
        ecrites.forEach {
            montrer(it.id, it.ordre)
            terminer(it.id, it.generation, it.titres, true, quand, null)
        }
        garderCatalogue(LigneCatalogue(liste, Sorte.FILM, quand, quand, null, surplus))
        garderCatalogue(LigneCatalogue(liste, Sorte.SERIE, quand, quand, null))
    }

    /** Un film verrouillé le reste si son groupe change de nom, ou s'il change de groupe. Avant la bascule. */
    @Transaction
    suspend fun reporterVerrous(liste: Long) {
        val poses = groupesVerrouilles(liste).toSet()
        if (poses.isEmpty()) return
        val concernes = verrousMontres(liste).filter { verrous -> clesDe(verrous).any { it in poses } }
        for (lot in concernes.chunked(VERROUS_LUS)) {
            val anciens = verrouilles(liste, lot)
            val parCle = anciens.groupBy { it.cle }
            val parEmpreinte = anciens.filter { it.empreinte.isNotEmpty() }.groupBy { it.empreinte }
            for (titre in retrouves(liste, lot)) {
                val avant = parCle[titre.cle].orEmpty() + parEmpreinte[titre.empreinte].orEmpty()
                val siens = clesDe(titre.verrous)
                val dus = avant.flatMap { clesDe(it.verrous) }.filter { it in poses && it !in siens }.distinct()
                if (dus.isNotEmpty()) reglerVerrous(titre.id, verrousDe(siens + dus))
            }
        }
    }

    @Query("SELECT cle FROM marque WHERE liste = :liste AND genre = 'VERROU' AND cle >= 'g:' AND cle < 'g;'")
    suspend fun groupesVerrouilles(liste: Long): List<String>

    @Query(
        "SELECT DISTINCT x.verrous FROM titre x JOIN categorie z ON z.id = x.categorie " +
            "AND z.generation = x.generation WHERE x.liste = :liste",
    )
    suspend fun verrousMontres(liste: Long): List<String>

    @Query("SELECT x.id, x.cle, x.empreinte, x.verrous $VERROUILLES")
    suspend fun verrouilles(
        liste: Long,
        verrous: List<String>,
    ): List<LigneVerrous>

    /** Les mêmes, par la clé ou par l'adresse (D-6), parmi les titres écrits à côté. */
    @Query(
        "SELECT n.id, n.cle, n.empreinte, n.verrous FROM titre n JOIN categorie y ON y.id = n.categorie " +
            "AND n.generation = y.generation + 1 WHERE n.liste = :liste AND (n.cle IN (SELECT x.cle $VERROUILLES) " +
            "OR (n.empreinte != '' AND n.empreinte IN (SELECT x.empreinte $VERROUILLES)))",
    )
    suspend fun retrouves(
        liste: Long,
        verrous: List<String>,
    ): List<LigneVerrous>

    @Query("UPDATE titre SET verrous = :verrous WHERE id = :id")
    suspend fun reglerVerrous(
        id: Long,
        verrous: String,
    )

    /**
     * Tout le catalogue d'une liste disparaît aussitôt, pour être effacé par lots ensuite. Les marques restent, mais
     * ni les positions ni les favoris : dans un autre compte, les mêmes numéros désignent d'autres films.
     */
    @Transaction
    suspend fun retirerTout(liste: Long) {
        retirerCategories(liste)
        oublierCatalogue(liste)
        oublierPositions(liste)
        oublierFavoris(liste)
    }

    @Query("DELETE FROM position WHERE liste = :liste")
    suspend fun oublierPositions(liste: Long)

    @Query("DELETE FROM favori_titre WHERE liste = :liste")
    suspend fun oublierFavoris(liste: Long)

    /** Deux de plus : même des titres en cours d'écriture à côté ne paraîtraient pas. */
    @Query("UPDATE categorie SET ordre = -1, generation = generation + 2, titres = 0 WHERE liste = :liste")
    suspend fun retirerCategories(liste: Long)

    @Query("DELETE FROM catalogue WHERE liste = :liste")
    suspend fun oublierCatalogue(liste: Long)

    @Query("UPDATE categorie SET ordre = :ordre WHERE id = :id")
    suspend fun montrer(
        id: Long,
        ordre: Int,
    )

    /** Premier chargement : ce qui s'écrit se voit tout de suite. */
    @Query("UPDATE categorie SET generation = :generation, titres = 0, complete = 0 WHERE id = :id")
    suspend fun viser(
        id: Long,
        generation: Int,
    )

    @Query("UPDATE categorie SET tentative = :quand, echec = :echec WHERE id = :id")
    suspend fun tenter(
        id: Long,
        quand: Long?,
        echec: CauseEchec?,
    )

    @Query("UPDATE categorie SET ouverte = :quand WHERE id = :id")
    suspend fun toucher(
        id: Long,
        quand: Long,
    )

    @Query(
        "UPDATE categorie SET generation = :generation, titres = :titres, complete = :complete, " +
            "importee = :importee, echec = :echec WHERE id = :id",
    )
    suspend fun terminer(
        id: Long,
        generation: Int,
        titres: Int,
        complete: Boolean,
        importee: Long?,
        echec: CauseEchec?,
    ): Int

    /** Comme jamais ouverte : ses titres ne se voient plus, et partent ensuite par lots. */
    @Query(
        "UPDATE categorie SET generation = generation + 1, titres = 0, complete = 0, importee = NULL, " +
            "tentative = NULL, echec = NULL WHERE id = :id",
    )
    suspend fun vider(id: Long)

    /** Titres gardés pour les comptes : les films M3U ont leur propre plafond. */
    @Query("SELECT COALESCE(SUM(k.titres), 0) $DES_COMPTES")
    suspend fun total(): Int

    @Query("SELECT k.* $DES_COMPTES AND k.titres > 0 AND k.id != :sauf ORDER BY k.ouverte")
    suspend fun aLiberer(sauf: Long): List<LigneCategorie>

    /** Catégories des comptes où un arrêt brutal a laissé des titres écrits à côté, que rien ne compte. */
    @Query(
        "SELECT k.* $DES_COMPTES AND EXISTS " +
            "(SELECT 1 FROM titre t WHERE t.categorie = k.id AND t.generation != k.generation)",
    )
    suspend fun restes(): List<LigneCategorie>

    @Insert
    suspend fun ajouterTitres(titres: List<LigneTitre>)

    /** Premier chargement : visibles et comptés en même temps. */
    @Transaction
    suspend fun ajouterMontres(
        titres: List<LigneTitre>,
        categorie: Long,
        total: Int,
    ) {
        ajouterTitres(titres)
        noterNombre(categorie, total)
    }

    @Query("UPDATE categorie SET titres = :titres WHERE id = :id")
    suspend fun noterNombre(
        id: Long,
        titres: Int,
    )

    @Query(
        "DELETE FROM titre WHERE id IN " +
            "(SELECT id FROM titre WHERE categorie = :categorie AND generation != :garder LIMIT :lot)",
    )
    suspend fun purger(
        categorie: Long,
        garder: Int,
        lot: Int,
    ): Int

    /** Titres réellement gardés, visibles ou non. */
    @Query("SELECT COUNT(*) FROM titre")
    suspend fun compter(): Int

    @Query("SELECT COUNT(*) $DE_LA_GRILLE")
    suspend fun nombre(categorie: Long): Int

    /** Liste après liste, dans l'ordre du fournisseur. Le verrou se lit ici, jamais dans un écran. */
    @Query(
        "SELECT k.id, k.liste, l.nom AS nom_liste, k.nom, k.titres, k.complete, k.importee, k.echec, " +
            "EXISTS (SELECT 1 FROM marque m WHERE m.liste = k.liste AND m.genre = 'VERROU' AND m.cle = k.verrou) " +
            "AS verrouillee, l.type = 'XTREAM' AS de_compte FROM categorie k JOIN liste l ON l.id = k.liste " +
            "WHERE l.generation > 0 AND l.active = 1 AND k.sorte = :sorte AND k.ordre >= 0 ORDER BY k.liste, k.ordre",
    )
    suspend fun montrees(sorte: Sorte): List<Categorie>

    /**
     * Faux seulement si l'on sait qu'aucune liste active n'a de film ni de série : catalogues lus, et aucune catégorie.
     * Sans liste, on n'en sait rien.
     */
    @Query(
        "SELECT NOT EXISTS (SELECT 1 FROM liste WHERE generation > 0 AND active = 1) OR EXISTS " +
            "(SELECT 1 FROM liste l WHERE l.generation > 0 AND l.active = 1 AND (EXISTS " +
            "(SELECT 1 FROM categorie k WHERE k.liste = l.id AND k.ordre >= 0) OR " +
            "(SELECT COUNT(*) FROM catalogue c WHERE c.liste = l.id AND c.importee IS NOT NULL) < 2))",
    )
    suspend fun possibles(): Boolean

    @Query(
        "SELECT c.echec FROM catalogue c JOIN liste l ON l.id = c.liste WHERE l.generation > 0 AND l.active = 1 " +
            "AND c.sorte = :sorte AND c.echec IS NOT NULL ORDER BY c.liste LIMIT 1",
    )
    suspend fun cause(sorte: Sorte): CauseEchec?

    @Query("SELECT EXISTS (SELECT 1 $TITRES_VISIBLES AND t.liste = :liste AND t.adulte = 1)")
    suspend fun marqueDesAdultes(liste: Long): Boolean

    /** [liste] nulle : toutes. */
    @Query(
        "SELECT COUNT(*) FROM marque m JOIN liste l ON l.id = m.liste WHERE l.generation >= 0 " +
            "AND (:liste IS NULL OR m.liste = :liste) AND m.genre = 'VERROU' " +
            "AND substr(m.cle, 1, 3) IN ('cf:', 'cs:')",
    )
    suspend fun verrousDeCategories(liste: Long?): Int

    @Query("SELECT t.ordre $DE_LA_GRILLE AND t.cle = :cle AND t.empreinte = :empreinte ORDER BY t.ordre LIMIT 1")
    suspend fun ordre(
        categorie: Long,
        cle: String,
        empreinte: String,
    ): Int?

    @Query("SELECT COUNT(*) $DE_LA_GRILLE AND t.ordre < :ordre")
    suspend fun nombreAvant(
        categorie: Long,
        ordre: Int,
    ): Int

    @Query(
        "SELECT t.adresse, t.affiche, t.conteneur, $PASSAGE_VERROUILLE AS verrouille FROM titre t " +
            "WHERE t.id = (SELECT t.id $CE_TITRE ORDER BY t.affiche IS NULL LIMIT 1)",
    )
    suspend fun sources(
        liste: Long,
        cle: String,
        empreinte: String,
    ): LigneSources?

    /**
     * Même règle que [sources], pour un titre que le catalogue ne garde plus : dit s'il faut le code avant de demander
     * quoi que ce soit au fournisseur. Rien d'autre n'en sort.
     */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM (SELECT :liste AS liste, :cle AS cle, :empreinte AS empreinte, '' AS serie) t " +
            "WHERE $PASSAGE_VERROUILLE)",
    )
    suspend fun ferme(
        liste: Long,
        cle: String,
        empreinte: String,
    ): Boolean

    /** Ce titre après un changement de nom : seule son adresse le reconnaît encore. */
    @Query(
        "SELECT t.cle, t.empreinte $TITRES_VISIBLES AND t.liste = :liste AND t.empreinte = NULLIF(:empreinte, '') " +
            "AND t.serie = '' ORDER BY t.id LIMIT 1",
    )
    suspend fun parAdresse(
        liste: Long,
        empreinte: String,
    ): Trace?

    @Query("SELECT t.cle, t.empreinte $TITRES_VISIBLES AND t.liste = :liste AND t.cle = :cle ORDER BY t.id LIMIT 1")
    suspend fun parNom(
        liste: Long,
        cle: String,
    ): Trace?

    /** Le vrai nom ne sort que si le titre est libre, ou si le code vient d'être donné ([permis]). */
    @Query(
        "SELECT v.id, v.liste, v.cle, v.empreinte, v.conteneur, v.ordre, v.verrouille, " +
            "CASE WHEN v.verrouille AND NOT :permis THEN '' ELSE v.nom END AS nom, " +
            "CASE WHEN v.verrouille AND NOT :permis THEN NULL ELSE v.annee END AS annee, " +
            "CASE WHEN v.verrouille AND NOT :permis THEN NULL ELSE v.note END AS note " +
            "FROM (SELECT t.*, $TITRE_VERROUILLE AS verrouille FROM titre t " +
            "WHERE t.id = (SELECT t.id $CE_TITRE LIMIT 1)) v",
    )
    suspend fun actuel(
        liste: Long,
        cle: String,
        empreinte: String,
        permis: Boolean,
    ): Titre?

    /** Une série peut avoir des épisodes dans plusieurs groupes. */
    @Query(
        "SELECT t.cle, t.empreinte, t.nom, t.conteneur, COALESCE(t.saison, 0) AS saison, " +
            "COALESCE(t.episode, 0) AS episode, $TITRE_VERROUILLE AS verrouille " +
            "$TITRES_VISIBLES AND k.liste = :liste AND t.serie = :serie ORDER BY k.ordre, t.ordre",
    )
    suspend fun episodes(
        liste: Long,
        serie: String,
    ): List<LigneEpisode>

    /**
     * La page d'abord, le verrou ensuite : il n'est calculé que pour les titres rendus. Et une seule fois pour chacun :
     * sans la limite intérieure, SQLite fond les deux requêtes et le recalcule à chaque usage.
     */
    @Query(
        "SELECT v.id, v.liste, v.cle, v.empreinte, v.conteneur, v.ordre, v.verrouille, " +
            "CASE WHEN v.verrouille THEN '' ELSE v.nom END AS nom, " +
            "CASE WHEN v.verrouille THEN NULL ELSE v.annee END AS annee, " +
            "CASE WHEN v.verrouille THEN NULL ELSE v.note END AS note " +
            "FROM (SELECT t.*, $TITRE_VERROUILLE AS verrouille FROM titre t WHERE t.id IN " +
            "(SELECT t.id $TITRES_VISIBLES AND t.categorie = :categorie AND t.serie = '' " +
            "ORDER BY t.ordre LIMIT :nombre OFFSET :depuis) ORDER BY t.ordre LIMIT -1) v ORDER BY v.ordre",
    )
    suspend fun page(
        categorie: Long,
        depuis: Int,
        nombre: Int,
    ): List<Titre>
}
