package top.niunaijun.blackboxa.util

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import com.afollestad.materialdialogs.MaterialDialog
import java.io.BufferedReader
import java.io.InputStreamReader

object CrashLogViewer {

    private val CRASH_KEYS = listOf(
        "FATAL EXCEPTION", "AndroidRuntime", "SIGSEGV", "SIGABRT", "SIGBUS",
        "SIGILL", "Abort message", "tombstone", "backtrace", "DEBUG",
        "UnsatisfiedLinkError", "SecurityException", "NullPointerException",
        "OutOfMemoryError", "NameNotFoundException", "Force finishing",
        "Process .* died", "killed", "has died", "dlopen failed"
    )

    fun show(activity: Activity) {
        val loading = MaterialDialog(activity).apply {
            title(text = "Reading Crash Log...")
            message(text = "Please wait...")
            cancelable(false)
            show()
        }

        Thread {
            val text = try {
                val proc = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "1500")
                    .redirectErrorStream(true)
                    .start()
                val lines = mutableListOf<String>()
                BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                    var line: String?
                    while (br.readLine().also { line = it } != null) {
                        if (line != null && !line.contains("E/HDmpve")) {
                            lines.add(line)
                        }
                    }
                }
                proc.waitFor()
                val hits = lines.filter { l ->
                    CRASH_KEYS.any { k -> l.contains(k, ignoreCase = true) }
                }
                val chosen = if (hits.isNotEmpty()) hits.takeLast(120) else lines.takeLast(100)
                if (chosen.isEmpty()) "No crash lines found." else chosen.joinToString("\n")
            } catch (e: Exception) {
                "Log read error: ${e.message}"
            }

            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    loading.dismiss()
                    MaterialDialog(activity).show {
                        title(text = "Last Crash Log (Filtered)")
                        message(text = text.takeLast(7000))
                        positiveButton(text = "Copy") {
                            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("crash_log", text))
                            Toast.makeText(activity, "Log copied!", Toast.LENGTH_SHORT).show()
                        }
                        neutralButton(text = "Clear") {
                            try {
                                ProcessBuilder("logcat", "-c").start()
                                Toast.makeText(activity, "Logs cleared", Toast.LENGTH_SHORT).show()
                            } catch (_: Exception) {
                            }
                        }
                        negativeButton(text = "Close")
                    }
                }
            }
        }.start()
    }
}
