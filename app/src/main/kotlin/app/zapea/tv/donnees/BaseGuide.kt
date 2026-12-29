package app.zapea.tv.donnees

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.zapea.coeur.guide.Place
import app.zapea.coeur.listes.CauseEchec

/** Un guide de programmes : annoncé par une liste, ou ajouté par l'utilisateur ([liste] nulle). */
@Entity(
    tableName = "guide",
    foreignKeys = [
        ForeignKey(
            entity = LigneListe::class,
            parentColumns = ["id"],
            childColumns = ["liste"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("liste", "rang", unique = true)],
)
class LigneGuide(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val liste: Long?,
    /** Place parmi les adresses que la liste annonce. */
    val rang: Int,
    /** Nulle si l'adresse reste dans la liste. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val adresse: ByteArray?,
    /** Chargement visible ; 0 : jamais chargé. */
    val generation: Int = 0,
    val importe: Long? = null,
    val tentative: Long? = null,
    val echec: CauseEchec? = null,
    val programmes: Int = 0,
    val ignores: Int = 0,
    val octets: Long = 0,
)

/** Relie une clé de chaîne aux programmes d'un guide. Dix variantes d'une chaîne partagent le même [numero]. */
@Entity(
    tableName = "canal",
    primaryKeys = ["guide", "generation", "cle"],
    indices = [Index("cle"), Index("numero")],
)
class LigneCanal(
    val guide: Long,
    val generation: Int,
    val cle: String,
    val numero: Long,
)

@Entity(tableName = "programme", indices = [Index("numero", "debut", unique = true)])
class LigneProgramme(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val numero: Long,
    val debut: Long,
    val fin: Long,
    val titre: String,
    val resume: String?,
)

/** Index des titres, tenu à jour par la base elle-même. Aucun titre n'y est copié. */
@Fts4(contentEntity = LigneProgramme::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "programme_index")
class IndexProgramme(
    val titre: String,
)

/** Programme trouvé, et la chaîne libre qui le passe. */
class LigneTrouvee(
    @Embedded val chaine: Chaine,
    val programme: Long,
    val debut: Long,
    val fin: Long,
    val titre: String,
)

class LigneConnue(
    val cle: String,
    val jours: Int,
)

class LigneGrille(
    val chaine: Long,
    val guide: Long,
    val debut: Long,
    val fin: Long,
    val titre: String,
)

class LigneFiche(
    val guide: Long,
    val debut: Long,
    val fin: Long,
    val titre: String,
    val resume: String?,
)

/** Chaîne libre à montrer pour chaque programme trouvé ; `MIN` fait garder à SQLite l'identifiant de la même ligne. */
private const val PREMIERES =
    "SELECT k.numero AS numero, c.id AS chaine, MIN(c.liste * 1000000 + c.ordre) AS rang " +
        "FROM canal k CROSS JOIN guide g CROSS JOIN chaine c CROSS JOIN liste l " +
        "WHERE k.numero IN (SELECT numero FROM programme WHERE id IN (:ids)) " +
        "AND g.id = k.guide AND g.generation = k.generation " +
        "AND c.canal = k.cle AND c.masquee = 0 AND c.verrouillee = 0 AND (g.liste IS NULL OR g.liste = c.liste) " +
        "AND l.id = c.liste AND l.generation = c.generation AND l.active = 1 GROUP BY k.numero"

/** Seul chemin d'une chaîne vers ses programmes. L'ordre des tables est imposé : SQLite se tromperait d'index. */
private const val DU_GUIDE =
    "FROM chaine c CROSS JOIN canal k CROSS JOIN guide g CROSS JOIN programme p " +
        "WHERE c.masquee = 0 AND k.cle = c.canal AND g.id = k.guide AND g.generation = k.generation " +
        "AND (g.liste IS NULL OR g.liste = c.liste) AND p.numero = k.numero " +
        "AND EXISTS (SELECT 1 FROM liste l WHERE l.id = c.liste AND l.generation = c.generation)"

/** Durée la plus longue d'un programme : évite de relire tout le passé. */
private const val PLUS_LONG = 86_400_000L

@Dao
interface RequetesGuide {
    @Query("SELECT * FROM guide ORDER BY liste IS NULL, liste, rang, id")
    suspend fun guides(): List<LigneGuide>

    @Query("SELECT * FROM guide WHERE id = :guide")
    suspend fun guide(guide: Long): LigneGuide?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun ajouter(guide: LigneGuide): Long

    @Query("SELECT id FROM guide WHERE liste = :liste")
    suspend fun deListe(liste: Long): List<Long>

    /** Nouveaux identifiants : le guide reste montré, mais il est à reprendre sans attendre. */
    @Query("UPDATE guide SET importe = importe - :delai, tentative = NULL, echec = NULL WHERE liste = :liste")
    suspend fun perimer(
        liste: Long,
        delai: Long,
    )

    /** Guides ajoutés : une liste vient d'arriver, ils n'ont gardé aucune de ses chaînes. */
    @Query("UPDATE guide SET importe = importe - :delai, tentative = NULL, echec = NULL WHERE liste IS NULL")
    suspend fun perimerAjoutes(delai: Long)

    @Query("DELETE FROM guide WHERE id = :guide")
    suspend fun retirer(guide: Long)

    @Query("UPDATE guide SET tentative = :quand, echec = :echec WHERE id = :guide")
    suspend fun noterEchec(
        guide: Long,
        quand: Long,
        echec: CauseEchec,
    )

    @Query(
        "UPDATE guide SET generation = :generation, importe = :quand, tentative = :quand, echec = NULL, " +
            "programmes = :programmes, ignores = :ignores, octets = :octets WHERE id = :guide",
    )
    suspend fun montrer(
        guide: Long,
        generation: Int,
        quand: Long,
        programmes: Int,
        ignores: Int,
        octets: Long,
    ): Int

    /** Chaînes à suivre, avec leurs jours de passé utiles. [liste] nulle : toutes les listes actives. */
    @Query(
        "SELECT c.canal AS cle, MAX(CASE WHEN c.relecture IS NULL THEN 1 ELSE c.relecture_jours END) AS jours " +
            "FROM chaine c JOIN liste l ON l.id = c.liste AND l.generation = c.generation " +
            "WHERE l.active = 1 AND c.canal != '' AND (:liste IS NULL OR c.liste = :liste) GROUP BY c.canal",
    )
    suspend fun connues(liste: Long?): List<LigneConnue>

    @Query(
        "SELECT MAX(COALESCE((SELECT MAX(numero) FROM canal), 0), " +
            "COALESCE((SELECT MAX(numero) FROM programme), 0))",
    )
    suspend fun dernierNumero(): Long

    @Query("SELECT COALESCE(MAX(id), 0) FROM programme")
    suspend fun dernierProgramme(): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun ajouterCanaux(canaux: List<LigneCanal>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun ajouterProgrammes(programmes: List<LigneProgramme>)

    /** Retire, parmi des lignes voisines, ce qui sort de la période gardée. */
    @Query("DELETE FROM programme WHERE id BETWEEN :premier AND :dernier AND (debut < :de OR debut >= :a)")
    suspend fun purger(
        premier: Long,
        dernier: Long,
        de: Long,
        a: Long,
    )

    @Query(
        "DELETE FROM canal WHERE NOT EXISTS " +
            "(SELECT 1 FROM guide g WHERE g.id = canal.guide AND g.generation = canal.generation)",
    )
    suspend fun oublierCanaux()

    @Query("SELECT DISTINCT numero FROM programme WHERE numero NOT IN (SELECT numero FROM canal)")
    suspend fun orphelins(): List<Long>

    @Query("DELETE FROM programme WHERE numero IN (:numeros)")
    suspend fun effacerProgrammes(numeros: List<Long>)

    @Query("SELECT COUNT(*) FROM programme WHERE id >= :premier")
    suspend fun compterDepuis(premier: Long): Int

    @Query("SELECT COUNT(*) FROM programme")
    suspend fun compter(): Int

    @Query(
        "SELECT c.id AS chaine, g.id AS guide, p.debut, p.fin, p.titre $DU_GUIDE " +
            "AND c.id IN (:chaines) AND c.verrouillee = 0 " +
            "AND p.debut > :de - $PLUS_LONG AND p.debut < :a AND p.fin > :de " +
            "ORDER BY c.id, g.liste IS NULL, g.id, p.debut LIMIT 20000",
    )
    suspend fun grille(
        chaines: List<Long>,
        de: Long,
        a: Long,
    ): List<LigneGrille>

    /** Aucun titre ne sort d'ici : seulement des places, à trier avant de lire. */
    @Query(
        "SELECT p.id, p.debut, p.fin FROM programme_index CROSS JOIN programme p ON p.id = programme_index.rowid " +
            "WHERE programme_index MATCH :demande LIMIT :nombre",
    )
    suspend fun places(
        demande: String,
        nombre: Int,
    ): List<Place>

    /**
     * Une ligne par programme, même si des milliers de chaînes partagent le même identifiant de guide : la première
     * chaîne libre. Aucune ligne s'il n'y en a pas : un programme qui ne passe que sur une chaîne verrouillée n'existe
     * pas pour la recherche.
     */
    @Query(
        "$COLONNES, p.id AS programme, p.debut, p.fin, p.titre " +
            "FROM ($PREMIERES) v CROSS JOIN programme p CROSS JOIN chaine c WHERE p.id IN (:ids) " +
            "AND p.numero = v.numero AND c.id = v.chaine AND c.masquee = 0 AND c.verrouillee = 0",
    )
    suspend fun trouvees(ids: List<Long>): List<LigneTrouvee>

    /** Ce qui passe à [instant] et la suite. [permis] : le code vient d'être saisi pour cette chaîne. */
    @Query(
        "SELECT g.id AS guide, p.debut, p.fin, p.titre, p.resume $DU_GUIDE " +
            "AND c.id = :chaine AND (c.verrouillee = 0 OR :permis) " +
            "AND p.debut > :instant - $PLUS_LONG AND p.fin > :instant " +
            "ORDER BY g.liste IS NULL, g.id, p.debut LIMIT 4",
    )
    suspend fun fiche(
        chaine: Long,
        instant: Long,
        permis: Boolean,
    ): List<LigneFiche>
}
