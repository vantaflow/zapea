package app.zapea.tv

import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.zapea.tv.ecrans.AppZapea
import app.zapea.tv.essai.temoinGarde
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val zapea get() = application as Zapea

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val temoin = temoinGarde(this)
        setContent { AppZapea(zapea.services, temoin) }
        // Le remplissage automatique d'Android proposerait de garder les identifiants ailleurs.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
    }

    override fun onStart() {
        super.onStart()
        // Ici plutôt qu'au réveil par Android : après un redémarrage, une clé peut mettre du temps à revenir.
        zapea.portee.launch { zapea.services.enregistreur.reparer() }
        zapea.portee.launch {
            zapea.services.misesAJour.rattraper()
            zapea.services.guides.rattraper()
        }
    }
}
