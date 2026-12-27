package app.zapea.coeur.lecture

import app.zapea.coeur.listes.Trace

private const val LIGNES_PAR_VUE = 4
private const val CHIFFRES_MAX = 5

/** Chaîne regardée, et l'endroit où elle l'a été : favoris, groupe, ou toute la liste si [groupe] est nul. */
data class Vue(
    val liste: Long,
    val groupe: String?,
    val trace: Trace,
    val favoris: Boolean = false,
) {
    fun memeChaine(autre: Vue?) = autre != null && liste == autre.liste && trace == autre.trace
}

/** Les deux dernières chaînes regardées. */
data class Vues(
    val derniere: Vue? = null,
    val avant: Vue? = null,
) {
    fun voir(vue: Vue): Vues = if (vue.memeChaine(derniere)) copy(derniere = vue) else Vues(vue, derniere)

    /** Où aller depuis [courante] : deux appuis de suite reviennent au départ. */
    fun avantDe(courante: Vue?): Vue? = if (derniere == null || derniere.memeChaine(courante)) avant else derniere

    fun enTexte(): String =
        listOfNotNull(derniere, avant).joinToString("\n") {
            val groupe = if (it.favoris) "*" else it.groupe?.let { nom -> "+$nom" } ?: "-"
            "${it.liste}\n$groupe\n${it.trace.cle}\n${it.trace.empreinte}"
        }

    companion object {
        fun depuis(texte: String?): Vues {
            val lignes = texte.orEmpty().lines()
            val vues = lignes.chunked(LIGNES_PAR_VUE).mapNotNull(::vue)
            return Vues(vues.getOrNull(0), vues.getOrNull(1))
        }

        private fun vue(lignes: List<String>): Vue? {
            val liste = lignes[0].toLongOrNull()
            if (liste == null || lignes.size != LIGNES_PAR_VUE) return null
            val groupe = if (lignes[1].startsWith("+")) lignes[1].drop(1) else null
            return Vue(liste, groupe, Trace(lignes[2], lignes[3]), favoris = lignes[1] == "*")
        }
    }
}

/** Numéro de chaîne tapé chiffre après chiffre. */
data class Numero(
    val chiffres: String = "",
) {
    val valeur: Int? get() = chiffres.toIntOrNull()

    fun ajouter(chiffre: Int): Numero {
        val suite = (chiffres + chiffre).trimStart('0').ifEmpty { "0" }
        return if (suite.length > CHIFFRES_MAX) this else Numero(suite)
    }

    fun effacer() = Numero(chiffres.dropLast(1))
}
