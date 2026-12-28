package app.zapea.coeur.lecture

/** Partie visible d'une longue grille d'affiches. Le titre choisi reste toujours à l'écran. [premiere] : une ligne. */
data class Planche(
    val nombre: Int,
    val colonnes: Int,
    val lignes: Int,
    val choisi: Int = 0,
    val premiere: Int = 0,
) {
    val visibles: IntRange get() = premiere * colonnes until minOf(nombre, (premiere + lignes) * colonnes)
    val auBordGauche: Boolean get() = choisi % colonnes == 0
    private val derniereLigne: Int get() = maxOf(0, nombre - 1) / colonnes

    /** Rend le même objet quand le bord est atteint. Sous une dernière ligne courte, vise le dernier titre. */
    fun deplacer(
        dx: Int,
        dy: Int,
    ): Planche {
        val ligne = choisi / colonnes
        val colonne = (choisi % colonnes + dx).coerceIn(0, colonnes - 1)
        return viser((ligne + dy).coerceIn(0, derniereLigne) * colonnes + colonne)
    }

    fun viser(rang: Int): Planche {
        val vise = rang.coerceIn(0, maxOf(0, nombre - 1))
        return if (vise == choisi) this else copy(choisi = vise).montrer()
    }

    /** L'écran change de taille. */
    fun cadrer(
        colonnes: Int,
        lignes: Int,
    ): Planche {
        if (colonnes == this.colonnes && lignes == this.lignes) return this
        val milieu = choisi / colonnes - lignes / 2
        return copy(colonnes = colonnes, lignes = lignes, premiere = milieu).montrer()
    }

    /** Des titres arrivent, ou s'en vont : le choix reste tant qu'il existe. */
    fun agrandir(nombre: Int): Planche {
        if (nombre == this.nombre) return this
        return copy(nombre = nombre, choisi = minOf(choisi, maxOf(0, nombre - 1))).montrer()
    }

    private fun montrer(): Planche {
        val ligne = choisi / colonnes
        val visible = premiere.coerceIn(maxOf(0, ligne - lignes + 1), ligne)
        return copy(premiere = visible.coerceIn(0, maxOf(0, derniereLigne - lignes + 1)))
    }
}
