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

    @Query("SELECT COUNT(*) FROM favori_titre f JOIN liste l ON l.id = f.liste WHERE l.generation > 0")
    suspend fun compterTitres(): Int

    @Query("SELECT COUNT(*) FROM position p JOIN liste l ON l.id = p.liste WHERE l.generation > 0")
    suspend fun compterCommences(): Int

    /** Avec leurs vrais noms : ils ne vont que dans un fichier chiffré. Du plus ancien au plus récent. */
    @Query("SELECT * FROM favori_titre WHERE liste = :liste ORDER BY quand, rowid")
    suspend fun favorisTitres(liste: Long): List<LigneFavoriTitre>

    @Query("SELECT * FROM position WHERE liste = :liste ORDER BY quand, rowid")
    suspend fun positions(liste: Long): List<LignePosition>

    @Query("SELECT * FROM favori_titre WHERE liste = :liste AND cle = :cle AND empreinte = :empreinte")
    suspend fun favoriTitre(
        liste: Long,
        cle: String,
        empreinte: String,
    ): LigneFavoriTitre?

    @Query("SELECT * FROM position WHERE liste = :liste AND cle = :cle AND empreinte = :empreinte")
    suspend fun position(
        liste: Long,
        cle: String,
        empreinte: String,
    ): LignePosition?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun garderFavoriTitre(favori: LigneFavoriTitre)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun garderPosition(position: LignePosition)

    /** Écrit deux fois dans le fichier, un titre garde les verrous et la marque adulte des deux lignes. */
    @Transaction
    suspend fun ajouterFavorisTitres(favoris: List<LigneFavoriTitre>) =
        favoris.forEach { neuf ->
            val avant = favoriTitre(neuf.liste, neuf.cle, neuf.empreinte)
            garderFavoriTitre(if (avant == null) neuf else neuf.protegeComme(avant.protection))
        }

    @Transaction
    suspend fun ajouterPositions(positions: List<LignePosition>) =
        positions.forEach { neuve ->
            val avant = position(neuve.liste, neuve.cle, neuve.empreinte)
            garderPosition(if (avant == null) neuve else neuve.protegeeComme(avant.protection))
        }

    @Query("SELECT * FROM guide WHERE liste IS NULL ORDER BY id")
    suspend fun guidesAjoutes(): List<LigneGuide>

    @Query("UPDATE liste SET chaines = (SELECT COUNT(*) FROM chaine WHERE liste = :liste) WHERE id = :liste")
    suspend fun compterChaines(liste: Long)

    @Query(ACCORD_REQUIS)
    suspend fun accordRequis(): Boolean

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
        if (accordRequis() && (!voulu.permis || voulu.nouveauCode)) return false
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

private val LigneFavoriTitre.protection get() = LigneProtection(verrous, adulte)
private val LignePosition.protection get() = LigneProtection(verrous, adulte)

private fun LigneFavoriTitre.protegeComme(autre: LigneProtection): LigneFavoriTitre {
    val reunie = protection.avec(autre)
    return LigneFavoriTitre(
        liste = liste,
        cle = cle,
        empreinte = empreinte,
        nom = nom,
        conteneur = conteneur,
        adulte = reunie.adulte,
        verrous = reunie.verrous,
        annee = annee,
        note = note,
        affiche = affiche,
        quand = quand,
    )
}

private fun LignePosition.protegeeComme(autre: LigneProtection): LignePosition {
    val reunie = protection.avec(autre)
    return LignePosition(
        liste = liste,
        cle = cle,
        empreinte = empreinte,
        titre = titre,
        nom = nom,
        conteneur = conteneur,
        adulte = reunie.adulte,
        verrous = reunie.verrous,
        affiche = affiche,
        saison = saison,
        episode = episode,
        position = position,
        duree = duree,
        vu = vu,
        quand = quand,
    )
}
