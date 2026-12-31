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
import top.niunaijun.blackbox.core.env.BEnvironment
import java.io.BufferedReader
import java.io.File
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

                val virtualDiag = readVirtualDiagnostics(activity)
                if (virtualDiag.isNotBlank()) {
                    sb.append("=== VIRTUAL OBB & CRASH FILES ===\n")
                    sb.append(virtualDiag).append("\n\n")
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
                    sb.append(hits.takeLast(50).joinToString("\n")).append("\n\n")
                }
                sb.append("=== LAST 35 LOGCAT LINES ===\n")
                val tail = lines.takeLast(35)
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

    private fun readVirtualDiagnostics(context: Context): String {
        val sb = StringBuilder()
        try {
            val obbDir = BEnvironment.getExternalObbDir("com.pubg.imobile", 0)
            val obbFiles = obbDir.listFiles()?.toList() ?: emptyList()
            sb.append("OBB dir: ").append(obbDir.absolutePath).append(" (files=").append(obbFiles.size).append(")\n")
            for (f in obbFiles.take(5)) {
                sb.append(String.format(Locale.US, "  - %s (%.1f MB)\n", f.name, f.length() / (1024.0 * 1024.0)))
            }
        } catch (e: Throwable) {
            sb.append("OBB check err: ").append(e.message).append("\n")
        }

        try {
            val extRoot = runCatching {
                val f = BEnvironment.getExternalDataFilesDir("com.pubg.imobile", 0)
                f.parentFile ?: f
            }.getOrNull()
            val roots = listOfNotNull(
                runCatching { context.getDir("data_anon", Context.MODE_PRIVATE) }.getOrNull(),
                extRoot
            ).filter { it.exists() }

            val ue4Log = roots.flatMap { root ->
                root.walkTopDown().maxDepth(8).filter { f ->
                    f.isFile && f.name.equals("ShadowTrackerExtra.log", ignoreCase = true)
                }
            }.firstOrNull()

            if (ue4Log != null && ue4Log.exists()) {
                val tailLines = readLastLinesOfFile(ue4Log, 70)
                if (tailLines.isNotBlank()) {
                    sb.append("\n=== UE4 ENGINE LOG (ShadowTrackerExtra.log) ===\n")
                    sb.append(tailLines).append("\n")
                }
            }

            val candidates = mutableListOf<File>()
            var scanned = 0
            for (root in roots) {
                for (f in root.walkTopDown().maxDepth(9)) {
                    if (++scanned > 3000) break
                    if (!f.isFile || f.length() <= 0L) continue
                    val p = f.absolutePath.lowercase(Locale.US)
                    if (p.contains("crash") || p.contains("bugly") || p.contains("tomb") ||
                        p.contains("record") || p.contains("exp") || p.contains("dump") ||
                        p.endsWith(".log") || p.endsWith(".txt") || p.endsWith(".dmp") ||
                        p.contains("ue4")
                    ) {
                        candidates.add(f)
                    }
                }
            }
            val recent = candidates.sortedByDescending { it.lastModified() }.take(14)
            sb.append("Recent crash/log files (").append(recent.size).append("):\n")
            val df = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
            for (f in recent) {
                sb.append("  * [").append(df.format(Date(f.lastModified()))).append("] ")
                    .append(f.name).append(" (").append(f.length()).append(" B) -> ")
                    .append(f.parentFile?.name ?: "").append("\n")
            }

            var shownContent = 0
            for (f in recent) {
                if (shownContent >= 4) break
                if (f.name.equals("ShadowTrackerExtra.log", ignoreCase = true)) continue
                if (f.length() > 5 * 1024 * 1024) continue
                val snippet = extractReadableCrashLines(f)
                if (snippet.isNotBlank()) {
                    shownContent++
                    sb.append("--- FILE: ").append(f.name).append(" ---\n")
                    sb.append(snippet).append("\n")
                }
            }
        } catch (e: Throwable) {
            sb.append("File scan err: ").append(e.message).append("\n")
        }
        return sb.toString().trimEnd()
    }

    private fun readLastLinesOfFile(file: File, maxLines: Int): String {
        return try {
            val lines = mutableListOf<String>()
            file.bufferedReader().use { br ->
                while (true) {
                    val l = br.readLine() ?: break
                    if (l.isNotBlank()) lines.add(l)
                }
            }
            lines.takeLast(maxLines).joinToString("\n")
        } catch (e: Throwable) {
            "Read error: ${e.message}"
        }
    }

    private fun extractReadableCrashLines(file: File): String {
        return try {
            val raw = file.inputStream().use { ins ->
                val max = 262144
                val buf = ByteArray(max)
                var total = 0
                while (total < max) {
                    val n = ins.read(buf, total, max - total)
                    if (n <= 0) break
                    total += n
                }
                buf.copyOf(total)
            }
            val sb = StringBuilder()
            val cur = StringBuilder()
            for (b in raw) {
                val c = b.toInt() and 0xFF
                if (c == 10 || c == 13) {
                    if (cur.length >= 4) sb.append(cur).append('\n')
                    cur.setLength(0)
                } else if (c in 32..126 || c == 9) {
                    cur.append(c.toChar())
                } else {
                    if (cur.length >= 8) sb.append(cur).append('\n')
                    cur.setLength(0)
                }
            }
            if (cur.length >= 4) sb.append(cur).append('\n')
            val allLines = sb.toString().lines().filter { it.isNotBlank() }
            if (allLines.isEmpty()) return ""
            val interesting = allLines.filter { l ->
                val lo = l.lowercase(Locale.US)
                lo.contains(".so") || lo.contains("scudo") || lo.contains("sig") ||
                    lo.contains("abort") || lo.contains("fatal") || lo.contains("error") ||
                    lo.contains("#0") || lo.contains("backtrace") || lo.contains("stack") ||
                    lo.contains("crash") || lo.contains("0x")
            }
            val picked = if (interesting.isNotEmpty()) interesting.take(35) else allLines.takeLast(25)
            picked.joinToString("\n")
        } catch (_: Throwable) {
            ""
        }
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
