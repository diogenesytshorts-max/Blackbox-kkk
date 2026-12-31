package top.niunaijun.blackbox.core.env

import net_62v.external.MetaStorageManager
import top.niunaijun.blackbox.BlackBoxCore
import java.io.File

object BEnvironment {
    private fun obtainVirtualSdcard(packageName: String): File {
        val extPath = try { MetaStorageManager.obtainAppExternalStorageDir(packageName) } catch (_: Exception) { null }
        return if (!extPath.isNullOrBlank()) File(extPath)
        else BlackBoxCore.getContext().getExternalFilesDir("mundo") ?: File(BlackBoxCore.getContext().filesDir, "mundo_ext")
    }
    @JvmStatic
    fun getExternalObbDir(packageName: String, userId: Int): File {
        val base = obtainVirtualSdcard(packageName)
        val obbDir = if (base.name == packageName && base.parentFile?.name == "data") {
            File(base.parentFile?.parentFile, "obb/$packageName")
        } else {
            File(base, "Android/obb/$packageName")
        }
        obbDir.mkdirs()
        return obbDir
    }
    @JvmStatic
    fun getExternalDataFilesDir(packageName: String, userId: Int): File {
        val base = obtainVirtualSdcard(packageName)
        val dir = if (base.name == packageName && base.parentFile?.name == "data") File(base, "files") else File(base, "Android/data/$packageName/files")
        dir.mkdirs()
        return dir
    }
    @JvmStatic
    fun getExternalDataCacheDir(packageName: String, userId: Int): File {
        val base = obtainVirtualSdcard(packageName)
        val dir = if (base.name == packageName && base.parentFile?.name == "data") File(base, "cache") else File(base, "Android/data/$packageName/cache")
        dir.mkdirs()
        return dir
    }
}
