package app.zapea.tv.lecture

/**
 * Vidéo lue dans ce qui est déjà écrit, même si l'écriture continue. Une position compte les octets depuis le tout
 * premier, et ne change jamais. Une « couture » est l'endroit où le flux ne continue pas ce qui précède : le lecteur
 * s'y arrête, puis repart juste après.
 */
interface VideoEcrite {
    /**
     * Attend au moins un octet. Négatif : fin, ou première couture après [depart], là où la lecture a commencé.
     * S'interrompt avec le fil qui l'appelle.
     */
    fun lire(
        depart: Long,
        position: Long,
        tampon: ByteArray,
        debut: Int,
        longueur: Int,
    ): Int

    /** Où reprendre pour voir le direct : quelques secondes avant la fin, jamais avant la dernière couture. */
    fun direct(): Long

    /** Couture qui suit [depart], d'où repartir. Nulle : plus rien ne viendra. */
    fun suiteDe(depart: Long): Long?
}
