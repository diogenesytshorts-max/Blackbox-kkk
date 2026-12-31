package top.niunaijun.blackboxa.util

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import com.afollestad.materialdialogs.MaterialDialog
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream

object ObbHelper {

    @Volatile
    private var cancelled = false

    @Volatile
    var pendingPackageName: String? = null

    @Volatile
    var pendingUserId: Int = 0

    private val OBB_GAME_HINTS = listOf(
        "pubg", "imobile", "ig", "krmobile", "rekoo", "vng",
        "tencent", "freefire", "activision", "krafton", "mihoyo", "hoyoverse", "gameloft"
    )

    fun shouldOfferObbOnInstall(activity: Activity, pkgName: String, userId: Int): Boolean {
        val dirs = listOf(
            File(Environment.getExternalStorageDirectory(), "Android/obb/$pkgName"),
            File("/storage/emulated/0/Android/obb/$pkgName"),
            File("/sdcard/Android/obb/$pkgName")
        )
        if (dirs.any { try { it.exists() } catch (_: Exception) { false } }) return true
        val lower = pkgName.lowercase()
        if (OBB_GAME_HINTS.any { lower.contains(it) }) return true
        try {
            val info = BlackBoxCore.get().getPackageInfo(pkgName, 0)?.applicationInfo
                ?: activity.packageManager.getApplicationInfo(pkgName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && info.category == ApplicationInfo.CATEGORY_GAME) {
                return true
            }
            val src = info.sourceDir
            if (!src.isNullOrBlank() && File(src).length() > 40L * 1024L * 1024L) return true
        } catch (_: Exception) {}
        return false
    }

    fun copyObbForApp(
        activity: Activity,
        pkgName: String,
        userId: Int,
        autoCopyIfFound: Boolean = false,
        onNeedFilePicker: () -> Unit
    ) {
        val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }

        val candidateDirs = listOf(
            File(Environment.getExternalStorageDirectory(), "Android/obb/$pkgName"),
            File("/storage/emulated/0/Android/obb/$pkgName"),
            File("/sdcard/Android/obb/$pkgName")
        ).distinctBy { it.absolutePath }

        val foundFiles = linkedMapOf<String, File>()
        var anyDirExists = false
        var anyDirReadable = false
        var listReturnedNull = false

        for (dir in candidateDirs) {
            try {
                if (dir.exists()) {
                    anyDirExists = true
                    if (dir.canRead()) anyDirReadable = true
                    val listed = dir.listFiles()
                    if (listed == null) {
                        listReturnedNull = true
                    } else {
                        for (f in listed) {
                            if (f.isFile && f.name.endsWith(".obb", ignoreCase = true) && f.length() > 0) {
                                foundFiles[f.name] = f
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        // Direct filename probe using installed virtual package versionCode (works even if listFiles() is blocked on some ROMs)
        var probedName = ""
        try {
            val info = BlackBoxCore.get().getPackageInfo(pkgName, 0)
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info?.longVersionCode ?: 0L
            } else {
                @Suppress("DEPRECATION")
                (info?.versionCode ?: 0).toLong()
            }
            if (vCode > 0) {
                for (prefix in listOf("main", "patch")) {
                    val fname = "$prefix.$vCode.$pkgName.obb"
                    if (prefix == "main") probedName = fname
                    for (dir in candidateDirs) {
                        val f = File(dir, fname)
                        try {
                            if (f.exists() && f.canRead() && f.length() > 0) {
                                foundFiles[f.name] = f
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        val obbFiles = foundFiles.values.toList()
        if (obbFiles.isNotEmpty()) {
            if (autoCopyIfFound) {
                val destDir = BEnvironment.getExternalObbDir(pkgName, userId)
                val allAlreadyCopied = obbFiles.all { src ->
                    val existing = File(destDir, src.name)
                    existing.exists() && existing.length() == src.length()
                }
                if (!allAlreadyCopied) {
                    copyFilesList(activity, pkgName, userId, obbFiles)
                    return
                }
            }
            val totalMb = obbFiles.sumOf { it.length() } / (1024.0 * 1024.0)
            val names = obbFiles.joinToString("\n") { "• ${it.name}" }
            MaterialDialog(activity).show {
                title(text = "OBB Found!")
                message(
                    text = String.format(
                        "Android/obb/%s mein %d file(s) mili (%.1f MB):\n\n%s\n\nVirtual space (User %d) mein copy karein?",
                        pkgName, obbFiles.size, totalMb, names, userId
                    )
                )
                positiveButton(text = "Copy Now") {
                    copyFilesList(activity, pkgName, userId, obbFiles)
                }
                neutralButton(text = "Pick File") {
                    launchPicker(pkgName, userId, onNeedFilePicker)
                }
                negativeButton(text = "Cancel")
            }
            return
        }

        val diag = buildString {
            append("Auto-scan ko .obb file read karne ko nahi mili.\n\n")
            append("• All Files Access: ").append(if (hasAllFiles) "ON" else "OFF").append("\n")
            append("• Folder exists: ").append(if (anyDirExists) "YES" else "NO").append("\n")
            append("• Folder readable: ").append(if (anyDirReadable) "YES" else "NO").append("\n")
            append("• Android blocked listing: ").append(if (listReturnedNull) "YES" else "NO").append("\n")
            if (probedName.isNotEmpty()) {
                append("• Checked: ").append(probedName).append("\n")
            }
            append("\nAndroid 13/14+ aksar direct /Android/obb/ read block kar deta hai. Neeche 'Pick .obb File' se seedha file select karein.")
        }

        MaterialDialog(activity).show {
            title(text = "OBB Auto-Scan Status")
            message(text = diag)
            positiveButton(text = "Pick .obb File") {
                launchPicker(pkgName, userId, onNeedFilePicker)
            }
            if (!hasAllFiles && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                neutralButton(text = "Allow Storage") {
                    try {
                        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                            data = Uri.parse("package:${activity.packageName}")
                        }
                        activity.startActivity(intent)
                    } catch (_: Exception) {
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }
            }
            negativeButton(text = "Cancel")
        }
    }

    private fun launchPicker(pkgName: String, userId: Int, onNeedFilePicker: () -> Unit) {
        pendingPackageName = pkgName
        pendingUserId = userId
        onNeedFilePicker()
    }

    fun buildPickerIntent(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
    }

    fun handlePickedUri(activity: Activity, uri: Uri) {
        val pkgName = pendingPackageName ?: return
        val userId = pendingUserId
        pendingPackageName = null

        var displayName = "main.obb"
        var fileSize = -1L
        try {
            activity.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        val n = c.getString(nameIdx)
                        if (!n.isNullOrBlank()) displayName = n
                    }
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0) fileSize = c.getLong(sizeIdx)
                }
            }
        } catch (_: Exception) {
        }

        if (!displayName.endsWith(".obb", ignoreCase = true)) {
            MaterialDialog(activity).show {
                title(text = "Not an OBB File")
                message(text = "Selected: $displayName\n\nSirf .obb file select karein.")
                positiveButton(text = "OK")
            }
            return
        }

        copyStreamToVirtualObb(activity, pkgName, userId, displayName, fileSize) {
            activity.contentResolver.openInputStream(uri)
                ?: throw Exception("File open nahi ho saki.")
        }
    }

    private fun copyFilesList(activity: Activity, pkgName: String, userId: Int, files: List<File>) {
        val destDir = BEnvironment.getExternalObbDir(pkgName, userId)
        destDir.mkdirs()
        BEnvironment.getExternalDataFilesDir(pkgName, userId).mkdirs()
        BEnvironment.getExternalDataCacheDir(pkgName, userId).mkdirs()
        val totalBytes = files.sumOf { it.length() }
        if (destDir.usableSpace < totalBytes + 20_000_000L) {
            MaterialDialog(activity).show {
                title(text = "Storage Full")
                message(text = "Kam se kam ${(totalBytes / (1024 * 1024)) + 50} MB free space chahiye.")
                positiveButton(text = "OK")
            }
            return
        }
        cancelled = false
        val dialog = MaterialDialog(activity).apply {
            title(text = "Copying OBB...")
            message(text = "Starting...")
            cancelable(false)
            negativeButton(text = "Cancel") { cancelled = true }
            show()
        }
        Thread {
            try {
                var copiedAll = 0L
                var lastUpdate = 0L
                for (src in files) {
                    val dst = File(destDir, src.name)
                    if (dst.exists()) dst.delete()
                    FileInputStream(src).use { input ->
                        FileOutputStream(dst).use { output ->
                            val buf = ByteArray(64 * 1024)
                            var n: Int
                            while (input.read(buf).also { n = it } != -1) {
                                if (cancelled) { dst.delete(); throw Exception("Copy cancelled.") }
                                output.write(buf, 0, n)
                                copiedAll += n
                                val now = System.currentTimeMillis()
                                if (now - lastUpdate > 250) {
                                    lastUpdate = now
                                    val msg = formatProgress(src.name, copiedAll, totalBytes)
                                    activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) dialog.message(text = msg) }
                                }
                            }
                        }
                    }
                }
                val summary = files.joinToString("\n") { String.format("• %s (%.1f MB)", it.name, it.length() / (1024.0 * 1024.0)) }
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        dialog.dismiss()
                        MaterialDialog(activity).show {
                            title(text = "OBB Copied!")
                            message(text = "$summary\n\nDestination:\n${destDir.absolutePath}")
                            positiveButton(text = "OK")
                        }
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        dialog.dismiss()
                        MaterialDialog(activity).show {
                            title(text = "Copy Failed")
                            message(text = e.message ?: "Unknown error")
                            positiveButton(text = "OK")
                        }
                    }
                }
            }
        }.start()
    }

    private fun copyStreamToVirtualObb(
        activity: Activity,
        pkgName: String,
        userId: Int,
        fileName: String,
        totalBytes: Long,
        openStream: () -> InputStream
    ) {
        val destDir = BEnvironment.getExternalObbDir(pkgName, userId)
        destDir.mkdirs()
        BEnvironment.getExternalDataFilesDir(pkgName, userId).mkdirs()
        BEnvironment.getExternalDataCacheDir(pkgName, userId).mkdirs()
        if (totalBytes > 0 && destDir.usableSpace < totalBytes + 20_000_000L) {
            MaterialDialog(activity).show {
                title(text = "Storage Full")
                message(text = "Kam se kam ${(totalBytes / (1024 * 1024)) + 50} MB free space chahiye.")
                positiveButton(text = "OK")
            }
            return
        }
        cancelled = false
        val dialog = MaterialDialog(activity).apply {
            title(text = "Copying OBB...")
            message(text = "Copying $fileName...")
            cancelable(false)
            negativeButton(text = "Cancel") { cancelled = true }
            show()
        }
        Thread {
            val dst = File(destDir, fileName)
            try {
                if (dst.exists()) dst.delete()
                var copied = 0L
                var lastUpdate = 0L
                openStream().use { input ->
                    FileOutputStream(dst).use { output ->
                        val buf = ByteArray(64 * 1024)
                        var n: Int
                        while (input.read(buf).also { n = it } != -1) {
                            if (cancelled) { dst.delete(); throw Exception("Copy cancelled.") }
                            output.write(buf, 0, n)
                            copied += n
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate > 250) {
                                lastUpdate = now
                                val msg = formatProgress(fileName, copied, totalBytes)
                                activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) dialog.message(text = msg) }
                            }
                        }
                    }
                }
                val sizeMb = dst.length() / (1024.0 * 1024.0)
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        dialog.dismiss()
                        MaterialDialog(activity).show {
                            title(text = "OBB Copied!")
                            message(text = String.format("• %s (%.1f MB)\n\nDestination:\n%s", fileName, sizeMb, destDir.absolutePath))
                            positiveButton(text = "OK")
                        }
                    }
                }
            } catch (e: Exception) {
                if (dst.exists() && cancelled) dst.delete()
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        dialog.dismiss()
                        MaterialDialog(activity).show {
                            title(text = "Copy Failed")
                            message(text = e.message ?: "Unknown error")
                            positiveButton(text = "OK")
                        }
                    }
                }
            }
        }.start()
    }

    private fun formatProgress(name: String, done: Long, total: Long): String {
        val mbDone = done / (1024.0 * 1024.0)
        return if (total > 0) {
            String.format("%s\n%d%% (%.1f / %.1f MB)", name, ((done * 100) / total).toInt(), mbDone, total / (1024.0 * 1024.0))
        } else {
            String.format("%s\n%.1f MB copied", name, mbDone)
        }
    }
}
