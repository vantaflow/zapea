package app.zapea.tv.enregistrement

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.SQLException
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.annotation.RequiresApi
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.enregistrement.DUREE_MAX_MS
import app.zapea.tv.MainActivity
import app.zapea.tv.R
import app.zapea.tv.Zapea
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.LANGUE
import app.zapea.tv.ecrans.Langue
import app.zapea.tv.ecrans.traduire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val CANAL_EN_COURS = "enregistrement"
private const val CANAL_FIN = "enregistrement-fin"
const val AVIS_EN_COURS = 1
const val AVIS_FIN = 2
private const val ARRETER = "app.zapea.tv.ARRETER"
private const val EVEIL = "zapea:enregistrement"

/** Temps donné à l'enregistrement pour finir quand Android retire son accord. Au-delà, il fermerait l'application. */
private const val DERNIER_DELAI_MS = 2_000L

/**
 * Ne fait que garder l'application en vie, éveillée, avec une notification, tant qu'un enregistrement est actif. Le
 * travail est dans [Enregistreur]. Le seul nom montré vient de la requête qui masque les chaînes verrouillées.
 */
class ServiceEnregistrement : Service() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var suivi: Job? = null
    private var dernier = 0
    private var eveil: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // Avant tout le reste, même pour arrêter : Android ferme l'application si cela tarde.
        val permis = passerDevant()
        dernier = startId
        val zapea = applicationContext as Zapea
        if (permis) {
            if (intent?.action == ARRETER) zapea.services.enregistreur.arreter()
            resterEveille()
            suivre(zapea.services.donnees, zapea.services.enregistreur)
        } else {
            zapea.services.enregistreur.arreter(CauseFin.ANDROID)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    /** Android 15 n'accorde que quelques heures par jour. Il ferme l'application si le service reste ensuite. */
    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        (applicationContext as Zapea).services.enregistreur.arreter(CauseFin.DUREE)
        portee.launch {
            delay(DERNIER_DELAI_MS)
            stopSelf()
        }
    }

    override fun onDestroy() {
        portee.cancel()
        eveil?.release()
        wifi?.release()
        super.onDestroy()
    }

    /** Sans nom ni langue choisie : les connaître demande de lire la base. Faux si Android refuse. */
    private fun passerDevant(): Boolean =
        try {
            val avis = avisEnCours(this, "")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(AVIS_EN_COURS, avis, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(AVIS_EN_COURS, avis)
            }
            true
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }

    @Suppress("DEPRECATION")
    private fun resterEveille() {
        if (eveil != null) return
        val alimentation = getSystemService(PowerManager::class.java)
        eveil =
            alimentation.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, EVEIL).apply {
                setReferenceCounted(false)
                acquire(DUREE_MAX_MS)
            }
        // Sans effet sûr depuis Android 14, et absent d'une box reliée par câble.
        val reseau: WifiManager? = applicationContext.getSystemService(WifiManager::class.java)
        wifi =
            reseau?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, EVEIL)?.apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    /**
     * Un verrou peut arriver d'une personne ou d'une mise à jour de la liste : le nom se relit dans les deux cas.
     * Repris à chaque départ : l'enregistrement a pu finir avant, et plus rien n'arrêterait alors le service.
     */
    private fun suivre(
        donnees: Donnees,
        enregistreur: Enregistreur,
    ) {
        suivi?.cancel()
        val ecritures = combine(donnees.marquages, donnees.changements) { marques, listes -> marques to listes }
        suivi =
            portee.launch {
                val etats = combine(enregistreur.actif, enregistreur.enCours) { actif, cours -> actif to cours }
                combine(etats, ecritures) { etat, _ -> etat }.collectLatest { (actif, cours) ->
                    when {
                        !actif -> stopSelf(dernier)
                        cours != null -> montrer(donnees, cours.id)
                    }
                }
            }
    }

    private suspend fun montrer(
        donnees: Donnees,
        id: Long,
    ) {
        val avis = avisEnCours(enLangue(this, donnees), nomMontrable(donnees, id))
        getSystemService(NotificationManager::class.java).notify(AVIS_EN_COURS, avis)
    }
}

/** Vide si la chaîne est verrouillée, ou si la base ne répond pas : dans le doute, rien ne se dit. */
private suspend fun nomMontrable(
    donnees: Donnees,
    id: Long,
): String =
    try {
        val lu = donnees.enregistrements.enregistrement(id)
        lu?.chaine.orEmpty()
    } catch (_: SQLException) {
        ""
    }

/** Faux si Android ne laisse pas commencer, par exemple parce que l'application n'est pas à l'écran. */
fun veillerEnregistrement(contexte: Context): Boolean {
    val service = Intent(contexte, ServiceEnregistrement::class.java)
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            contexte.startForegroundService(service)
        } else {
            contexte.startService(service)
        }
        true
    } catch (_: IllegalStateException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/**
 * Dit pourquoi un enregistrement s'est arrêté, sauf si quelqu'un l'a demandé. Sans le nom de la chaîne : cet avis reste
 * affiché, et un verrou peut se poser après.
 */
suspend fun annoncerFin(
    contexte: Context,
    donnees: Donnees,
    fin: Fin,
) {
    if (fin.cause == CauseFin.ARRETE) return
    val traduit = enLangue(contexte, donnees)
    val garde = if (fin.gardee) " " + traduit.getString(R.string.enregistrement_garde) else ""
    val texte = traduit.getString(texteFin(fin.cause)) + garde
    val avis =
        constructeur(traduit, CANAL_FIN)
            .setContentTitle(traduit.getString(R.string.enregistrement_fini))
            .setContentText(texte)
            .setStyle(Notification.BigTextStyle().bigText(texte))
            .setAutoCancel(true)
            .build()
    contexte.getSystemService(NotificationManager::class.java).notify(AVIS_FIN, avis)
}

/** Dans la langue de la télé si la base ne répond pas : une raison dans une autre langue vaut mieux que rien. */
private suspend fun enLangue(
    contexte: Context,
    donnees: Donnees,
): Context {
    val langue =
        try {
            Langue.depuis(donnees.reglage(LANGUE))
        } catch (_: SQLException) {
            Langue.TELE
        }
    return traduire(contexte, contexte.resources.configuration, langue)
}

/** [nom] vide : inconnu, ou à ne pas montrer. */
private fun avisEnCours(
    contexte: Context,
    nom: String,
): Notification {
    val titre =
        if (nom.isEmpty()) {
            contexte.getString(R.string.enregistrement_en_cours)
        } else {
            contexte.getString(R.string.enregistrement_de, nom)
        }
    val arret = Intent(contexte, ServiceEnregistrement::class.java).setAction(ARRETER)
    val arreter =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(contexte, 0, arret, PendingIntent.FLAG_IMMUTABLE)
        } else {
            PendingIntent.getService(contexte, 0, arret, PendingIntent.FLAG_IMMUTABLE)
        }
    val icone = Icon.createWithResource(contexte, R.drawable.ic_enregistrement)
    val bouton = Notification.Action.Builder(icone, contexte.getString(R.string.enregistrement_arreter), arreter)
    val avis = constructeur(contexte, CANAL_EN_COURS).setContentTitle(titre).setOngoing(true)
    // Sans cela, Android 12 attendrait dix secondes avant de la montrer.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        avis.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    }
    return avis.addAction(bouton.build()).build()
}

/** L'icône et l'ouverture de l'application, communes aux deux avis. Le canal n'existe qu'à partir d'Android 8. */
private fun constructeur(
    contexte: Context,
    canal: String,
): Notification.Builder {
    val constructeur =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            creerCanaux(contexte)
            Notification.Builder(contexte, canal)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(contexte)
        }
    val application = Intent(contexte, MainActivity::class.java)
    return constructeur
        .setSmallIcon(R.drawable.ic_enregistrement)
        .setContentIntent(PendingIntent.getActivity(contexte, 0, application, PendingIntent.FLAG_IMMUTABLE))
}

/** Refaits à chaque fois : c'est rapide, et leur nom suit la langue. */
@RequiresApi(Build.VERSION_CODES.O)
private fun creerCanaux(contexte: Context) {
    val android = contexte.getSystemService(NotificationManager::class.java)
    val enCours = contexte.getString(R.string.enregistrement_canal)
    val fin = contexte.getString(R.string.enregistrement_canal_fin)
    android.createNotificationChannel(
        NotificationChannel(CANAL_EN_COURS, enCours, NotificationManager.IMPORTANCE_LOW),
    )
    android.createNotificationChannel(NotificationChannel(CANAL_FIN, fin, NotificationManager.IMPORTANCE_DEFAULT))
}
