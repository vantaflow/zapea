package app.zapea.tv.donnees

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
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
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Marque
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.listes.famille
import app.zapea.coeur.listes.rapprocher
import app.zapea.coeur.secrets.TypeListe

/** Clé de données, elle-même protégée par le coffre d'Android ; en ligne 2, celle des empreintes restaurées. */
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
    /** Import visible ; 0 : jamais importée ; -1 : supprimée ou remplacée, à effacer. */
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
    /** Vrai si le dernier import venait d'un appareil de la maison ; nul si on ne le sait pas. */
    val maison: Boolean? = null,
    /** Vidéos que l'abonnement permet à la fois ; nul si on ne le sait pas. */
    val connexions: Int? = null,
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
    indices = [
        Index("liste", "generation", "masquee", "ordre", "groupe", "favorite", "nom_simple"),
        Index("canal"),
    ],
)
class LigneChaine(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val liste: Long,
    val generation: Int,
    val ordre: Int,
    val nom: String,
    /** Sans accents ni majuscules, pour la recherche. */
    @ColumnInfo(name = "nom_simple") val nomSimple: String,
    val groupe: String,
    val cle: String,
    val empreinte: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val adresse: ByteArray?,
    val numero: Int?,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val logo: ByteArray?,
    val tvg: String,
    /** Ce qui relie la chaîne à un guide. */
    val canal: String,
    val relecture: String?,
    @ColumnInfo(name = "relecture_jours") val relectureJours: Int,
    @ColumnInfo(name = "relecture_source", typeAffinity = ColumnInfo.BLOB) val relectureSource: ByteArray?,
    /** Recopiés des marques par [Requetes.etiqueter], et par personne d'autre. */
    val favorite: Boolean = false,
    val masquee: Boolean = false,
    val verrouillee: Boolean = false,
)

/**
 * Favori, masqué, verrouillé ou format d'image. Suit la chaîne d'un import à l'autre, et l'attend si elle disparaît.
 * Pour un groupe entier, [cle] vient de `cleGroupe` et [empreinte] est vide.
 */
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

/** Chaîne à montrer, sans aucune adresse. [nom] est vide si elle est verrouillée. */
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
    val favorite: Boolean,
    val verrouillee: Boolean,
) {
    val trace: Trace get() = Trace(cle, empreinte)
}

data class Groupe(
    val nom: String,
    val chaines: Int,
    val verrouille: Boolean,
)

/** Groupe ([chaine] nulle) ou chaîne masquée par l'utilisateur. */
data class Masquee(
    val liste: Long,
    @ColumnInfo(name = "nom_liste") val nomListe: String,
    val chaine: Long?,
    val nom: String,
    val verrouillee: Boolean,
    val rang: Int,
)

class NomVerrouille(
    val cle: String,
    val empreinte: String,
    val nom: String,
)

/** De quoi retrouver l'adresse d'une chaîne : la sienne, ou le compte de sa liste. */
class LigneAdresse(
    val liste: Long,
    val cle: String,
    val adresse: ByteArray?,
    val verrouillee: Boolean,
    val relecture: String?,
    @ColumnInfo(name = "relecture_source") val relectureSource: ByteArray?,
)

class LigneTrace(
    val liste: Long,
    val cle: String,
    val empreinte: String,
)

/** Ce qui sert à la lecture et au guide, encore chiffré. */
class LigneDetails(
    val logo: ByteArray?,
    val tvg: String,
    val verrouillee: Boolean,
)

/** Une version plus récente, revenue en arrière, a pu laisser d'autres genres : ils sont gardés, jamais lus. */
internal const val CONNUS = "('FAVORI', 'MASQUE', 'VERROU', 'REMPLI', 'ZOOM')"

private const val NOMBRE_VERROUS =
    "SELECT COUNT(*) FROM marque m JOIN liste l ON l.id = m.liste WHERE m.genre = 'VERROU' AND l.generation > 0"

/**
 * Seul endroit qui dit si toucher aux listes demande le code parental : un code ou un verrou existe. Le code suffit :
 * il protège à lui seul les films marqués adultes, qu'une copie de la liste ferait revenir sans cette marque.
 */
internal const val ACCORD_REQUIS =
    "SELECT EXISTS (SELECT 1 FROM reglage WHERE cle = '$CODE_PARENTAL') OR ($NOMBRE_VERROUS) > 0"

private const val MEME_CHAINE = "m.liste = c.liste AND m.cle = c.cle AND m.empreinte = c.empreinte"
internal const val COLONNES =
    "SELECT c.id, c.liste, CASE WHEN c.verrouillee THEN '' ELSE c.nom END AS nom, c.groupe, c.numero, c.relecture, " +
        "c.relecture_jours, c.ordre, c.cle, c.empreinte, c.favorite, c.verrouillee "

internal const val PRESENTES =
    "FROM chaine c JOIN liste l ON l.id = c.liste AND l.generation = c.generation WHERE l.generation > 0"

/** Seul endroit qui dit quelles chaînes se montrent. */
private const val MONTREES = "$PRESENTES AND c.masquee = 0"
private const val FAVORITES = "$MONTREES AND l.active = 1 AND c.favorite = 1"

private const val SA_MARQUE =
    "EXISTS (SELECT 1 FROM marque m WHERE m.liste = chaine.liste AND m.cle = chaine.cle " +
        "AND m.empreinte = chaine.empreinte AND m.genre = "
private const val MARQUE_DU_GROUPE =
    "EXISTS (SELECT 1 FROM marque m WHERE m.liste = chaine.liste AND m.cle = 'g:' || chaine.groupe " +
        "AND m.empreinte = '' AND m.genre = "
private const val EST_FAVORITE = "$SA_MARQUE 'FAVORI')"
private const val EST_MASQUEE = "($SA_MARQUE 'MASQUE') OR $MARQUE_DU_GROUPE 'MASQUE'))"
private const val EST_VERROUILLEE = "($SA_MARQUE 'VERROU') OR $MARQUE_DU_GROUPE 'VERROU'))"

/** Au-delà, les verrous sont étendus en mémoire. */
private const val TOURS_MAX = 5
private const val D_UN_IMPORT = "FROM chaine WHERE liste = :liste AND generation = :generation"
private const val VISIBLES = "$COLONNES $MONTREES AND c.liste = :liste"
private const val DU_GROUPE = "AND (:groupe IS NULL OR c.groupe = :groupe)"

@Dao
interface Requetes {
    @Query("SELECT cle FROM coffre WHERE id = 1")
    suspend fun cle(): ByteArray?

    /** Clé des empreintes venue d'une sauvegarde, chiffrée par la clé de données. */
    @Query("SELECT cle FROM coffre WHERE id = 2")
    suspend fun cleEmpreintes(): ByteArray?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun garderCle(ligne: LigneCoffre)

    @Insert
    suspend fun ajouterListe(liste: LigneListe): Long

    @Query("SELECT * FROM liste ORDER BY id")
    suspend fun listes(): List<LigneListe>

    @Query("SELECT * FROM liste WHERE id = :id")
    suspend fun liste(id: Long): LigneListe?

    @Query("SELECT id FROM liste WHERE generation > 0 AND active = 1 ORDER BY id")
    suspend fun listesMontrees(): List<Long>

    @Query("SELECT COUNT(*) FROM liste WHERE generation > 0")
    suspend fun nombreListes(): Int

    @Query("UPDATE liste SET type = :type, acces = :acces, maison = NULL, connexions = NULL WHERE id = :id")
    suspend fun changerAcces(
        id: Long,
        type: TypeListe,
        acces: ByteArray,
    ): Int

    @Query("UPDATE liste SET connexions = :connexions WHERE id IN (:listes)")
    suspend fun noterConnexions(
        listes: List<Long>,
        connexions: Int?,
    )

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

    /** Rend tout invisible d'un coup, avant une suppression par lots. Un import en retard ne la fait pas revenir. */
    @Query("UPDATE liste SET generation = -1 WHERE id = :id")
    suspend fun retirer(id: Long)

    @Query("DELETE FROM liste WHERE id = :id")
    suspend fun effacer(id: Long)

    @Query(
        "UPDATE liste SET generation = :generation, guide = :guide, fuseau = :fuseau, importee = :quand, " +
            "tentative = :quand, echec = NULL, chaines = :chaines, ignorees = :ignorees, " +
            "maison = :maison WHERE id = :liste",
    )
    suspend fun montrer(
        liste: Long,
        generation: Int,
        guide: ByteArray?,
        fuseau: String?,
        quand: Long,
        chaines: Int,
        ignorees: Int,
        maison: Boolean?,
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

    @Query("SELECT * FROM marque WHERE liste = :liste AND genre IN $CONNUS")
    suspend fun marques(liste: Long): List<LigneMarque>

    @Query("DELETE FROM marque WHERE liste = :liste AND genre IN $CONNUS")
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
        maison: Boolean?,
    ): Boolean {
        val ancienne = liste(liste)?.generation?.takeIf { it >= 0 } ?: return false
        val marques = marques(liste).map { Marque(it.genre, Trace(it.cle, it.empreinte)) }
        if (marques.isNotEmpty()) {
            val suivies = rapprocher(marques, ressemblantes(liste, ancienne), ressemblantes(liste, generation))
            oublierMarques(liste)
            garderMarques(suivies.map { LigneMarque(liste, it.genre, it.trace.cle, it.trace.empreinte) })
            appliquer(liste, generation, ancienne)
            figerVerrous(liste, generation)
        }
        return montrer(liste, generation, guide, fuseau, quand, chaines, ignorees, maison) == 1
    }

    /** Recopie les marques sur les chaînes d'un import. */
    @Query(
        "UPDATE chaine SET favorite = $EST_FAVORITE, masquee = $EST_MASQUEE, verrouillee = $EST_VERROUILLEE " +
            "WHERE liste = :liste AND generation = :generation AND (favorite != $EST_FAVORITE " +
            "OR masquee != $EST_MASQUEE OR verrouillee != $EST_VERROUILLEE)",
    )
    suspend fun etiqueter(
        liste: Long,
        generation: Int,
    )

    /** Verrouille, dans [vers], ce qui a le nom ou l'adresse d'une chaîne verrouillée dans [depuis]. */
    @Query(
        "INSERT OR IGNORE INTO marque (liste, genre, cle, empreinte) " +
            "SELECT DISTINCT n.liste, 'VERROU', n.cle, n.empreinte FROM chaine n " +
            "WHERE n.liste = :liste AND n.generation = :vers AND n.verrouillee = 0 AND (n.cle IN " +
            "(SELECT cle FROM chaine WHERE liste = :liste AND generation = :depuis AND verrouillee = 1) " +
            "OR (n.empreinte != '' AND n.empreinte IN " +
            "(SELECT empreinte FROM chaine WHERE liste = :liste AND generation = :depuis AND verrouillee = 1)))",
    )
    suspend fun etendreVerrous(
        liste: Long,
        depuis: Int,
        vers: Int,
    )

    @Query("SELECT COUNT(*) $D_UN_IMPORT AND verrouillee = 1")
    suspend fun verrouillees(
        liste: Long,
        generation: Int,
    ): Int

    @Query(NOMBRE_VERROUS)
    suspend fun nombreVerrous(): Int

    @Query(ACCORD_REQUIS)
    suspend fun accordRequis(): Boolean

    @Query("SELECT COUNT(*) FROM marque WHERE genre = 'VERROU' AND liste = :liste")
    suspend fun verrousDe(liste: Long): Int

    /**
     * Met les chaînes d'accord avec les marques. Une mise à jour ou un doublon ne libère jamais une chaîne :
     * les verrous s'étendent de proche en proche.
     */
    @Transaction
    suspend fun appliquer(
        liste: Long,
        generation: Int,
        ancienne: Int = generation,
    ) {
        etiqueter(liste, generation)
        if (verrousDe(liste) == 0) return
        etendreVerrous(liste, ancienne, generation)
        etiqueter(liste, generation)
        repeat(TOURS_MAX) {
            val avant = verrouillees(liste, generation)
            etendreVerrous(liste, generation, generation)
            etiqueter(liste, generation)
            if (verrouillees(liste, generation) == avant) return
        }
        // Liste fabriquée où chaque doublon en cache un autre : tout est suivi d'un coup, en mémoire.
        val verrouillees = tracesVerrouillees(liste, generation).toSet()
        val ajoutees = famille(verrouillees, toutesLesTraces(liste, generation)) - verrouillees
        garderMarques(ajoutees.map { LigneMarque(liste, Genre.VERROU, it.cle, it.empreinte) })
        etiqueter(liste, generation)
    }

    @Query("SELECT cle, empreinte $D_UN_IMPORT AND verrouillee = 1")
    suspend fun tracesVerrouillees(
        liste: Long,
        generation: Int,
    ): List<Trace>

    @Query("SELECT cle, empreinte $D_UN_IMPORT")
    suspend fun toutesLesTraces(
        liste: Long,
        generation: Int,
    ): List<Trace>

    /** Masquée comprise, mais seulement dans l'import visible. */
    @Query("SELECT c.liste, c.cle, c.empreinte $PRESENTES AND c.id = :chaine")
    suspend fun presente(chaine: Long): LigneTrace?

    /** Faux si la liste a changé entre-temps : rien n'est alors écrit. */
    @Transaction
    suspend fun changerMarque(
        chaine: Long,
        genre: Genre,
        oui: Boolean,
    ): Boolean {
        val ligne = presente(chaine) ?: return false
        val marque = listOf(LigneMarque(ligne.liste, genre, ligne.cle, ligne.empreinte))
        changerMarques(ligne.liste, if (oui) marque else emptyList(), if (oui) emptyList() else marque)
        return true
    }

    @Transaction
    suspend fun changerMarques(
        liste: Long,
        ajoutees: List<LigneMarque>,
        retirees: List<LigneMarque>,
    ) {
        val generation = liste(liste)?.generation ?: return
        retirees.forEach { oublierMarque(it) }
        garderMarques(ajoutees)
        appliquer(liste, generation)
        figerVerrous(liste, generation)
    }

    /** Après [appliquer] : ce qui vient d'être verrouillé l'est aussi, et pour de bon, dans les enregistrements. */
    @Query(FIGER_VERROUS)
    suspend fun figerVerrous(
        liste: Long,
        generation: Int,
    )

    @Delete
    suspend fun oublierMarque(marque: LigneMarque)

    @Query("SELECT DISTINCT cle, empreinte $D_UN_IMPORT AND groupe = :groupe")
    suspend fun traces(
        liste: Long,
        generation: Int,
        groupe: String,
    ): List<Trace>

    /** Chaînes verrouillées par leur propre marque, avec leur vrai nom. */
    @Query("SELECT cle, empreinte, nom $D_UN_IMPORT AND verrouillee = 1 AND $SA_MARQUE 'VERROU')")
    suspend fun nomsVerrouilles(
        liste: Long,
        generation: Int,
    ): List<NomVerrouille>

    /**
     * Verrous qui ne protègent plus rien. Celui d'une catégorie attend que les catégories soient connues ; celui
     * d'un groupe renommé protège encore les films qui en viennent.
     */
    @Query(
        "SELECT * FROM marque WHERE liste = :liste AND genre = 'VERROU' AND cle NOT IN (SELECT cle $D_UN_IMPORT) " +
            "AND (empreinte = '' OR empreinte NOT IN (SELECT empreinte $D_UN_IMPORT)) " +
            "AND cle NOT IN (SELECT 'g:' || groupe $D_UN_IMPORT) " +
            "AND cle NOT IN (SELECT verrou FROM categorie WHERE liste = :liste) " +
            "AND (substr(cle, 1, 3) NOT IN ('cf:', 'cs:') OR EXISTS (SELECT 1 FROM categorie k " +
            "WHERE k.liste = :liste AND substr(k.verrou, 1, 3) = substr(marque.cle, 1, 3))) " +
            "AND (substr(cle, 1, 2) != 'g:' OR NOT EXISTS (SELECT 1 FROM titre t " +
            "WHERE t.liste = :liste AND instr(t.verrous, char(31) || marque.cle || char(31)) > 0))",
    )
    suspend fun verrousSansChaine(
        liste: Long,
        generation: Int,
    ): List<LigneMarque>

    /** Groupes d'abord, puis chaînes masquées une par une, liste après liste. */
    @Query(
        "SELECT m.liste AS liste, l.nom AS nom_liste, NULL AS chaine, substr(m.cle, 3) AS nom, 0 AS verrouillee, " +
            "0 AS rang FROM marque m JOIN liste l ON l.id = m.liste " +
            "WHERE l.generation > 0 AND m.genre = 'MASQUE' AND m.cle LIKE 'g:%' " +
            "UNION ALL SELECT c.liste, l.nom, c.id, CASE WHEN c.verrouillee THEN '' ELSE c.nom END, c.verrouillee, " +
            "c.ordre + 1 $PRESENTES AND c.masquee = 1 AND EXISTS " +
            "(SELECT 1 FROM marque m WHERE m.genre = 'MASQUE' AND $MEME_CHAINE) " +
            "ORDER BY liste, rang, nom LIMIT :nombre OFFSET :depuis",
    )
    suspend fun masquees(
        depuis: Int,
        nombre: Int,
    ): List<Masquee>

    @Query("$COLONNES $FAVORITES ORDER BY c.liste, c.ordre LIMIT :nombre OFFSET :depuis")
    suspend fun pageFavoris(
        depuis: Int,
        nombre: Int,
    ): List<Chaine>

    @Query("SELECT COUNT(*) $FAVORITES")
    suspend fun nombreFavoris(): Int

    @Query("SELECT COUNT(*) $FAVORITES AND (c.liste < :liste OR (c.liste = :liste AND c.ordre < :ordre))")
    suspend fun rangFavori(
        liste: Long,
        ordre: Int,
    ): Int

    @Query(
        "$COLONNES $FAVORITES AND (c.liste > :liste OR (c.liste = :liste AND c.ordre > :ordre)) " +
            "ORDER BY c.liste, c.ordre LIMIT 1",
    )
    suspend fun favoriApres(
        liste: Long,
        ordre: Int,
    ): Chaine?

    @Query(
        "$COLONNES $FAVORITES AND (c.liste < :liste OR (c.liste = :liste AND c.ordre < :ordre)) " +
            "ORDER BY c.liste DESC, c.ordre DESC LIMIT 1",
    )
    suspend fun favoriAvant(
        liste: Long,
        ordre: Int,
    ): Chaine?

    @Query("SELECT nom FROM chaine WHERE id = :chaine")
    suspend fun vraiNom(chaine: Long): String?

    @Query(
        "SELECT EXISTS (SELECT 1 FROM marque m JOIN chaine c ON $MEME_CHAINE " +
            "WHERE c.id = :chaine AND m.genre = :genre)",
    )
    suspend fun porte(
        chaine: Long,
        genre: Genre,
    ): Boolean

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
        "SELECT c.groupe AS nom, COUNT(*) AS chaines, EXISTS (SELECT 1 FROM marque m WHERE m.liste = c.liste " +
            "AND m.cle = 'g:' || c.groupe AND m.genre = 'VERROU') AS verrouille $MONTREES AND c.liste = :liste " +
            "GROUP BY c.groupe ORDER BY MIN(c.ordre)",
    )
    suspend fun groupes(liste: Long): List<Groupe>

    @Query("SELECT COUNT(*) $MONTREES AND c.liste = :liste $DU_GROUPE")
    suspend fun nombreChaines(
        liste: Long,
        groupe: String?,
    ): Int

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

    /**
     * Tout ce qui ressemble à ces chaînes, en un seul parcours de la liste. Le nom d'une chaîne verrouillée est déjà
     * vide. Le choix se fait ensuite comme dans [retrouver], qui parcourt la liste à chaque appel.
     */
    @Query(
        "$VISIBLES AND l.active = 1 AND (c.cle IN (:cles) OR (c.empreinte != '' AND c.empreinte IN (:empreintes))) " +
            "ORDER BY c.ordre LIMIT 1000",
    )
    suspend fun parTraces(
        liste: Long,
        cles: List<String>,
        empreintes: List<String>,
    ): List<Chaine>

    /**
     * Chaînes libres dont le nom contient chaque mot ; un mot vide ne compte pas. Verrouillée, elle n'y est pas même
     * sans son nom : au fil des lettres, sa ligne le livrerait. Son verrou se lit en dernier, hors de l'index, pour les
     * seules chaînes qui répondent.
     */
    @Query(
        "$COLONNES $MONTREES AND l.active = 1 AND c.id IN (SELECT x.id FROM liste m CROSS JOIN chaine x " +
            "WHERE m.active = 1 AND x.liste = m.id AND x.generation = m.generation AND x.masquee = 0 " +
            "AND instr(x.nom_simple, :un) > 0 AND instr(x.nom_simple, :deux) > 0 " +
            "AND instr(x.nom_simple, :trois) > 0 AND instr(x.nom_simple, :quatre) > 0 AND x.verrouillee = 0 " +
            "ORDER BY instr(' ' || x.nom_simple, ' ' || :un) = 0, x.liste, x.ordre LIMIT :nombre) " +
            "ORDER BY instr(' ' || c.nom_simple, ' ' || :un) = 0, c.liste, c.ordre",
    )
    suspend fun chercher(
        un: String,
        deux: String,
        trois: String,
        quatre: String,
        nombre: Int,
    ): List<Chaine>

    @Query("$COLONNES $MONTREES AND l.active = 1 AND c.numero = :numero ORDER BY c.liste, c.ordre LIMIT 50")
    suspend fun parNumero(numero: Int): List<Chaine>

    @Query("SELECT c.id $MONTREES AND l.active = 1 AND c.verrouillee = 0 ORDER BY RANDOM() LIMIT :nombre")
    suspend fun auHasard(nombre: Int): List<Long>

    @Query("SELECT logo, tvg, verrouillee FROM chaine WHERE id = :chaine")
    suspend fun details(chaine: Long): LigneDetails?

    @Query("SELECT liste, cle, adresse, verrouillee, relecture, relecture_source FROM chaine WHERE id = :chaine")
    suspend fun adresse(chaine: Long): LigneAdresse?

    /** Chaînes masquées comprises. */
    @Query(
        "$COLONNES $PRESENTES AND c.liste = :liste AND EXISTS " +
            "(SELECT 1 FROM marque m WHERE m.genre = :genre AND $MEME_CHAINE) ORDER BY c.ordre",
    )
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

    @Query("SELECT m.genre FROM marque m JOIN chaine c ON $MEME_CHAINE WHERE c.id = :chaine AND m.genre IN $CONNUS")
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

/**
 * Valeurs inconnues de cette version : l'application s'ouvre quand même. Sans cela, revenir à une version plus
 * ancienne la fermerait à chaque lancement.
 */
class Tolerance {
    @TypeConverter
    fun cause(nom: String?): CauseEchec? =
        if (nom == null) null else CauseEchec.entries.firstOrNull { it.name == nom } ?: CauseEchec.SERVEUR

    @TypeConverter
    fun nom(cause: CauseEchec?): String? = cause?.name

    /** Ses identifiants ne se liront pas sous ce type : la liste paraîtra « à ressaisir », avec ses favoris. */
    @TypeConverter
    fun type(nom: String): TypeListe = TypeListe.entries.firstOrNull { it.name == nom } ?: TypeListe.M3U

    @TypeConverter
    fun nom(type: TypeListe): String = type.name

    /** Une raison inconnue reste une fin : l'enregistrement ne doit pas passer pour inachevé. */
    @TypeConverter
    fun fin(nom: String?): CauseFin? =
        if (nom == null) null else CauseFin.entries.firstOrNull { it.name == nom } ?: CauseFin.INTERROMPU

    @TypeConverter
    fun nom(cause: CauseFin?): String? = cause?.name
}

@Database(
    entities = [
        LigneCoffre::class,
        LigneListe::class,
        LigneChaine::class,
        LigneMarque::class,
        LigneReglage::class,
        LigneGuide::class,
        LigneCanal::class,
        LigneProgramme::class,
        IndexProgramme::class,
        LigneCatalogue::class,
        LigneCategorie::class,
        LigneTitre::class,
        LignePosition::class,
        LigneEnregistrement::class,
        LigneRepertoire::class,
        IndexRepertoire::class,
        LigneFavoriTitre::class,
    ],
    version = 2,
)
@TypeConverters(Tolerance::class)
abstract class Base : RoomDatabase() {
    abstract fun requetes(): Requetes

    abstract fun requetesGuide(): RequetesGuide

    abstract fun requetesSauvegarde(): RequetesSauvegarde

    abstract fun requetesCatalogue(): RequetesCatalogue

    abstract fun requetesPositions(): RequetesPositions

    abstract fun requetesRepertoire(): RequetesRepertoire

    abstract fun requetesEnregistrements(): RequetesEnregistrements
}

/** WAL imposé : sans lui, un import bloquerait les lectures sur les box à faible mémoire. */
fun ouvrirBase(
    contexte: Context,
    nom: String = "zapea.db",
): Base {
    val base = Room.databaseBuilder(contexte, Base::class.java, nom).addMigrations(MIGRATION_1_2)
    return base.setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
}
