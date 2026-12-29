package app.zapea.coeur.lecture

/** Partie visible d'une longue colonne. La ligne choisie reste toujours à l'écran. */
data class Fenetre(
    val nombre: Int,
    val lignes: Int,
    val choisie: Int = 0,
    val premiere: Int = 0,
) {
    val visibles: IntRange get() = premiere until minOf(nombre, premiere + lignes)

    /** Rend le même objet quand le bord est atteint. */
    fun deplacer(ecart: Int): Fenetre = viser(choisie + ecart)

    fun viser(ligne: Int): Fenetre {
        val visee = ligne.coerceIn(0, maxOf(0, nombre - 1))
        if (visee == choisie) return this
        return copy(choisie = visee, premiere = premiere.coerceIn(maxOf(0, visee - lignes + 1), visee))
    }

    /** Après une mise à jour : [ligne] choisie parmi [total], sans que ce qui l'entoure bouge plus que nécessaire. */
    fun suivre(
        total: Int,
        ligne: Int,
    ): Fenetre {
        val visee = ligne.coerceIn(0, maxOf(0, total - 1))
        val debut = premiere.coerceIn(maxOf(0, visee - lignes + 1), visee)
        return Fenetre(total, lignes, visee, minOf(debut, maxOf(0, total - lignes)))
    }

    /** Place [ligne] au milieu, pour une ouverture. */
    fun centrer(ligne: Int): Fenetre {
        val visee = ligne.coerceIn(0, maxOf(0, nombre - 1))
        return copy(choisie = visee, premiere = (visee - lignes / 2).coerceIn(0, maxOf(0, nombre - lignes)))
    }
}
