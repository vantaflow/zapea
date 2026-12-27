package app.zapea.tv

import android.os.Bundle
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
    }

    override fun onStart() {
        super.onStart()
        zapea.portee.launch { zapea.services.misesAJour.rattraper() }
    }
}
