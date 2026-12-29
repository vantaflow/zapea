package app.zapea.tv.donnees

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.enregistrement.nomEnregistrement
import java.util.Date

/**
 * Chaîne enregistrée sur cette télé. Sans lien vers sa liste : l'enregistrement et son verrou lui survivent. Jamais
 * dans une sauvegarde : ses fichiers restent sur cet appareil.
 */
@Entity(tableName = "enregistrement")
class LigneEnregistrement(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val liste: Long,
    val cle: String,
    val empreinte: String,
    /** Vrai nom de la chaîne, et titre du programme : ils ne sortent que d'une requête qui les masque. */
    val chaine: String,
    val titre: String?,
    /** Vrai dès qu'un verrou a touché la chaîne. Rien ne le remet à faux. */
    val verrouille: Boolean,
    val debut: Long,
    /** Heure de la dernière nouvelle. La vraie fin, une fois [cause] connue. */
    val fin: Long,
    /** Nulle : en cours, ou application fermée pendant qu'il l'était. */
    val cause: CauseFin?,
    /** Repère du dossier, à retrouver parmi ceux qui sont présents. Jamais ouvert tel quel. */
    val dossier: String,
    /** Début du nom de ses fichiers. */
    val nom: String,
    val parties: Int,
    val octets: Long,
    /** Positions séparées par des virgules. */
    val coutures: String,
)

/** Ce qui se montre d'un enregistrement : ni nom ni titre s'il est verrouillé. */
data class Enregistrement(
    val id: Long,
    val liste: Long,
    val chaine: String,
    val titre: String?,
    val verrouille: Boolean,
    val debut: Long,
    val fin: Long,
    val cause: CauseFin?,
    val octets: Long,
) {
    override fun toString(): String = "Enregistrement($id)"
}

/** De quoi retrouver les fichiers d'un enregistrement, sans rien dire de la chaîne. */
class LigneFichiers(
    val id: Long,
    val verrouille: Boolean,
    val dossier: String,
    val nom: String,
    val parties: Int,
    val octets: Long,
    val coutures: String,
)

/** [nom] : début du nom de ses fichiers. */
data class Inscrit(
    val id: Long,
    val nom: String,
)

/**
 * Passe après chaque marque posée et chaque mise à jour. Les chaînes ne se lisent que si la liste a un verrou, et un
 * enregistrement encore ouvert à tous.
 */
internal const val FIGER_VERROUS =
    "UPDATE enregistrement SET verrouille = 1 WHERE liste = :liste AND verrouille = 0 " +
        "AND EXISTS (SELECT 1 FROM marque m WHERE m.liste = :liste AND m.genre = 'VERROU') AND (cle IN " +
        "(SELECT c.cle FROM chaine c WHERE c.liste = :liste AND c.generation = :generation AND c.verrouillee = 1) " +
        "OR (empreinte != '' AND empreinte IN (SELECT c.empreinte FROM chaine c " +
        "WHERE c.liste = :liste AND c.generation = :generation AND c.verrouillee = 1)))"

private const val FICHIERS = "SELECT id, verrouille, dossier, nom, parties, octets, coutures FROM enregistrement"

@Dao
interface RequetesEnregistrements {
    /** Le vrai nom et le verrou se recopient ici : ils ne sortent pas de la base. */
    @Query(
        "INSERT INTO enregistrement (liste, cle, empreinte, chaine, titre, verrouille, debut, fin, dossier, nom, " +
            "parties, octets, coutures) SELECT c.liste, c.cle, c.empreinte, c.nom, :titre, c.verrouillee, :debut, " +
            ":debut, :dossier, '', 0, 0, '' $PRESENTES AND c.id = :chaine",
    )
    suspend fun ajouter(
        chaine: Long,
        titre: String?,
        debut: Long,
        dossier: String,
    ): Long

    @Query("UPDATE enregistrement SET nom = :nom WHERE id = :id AND nom = ''")
    suspend fun nommer(
        id: Long,
        nom: String,
    ): Int

    /** Nul si la chaîne n'existe plus. Le nom des fichiers contient le numéro, connu seulement une fois la ligne là. */
    @Transaction
    suspend fun inscrire(
        chaine: Long,
        titre: String?,
        debut: Long,
        dossier: String,
    ): Inscrit? {
        val id = ajouter(chaine, titre, debut, dossier)
        val nom = nomEnregistrement(id, Date(debut))
        return if (id > 0 && nommer(id, nom) == 1) Inscrit(id, nom) else null
    }

    /** Sans effet une fois la cause connue : une écriture en retard ne rouvre rien, et la première raison reste. */
    @Query(
        "UPDATE enregistrement SET fin = :quand, cause = :cause, parties = :parties, octets = :octets, " +
            "coutures = :coutures WHERE id = :id AND cause IS NULL",
    )
    suspend fun noter(
        id: Long,
        quand: Long,
        cause: CauseFin?,
        parties: Int,
        octets: Long,
        coutures: String,
    )

    /** Après coup : l'heure et les coutures déjà gardées restent les bonnes. */
    @Query(
        "UPDATE enregistrement SET cause = :cause, parties = :parties, octets = :octets " +
            "WHERE id = :id AND cause IS NULL",
    )
    suspend fun clore(
        id: Long,
        cause: CauseFin,
        parties: Int,
        octets: Long,
    )

    @Query("DELETE FROM enregistrement WHERE id = :id")
    suspend fun effacer(id: Long)

    @Query("$FICHIERS WHERE id = :id")
    suspend fun fichiers(id: Long): LigneFichiers?

    @Query("$FICHIERS WHERE cause IS NULL ORDER BY id")
    suspend fun inacheves(): List<LigneFichiers>

    @Query(
        "SELECT id, liste, CASE WHEN verrouille THEN '' ELSE chaine END AS chaine, " +
            "CASE WHEN verrouille THEN NULL ELSE titre END AS titre, verrouille, debut, fin, cause, octets " +
            "FROM enregistrement WHERE id = :id",
    )
    suspend fun enregistrement(id: Long): Enregistrement?
}
