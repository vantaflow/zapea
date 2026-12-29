package app.zapea.tv.donnees

import app.zapea.coeur.enregistrement.CauseFin

/** Enregistrement resté sans raison de fin : l'application a été fermée avant. [dossier] : là où sont ses fichiers. */
class Inacheve(
    val id: Long,
    val dossier: String,
    val nom: String,
    val parties: Int,
    val octets: Long,
)

/** Ce que l'on garde des enregistrements faits sur cette télé. Les fichiers, eux, s'écrivent et s'effacent ailleurs. */
class DonneesEnregistrements internal constructor(
    private val requetes: RequetesEnregistrements,
    private val horloge: () -> Long,
) {
    /**
     * À faire avant d'écrire le premier octet : une coupure ne laisse ainsi aucun fichier inconnu. [titre] : programme
     * en cours. [dossier] : son repère. Nul si la chaîne n'existe plus.
     */
    suspend fun inscrire(
        chaine: Long,
        titre: String?,
        dossier: String,
    ): Inscrit? = requetes.inscrire(chaine, titre, horloge(), dossier)

    /** Où en est l'écriture. [cause] : c'est fini, et plus rien ne changera. */
    suspend fun noter(
        id: Long,
        parties: Int,
        octets: Long,
        coutures: List<Long>,
        cause: CauseFin? = null,
    ) = requetes.noter(id, horloge(), cause, parties, octets, coutures.joinToString(","))

    /** À l'ouverture de l'application, avant tout nouvel enregistrement. */
    suspend fun inacheves(): List<Inacheve> =
        requetes.inacheves().map { Inacheve(it.id, it.dossier, it.nom, it.parties, it.octets) }

    /** Dit après coup pourquoi il s'est arrêté, avec ce que contiennent vraiment ses fichiers. */
    suspend fun clore(
        inacheve: Inacheve,
        cause: CauseFin,
        parties: Int = inacheve.parties,
        octets: Long = inacheve.octets,
    ) = requetes.clore(inacheve.id, cause, parties, octets)

    /** La ligne seulement : ses fichiers sont à effacer avant. */
    suspend fun effacer(id: Long) = requetes.effacer(id)

    /** Sans nom ni titre s'il est verrouillé. Nul s'il a été effacé. */
    suspend fun enregistrement(id: Long): Enregistrement? = requetes.enregistrement(id)

    /** Seule porte vers les fichiers d'un enregistrement : verrouillé, ils ne sortent pas sans [accord]. */
    suspend fun passage(
        id: Long,
        accord: Accord? = null,
    ): Passage {
        val ligne = requetes.fichiers(id) ?: return Passage.Illisible
        if (ligne.verrouille && accord == null) return Passage.Verrouille
        return Passage.Enregistre(ligne.dossier, ligne.nom, ligne.parties, couturesDe(ligne.coutures))
    }
}

/** Ce qui n'est pas une position s'ignore : l'enregistrement se lit quand même. */
internal fun couturesDe(texte: String): List<Long> {
    val lues = texte.split(',').mapNotNull { it.toLongOrNull() }
    return lues.filter { it > 0 }.sorted()
}
