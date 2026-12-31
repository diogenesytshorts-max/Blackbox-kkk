package top.niunaijun.blackbox.utils

import java.io.File
import java.util.zip.ZipFile

object AbiUtils {
    @JvmStatic
    fun isSupport(apkFile: File): Boolean {
        return try {
            if (!apkFile.exists()) return true
            var has64 = false
            var has32 = false
            ZipFile(apkFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    if (name.startsWith("lib/arm64-v8a/")) has64 = true
                    else if (name.startsWith("lib/armeabi-v7a/")) has32 = true
                    if (has64) break
                }
            }
            has64 || !has32
        } catch (_: Exception) { true }
    }
}
