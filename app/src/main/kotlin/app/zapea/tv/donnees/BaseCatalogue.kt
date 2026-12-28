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
    /** Compté à la fin d'un chargement : 0 tant que le premier n'est pas fini. */
    val titres: Int = 0,
    val complete: Boolean = false,
    /** Nulle si elle est incomplète : elle est alors à reprendre. */
    val importee: Long? = null,
    val tentative: Long? = null,
    val echec: CauseEchec? = null,
    val ouverte: Long = 0,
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
    indices = [Index("categorie", "generation", "serie", "ordre"), Index("liste", "cle")],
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
    /** Verrous de toutes ses catégories, « |cf:5|cf:12| » : verrouillé dans l'une, un film l'est partout. */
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

/** Titre à montrer, sans aucune adresse. [nom] est vide s'il est verrouillé. */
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
}

/** Catégorie M3U écrite à côté de l'ancienne, prête à la remplacer. */
class CategorieEcrite(
    val id: Long,
    val ordre: Int,
    val generation: Int,
    val titres: Int,
)

/** Seul endroit qui dit si un titre est verrouillé. Les bornes gardent « cf: », « cs: » et « g: ». */
internal const val TITRE_VERROUILLE =
    "(EXISTS (SELECT 1 FROM marque m WHERE m.liste = t.liste AND m.genre = 'VERROU' " +
        "AND m.cle >= 'c' AND m.cle < 'h' AND instr(t.verrous, '|' || m.cle || '|') > 0) " +
        "OR (t.adulte = 1 AND EXISTS (SELECT 1 FROM reglage r WHERE r.cle = '$CODE_PARENTAL')))"

/** Seul endroit qui dit quels titres se montrent. */
internal const val TITRES_VISIBLES =
    "FROM titre t JOIN categorie k ON k.id = t.categorie AND k.generation = t.generation " +
        "JOIN liste l ON l.id = t.liste WHERE l.generation > 0 AND l.active = 1"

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
        val gardees = ecrites.mapTo(mutableSetOf()) { it.id }
        toutesLesCategories(liste).filter { it.id !in gardees }.forEach { placer(it.id, it.nom, -1) }
        ecrites.forEach {
            montrer(it.id, it.ordre)
            terminer(it.id, it.generation, it.titres, true, quand, null)
        }
        garderCatalogue(LigneCatalogue(liste, Sorte.FILM, quand, quand, null, surplus))
        garderCatalogue(LigneCatalogue(liste, Sorte.SERIE, quand, quand, null))
    }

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

    @Insert
    suspend fun ajouterTitres(titres: List<LigneTitre>)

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

    @Query("SELECT COUNT(*) $TITRES_VISIBLES AND t.categorie = :categorie AND t.serie = ''")
    suspend fun nombre(categorie: Long): Int

    @Query(
        "SELECT v.id, v.liste, v.cle, v.empreinte, v.conteneur, v.ordre, v.verrouille, " +
            "CASE WHEN v.verrouille THEN '' ELSE v.nom END AS nom, " +
            "CASE WHEN v.verrouille THEN NULL ELSE v.annee END AS annee, " +
            "CASE WHEN v.verrouille THEN NULL ELSE v.note END AS note " +
            "FROM (SELECT t.*, $TITRE_VERROUILLE AS verrouille $TITRES_VISIBLES AND t.categorie = :categorie " +
            "AND t.serie = '' ORDER BY t.ordre LIMIT :nombre OFFSET :depuis) v ORDER BY v.ordre",
    )
    suspend fun page(
        categorie: Long,
        depuis: Int,
        nombre: Int,
    ): List<Titre>
}
