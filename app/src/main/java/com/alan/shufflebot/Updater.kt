package com.alan.shufflebot

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Atualização pelo próprio app: confere a última versão publicada no GitHub, baixa e manda instalar. */
object Updater {
    private const val REPO = "aniwah2/shuffle-bot"
    const val APK_URL = "https://github.com/$REPO/releases/latest/download/ShuffleBot.apk"

    /** Número da última versão publicada (build-N → N), ou null se não conseguiu conferir. */
    fun latestBuild(): Int? = try {
        val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        val txt = c.inputStream.bufferedReader().use { it.readText() }
        c.disconnect()
        JSONObject(txt).optString("tag_name").removePrefix("build-").toIntOrNull()
    } catch (e: Exception) { null }

    fun currentBuild(ctx: Context): Int =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
            ?.removePrefix("build-")?.toIntOrNull() ?: 0

    /** Baixa o APK e entrega para o instalador do Android (que pede a confirmação). Chamar fora da thread principal. */
    fun downloadAndInstall(ctx: Context, progress: (String) -> Unit): String? = try {
        val c = URL(APK_URL).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 30_000; c.instanceFollowRedirects = true
        val total = c.contentLengthLong
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        val id = pi.createSession(params)
        pi.openSession(id).use { session ->
            session.openWrite("ShuffleBot.apk", 0, if (total > 0) total else -1).use { out ->
                c.inputStream.use { inp ->
                    val buf = ByteArray(64 * 1024); var done = 0L; var last = 0L
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0 && done - last > total / 20) { last = done; progress("Baixando… ${done * 100 / total}%") }
                    }
                    session.fsync(out)
                }
            }
            val intent = Intent(ctx, InstallReceiver::class.java)
            val pending = PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
        c.disconnect()
        null
    } catch (e: Exception) { "não consegui baixar (${e.javaClass.simpleName})" }
}

/** Recebe a resposta do instalador: abre a tela de confirmação do Android ou avisa o que aconteceu. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (val st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { ctx.startActivity(confirm) }
            }
            PackageInstaller.STATUS_SUCCESS -> Toast.makeText(ctx, "Shuffle Bot atualizado!", Toast.LENGTH_LONG).show()
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "erro $st"
                Toast.makeText(ctx, "Não instalou: $msg. Abrindo o link para baixar…", Toast.LENGTH_LONG).show()
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.APK_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
    }
}
