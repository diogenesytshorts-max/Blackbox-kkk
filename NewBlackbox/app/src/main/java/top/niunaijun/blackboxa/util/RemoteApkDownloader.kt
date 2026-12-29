package top.niunaijun.blackboxa.util

import android.app.Activity
import android.content.Context
import com.afollestad.materialdialogs.MaterialDialog
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object RemoteApkDownloader {

    private const val DOWNLOAD_URL =
        "https://github.com/diogenesytshorts-max/Blackbox-kkk/releases/download/V1/com.pubg.imobile_4.7.0-21730_minAPI21.armeabi-v7a.nodpi._apkmirror.com.apk"

    private const val PREF_NAME = "a_silent_downloader"
    private const val KEY_PROMPTED = "prompted_32bit_v1"
    private const val MIN_APK_BYTES = 1_000_000L

    @Volatile
    private var cancelled = false

    fun promptOnce(activity: Activity, onInstalled: () -> Unit) {
        val prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_PROMPTED, false)) return
        prefs.edit().putBoolean(KEY_PROMPTED, true).apply()
        MaterialDialog(activity).show {
            title(text = "Download 32-bit APK")
            message(text = "GitHub Release se 32-bit APK download karke install karein?\n\n(Baad mein upar ⋮ menu -> 'Download 32-bit APK' se bhi kar sakte hain.)")
            positiveButton(text = "Download & Install") { start(activity, onInstalled) }
            negativeButton(text = "Later")
        }
    }

    fun start(activity: Activity, onInstalled: () -> Unit) {
        cancelled = false
        val dialog = MaterialDialog(activity).apply {
            title(text = "Downloading APK...")
            message(text = "Connecting...")
            cancelable(false)
            negativeButton(text = "Cancel") { cancelled = true }
            show()
        }
        Thread {
            val outFile = File(activity.cacheDir, "remote_32bit.apk")
            try {
                if (outFile.exists()) outFile.delete()
                val conn = openWithRedirects(DOWNLOAD_URL)
                val code = conn.responseCode
                if (code !in 200..299) throw Exception("HTTP $code — check karein repo Public hai aur Release link sahi hai.")
                if ((conn.contentType ?: "").lowercase().contains("text/html")) throw Exception("APK ke bajaye HTML mila. Repo Public rakhein.")
                val total = conn.contentLengthLong
                var downloaded = 0L
                var lastUpdate = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        var n: Int
                        while (input.read(buf).also { n = it } != -1) {
                            if (cancelled) throw Exception("Download cancelled.")
                            output.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate > 250) {
                                lastUpdate = now
                                val mb = downloaded / (1024.0 * 1024.0)
                                val msg = if (total > 0) {
                                    String.format("Downloading: %d%% (%.1f / %.1f MB)", ((downloaded * 100) / total).toInt(), mb, total / (1024.0 * 1024.0))
                                } else {
                                    String.format("Downloading: %.1f MB", mb)
                                }
                                activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) dialog.message(text = msg) }
                            }
                        }
                    }
                }
                conn.disconnect()
                if (outFile.length() < MIN_APK_BYTES) throw Exception("File corrupt ya chhoti hai (${outFile.length()} bytes).")
                val abiErr = AbiHelper.checkCompatibility(activity, outFile.absolutePath)
                if (abiErr != null) throw Exception(abiErr)
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        dialog.title(text = "Installing...")
                        dialog.message(text = "Virtual space (User 0) mein install ho raha hai...")
                    }
                }
                val result = BlackBoxCore.get().installPackageAsUser(outFile, 0)
                var obbPathInfo = ""
                if (result.success && !result.packageName.isNullOrBlank()) {
                    val obbDir = BEnvironment.getExternalObbDir(result.packageName, 0)
                    obbDir.mkdirs()
                    BEnvironment.getExternalDataFilesDir(result.packageName, 0).mkdirs()
                    BEnvironment.getExternalDataCacheDir(result.packageName, 0).mkdirs()
                    obbPathInfo = "\n\nOBB folder:\n${obbDir.absolutePath}"
                }
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        dialog.dismiss()
                        MaterialDialog(activity).show {
                            title(text = if (result.success) "Success" else "Install Failed")
                            message(text = if (result.success) "APK install ho gaya! (${result.packageName})$obbPathInfo" else (result.msg ?: "Unknown error"))
                            positiveButton(text = "OK") { if (result.success) onInstalled() }
                            cancelable(false)
                        }
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        dialog.dismiss()
                        MaterialDialog(activity).show {
                            title(text = "Download Error")
                            message(text = e.message ?: "Unknown error")
                            positiveButton(text = "OK")
                        }
                    }
                }
            } finally {
                if (outFile.exists()) outFile.delete()
            }
        }.start()
    }

    private fun openWithRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(10) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "a-silent-downloader/1.0")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw Exception("Invalid redirect.")
                currentUrl = URL(URL(currentUrl), loc).toString()
            } else {
                return conn
            }
        }
        throw Exception("Too many redirects.")
    }
}
