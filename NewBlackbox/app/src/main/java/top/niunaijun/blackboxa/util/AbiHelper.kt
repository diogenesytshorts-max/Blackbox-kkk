package top.niunaijun.blackboxa.util

import android.content.Context
import android.net.Uri
import android.os.Process
import android.webkit.URLUtil
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

object AbiHelper {

    fun is64Bit(): Boolean = Process.is64Bit()

    fun archLabel(): String = if (is64Bit()) "64-bit" else "32-bit"

    /**
     * Checks whether the target APK (file path, content URI, or installed package name)
     * contains native libs compatible with this build of a silent.
     * Returns a user-facing error message on mismatch, or null if compatible/unknown.
     */
    fun checkCompatibility(context: Context, source: String): String? {
        return try {
            val abis = detectAbis(context, source)
            if (abis.isEmpty()) return null // pure Java/Kotlin APK works on both

            val has64 = abis.contains("arm64-v8a")
            val has32 = abis.contains("armeabi-v7a")

            if (is64Bit() && !has64 && has32) {
                "Ye 32-bit (armeabi-v7a) APK hai! Isse chalane ke liye 'a silent (32-bit)' app use karein."
            } else if (!is64Bit() && !has32 && has64) {
                "Ye 64-bit (arm64-v8a) APK hai! Isse chalane ke liye 'a silent (64-bit)' app use karein."
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun detectAbis(context: Context, source: String): Set<String> {
        val found = mutableSetOf<String>()
        if (URLUtil.isValidUrl(source)) {
            val uri = Uri.parse(source)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ZipInputStream(stream).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (name.startsWith("lib/arm64-v8a/")) found.add("arm64-v8a")
                        else if (name.startsWith("lib/armeabi-v7a/")) found.add("armeabi-v7a")
                        if (found.size == 2) break
                        entry = zis.nextEntry
                    }
                }
            }
            return found
        }

        val apkFile = File(source)
        val pathToRead = if (apkFile.exists()) {
            apkFile.absolutePath
        } else {
            context.packageManager.getApplicationInfo(source, 0).sourceDir
        }

        ZipFile(pathToRead).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                if (name.startsWith("lib/arm64-v8a/")) found.add("arm64-v8a")
                else if (name.startsWith("lib/armeabi-v7a/")) found.add("armeabi-v7a")
                if (found.size == 2) break
            }
        }
        return found
    }
}
