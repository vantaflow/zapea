package app.zapea.tv.ecrans

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Texte cherché. En mémoire seulement : ni la base, ni le journal, ni Android ne le gardent. Il survit à l'ouverture
 * d'un titre trouvé, pour retrouver ses résultats au retour.
 */
@Stable
internal class EtatRecherche {
    var texte by mutableStateOf("")

    fun oublier() {
        texte = ""
    }
}
