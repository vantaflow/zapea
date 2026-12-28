package app.zapea.tv.donnees

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/** Ce qui devient visible d'un coup à la fin d'une restauration. */
class Remplacement(
    val listes: List<Long>,
    val guides: List<LigneGuide>,
    val reglages: List<LigneReglage>,
    /** Réglages effacés avant d'écrire ceux de la sauvegarde. */
    val oublies: List<String>,
    /** Vrai si le code parental de cette box vient d'être donné. */
    val permis: Boolean,
    /** Réglage qui doit être absent : un nouveau code ne remplace pas celui qui existe. */
    val absent: String?,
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

    @Query("SELECT m.* FROM marque m JOIN liste l ON l.id = m.liste WHERE l.generation > 0")
    suspend fun marques(): List<LigneMarque>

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

    /** Tout ou rien. Faux, sans rien écrire, si un verrou posé entre-temps demande le code. */
    @Transaction
    suspend fun remplacer(
        voulu: Remplacement,
        empreintes: LigneCoffre,
    ): Boolean {
        if (nombreVerrous() > 0 && !voulu.permis) return false
        if (voulu.absent != null && (nombreVerrous() > 0 || reglages(voulu.absent) > 0)) return false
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
