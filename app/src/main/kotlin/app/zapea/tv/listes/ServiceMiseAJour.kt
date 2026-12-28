package app.zapea.tv.listes

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import app.zapea.coeur.listes.HEURE_MS
import app.zapea.tv.Zapea
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

const val TRAVAIL_MISE_A_JOUR = 1

/** Réveillé par Android chaque heure quand il y a du réseau, même si l'application est fermée. */
class ServiceMiseAJour : JobService() {
    private var travail: Job? = null

    override fun onStartJob(parametres: JobParameters): Boolean {
        val application = application as Zapea
        travail =
            application.portee.launch {
                try {
                    application.services.misesAJour.rattraper(lie = true)
                    application.services.guides.rattraper(lie = true)
                } finally {
                    jobFinished(parametres, false)
                }
            }
        return true
    }

    /** Arrête le téléchargement avec lui, sauf s'il avait été demandé par quelqu'un. */
    override fun onStopJob(parametres: JobParameters): Boolean {
        travail?.cancel()
        return true
    }
}

/** À refaire après un redémarrage de l'appareil : l'ouverture de l'application s'en charge. */
fun programmerMisesAJour(contexte: Context) {
    val android = contexte.getSystemService(JobScheduler::class.java)
    if (android.getPendingJob(TRAVAIL_MISE_A_JOUR) != null) return
    val service = ComponentName(contexte, ServiceMiseAJour::class.java)
    val reglage = JobInfo.Builder(TRAVAIL_MISE_A_JOUR, service).setPeriodic(HEURE_MS)
    android.schedule(reglage.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
}
