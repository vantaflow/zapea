package app.zapea.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.zapea.tv.essai.EcranEssai
import app.zapea.tv.essai.temoinGarde

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val temoin = temoinGarde(this)
        setContent { EcranEssai(temoin) }
    }
}
