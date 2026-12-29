package app.zapea.tv.donnees

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.zapea.coeur.listes.Trace

/**
 * Où en est un film ou un épisode, rattaché à sa clé stable (D-6) et jamais à un numéro de ligne. Porte tout ce qu'il
 * faut pour le montrer et le protéger une fois sa catégorie purgée. Aucune adresse de lecture.
 */
@Entity(
    tableName = "position",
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
class LignePosition(
    val liste: Long,
    val cle: String,
    val empreinte: String,
    /** Clé de ce qui porte le verrou, le nom et l'affiche : le film, ou la série d'un épisode. */
    val titre: String,
    val nom: String,
    val conteneur: String,
    val adulte: Boolean,
    /** Verrous de toutes les catégories où il a été vu. Vide : on ne sait rien, et le doute ferme. */
    val verrous: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val affiche: ByteArray?,
    val saison: Int?,
    val episode: Int?,
    val position: Long,
    val duree: Long,
    val vu: Boolean,
    val quand: Long,
)

/**
 * Film ou série favori, rattaché à sa clé stable comme une position. Copie de ce qu'il faut pour le montrer et le
 * protéger une fois sa catégorie purgée. Aucune adresse de lecture.
 */
@Entity(
    tableName = "favori_titre",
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
class LigneFavoriTitre(
    val liste: Long,
    val cle: String,
    val empreinte: String,
    val nom: String,
    val conteneur: String,
    val adulte: Boolean,
    /** Verrous de toutes les catégories où il a été vu. Vide : on ne sait rien, et le doute ferme. */
    val verrous: String,
    val annee: String?,
    val note: String?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val affiche: ByteArray?,
    val quand: Long,
)

/** Film ou épisode commencé. [nom] est celui du film ou de la série, vide si le titre est verrouillé. */
data class Commence(
    val liste: Long,
    val cle: String,
    val empreinte: String,
    val titre: String,
    val nom: String,
    val conteneur: String,
    val saison: Int?,
    val episode: Int?,
    val position: Long,
    val duree: Long,
    val verrouille: Boolean,
) {
    /** Vrai pour un épisode : son nom, son verrou et son affiche sont ceux de sa série. */
    val serie: Boolean get() = titre.startsWith(SERIE_COMPTE) || titre.startsWith(SERIE_M3U)
    val video: Video
        get() =
            if (titre.startsWith(SERIE_COMPTE)) {
                Video(liste, Trace(titre, ""), conteneur, cle, saison, episode)
            } else {
                Video(liste, Trace(cle, empreinte), conteneur, null, saison, episode)
            }

    override fun toString(): String = "Commence($liste)"
}

class LigneAvancement(
    val cle: String,
    val empreinte: String,
    val position: Long,
    val duree: Long,
    val vu: Boolean,
)

/** Ce que le catalogue sait d'un titre au moment où sa position ou son favori s'écrit. Ne sort jamais de la base. */
class LigneSue(
    val nom: String,
    val serie: String,
    val saison: Int?,
    val episode: Int?,
    val affiche: ByteArray?,
    val conteneur: String,
    val annee: String?,
    val note: String?,
)

class LigneProtection(
    val verrous: String,
    val adulte: Boolean,
)

/**
 * Protection de deux lignes du même titre : aucun verrou ne se perd. Si l'une n'en connaissait aucun, elle se fermait
 * dès qu'un code existe ; la marque adulte dit la même chose, et reste.
 */
internal fun LigneProtection.avec(autre: LigneProtection): LigneProtection {
    val reunis = (clesDe(verrous) + clesDe(autre.verrous)).distinct()
    val doute = verrous.isEmpty() != autre.verrous.isEmpty()
    return LigneProtection(if (reunis.isEmpty()) "" else verrousDe(reunis), adulte || autre.adulte || doute)
}

class LigneAffiche(
    val affiche: ByteArray?,
    val verrouille: Boolean,
)

/** Position à écrire. */
class AGarder(
    val video: Video,
    val position: Long,
    val duree: Long,
    val vu: Boolean,
    val quand: Long,
)

/** Verrou qu'une position ou un favori [p] a gardé : même calcul que [PORTE_UN_VERROU]. */
internal const val GARDE_UN_VERROU =
    "(((p.adulte = 1 OR p.verrous = '') AND $CODE_CHOISI) " +
        "OR EXISTS (SELECT 1 FROM marque m WHERE m.liste = p.liste AND m.genre = 'VERROU' " +
        "AND m.cle = substr(p.verrous, 2, length(p.verrous) - 2)) " +
        "OR (instr(substr(p.verrous, 2), char(31)) < length(p.verrous) - 1 AND EXISTS (SELECT 1 FROM marque m " +
        "WHERE m.liste = p.liste AND m.genre = 'VERROU' AND m.cle >= 'c' AND m.cle < 'h' " +
        "AND instr(p.verrous, char(31) || m.cle || char(31)) > 0)))"

/**
 * Verrou d'une position ou d'un favori : celui qu'il a gardé, ou celui d'un exemplaire encore au catalogue ou au
 * répertoire. Après la purge d'une catégorie, le premier suffit.
 */
internal const val POSITION_VERROUILLEE =
    "($GARDE_UN_VERROU " +
        "OR EXISTS (SELECT 1 FROM titre x CROSS JOIN categorie y " +
        "WHERE x.liste = p.liste AND x.cle IN (p.titre, p.cle) AND $PROTEGE) " +
        "OR EXISTS (SELECT 1 FROM titre x CROSS JOIN categorie y " +
        "WHERE x.liste = p.liste AND x.empreinte = NULLIF(p.empreinte, '') AND $PROTEGE) " +
        "OR EXISTS (SELECT 1 FROM repertoire x " +
        "WHERE x.liste = p.liste AND x.cle IN (p.titre, p.cle) AND $PORTE_UN_VERROU))"

private const val MONTRE = "y.id = x.categorie AND y.generation = x.generation"

/**
 * Position ou favori [p] d'un titre : même adresse d'abord, sinon même nom (D-6). Le nom seul ne suffit que si
 * l'ancienne adresse a quitté la liste : deux versions d'un film portent souvent le même.
 */
private const val LE_SIEN =
    "p.liste = :liste AND ((p.empreinte = :empreinte AND (p.cle = :cle OR :empreinte != '')) " +
        "OR (p.cle = :cle AND NOT EXISTS (SELECT 1 FROM titre x CROSS JOIN categorie y WHERE x.liste = p.liste " +
        "AND x.cle = p.cle AND +x.empreinte = p.empreinte AND $MONTRE))) " +
        "ORDER BY p.empreinte = :empreinte DESC, p.cle = :cle DESC, p.quand DESC LIMIT 1"

/** Catégories encore connues parmi les verrous gardés par [p]. */
private const val SES_CATEGORIES =
    "p JOIN categorie y ON y.liste = p.liste AND instr(p.verrous, char(31) || y.verrou || char(31)) > 0 " +
        "WHERE p.liste = :liste AND p.cle = :cle AND p.empreinte = :empreinte ORDER BY y.ordre LIMIT :nombre"

/** Favoris des listes actives, films ou séries seulement, ou les deux. */
private const val FAVORIS_MONTRES =
    "FROM favori_titre f JOIN liste l ON l.id = f.liste WHERE l.generation > 0 AND l.active = 1 " +
        "AND (:serie IS NULL OR (substr(f.cle, 1, 2) = '$SERIE_COMPTE' OR substr(f.cle, 1, 3) = '$SERIE_M3U') = :serie)"

@Dao
interface RequetesPositions {
    @Query("SELECT p.* FROM position p WHERE $LE_SIEN")
    suspend fun position(
        liste: Long,
        cle: String,
        empreinte: String,
    ): LignePosition?

    @Query("SELECT cle, empreinte, position, duree, vu FROM position WHERE liste = :liste AND titre = :titre")
    suspend fun avancements(
        liste: Long,
        titre: String,
    ): List<LigneAvancement>

    /**
     * Les plus récents d'abord. Choisis avant de calculer leur verrou, sinon SQLite le calcule pour toutes les lignes ;
     * et la limite intérieure évite de le recalculer à chaque usage.
     */
    @Query(
        "SELECT v.liste, v.cle, v.empreinte, v.titre, v.conteneur, v.saison, v.episode, v.position, v.duree, " +
            "v.verrouille, CASE WHEN v.verrouille THEN '' ELSE v.nom END AS nom " +
            "FROM (SELECT p.*, p.rowid AS rang, $POSITION_VERROUILLEE AS verrouille FROM position p WHERE p.rowid IN " +
            "(SELECT q.rowid FROM position q JOIN liste l ON l.id = q.liste WHERE l.generation > 0 AND l.active = 1 " +
            "ORDER BY q.quand DESC, q.rowid DESC LIMIT :nombre) ORDER BY p.quand DESC LIMIT -1) v " +
            "ORDER BY v.quand DESC, v.rang DESC",
    )
    suspend fun commences(nombre: Int): List<Commence>

    @Query(
        "SELECT p.affiche, $POSITION_VERROUILLEE AS verrouille FROM position p " +
            "WHERE p.liste = :liste AND p.cle = :cle AND p.empreinte = :empreinte",
    )
    suspend fun affiche(
        liste: Long,
        cle: String,
        empreinte: String,
    ): LigneAffiche?

    @Query(
        "SELECT t.nom, t.serie, t.saison, t.episode, t.affiche, t.conteneur, t.annee, t.note FROM titre t " +
            "WHERE t.id = (SELECT t.id $CE_TITRE ORDER BY t.affiche IS NULL LIMIT 1)",
    )
    suspend fun sue(
        liste: Long,
        cle: String,
        empreinte: String,
    ): LigneSue?

    /**
     * Verrous et marques de tous les exemplaires montrés, et de ceux dont seul le répertoire se souvient : même clé,
     * même adresse, ou même série.
     */
    @Query(
        "SELECT x.verrous, x.adulte FROM titre x CROSS JOIN categorie y " +
            "WHERE x.liste = :liste AND x.cle IN (:cles) AND $MONTRE " +
            "UNION SELECT x.verrous, x.adulte FROM titre x CROSS JOIN categorie y " +
            "WHERE x.liste = :liste AND x.empreinte = NULLIF(:empreinte, '') AND $MONTRE " +
            "UNION SELECT x.verrous, x.adulte FROM repertoire x WHERE x.liste = :liste AND x.cle IN (:cles)",
    )
    suspend fun protections(
        liste: Long,
        cles: List<String>,
        empreinte: String,
    ): List<LigneProtection>

    /** Catégories où cette vidéo se trouvait, d'après les verrous gardés avec elle. */
    @Query("SELECT y.id FROM position $SES_CATEGORIES")
    suspend fun categories(
        liste: Long,
        cle: String,
        empreinte: String,
        nombre: Int,
    ): List<Long>

    @Query("DELETE FROM position WHERE liste = :liste AND cle = :cle AND empreinte = :empreinte")
    suspend fun effacer(
        liste: Long,
        cle: String,
        empreinte: String,
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun ecrire(position: LignePosition)

    /**
     * Ce qui est vu le reste, et un verrou connu aussi : seul un exemplaire de plus peut en ajouter. Rien n'est écrit
     * pour un titre que ni le catalogue ni cette table ne connaît : son compte vient peut-être de changer.
     */
    @Transaction
    suspend fun garder(neuve: AGarder) {
        val video = neuve.video
        val liste = video.liste
        val cle = video.episode ?: video.titre.cle
        val empreinte = if (video.episode == null) video.titre.empreinte else ""
        val siens = sue(liste, video.titre.cle, video.titre.empreinte)
        val serieM3u = siens?.serie?.ifEmpty { null }
        val porteur = if (serieM3u == null) siens else sue(liste, serieM3u, "")
        val avant = position(liste, cle, empreinte)
        if (siens == null && avant == null) return
        val protections = protections(liste, listOfNotNull(video.titre.cle, serieM3u), empreinte)
        val verrous = clesDe(avant?.verrous.orEmpty()) + protections.flatMap { clesDe(it.verrous) }
        // Renommé, ou servi à une nouvelle adresse : la même vidéo n'a qu'une position.
        if (avant != null && (avant.cle != cle || avant.empreinte != empreinte)) {
            effacer(liste, avant.cle, avant.empreinte)
        }
        ecrire(
            LignePosition(
                liste = liste,
                cle = cle,
                empreinte = empreinte,
                titre = serieM3u ?: avant?.titre?.takeIf { siens == null } ?: video.titre.cle,
                nom = porteur?.nom ?: avant?.nom.orEmpty(),
                conteneur = video.conteneur,
                adulte = avant?.adulte == true || protections.any { it.adulte },
                verrous = if (verrous.isEmpty()) "" else verrousDe(verrous.distinct()),
                affiche = porteur?.affiche ?: avant?.affiche,
                saison = video.saison ?: siens?.saison ?: avant?.saison,
                episode = video.numero ?: siens?.episode ?: avant?.episode,
                position = neuve.position,
                duree = neuve.duree,
                vu = neuve.vu || avant?.vu == true,
                quand = neuve.quand,
            ),
        )
    }

    @Query("SELECT p.* FROM favori_titre p WHERE $LE_SIEN")
    suspend fun favori(
        liste: Long,
        cle: String,
        empreinte: String,
    ): LigneFavoriTitre?

    /** Rien de lisible n'en sort : la page dit quoi montrer. */
    @Query("SELECT COUNT(*) $FAVORIS_MONTRES")
    suspend fun nombreFavoris(serie: Boolean?): Int

    /**
     * Le dernier ajouté d'abord. La page est choisie avant de calculer les verrous. Sans le tri intérieur, SQLite
     * fondrait les requêtes et recalculerait chaque verrou quatre fois.
     */
    @Query(
        "SELECT v.rang AS id, 0 AS ordre, v.liste, v.cle, v.empreinte, v.conteneur, v.verrouille, " +
            "CASE WHEN v.verrouille THEN '' ELSE v.nom END AS nom, " +
            "CASE WHEN v.verrouille THEN NULL ELSE v.annee END AS annee, " +
            "CASE WHEN v.verrouille THEN NULL ELSE v.note END AS note " +
            "FROM (SELECT p.*, $POSITION_VERROUILLEE AS verrouille FROM " +
            "(SELECT f.*, f.cle AS titre, f.rowid AS rang $FAVORIS_MONTRES " +
            "ORDER BY f.quand DESC, f.rowid DESC LIMIT :nombre OFFSET :depuis) p ORDER BY p.quand DESC LIMIT -1) v " +
            "ORDER BY v.quand DESC, v.rang DESC",
    )
    suspend fun pageFavoris(
        serie: Boolean?,
        depuis: Int,
        nombre: Int,
    ): List<Titre>

    /** Place de ce favori dans [pageFavoris] : ceux qui passent avant lui. Nulle s'il n'est plus favori. */
    @Query(
        "SELECT (SELECT COUNT(*) $FAVORIS_MONTRES AND (f.quand > q.quand OR (f.quand = q.quand " +
            "AND f.rowid > q.rowid))) FROM favori_titre q " +
            "WHERE q.liste = :liste AND q.cle = :cle AND q.empreinte = :empreinte",
    )
    suspend fun rangFavori(
        serie: Boolean?,
        liste: Long,
        cle: String,
        empreinte: String,
    ): Int?

    @Query(
        "SELECT p.affiche, $POSITION_VERROUILLEE AS verrouille FROM $FAVORIS p " +
            "WHERE p.liste = :liste AND p.cle = :cle AND p.empreinte = :empreinte",
    )
    suspend fun afficheFavori(
        liste: Long,
        cle: String,
        empreinte: String,
    ): LigneAffiche?

    /** Catégories où ce favori se trouvait, d'après les verrous gardés avec lui. */
    @Query("SELECT y.id FROM favori_titre $SES_CATEGORIES")
    suspend fun categoriesFavori(
        liste: Long,
        cle: String,
        empreinte: String,
        nombre: Int,
    ): List<Long>

    @Query("DELETE FROM favori_titre WHERE liste = :liste AND cle = :cle AND empreinte = :empreinte")
    suspend fun effacerFavori(
        liste: Long,
        cle: String,
        empreinte: String,
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun ecrireFavori(favori: LigneFavoriTitre)

    /** Copié du catalogue, comme une position. Faux, sans rien écrire, si le catalogue ne connaît plus ce titre. */
    @Transaction
    suspend fun poserFavori(
        liste: Long,
        cle: String,
        empreinte: String,
        quand: Long,
    ): Boolean {
        val su = sue(liste, cle, empreinte) ?: return false
        val avant = favori(liste, cle, empreinte)
        val protections = protections(liste, listOf(cle), empreinte)
        val verrous = clesDe(avant?.verrous.orEmpty()) + protections.flatMap { clesDe(it.verrous) }
        // Renommé, ou servi à une nouvelle adresse : le même titre n'est favori qu'une fois.
        if (avant != null) effacerFavori(liste, avant.cle, avant.empreinte)
        ecrireFavori(
            LigneFavoriTitre(
                liste = liste,
                cle = cle,
                empreinte = empreinte,
                nom = su.nom,
                conteneur = su.conteneur,
                adulte = avant?.adulte == true || protections.any { it.adulte },
                verrous = if (verrous.isEmpty()) "" else verrousDe(verrous.distinct()),
                annee = su.annee,
                note = su.note,
                affiche = su.affiche ?: avant?.affiche,
                quand = avant?.quand ?: quand,
            ),
        )
        return true
    }

    /** Ce titre, ou celui qu'il était avant de changer de nom ou d'adresse. */
    @Transaction
    suspend fun retirerFavori(
        liste: Long,
        cle: String,
        empreinte: String,
    ) {
        favori(liste, cle, empreinte)?.let { effacerFavori(liste, it.cle, it.empreinte) }
    }
}
