package app.zapea.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zapea.tv.essai.EcranEssai
import app.zapea.tv.essai.temoinGarde

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val temoin = temoinGarde(this)
        val donnees = (application as Zapea).donnees
        setContent {
            var aRessaisir by remember { mutableStateOf(emptyList<String>()) }
            LaunchedEffect(Unit) { aRessaisir = donnees.listes().filter { it.aRessaisir }.map { it.nom } }
            EcranEssai(temoin, aRessaisir)
        }
    }
}
