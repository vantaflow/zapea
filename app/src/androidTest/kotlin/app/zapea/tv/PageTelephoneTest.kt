package app.zapea.tv

import android.content.pm.PackageManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.saisie.EtatServeur
import app.zapea.tv.saisie.PageTelephone
import app.zapea.tv.saisie.ServeurTelephone
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress

/** La vraie page, dans un vrai navigateur ; celui d'Android 7.1 tient lieu de vieux téléphone. */
@RunWith(AndroidJUnit4::class)
class PageTelephoneTest {
    private val outils = InstrumentationRegistry.getInstrumentation()
    private val contexte = outils.targetContext

    @Test
    fun laPageEnvoieUnCompteAvecLeCodeDuLien() {
        val navigue = contexte.packageManager.hasSystemFeature(PackageManager.FEATURE_WEBVIEW)
        assumeTrue("aucun navigateur sur cet appareil", navigue)
        val page = PageTelephone { contexte.assets.open("telephone/$it") }
        val serveur = ServeurTelephone(InetAddress.getByName("127.0.0.1"), "482193", System::currentTimeMillis, page)
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { activite ->
                val navigateur = WebView(activite)
                @Suppress("SetJavaScriptEnabled")
                navigateur.settings.javaScriptEnabled = true
                navigateur.webViewClient =
                    object : WebViewClient() {
                        override fun onPageFinished(
                            vue: WebView,
                            adresse: String,
                        ) {
                            vue.evaluateJavascript(REMPLIR, null)
                        }
                    }
                activite.setContentView(navigateur)
                navigateur.loadUrl(serveur.urlAvecCode)
            }
            var recu: EtatServeur? = null
            for (essai in 1..100) {
                recu = serveur.etat.value
                if (recu is EtatServeur.Recu) break
                Thread.sleep(200)
            }
            val acces = (recu as EtatServeur.Recu).envoi.acces as Acces.Xtream
            val champs = listOf(acces.serveur, acces.utilisateur, acces.motDePasse)
            assertEquals(listOf("x.invalid", "moi & toi", "c@dé+"), champs)
        }
        serveur.close()
    }

    private companion object {
        const val REMPLIR =
            "document.getElementsByName('type')[1].checked = true;" +
                "document.getElementById('serveur').value = 'x.invalid';" +
                "document.getElementById('utilisateur').value = 'moi & toi';" +
                "document.getElementById('code').value = 'c@d\u00e9+';" +
                "document.getElementById('bouton').click();"
    }
}
