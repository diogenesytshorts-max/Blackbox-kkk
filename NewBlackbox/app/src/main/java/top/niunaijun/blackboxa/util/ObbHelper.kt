package top.niunaijun.blackboxa.util

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.list.listItems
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

    fun showCopyObbDialog(
        activity: Activity,
        userId: Int,
        onNeedFilePicker: () -> Unit
    ) {
        val packages = try {
            BlackBoxCore.get().getInstalledPackages(0, userId)
        } catch (e: Exception) {
            emptyList()
        }

        if (packages.isNullOrEmpty()) {
            MaterialDialog(activity).show {
                title(text = "No Apps Found")
                message(text = "Pehle User $userId mein koi app install/clone karein, phir OBB copy karein.")
                positiveButton(text = "OK")
            }
            return
        }

        val pm = activity.packageManager
        val labels = packages.map { pkg ->
            val appName = try {
                pkg.applicationInfo?.loadLabel(pm)?.toString() ?: pkg.packageName
            } catch (_: Exception) {
                pkg.packageName
            }
            "$appName (${pkg.packageName})"
        }

        MaterialDialog(activity).show {
            title(text = "Select App for OBB Copy")
            listItems(items = labels) { _, index, _ ->
                val pkgName = packages[index].packageName
                tryAutoCopyOrPick(activity, pkgName, userId, onNeedFilePicker)
            }
            negativeButton(text = "Cancel")
        }
    }

    private fun tryAutoCopyOrPick(
        activity: Activity,
        pkgName: String,
        userId: Int,
        onNeedFilePicker: () -> Unit
    ) {
        val realObbDir = File(
            Environment.getExternalStorageDirectory(),
            "Android/obb/$pkgName"
        )
        val obbFiles = try {
            if (realObbDir.exists() && realObbDir.isDirectory) {
                realObbDir.listFiles { f -> f.isFile && f.name.endsWith(".obb", ignoreCase = true) }
                    ?.toList()
                    ?: emptyList()
            } else {
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }

        if (obbFiles.isNotEmpty()) {
            val totalMb = obbFiles.sumOf { it.length() } / (1024.0 * 1024.0)
            val names = obbFiles.joinToString("\n") { "• ${it.name}" }
            MaterialDialog(activity).show {
                title(text = "OBB Found!")
                message(
                    text = String.format(
                        "Phone ke Android/obb/%s mein %d file(s) mili (%.1f MB):\n\n%s\n\nCopy karein virtual space (User %d) mein?",
                        pkgName, obbFiles.size, totalMb, names, userId
                    )
                )
                positiveButton(text = "Copy OBB") {
                    copyFilesList(activity, pkgName, userId, obbFiles)
                }
                neutralButton(text = "Pick File") {
                    launchPicker(pkgName, userId, onNeedFilePicker)
                }
                negativeButton(text = "Cancel")
            }
        } else {
            MaterialDialog(activity).show {
                title(text = "OBB Folder Restricted / Empty")
                message(
                    text = "Android ne /Android/obb/$pkgName ko direct read karne se roka ya wahan .obb file nahi mili.\n\nKya aap file picker se .obb file manually select karke copy karna chahte hain?"
                )
                positiveButton(text = "Pick .obb File") {
                    launchPicker(pkgName, userId, onNeedFilePicker)
                }
                negativeButton(text = "Cancel")
            }
        }
    }

    private fun launchPicker(
        pkgName: String,
        userId: Int,
        onNeedFilePicker: () -> Unit
    ) {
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
                message(text = "Selected file: $displayName\n\nSirf .obb extension wali file select karein.")
                positiveButton(text = "OK")
            }
            return
        }

        copyStreamToVirtualObb(activity, pkgName, userId, displayName, fileSize) {
            activity.contentResolver.openInputStream(uri)
                ?: throw Exception("File open nahi ho saki.")
        }
    }

    private fun copyFilesList(
        activity: Activity,
        pkgName: String,
        userId: Int,
        files: List<File>
    ) {
        val destDir = BEnvironment.getExternalObbDir(pkgName, userId)
        destDir.mkdirs()
        BEnvironment.getExternalDataFilesDir(pkgName, userId).mkdirs()
        BEnvironment.getExternalDataCacheDir(pkgName, userId).mkdirs()

        val totalBytes = files.sumOf { it.length() }
        if (destDir.usableSpace < totalBytes + 20_000_000L) {
            MaterialDialog(activity).show {
                title(text = "Storage Full")
                message(text = "Free space kam hai. Kam se kam ${(totalBytes / (1024 * 1024)) + 50} MB free chahiye.")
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
                                if (cancelled) {
                                    dst.delete()
                                    throw Exception("Copy cancelled.")
                                }
                                output.write(buf, 0, n)
                                copiedAll += n
                                val now = System.currentTimeMillis()
                                if (now - lastUpdate > 250) {
                                    lastUpdate = now
                                    val msg = formatProgress(src.name, copiedAll, totalBytes)
                                    activity.runOnUiThread {
                                        if (!activity.isFinishing && !activity.isDestroyed) {
                                            dialog.message(text = msg)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val summary = files.joinToString("\n") {
                    String.format("• %s (%.1f MB)", it.name, it.length() / (1024.0 * 1024.0))
                }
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
                message(text = "Free space kam hai. Kam se kam ${(totalBytes / (1024 * 1024)) + 50} MB free chahiye.")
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
                            if (cancelled) {
                                dst.delete()
                                throw Exception("Copy cancelled.")
                            }
                            output.write(buf, 0, n)
                            copied += n
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate > 250) {
                                lastUpdate = now
                                val msg = formatProgress(fileName, copied, totalBytes)
                                activity.runOnUiThread {
                                    if (!activity.isFinishing && !activity.isDestroyed) {
                                        dialog.message(text = msg)
                                    }
                                }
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
            val pct = ((done * 100) / total).toInt()
            val mbTotal = total / (1024.0 * 1024.0)
            String.format("%s\n%d%% (%.1f / %.1f MB)", name, pct, mbDone, mbTotal)
        } else {
            String.format("%s\n%.1f MB copied", name, mbDone)
        }
    }
}
