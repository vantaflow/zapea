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
import androidx.room.Transaction
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Marque
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.listes.rapprocher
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
    /** Désactivée : ni montrée, ni mise à jour. */
    val active: Boolean = true,
    /** Dernier import réussi, dernier essai, et sa cause d'échec. */
    val importee: Long? = null,
    val tentative: Long? = null,
    val echec: CauseEchec? = null,
    val chaines: Int = 0,
    val ignorees: Int = 0,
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
    indices = [Index("liste", "generation", "ordre", "groupe")],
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

/** Favori, masqué ou verrouillé. Suit la chaîne d'un import à l'autre, et l'attend si elle disparaît. */
@Entity(
    tableName = "marque",
    primaryKeys = ["liste", "genre", "cle", "empreinte"],
    foreignKeys = [
        ForeignKey(
            entity = LigneListe::class,
            parentColumns = ["id"],
            childColumns = ["liste"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
class LigneMarque(
    val liste: Long,
    val genre: Genre,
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
    val ordre: Int,
    val cle: String,
    val empreinte: String,
) {
    val trace: Trace get() = Trace(cle, empreinte)
}

data class Groupe(
    val nom: String,
    val chaines: Int,
)

/** De quoi retrouver l'adresse d'une chaîne : la sienne, ou le compte de sa liste. */
class LigneAdresse(
    val liste: Long,
    val cle: String,
    val adresse: ByteArray?,
)

/** Ce qui sert à la lecture et au guide, encore chiffré. */
class LigneDetails(
    val logo: ByteArray?,
    val tvg: String,
    @ColumnInfo(name = "relecture_source") val relectureSource: ByteArray?,
)

private const val MEME_CHAINE = "m.liste = c.liste AND m.cle = c.cle AND m.empreinte = c.empreinte"
private const val COLONNES =
    "SELECT c.id, c.liste, c.nom, c.groupe, c.numero, c.relecture, c.relecture_jours, c.ordre, c.cle, c.empreinte "

/** Seul endroit qui dit quelles chaînes se montrent. */
private const val MONTREES =
    "FROM chaine c JOIN liste l ON l.id = c.liste AND l.generation = c.generation WHERE l.generation > 0"
private const val VISIBLES = "$COLONNES $MONTREES AND c.liste = :liste"
private const val DU_GROUPE = "AND (:groupe IS NULL OR c.groupe = :groupe)"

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

    @Query("UPDATE liste SET nom = :nom WHERE id = :id")
    suspend fun renommer(
        id: Long,
        nom: String,
    )

    @Query("UPDATE liste SET active = :active WHERE id = :id")
    suspend fun activer(
        id: Long,
        active: Boolean,
    )

    @Query("UPDATE liste SET tentative = :quand, echec = :echec WHERE id = :id")
    suspend fun noterEchec(
        id: Long,
        quand: Long,
        echec: CauseEchec,
    )

    /** Rend tout invisible d'un coup, avant une suppression par lots. */
    @Query("UPDATE liste SET generation = 0 WHERE id = :id")
    suspend fun retirer(id: Long)

    @Query("DELETE FROM liste WHERE id = :id")
    suspend fun effacer(id: Long)

    @Query(
        "UPDATE liste SET generation = :generation, guide = :guide, fuseau = :fuseau, importee = :quand, " +
            "tentative = :quand, echec = NULL, chaines = :chaines, ignorees = :ignorees WHERE id = :liste",
    )
    suspend fun montrer(
        liste: Long,
        generation: Int,
        guide: ByteArray?,
        fuseau: String?,
        quand: Long,
        chaines: Int,
        ignorees: Int,
    ): Int

    /** Chaînes d'un import qui ressemblent à une chaîne marquée, dans l'ordre de la liste. */
    @Query(
        "SELECT cle, empreinte FROM chaine WHERE liste = :liste AND generation = :generation AND " +
            "(cle IN (SELECT cle FROM marque WHERE liste = :liste) OR (empreinte != '' AND " +
            "empreinte IN (SELECT empreinte FROM marque WHERE liste = :liste))) ORDER BY ordre",
    )
    suspend fun ressemblantes(
        liste: Long,
        generation: Int,
    ): List<Trace>

    @Query("SELECT * FROM marque WHERE liste = :liste")
    suspend fun marques(liste: Long): List<LigneMarque>

    @Query("DELETE FROM marque WHERE liste = :liste")
    suspend fun oublierMarques(liste: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun garderMarques(marques: List<LigneMarque>)

    /** D'un coup : chaînes, marques suivies, guide, fuseau et dates du même import. Faux si la liste n'existe plus. */
    @Transaction
    suspend fun basculer(
        liste: Long,
        generation: Int,
        guide: ByteArray?,
        fuseau: String?,
        quand: Long,
        chaines: Int,
        ignorees: Int,
    ): Boolean {
        val ancienne = liste(liste)?.generation ?: return false
        val marques = marques(liste).map { Marque(it.genre, Trace(it.cle, it.empreinte)) }
        if (marques.isNotEmpty()) {
            val suivies = rapprocher(marques, ressemblantes(liste, ancienne), ressemblantes(liste, generation))
            oublierMarques(liste)
            garderMarques(suivies.map { LigneMarque(liste, it.genre, it.trace.cle, it.trace.empreinte) })
        }
        return montrer(liste, generation, guide, fuseau, quand, chaines, ignorees) == 1
    }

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

    @Query("$VISIBLES $DU_GROUPE ORDER BY c.ordre LIMIT :nombre OFFSET :depuis")
    suspend fun chaines(
        liste: Long,
        depuis: Int,
        nombre: Int,
        groupe: String?,
    ): List<Chaine>

    /** Dans l'ordre où la liste les présente. */
    @Query(
        "SELECT c.groupe AS nom, COUNT(*) AS chaines $MONTREES AND c.liste = :liste " +
            "GROUP BY c.groupe ORDER BY MIN(c.ordre)",
    )
    suspend fun groupes(liste: Long): List<Groupe>

    @Query("SELECT COUNT(*) $MONTREES AND c.liste = :liste $DU_GROUPE AND c.ordre < :ordre")
    suspend fun rang(
        liste: Long,
        groupe: String?,
        ordre: Int,
    ): Int

    @Query("$VISIBLES $DU_GROUPE AND c.ordre > :ordre ORDER BY c.ordre LIMIT 1")
    suspend fun apres(
        liste: Long,
        groupe: String?,
        ordre: Int,
    ): Chaine?

    @Query("$VISIBLES $DU_GROUPE AND c.ordre < :ordre ORDER BY c.ordre DESC LIMIT 1")
    suspend fun avant(
        liste: Long,
        groupe: String?,
        ordre: Int,
    ): Chaine?

    @Query("$COLONNES $MONTREES AND c.id = :id")
    suspend fun visible(id: Long): Chaine?

    @Query(
        "$VISIBLES AND l.active = 1 AND (c.cle = :cle OR (:empreinte != '' AND c.empreinte = :empreinte)) " +
            "ORDER BY (c.cle = :cle) + (c.empreinte = :empreinte) DESC, (c.cle = :cle) DESC, c.ordre LIMIT 1",
    )
    suspend fun retrouver(
        liste: Long,
        cle: String,
        empreinte: String,
    ): Chaine?

    @Query("$COLONNES $MONTREES AND l.active = 1 AND c.numero = :numero ORDER BY c.liste, c.ordre LIMIT 50")
    suspend fun parNumero(numero: Int): List<Chaine>

    @Query("SELECT c.id $MONTREES AND l.active = 1 ORDER BY RANDOM() LIMIT :nombre")
    suspend fun auHasard(nombre: Int): List<Long>

    @Query("SELECT logo, tvg, relecture_source FROM chaine WHERE id = :chaine")
    suspend fun details(chaine: Long): LigneDetails?

    @Query("SELECT liste, cle, adresse FROM chaine WHERE id = :chaine")
    suspend fun adresse(chaine: Long): LigneAdresse?

    @Query("$VISIBLES AND EXISTS (SELECT 1 FROM marque m WHERE m.genre = :genre AND $MEME_CHAINE) ORDER BY c.ordre")
    suspend fun marquees(
        liste: Long,
        genre: Genre,
    ): List<Chaine>

    @Query(
        "INSERT OR REPLACE INTO marque (liste, genre, cle, empreinte) " +
            "SELECT liste, :genre, cle, empreinte FROM chaine WHERE id = :chaine",
    )
    suspend fun marquer(
        chaine: Long,
        genre: Genre,
    )

    @Query(
        "DELETE FROM marque WHERE rowid IN (SELECT m.rowid FROM marque m " +
            "JOIN chaine c ON $MEME_CHAINE WHERE c.id = :chaine AND m.genre = :genre)",
    )
    suspend fun demarquer(
        chaine: Long,
        genre: Genre,
    )

    @Query("SELECT m.genre FROM marque m JOIN chaine c ON $MEME_CHAINE WHERE c.id = :chaine")
    suspend fun genres(chaine: Long): List<Genre>

    /** [genre] nul : format de départ. */
    @Transaction
    suspend fun reglerFormat(
        chaine: Long,
        genre: Genre?,
    ) {
        demarquer(chaine, Genre.REMPLI)
        demarquer(chaine, Genre.ZOOM)
        if (genre != null) marquer(chaine, genre)
    }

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
        LigneMarque::class,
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
