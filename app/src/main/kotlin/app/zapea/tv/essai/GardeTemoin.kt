package app.zapea.tv.essai

import android.content.Context
import app.zapea.coeur.Temoin

private const val CLE = "temoin"

fun temoinGarde(contexte: Context): String {
    val preferences = contexte.getSharedPreferences("essai", Context.MODE_PRIVATE)
    return temoinGarde(
        lire = { preferences.getString(CLE, null) },
        ecrire = { preferences.edit().putString(CLE, it).apply() },
    )
}

internal fun temoinGarde(
    lire: () -> String?,
    ecrire: (String) -> Unit,
): String = lire()?.takeIf(Temoin::estValide) ?: Temoin.creer().also(ecrire)
