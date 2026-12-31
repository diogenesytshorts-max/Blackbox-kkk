package top.niunaijun.blackboxa.util

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import com.afollestad.materialdialogs.MaterialDialog
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashLogViewer {
    private val CRASH_KEYS = listOf(
        "FATAL EXCEPTION", "AndroidRuntime", "SIGSEGV", "SIGABRT", "SIGBUS",
        "SIGILL", "Fatal signal", "scudo", "Abort message", "tombstone",
        "backtrace", "#00 pc", "#01 pc", "#02 pc", " F DEBUG ",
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
                val sb = StringBuilder()

                val exitInfo = readExitReasons(activity)
                if (exitInfo.isNotBlank()) {
                    sb.append("=== PROCESS EXIT REASONS & TOMBSTONE ===\n")
                    sb.append(exitInfo).append("\n\n")
                }

                val crashBuf = runLogcat(listOf("logcat", "-b", "crash", "-d", "-v", "time", "-t", "150"))
                if (crashBuf.isNotEmpty()) {
                    sb.append("=== CRASH BUFFER (logcat -b crash) ===\n")
                    sb.append(crashBuf.takeLast(80).joinToString("\n")).append("\n\n")
                }

                val lines = runLogcat(listOf("logcat", "-d", "-v", "time", "-t", "2000"))
                    .filter { !it.contains("E/HDmpve") }
                val hits = lines.filter { l ->
                    !l.contains("isDebug:", ignoreCase = true) &&
                        CRASH_KEYS.any { k ->
                            if (k == " E " || k == "E/" || k == " F DEBUG ") l.contains(k)
                            else l.contains(k, ignoreCase = true)
                        }
                }
                if (hits.isNotEmpty()) {
                    sb.append("=== ERROR / CRASH HITS ===\n")
                    sb.append(hits.takeLast(60).joinToString("\n")).append("\n\n")
                }
                sb.append("=== LAST 40 LOGCAT LINES ===\n")
                val tail = lines.takeLast(40)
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
                        message(text = text.take(15000))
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

    private fun runLogcat(cmd: List<String>): List<String> {
        return try {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val lines = mutableListOf<String>()
            BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                while (true) {
                    val l = br.readLine() ?: break
                    lines.add(l)
                }
            }
            proc.waitFor()
            lines
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readExitReasons(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return ""
            val list = am.getHistoricalProcessExitReasons(context.packageName, 0, 12)
            if (list.isEmpty()) return "No exit reasons recorded."
            val df = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
            val sb = StringBuilder()
            var traceShown = false
            for (info in list) {
                val reasonStr = when (info.reason) {
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
                    ApplicationExitInfo.REASON_CRASH -> "CRASH"
                    ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
                    else -> "REASON_${info.reason}"
                }
                sb.append("[${df.format(Date(info.timestamp))}] ${info.processName} pid=${info.pid} $reasonStr status=${info.status}")
                if (!info.description.isNullOrBlank()) sb.append(" desc=${info.description}")
                sb.append("\n")
                if (!traceShown && (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || info.reason == ApplicationExitInfo.REASON_CRASH || info.reason == ApplicationExitInfo.REASON_SIGNALED)) {
                    val trace = try {
                        info.traceInputStream?.use { ins ->
                            val bytes = ins.readBytes()
                            parseTombstoneProto(bytes)
                        } ?: ""
                    } catch (e: Throwable) {
                        "trace read err: ${e.message}"
                    }
                    if (trace.isNotBlank()) {
                        traceShown = true
                        sb.append("--- TOMBSTONE (${info.processName}) ---\n")
                        sb.append(trace).append("\n")
                    }
                }
            }
            sb.toString().trimEnd()
        } catch (e: Throwable) {
            "ExitReasons error: ${e.message}"
        }
    }

    private fun parseTombstoneProto(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val out = mutableListOf<String>()
        walkProto(bytes, 0, bytes.size, 0, out)
        return out.take(140).joinToString("\n")
    }

    private fun readVarint(buf: ByteArray, pos: IntArray, end: Int): Long? {
        var result = 0L
        var shift = 0
        while (pos[0] < end && shift < 64) {
            val b = buf[pos[0]++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        return null
    }

    private fun isPrintableAscii(buf: ByteArray, start: Int, len: Int): Boolean {
        if (len < 2 || len > 512) return false
        for (i in start until start + len) {
            val c = buf[i].toInt() and 0xFF
            if (c != 10 && c != 9 && (c < 32 || c > 126)) return false
        }
        return true
    }

    private fun isHexBuildId(s: String): Boolean {
        if (s.length < 24) return false
        return s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    private fun walkProto(buf: ByteArray, start: Int, end: Int, depth: Int, out: MutableList<String>): Boolean {
        if (depth > 8 || out.size >= 140) return true
        val pos = intArrayOf(start)
        while (pos[0] < end && out.size < 140) {
            val key = readVarint(buf, pos, end) ?: return false
            val field = (key ushr 3).toInt()
            val wire = (key and 7L).toInt()
            if (field <= 0) return false
            when (wire) {
                0 -> {
                    val v = readVarint(buf, pos, end) ?: return false
                    if (depth in 2..4 && (field == 5 || field == 3) && v > 0L && out.isNotEmpty()) {
                        val last = out[out.lastIndex]
                        if (last.contains(".so") || last.contains("(") || field == 5) {
                            val tag = if (field == 5) "rel_pc" else "off"
                            out[out.lastIndex] = "$last [$tag=0x${java.lang.Long.toHexString(v)}]"
                        }
                    }
                }
                1 -> {
                    if (pos[0] + 8 > end) return false
                    pos[0] += 8
                }
                5 -> {
                    if (pos[0] + 4 > end) return false
                    pos[0] += 4
                }
                2 -> {
                    val lenLong = readVarint(buf, pos, end) ?: return false
                    if (lenLong < 0 || lenLong > (end - pos[0])) return false
                    val len = lenLong.toInt()
                    val sStart = pos[0]
                    pos[0] += len
                    val firstByte = if (len > 0) buf[sStart].toInt() and 0xFF else 0
                    val plainText = isPrintableAscii(buf, sStart, len) && firstByte >= 0x20
                    if (!plainText && depth < 8 && len >= 2) {
                        val subOut = mutableListOf<String>()
                        val looksSub = (firstByte and 0x07) in 0..5 && walkProto(buf, sStart, sStart + len, depth + 1, subOut)
                        if (looksSub && subOut.isNotEmpty()) {
                            for (x in subOut) {
                                if (out.size < 140) out.add(x)
                            }
                            continue
                        }
                    }
                    if (isPrintableAscii(buf, sStart, len)) {
                        val s = String(buf, sStart, len, Charsets.UTF_8).trim()
                        if (s.length >= 3 && !isHexBuildId(s)) {
                            out.add(s)
                        }
                    }
                }
                else -> return false
            }
        }
        return pos[0] == end
    }
}
