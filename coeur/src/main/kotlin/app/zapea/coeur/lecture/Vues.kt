package app.zapea.coeur.lecture

import app.zapea.coeur.listes.Trace

private const val LIGNES_PAR_VUE = 4
private const val CHIFFRES_MAX = 5

/** Celle montrée en grand sur l'accueil, et vingt cartes. */
private const val VUES_GARDEES = 21

/** Chaîne regardée, et l'endroit où elle l'a été : favoris, groupe, ou toute la liste si [groupe] est nul. */
data class Vue(
    val liste: Long,
    val groupe: String?,
    val trace: Trace,
    val favoris: Boolean = false,
) {
    fun memeChaine(autre: Vue?) = autre != null && liste == autre.liste && trace == autre.trace
}

/** Dernières chaînes regardées, la plus récente d'abord, chacune une seule fois. */
data class Vues(
    val toutes: List<Vue> = emptyList(),
) {
    constructor(derniere: Vue, avant: Vue? = null) : this(listOfNotNull(derniere, avant))

    val derniere: Vue? get() = toutes.firstOrNull()

    fun voir(vue: Vue): Vues = Vues((listOf(vue) + toutes.filterNot { vue.memeChaine(it) }).take(VUES_GARDEES))

    /** Où aller depuis [courante] : deux appuis de suite reviennent au départ. */
    fun avantDe(courante: Vue?): Vue? {
        val premiere = derniere
        return if (premiere == null || premiere.memeChaine(courante)) toutes.getOrNull(1) else premiere
    }

    fun enTexte(): String =
        toutes.joinToString("\n") {
            val groupe = if (it.favoris) "*" else it.groupe?.let { nom -> "+$nom" } ?: "-"
            "${it.liste}\n$groupe\n${it.trace.cle}\n${it.trace.empreinte}"
        }

    companion object {
        fun depuis(texte: String?): Vues {
            val lignes = texte.orEmpty().lines()
            return Vues(lignes.chunked(LIGNES_PAR_VUE).mapNotNull(::vue))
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
