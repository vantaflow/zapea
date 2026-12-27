package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

internal val Fond = Color(0xFF101820)
internal val FondBouton = Color(0xFF22303C)
internal val Accent = Color(0xFFFFB454)
internal val TexteClair = Color(0xFFF2F5F7)
internal val Forme = RoundedCornerShape(8.dp)

/**
 * Bouton du projet : `clickable` répond aux flèches et OK comme à la souris.
 * `canFocus` garde la sélection quand un clic de souris fait passer Android en mode tactile.
 */
@Composable
internal fun Bouton(
    texte: String,
    modifier: Modifier = Modifier,
    taille: Int = 18,
    action: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val choisi by interactions.collectIsFocusedAsState()
    Texte(
        texte,
        modifier =
            modifier
                .scale(if (choisi) 1.02f else 1f)
                .clip(Forme)
                .background(FondBouton)
                .border(3.dp, if (choisi) Accent else Color.Transparent, Forme)
                .focusProperties { canFocus = true }
                .clickable(interactions, indication = null, role = Role.Button, onClick = action)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        taille = taille,
    )
}

@Composable
internal fun Texte(
    texte: String,
    modifier: Modifier = Modifier,
    taille: Int = 18,
) {
    Text(texte, modifier = modifier, color = TexteClair, fontSize = taille.sp)
}
