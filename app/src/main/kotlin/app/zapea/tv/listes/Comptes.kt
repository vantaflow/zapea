package app.zapea.tv.listes

import app.zapea.coeur.listes.CompteXtream
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.EtatCompte
import app.zapea.coeur.listes.lireInfosCompte
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.Donnees

private const val REPONSE_MAX_OCTETS = 256 * 1024L

/** Demande au fournisseur l'état d'un compte, pour expliquer un refus. */
class Comptes(
    private val donnees: Donnees,
    noter: (String, Throwable?) -> Unit,
) {
    private val telechargement =
        Telechargement(noter, REPONSE_MAX_OCTETS, Delais(connexionMs = 5_000, silenceMs = 5_000, totalMs = 5_000))

    /** Nul pour une liste M3U, ou si le fournisseur ne répond pas. Retient au passage le nombre de vidéos permises. */
    suspend fun etat(liste: Long): EtatCompte? {
        val acces = donnees.acces(liste) as? Acces.Xtream ?: return null
        val infos =
            try {
                telechargement.lire(CompteXtream(acces).compte) { lireInfosCompte(it.flux) }
            } catch (_: EchecLecture) {
                null
            }
        // Un compte refusé ne dit plus rien de sûr : le dernier nombre connu reste.
        if (infos != null && infos.etat != EtatCompte.INACTIF) donnees.noterConnexions(acces, infos.connexions)
        return infos?.etat
    }
}
