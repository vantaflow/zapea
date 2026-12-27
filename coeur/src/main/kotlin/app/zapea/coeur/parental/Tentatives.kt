package app.zapea.coeur.parental

const val TENTATIVES_MAX = 5
const val ATTENTE_MS = 60_000L

/**
 * Codes faux déjà saisis, gardés même après un redémarrage. Les dates sont en temps écoulé depuis le démarrage
 * de l'appareil : changer son heure ne raccourcit rien.
 */
data class Tentatives(
    val erreurs: Int = 0,
    val bloqueA: Long? = null,
) {
    /** Temps restant avant de pouvoir essayer, ou 0. */
    fun attente(maintenant: Long): Long {
        if (bloqueA == null) return 0
        // Appareil redémarré depuis : seul le temps écoulé depuis ce démarrage est sûr.
        val ecoule = if (maintenant >= bloqueA) maintenant - bloqueA else maintenant
        return (ATTENTE_MS - ecoule).coerceIn(0, ATTENTE_MS)
    }

    /** Une erreur de plus. À la cinquième, l'attente commence ; une fois finie, le compte repart de zéro. */
    fun compter(maintenant: Long): Tentatives {
        val suite = (if (bloqueA == null) erreurs else 0) + 1
        return Tentatives(suite, maintenant.takeIf { suite >= TENTATIVES_MAX })
    }

    val restantes: Int get() = maxOf(0, TENTATIVES_MAX - erreurs)

    fun enTexte() = "$erreurs:${bloqueA ?: ""}"

    companion object {
        /** Un texte abîmé bloque : l'effacer ne doit pas rendre des essais. */
        fun depuis(texte: String?): Tentatives {
            if (texte == null) return Tentatives()
            val erreurs = texte.substringBefore(':').toIntOrNull()
            val bloqueA = texte.substringAfter(':', "").ifEmpty { null }
            if (erreurs == null || erreurs !in 0..TENTATIVES_MAX) return BLOQUE
            if (bloqueA == null) return if (erreurs < TENTATIVES_MAX) Tentatives(erreurs) else BLOQUE
            return bloqueA.toLongOrNull()?.takeIf { it >= 0 }?.let { Tentatives(erreurs, it) } ?: BLOQUE
        }

        private val BLOQUE = Tentatives(TENTATIVES_MAX, 0)
    }
}
