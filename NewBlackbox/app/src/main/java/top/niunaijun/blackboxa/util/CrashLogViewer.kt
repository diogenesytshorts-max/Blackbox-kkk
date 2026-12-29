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

    private val KEYWORDS = listOf(
        "FATAL", "AndroidRuntime", "SIGSEGV", "SIGABRT", "DEBUG",
        "libc", "Exception", "Error", "UnsatisfiedLink", "SecurityException",
        "BlackBox", "BActivity", "IOCore", "crash", "died", "kill"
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
                val proc = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "500")
                    .redirectErrorStream(true)
                    .start()
                val lines = mutableListOf<String>()
                BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                    var line: String?
                    while (br.readLine().also { line = it } != null) {
                        line?.let { lines.add(it) }
                    }
                }
                proc.waitFor()
                val filtered = lines.filter { l -> KEYWORDS.any { k -> l.contains(k, ignoreCase = true) } }
                val out = if (filtered.isNotEmpty()) filtered.takeLast(120) else lines.takeLast(100)
                if (out.isEmpty()) "No logs found yet. App crash hone ke turant baad yahan check karein."
                else out.joinToString("\n")
            } catch (e: Exception) {
                "Log read error: ${e.message}"
            }

            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    loading.dismiss()
                    MaterialDialog(activity).show {
                        title(text = "Last Crash Log")
                        message(text = text.take(8000))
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
