package app.zapea.tv.donnees

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.zapea.coeur.listes.Genre

class NombreMarques(
    val genre: Genre,
    val nombre: Int,
)

/** Ce qui devient visible d'un coup à la fin d'une restauration. */
class Remplacement(
    val listes: List<Long>,
    val guides: List<LigneGuide>,
    val reglages: List<LigneReglage>,
    /** Réglages effacés avant d'écrire ceux de la sauvegarde. */
    val oublies: List<String>,
    /** Vrai si le code parental de cette box vient d'être donné. */
    val permis: Boolean,
    /** Vrai si la personne vient de choisir un code : refusé s'il en existe déjà un. */
    val nouveauCode: Boolean,
)

@Dao
interface RequetesSauvegarde {
    /** Dans l'ordre de la liste. Le « + » écarte l'index, qui obligerait à tout trier à chaque page. */
    @Query(
        "SELECT * FROM chaine WHERE id > :apres AND +liste = :liste AND +generation = :generation " +
            "ORDER BY id LIMIT :nombre",
    )
    suspend fun page(
        liste: Long,
        generation: Int,
        apres: Long,
        nombre: Int,
    ): List<LigneChaine>

    @Query(
        "SELECT m.genre, COUNT(*) AS nombre FROM marque m JOIN liste l ON l.id = m.liste " +
            "WHERE l.generation > 0 AND m.genre IN $CONNUS GROUP BY m.genre",
    )
    suspend fun compterMarques(): List<NombreMarques>

    @Query("SELECT * FROM guide WHERE liste IS NULL ORDER BY id")
    suspend fun guidesAjoutes(): List<LigneGuide>

    @Query("UPDATE liste SET chaines = (SELECT COUNT(*) FROM chaine WHERE liste = :liste) WHERE id = :liste")
    suspend fun compterChaines(liste: Long)

    @Query("SELECT COUNT(*) FROM marque m JOIN liste l ON l.id = m.liste WHERE l.generation > 0 AND m.genre = 'VERROU'")
    suspend fun nombreVerrous(): Int

    @Query("SELECT COUNT(*) FROM reglage WHERE cle = :cle")
    suspend fun reglages(cle: String): Int

    @Query("SELECT COUNT(*) FROM liste WHERE id IN (:listes) AND generation = 0")
    suspend fun preparees(listes: List<Long>): Int

    @Query("UPDATE liste SET generation = -1 WHERE id NOT IN (:nouvelles)")
    suspend fun retirerAutres(nouvelles: List<Long>)

    /** Sans effet sur une liste déjà montrée : abandonner trop tard n'efface rien. */
    @Query("UPDATE liste SET generation = -1 WHERE id = :liste AND generation = 0")
    suspend fun retirerPreparee(liste: Long): Int

    @Query("UPDATE liste SET generation = 1 WHERE id IN (:nouvelles)")
    suspend fun montrer(nouvelles: List<Long>)

    @Query("DELETE FROM guide WHERE liste IS NULL")
    suspend fun oublierGuides()

    @Insert
    suspend fun ajouterGuides(guides: List<LigneGuide>)

    @Query("DELETE FROM reglage WHERE cle IN (:cles)")
    suspend fun oublierReglages(cles: List<String>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun regler(lignes: List<LigneReglage>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun garderCle(ligne: LigneCoffre)

    /** Tout ou rien. Faux, sans rien écrire, si un code ou un verrou de cette box demande un accord. */
    @Transaction
    suspend fun remplacer(
        voulu: Remplacement,
        empreintes: LigneCoffre,
    ): Boolean {
        val protegee = nombreVerrous() > 0 || reglages(CODE_PARENTAL) > 0
        if (protegee && (!voulu.permis || voulu.nouveauCode)) return false
        check(preparees(voulu.listes) == voulu.listes.size) { "liste préparée disparue" }
        retirerAutres(voulu.listes)
        montrer(voulu.listes)
        oublierGuides()
        ajouterGuides(voulu.guides)
        oublierReglages(voulu.oublies)
        regler(voulu.reglages)
        garderCle(empreintes)
        return true
    }
}
