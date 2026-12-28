package app.zapea.tv.lecture

import app.zapea.coeur.lecture.Piste
import app.zapea.coeur.lecture.TypePiste
import app.zapea.coeur.lecture.retrouverPiste

/** Choix de l'utilisateur pour un type de piste ; [piste] nulle : aucune. */
private class ChoixPiste(
    val piste: Piste?,
    val rang: Int,
)

/** Langue et sous-titres choisis pour une vidéo. Tiennent d'une réouverture à l'autre, jusqu'à [oublier]. */
internal class ChoixPistes(
    private val lecteur: Lecteur,
) {
    private val choix = mutableMapOf<TypePiste, ChoixPiste>()
    private val aRemettre = mutableSetOf<TypePiste>()

    fun oublier() = choix.clear()

    /** [rang] parmi les pistes de ce type ; nul : aucune. Faux si cette piste n'existe pas. */
    fun choisir(
        type: TypePiste,
        rang: Int?,
        toutes: List<Piste>,
    ): Boolean {
        val pistes = toutes.filter { it.type == type }
        choix[type] = ChoixPiste(rang?.let { pistes.getOrNull(it) ?: return false }, rang ?: 0)
        lecteur.choisir(type, rang)
        return true
    }

    /** La vidéo se rouvre : tout est à remettre dès que ses pistes seront connues. */
    fun rouvrir() {
        aRemettre.clear()
        aRemettre += choix.keys
    }

    fun remettre(pistes: List<Piste>) {
        val faits = aRemettre.filter { remettre(it, pistes) }
        aRemettre -= faits.toSet()
    }

    /** Faux tant que les pistes de ce type ne sont pas connues. */
    private fun remettre(
        type: TypePiste,
        pistes: List<Piste>,
    ): Boolean {
        val duType = pistes.filter { it.type == type }
        val voulu = choix[type] ?: return true
        if (duType.isEmpty()) return false
        val rang = voulu.piste?.let { retrouverPiste(duType, it, voulu.rang) ?: return true }
        lecteur.choisir(type, rang)
        return true
    }
}
