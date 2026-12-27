package app.zapea.tv.donnees

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import app.zapea.coeur.secrets.TypeListe

/** Clé de données, elle-même protégée par le coffre d'Android. Une seule ligne. */
@Entity(tableName = "coffre")
class LigneCoffre(
    @PrimaryKey val id: Int,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val cle: ByteArray,
)

@Entity(tableName = "liste")
class LigneListe(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val nom: String,
    val type: TypeListe,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val acces: ByteArray,
    /** Import visible ; 0 : jamais importée. */
    val generation: Int,
    /** Adresses de guide, une par ligne. */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val guide: ByteArray? = null,
    val fuseau: String? = null,
)

/** [id] change à chaque import : ne jamais le retenir. [cle] et [empreinte] reconnaissent la chaîne. */
@Entity(
    tableName = "chaine",
    foreignKeys = [
        ForeignKey(
            entity = LigneListe::class,
            parentColumns = ["id"],
            childColumns = ["liste"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("liste", "generation", "ordre")],
)
class LigneChaine(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val liste: Long,
    val generation: Int,
    val ordre: Int,
    val nom: String,
    val groupe: String,
    val cle: String,
    val empreinte: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val adresse: ByteArray?,
    val numero: Int?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val logo: ByteArray?,
    val tvg: String,
    val relecture: String?,
    @ColumnInfo(name = "relecture_jours") val relectureJours: Int,
    @ColumnInfo(name = "relecture_source", typeAffinity = ColumnInfo.BLOB) val relectureSource: ByteArray?,
)

@Entity(
    tableName = "favori",
    primaryKeys = ["liste", "cle", "empreinte"],
    foreignKeys = [
        ForeignKey(
            entity = LigneListe::class,
            parentColumns = ["id"],
            childColumns = ["liste"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
class LigneFavori(
    val liste: Long,
    val cle: String,
    val empreinte: String,
)

@Entity(tableName = "reglage")
class LigneReglage(
    @PrimaryKey val cle: String,
    val valeur: String,
)

/** Chaîne à montrer, sans aucune adresse. */
data class Chaine(
    val id: Long,
    val liste: Long,
    val nom: String,
    val groupe: String,
    val numero: Int?,
    /** Façon de revoir les programmes passés, ou nul. */
    val relecture: String?,
    @ColumnInfo(name = "relecture_jours") val relectureJours: Int,
)

/** Ce qui sert à la lecture et au guide, encore chiffré. */
class LigneDetails(
    val logo: ByteArray?,
    val tvg: String,
    @ColumnInfo(name = "relecture_source") val relectureSource: ByteArray?,
)

private const val MEME_CHAINE = "(c.cle = f.cle OR (c.empreinte != '' AND c.empreinte = f.empreinte))"
private const val VISIBLES =
    "SELECT c.id, c.liste, c.nom, c.groupe, c.numero, c.relecture, c.relecture_jours FROM chaine c " +
        "JOIN liste l ON l.id = c.liste AND l.generation = c.generation WHERE c.liste = :liste"

@Dao
interface Requetes {
    @Query("SELECT cle FROM coffre WHERE id = 1")
    suspend fun cle(): ByteArray?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun garderCle(ligne: LigneCoffre)

    @Insert
    suspend fun ajouterListe(liste: LigneListe): Long

    @Query("SELECT * FROM liste ORDER BY id")
    suspend fun listes(): List<LigneListe>

    @Query("SELECT * FROM liste WHERE id = :id")
    suspend fun liste(id: Long): LigneListe?

    @Query("UPDATE liste SET type = :type, acces = :acces WHERE id = :id")
    suspend fun changerAcces(
        id: Long,
        type: TypeListe,
        acces: ByteArray,
    ): Int

    /** D'un coup : chaînes, guide et fuseau du même import. */
    @Query("UPDATE liste SET generation = :generation, guide = :guide, fuseau = :fuseau WHERE id = :liste")
    suspend fun basculer(
        liste: Long,
        generation: Int,
        guide: ByteArray?,
        fuseau: String?,
    ): Int

    @Insert
    suspend fun ajouterChaines(chaines: List<LigneChaine>)

    @Query(
        "DELETE FROM chaine WHERE id IN " +
            "(SELECT id FROM chaine WHERE liste = :liste AND generation != :garder LIMIT :lot)",
    )
    suspend fun purger(
        liste: Long,
        garder: Int,
        lot: Int,
    ): Int

    @Query("SELECT COUNT(*) FROM chaine WHERE liste = :liste")
    suspend fun compter(liste: Long): Int

    @Query("$VISIBLES ORDER BY c.ordre LIMIT :nombre OFFSET :depuis")
    suspend fun chaines(
        liste: Long,
        depuis: Int,
        nombre: Int,
    ): List<Chaine>

    @Query("SELECT logo, tvg, relecture_source FROM chaine WHERE id = :chaine")
    suspend fun details(chaine: Long): LigneDetails?

    @Query("SELECT adresse FROM chaine WHERE id = :chaine")
    suspend fun adresse(chaine: Long): ByteArray?

    @Query("$VISIBLES AND EXISTS (SELECT 1 FROM favori f WHERE f.liste = c.liste AND $MEME_CHAINE) ORDER BY c.ordre")
    suspend fun favoris(liste: Long): List<Chaine>

    @Query(
        "INSERT OR REPLACE INTO favori (liste, cle, empreinte) " +
            "SELECT liste, cle, empreinte FROM chaine WHERE id = :chaine",
    )
    suspend fun ajouterFavori(chaine: Long)

    @Query(
        "DELETE FROM favori WHERE rowid IN (SELECT f.rowid FROM favori f " +
            "JOIN chaine c ON c.liste = f.liste AND $MEME_CHAINE WHERE c.id = :chaine)",
    )
    suspend fun retirerFavori(chaine: Long)

    @Query("SELECT valeur FROM reglage WHERE cle = :cle")
    suspend fun reglage(cle: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun regler(ligne: LigneReglage)

    @Query("DELETE FROM reglage WHERE cle = :cle")
    suspend fun oublierReglage(cle: String)
}

@Database(
    entities = [
        LigneCoffre::class,
        LigneListe::class,
        LigneChaine::class,
        LigneFavori::class,
        LigneReglage::class,
    ],
    version = 1,
)
abstract class Base : RoomDatabase() {
    abstract fun requetes(): Requetes
}

/** WAL imposé : sans lui, un import bloquerait les lectures sur les box à faible mémoire. */
fun ouvrirBase(
    contexte: Context,
    nom: String = "zapea.db",
): Base {
    val base = Room.databaseBuilder(contexte, Base::class.java, nom)
    return base.setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
}
