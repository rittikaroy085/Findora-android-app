package com.teamnebula.findora
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks the GitHub release for a newer build and installs it. Only talks to github.com; no photo data is sent. */
object Updater {
    private const val BASE = "https://github.com/rittikaroy085/Findora-android-app/releases/latest/download/"

    private fun open(name: String): HttpURLConnection =
        (URL(BASE + name).openConnection() as HttpURLConnection).apply { connectTimeout = 10000; readTimeout = 20000; instanceFollowRedirects = true }

    /** Build number of the newest release, or null if it could not be read. */
    fun remoteCode(): Int? = try {
        open("version.json").inputStream.use { JSONObject(it.bufferedReader().readText()).getInt("code") }
    } catch (_: Throwable) { null }

    fun download(ctx: Context, onProgress: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "Findora.apk"); val tmp = File(dir, "Findora.apk.part")
        tmp.delete(); out.delete()
        val c = open("Findora.apk")
        val total = c.contentLengthLong
        c.inputStream.use { i ->
            tmp.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var read = 0L; var last = -1
                while (true) {
                    val r = i.read(buf); if (r < 0) break
                    o.write(buf, 0, r); read += r
                    if (total > 0) { val p = (read * 100 / total).toInt(); if (p != last) { last = p; onProgress(p) } }
                }
            }
        }
        if (!tmp.renameTo(out)) throw IllegalStateException("Could not save the update")
        return out
    }

    /** False means Android first needs you to allow installs from Findora; we open that settings page. */
    fun install(ctx: Context, f: File): Boolean {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
