package app.zapea.tv.ecrans

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

const val LANGUE = "langue"

/** [code] nul : la langue de la télé. */
enum class Langue(
    val code: String?,
) {
    TELE(null),
    FRANCAIS("fr"),
    ANGLAIS("en"),
    ;

    companion object {
        fun depuis(code: String?): Langue = entries.firstOrNull { it.code == code } ?: TELE
    }
}

/** Change la langue des textes et des dates, sans toucher à l'appareil ni recréer l'écran. */
@Composable
internal fun AvecLangue(
    langue: Langue,
    contenu: @Composable () -> Unit,
) {
    val contexte = LocalContext.current
    val depart = LocalConfiguration.current
    val traduit = remember(contexte, depart, langue) { traduire(contexte, depart, langue) }
    CompositionLocalProvider(
        LocalContext provides traduit,
        LocalConfiguration provides traduit.resources.configuration,
        content = contenu,
    )
}

/**
 * L'activité reste joignable à travers ce contexte : sans cela, la protection contre les captures
 * et la coupure en arrière-plan cesseraient sans bruit.
 */
private fun traduire(
    contexte: Context,
    depart: Configuration,
    langue: Langue,
): Context {
    val traduit = ContextThemeWrapper(contexte, 0)
    val code = langue.code
    if (code != null) {
        val voulue = Configuration(depart)
        voulue.setLocale(Locale.forLanguageTag(code))
        traduit.applyOverrideConfiguration(voulue)
    }
    return traduit
}

@Composable
internal fun langueCourante(): Locale = LocalConfiguration.current.locales[0]

/** Date courte, dans la langue de l'application. */
@Composable
internal fun jour(instant: Long): String =
    DateFormat.getDateInstance(DateFormat.SHORT, langueCourante()).format(Date(instant))
