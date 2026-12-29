package app.zapea.tv.donnees

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.Trace

/**
 * Titre d'une catégorie, gardé pour la recherche même quand le catalogue ne le garde plus : une ligne par catégorie où
 * il se trouve. Ni adresse ni conteneur : un résultat ne s'ouvre que par sa fiche. Les épisodes M3U n'y sont pas.
 */
@Entity(
    tableName = "repertoire",
    foreignKeys = [
        ForeignKey(
            entity = LigneCategorie::class,
            parentColumns = ["id"],
            childColumns = ["categorie"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("categorie"), Index("liste", "cle")],
)
class LigneRepertoire(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val liste: Long,
    val categorie: Long,
    val cle: String,
    val empreinte: String,
    val nom: String,
    val adulte: Boolean,
    /** Écrits par [verrousDe]. Vide : on ne sait rien, et le doute ferme. */
    val verrous: String,
)

/** Index des titres et de leurs débuts de deux lettres, tenu à jour par la base. Aucun titre n'y est copié. */
@Fts4(contentEntity = LigneRepertoire::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61, prefix = [2])
@Entity(tableName = "repertoire_index")
class IndexRepertoire(
    val nom: String,
)

/** Titre trouvé par la recherche, toujours libre. [rayon] : nom de la catégorie où il a été trouvé. */
data class TitreTrouve(
    val id: Long,
    val liste: Long,
    /** À recharger si le catalogue ne garde plus ce titre. */
    val categorie: Long,
    val cle: String,
    val empreinte: String,
    val nom: String,
    val sorte: Sorte,
    val rayon: String,
) {
    val trace: Trace get() = Trace(cle, empreinte)

    /** Rien d'autre : le journal ne doit pas dire ce qui a été cherché. */
    override fun toString(): String = "TitreTrouve($id)"
}

/** Où en est la recherche complète, pour les comptes actifs. */
data class AvancementIndex(
    val categories: Int,
    /** Déjà lues au moins une fois. */
    val connues: Int,
    /** Lues depuis le début du passage en cours. */
    val faites: Int,
    /** Date de la plus ancienne, parmi celles déjà lues. */
    val ancienne: Long?,
    /** Lignes du répertoire, listes M3U comprises. */
    val titres: Int,
)

/** Ligne à copier du catalogue d'une liste M3U. [rang] : place dans la table, pour demander la suite. */
class LigneCopie(
    val rang: Long,
    val categorie: Long,
    val cle: String,
    val empreinte: String,
    val nom: String,
    val adulte: Boolean,
    val verrous: String,
)

/** Ce qui reconnaît une ligne dans une liste : le même film se range dans plusieurs catégories. */
private val LigneRepertoire.repere get() = Triple(categorie, cle, empreinte)

private fun LigneRepertoire.avec(
    numero: Long,
    protection: LigneProtection,
) = LigneRepertoire(numero, liste, categorie, cle, empreinte, nom, protection.adulte, protection.verrous)

private val LigneRepertoire.protection get() = LigneProtection(verrous, adulte)

private fun LigneRepertoire.memeContenu(autre: LigneRepertoire) =
    nom == autre.nom && adulte == autre.adulte && verrous == autre.verrous

/** Catégories des comptes actifs. Une liste M3U entre au répertoire avec son import : rien n'y est à préparer. */
private const val A_PREPARER =
    "FROM categorie k JOIN liste l ON l.id = k.liste WHERE l.type = 'XTREAM' AND l.generation > 0 AND l.active = 1 " +
        "AND k.ordre >= 0"

@Dao
interface RequetesRepertoire {
    /**
     * Titres dont un mot commence par chaque mot demandé. Les verrous se jugent avant la limite : ni le nombre de
     * réponses, ni leur absence, ne dit qu'un titre verrouillé existe. L'ordre des tables est imposé : l'index d'abord.
     * Les catégories verrouillées s'écartent en premier, sans calculer le verrou de chacun de leurs titres. À la règle
     * de la grille s'ajoutent les verrous gardés par les favoris et par « Reprendre », lus pour ces seuls titres.
     */
    @Query(
        "SELECT t.id, t.liste, t.categorie, t.cle, t.empreinte, t.nom, k.sorte, k.nom AS rayon " +
            "FROM repertoire_index CROSS JOIN (SELECT r.*, '' AS serie FROM repertoire r) t " +
            "CROSS JOIN categorie k CROSS JOIN liste l " +
            "WHERE repertoire_index MATCH :demande AND t.id = repertoire_index.rowid " +
            "AND k.id = t.categorie AND k.ordre >= 0 AND l.id = t.liste AND l.generation > 0 AND l.active = 1 " +
            "AND t.categorie NOT IN (SELECT z.id FROM categorie z JOIN marque m ON m.liste = z.liste " +
            "AND m.genre = 'VERROU' AND m.cle = z.verrou) " +
            "AND NOT $TITRE_VERROUILLE " +
            "AND NOT EXISTS (SELECT 1 FROM $FAVORIS p " +
            "WHERE p.liste = t.liste AND p.cle = t.cle AND $GARDE_UN_VERROU) " +
            "AND (t.cle NOT IN (SELECT q.titre FROM position q) OR NOT EXISTS (SELECT 1 FROM position p " +
            "WHERE p.liste = t.liste AND p.titre = t.cle AND $GARDE_UN_VERROU)) LIMIT :nombre",
    )
    suspend fun chercher(
        demande: String,
        nombre: Int,
    ): List<TitreTrouve>

    @Query("SELECT id FROM repertoire WHERE categorie = :categorie")
    suspend fun connues(categorie: Long): List<Long>

    @Query("SELECT id FROM repertoire WHERE liste = :liste")
    suspend fun connuesDeListe(liste: Long): List<Long>

    @Query("SELECT COUNT(*) FROM repertoire")
    suspend fun compter(): Int

    @Query("SELECT * FROM repertoire WHERE liste = :liste AND cle IN (:cles)")
    suspend fun semblables(
        liste: Long,
        cles: List<String>,
    ): List<LigneRepertoire>

    @Insert
    suspend fun ajouter(lignes: List<LigneRepertoire>)

    @Query("UPDATE repertoire SET nom = :nom, adulte = :adulte, verrous = :verrous WHERE id = :id")
    suspend fun corriger(
        id: Long,
        nom: String,
        adulte: Boolean,
        verrous: String,
    )

    /**
     * Une transaction courte. Une ligne identique n'est pas touchée : l'index non plus. Celles qui sont revues quittent
     * [restantes]. Répétée dans la même réponse, une ligne garde les verrous de toutes ses copies. Rend le nombre de
     * lignes neuves, même si elles n'ont pas toutes eu de [place].
     */
    @Transaction
    suspend fun suivre(
        lignes: List<LigneRepertoire>,
        restantes: MutableSet<Long>,
        place: Int,
    ): Int {
        val uniques = lignes.groupBy { it.repere }.values.map { memes -> memes.reduce { a, b -> a.reunieA(b) } }
        val liste = uniques.firstOrNull()?.liste ?: return 0
        val connues = semblables(liste, uniques.map { it.cle }.distinct()).associateBy { it.repere }
        val (vues, neuves) = uniques.partition { it.repere in connues }
        for (ligne in vues) {
            val connue = connues.getValue(ligne.repere)
            val voulue = if (restantes.remove(connue.id)) ligne else ligne.reunieA(connue)
            if (!voulue.memeContenu(connue)) corriger(connue.id, voulue.nom, voulue.adulte, voulue.verrous)
        }
        ajouter(neuves.take(place))
        return neuves.size
    }

    @Query("DELETE FROM repertoire WHERE id IN (:ids)")
    suspend fun retirer(ids: List<Long>)

    @Query(
        "DELETE FROM repertoire WHERE id IN " +
            "(SELECT id FROM repertoire WHERE categorie = :categorie LIMIT :lot)",
    )
    suspend fun purger(
        categorie: Long,
        lot: Int,
    ): Int

    @Query("UPDATE categorie SET indexee = :quand WHERE id = :categorie")
    suspend fun noter(
        categorie: Long,
        quand: Long,
    )

    @Query("UPDATE categorie SET indexee = :quand WHERE liste = :liste AND ordre >= 0")
    suspend fun noterListe(
        liste: Long,
        quand: Long,
    )

    /**
     * Titres montrés d'une liste M3U, sans leurs épisodes, avec les verrous qui viennent de leur être rendus. Copiés
     * tels quels au répertoire, jamais montrés d'ici. Le « + » écarte l'index, qui obligerait à tout trier.
     */
    @Query(
        "SELECT n.id AS rang, n.categorie, n.cle, n.empreinte, n.nom, n.adulte, n.verrous FROM titre n " +
            "CROSS JOIN categorie y WHERE n.id > :apres AND +n.liste = :liste AND n.serie = '' " +
            "AND y.id = n.categorie AND y.generation = n.generation ORDER BY n.id LIMIT :nombre",
    )
    suspend fun aCopier(
        liste: Long,
        apres: Long,
        nombre: Int,
    ): List<LigneCopie>

    /** Listes M3U dont la copie a été coupée : un fichier n'aurait sinon plus jamais ses films dans la recherche. */
    @Query(
        "SELECT DISTINCT k.liste FROM categorie k JOIN liste l ON l.id = k.liste WHERE l.type != 'XTREAM' " +
            "AND l.generation > 0 AND k.ordre >= 0 AND k.importee IS NOT NULL " +
            "AND (k.indexee IS NULL OR k.indexee < k.importee)",
    )
    suspend fun aRecopier(): List<Long>

    /** Une date dans le futur vient d'une horloge fausse : la catégorie est alors à relire. */
    @Query(
        "SELECT k.* $A_PREPARER AND (k.indexee IS NULL OR k.indexee < :depuis OR k.indexee > :maintenant) " +
            "AND k.id NOT IN (:sautees) ORDER BY k.ordre, k.liste, k.sorte LIMIT 1",
    )
    suspend fun suivante(
        depuis: Long,
        maintenant: Long,
        sautees: List<Long>,
    ): LigneCategorie?

    @Query(
        "SELECT COUNT(*) AS categories, COUNT(k.indexee) AS connues, " +
            "COALESCE(SUM(k.indexee >= :depuis AND k.indexee <= :maintenant), 0) AS faites, " +
            "MIN(k.indexee) AS ancienne, (SELECT COUNT(*) FROM repertoire) AS titres $A_PREPARER",
    )
    suspend fun avancement(
        depuis: Long,
        maintenant: Long,
    ): AvancementIndex
}

private fun LigneRepertoire.reunieA(autre: LigneRepertoire) = avec(id, protection.avec(autre.protection))
