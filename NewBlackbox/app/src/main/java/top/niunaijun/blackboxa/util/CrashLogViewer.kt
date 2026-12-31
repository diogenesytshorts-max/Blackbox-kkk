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
        "SIGILL", "Abort message", "tombstone", "backtrace", " F DEBUG ",
        "*** *** ***", "UnsatisfiedLinkError", "SecurityException",
        "NullPointerException", "OutOfMemoryError", "NameNotFoundException",
        "Force finishing", "dlopen failed", "System.err", "MundoBridge",
        "CrashKit", "UE4", " E ", "E/"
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
                val proc = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "2000")
                    .redirectErrorStream(true)
                    .start()
                val lines = mutableListOf<String>()
                BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                    while (true) {
                        val l = br.readLine() ?: break
                        if (!l.contains("E/HDmpve")) {
                            lines.add(l)
                        }
                    }
                }
                proc.waitFor()
                val hits = lines.filter { l ->
                    !l.contains("isDebug:", ignoreCase = true) &&
                        CRASH_KEYS.any { k ->
                            if (k == " E " || k == "E/" || k == " F DEBUG ") l.contains(k)
                            else l.contains(k, ignoreCase = true)
                        }
                }
                val sb = StringBuilder()
                if (hits.isNotEmpty()) {
                    sb.append("=== ERROR / CRASH HITS ===\n")
                    sb.append(hits.takeLast(80).joinToString("\n"))
                    sb.append("\n\n")
                }
                sb.append("=== LAST 60 LOGCAT LINES ===\n")
                val tail = lines.takeLast(60)
                sb.append(if (tail.isEmpty()) "No log lines found." else tail.joinToString("\n"))
                sb.toString()
            } catch (e: Exception) {
                "Log read error: ${e.message}"
            }

            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    loading.dismiss()
                    MaterialDialog(activity).show {
                        title(text = "Last Crash Log")
                        message(text = text.takeLast(12000))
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
