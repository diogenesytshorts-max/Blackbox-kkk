package top.niunaijun.blackbox

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import net_62v.external.MetaActivationManager
import net_62v.external.MetaActivityManager
import net_62v.external.MetaApplicationInstaller
import net_62v.external.MetaCore
import net_62v.external.MetaPackageManager
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback
import top.niunaijun.blackbox.app.configuration.ClientConfiguration
import top.niunaijun.blackbox.core.system.user.BUserInfo
import top.niunaijun.blackbox.entity.pm.InstallResult
import java.io.File
import java.io.FileOutputStream

class BlackBoxCore private constructor() {
    interface LogSendListener {
        fun onSuccess()
        fun onFailure(error: String?)
    }

    private var mClientConfiguration: ClientConfiguration? = null
    private val lifecycleCallbacks = mutableListOf<AppLifecycleCallback>()

    companion object {
        private const val TAG = "MundoBridge"
        private const val PREFS_NAME = "mundo_prefs"
        private const val KEY_SDK = "sdk_key"
        private val sInstance = BlackBoxCore()
        @Volatile private var sContext: Context? = null
        @JvmStatic fun get(): BlackBoxCore = sInstance
        @JvmStatic fun getContext(): Context = sContext ?: MetaCore.getHostContext()
        @JvmStatic fun getPackageManager(): PackageManager = getContext().packageManager
        @JvmStatic fun getHostPkg(): String = getContext().packageName
    }

    fun closeCodeInit() {}
    fun onBeforeMainApplicationAttach(app: Application, context: Context?) { if (context != null) sContext = context }
    fun onAfterMainApplicationAttach(app: Application, context: Context?) {}
    fun onBeforeMainActivityOnCreate(activity: Activity) {}
    fun onAfterMainActivityOnCreate(activity: Activity) {}

    fun doAttachBaseContext(context: Context, configuration: ClientConfiguration) {
        sContext = context
        mClientConfiguration = configuration
        try { MetaCore.attachMetaBase(context) } catch (e: Throwable) { Log.e(TAG, "attachMetaBase: ${e.message}", e) }
    }

    fun doCreate() {
        val ctx = sContext ?: return
        try { MetaActivityManager.initialize(ctx) } catch (e: Throwable) { Log.e(TAG, "init: ${e.message}", e) }
        val savedKey = getSavedKey()
        if (!savedKey.isNullOrBlank()) {
            Thread {
                try { MetaActivationManager.activateSdk(savedKey) } catch (e: Throwable) { Log.e(TAG, "activate: ${e.message}", e) }
            }.start()
        }
    }

    fun getSavedKey(): String? = try {
        getContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_SDK, null)
    } catch (_: Exception) { null }

    fun isActivated(): Boolean = try { MetaActivationManager.getActivationStatus() } catch (_: Throwable) { false }
    fun getActivationMessage(): String = try { MetaActivationManager.getActivationMessage() ?: "" } catch (e: Throwable) { e.message ?: "" }

    fun activateWithKey(key: String): Pair<Boolean, String> {
        val clean = key.trim()
        if (clean.isEmpty()) return Pair(false, "Key is empty")
        getContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_SDK, clean).apply()
        return try {
            MetaActivationManager.activateSdk(clean)
            for (i in 0 until 10) {
                if (isActivated()) break
                Thread.sleep(250)
            }
            Pair(isActivated(), getActivationMessage())
        } catch (e: Throwable) {
            Pair(false, e.message ?: "Activation error")
        }
    }

    fun addAppLifecycleCallback(callback: AppLifecycleCallback) { lifecycleCallbacks.add(callback) }
    fun addServiceAvailableCallback(callback: () -> Unit) {
        addServiceAvailableCallback(Runnable { callback() })
    }
    fun addServiceAvailableCallback(callback: Runnable) {
        try { MetaCore.registerCoreCallback(callback) } catch (e: Throwable) { Log.e(TAG, "callback: ${e.message}") }
    }
    fun isBlackBoxApp(packageName: String): Boolean = packageName == getHostPkg()

    fun isInstalled(packageName: String, userId: Int): Boolean {
        return try {
            if (!MetaPackageManager.isInnerAppInstalled(packageName)) return false
            if (userId == 0) return true
            val ids = MetaPackageManager.getInstalledUserId(packageName)
            ids != null && ids.contains(userId)
        } catch (_: Throwable) { false }
    }

    fun getInstalledApplications(flags: Int, userId: Int): List<ApplicationInfo> {
        return try {
            val all = MetaPackageManager.getInstalledApplicationInfos() ?: emptyList()
            if (userId == 0) all else all.filter {
                val ids = MetaPackageManager.getInstalledUserId(it.packageName)
                ids != null && ids.contains(userId)
            }
        } catch (e: Throwable) { emptyList() }
    }

    fun installPackageAsUser(source: String, userId: Int): InstallResult {
        return try {
            when {
                source.startsWith("content://") -> installPackageAsUser(Uri.parse(source), userId)
                File(source).exists() -> installPackageAsUser(File(source), userId)
                else -> {
                    val code = MetaApplicationInstaller.cloneApp(source)
                    ensureUser(source, userId)
                    buildInstallResult(source, code)
                }
            }
        } catch (e: Throwable) { InstallResult().installError(source, e.message ?: "Clone failed") }
    }

    fun installPackageAsUser(apkFile: File, userId: Int): InstallResult {
        return try {
            val pkgName = getPackageManager().getPackageArchiveInfo(apkFile.absolutePath, 0)?.packageName
            val code = MetaApplicationInstaller.installAppByPath(apkFile.absolutePath)
            if (!pkgName.isNullOrBlank()) ensureUser(pkgName, userId)
            buildInstallResult(pkgName, code)
        } catch (e: Throwable) { InstallResult().installError(e.message ?: "Install failed") }
    }

    fun installPackageAsUser(uri: Uri, userId: Int): InstallResult {
        val tempFile = File(getContext().cacheDir, "mundo_apk_${System.currentTimeMillis()}.apk")
        return try {
            getContext().contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output) }
            } ?: return InstallResult().installError("Unable to read APK")
            installPackageAsUser(tempFile, userId)
        } catch (e: Throwable) {
            InstallResult().installError(e.message ?: "URI install failed")
        } finally { if (tempFile.exists()) tempFile.delete() }
    }

    private fun ensureUser(packageName: String, userId: Int) {
        if (userId <= 0) return
        try {
            val ids = MetaPackageManager.getInstalledUserId(packageName)
            if (ids == null || !ids.contains(userId)) MetaPackageManager.createEmptyUser(packageName, userId)
        } catch (_: Throwable) {}
    }

    private fun buildInstallResult(pkgName: String?, code: Int): InstallResult {
        val installed = !pkgName.isNullOrBlank() && try { MetaPackageManager.isInnerAppInstalled(pkgName) } catch (_: Throwable) { false }
        val success = installed || code == 0 || code == 1
        val result = InstallResult()
        result.success = success
        result.packageName = pkgName
        result.msg = if (success) "OK" else try { MetaApplicationInstaller.convertResultToString(code) } catch (_: Throwable) { "Error: $code" }
        return result
    }

    fun uninstallPackageAsUser(packageName: String, userId: Int) {
        try { MetaPackageManager.uninstallAppFully(packageName) } catch (_: Throwable) {}
    }
    fun clearPackage(packageName: String, userId: Int) {
        try { MetaPackageManager.cleanPackageDataAsUser(packageName, userId) } catch (_: Throwable) {}
    }
    fun stopPackage(packageName: String, userId: Int) {
        try { MetaActivityManager.killAppByPkg(userId, packageName) } catch (_: Throwable) {}
    }
    fun launchApk(packageName: String?, userId: Int): Boolean {
        if (packageName.isNullOrBlank()) return false
        return try {
            if (userId == 0) MetaActivityManager.launchApp(packageName) else MetaActivityManager.launchApp(userId, packageName)
            true
        } catch (_: Throwable) { false }
    }

    val users: List<BUserInfo>
        get() {
            val idSet = sortedSetOf(0)
            try {
                for (app in (MetaPackageManager.getInstalledApplicationInfos() ?: emptyList())) {
                    for (id in (MetaPackageManager.getInstalledUserId(app.packageName) ?: continue)) idSet.add(id)
                }
            } catch (_: Throwable) {}
            return idSet.map { BUserInfo(it, "User $it") }
        }

    fun deleteUser(userId: Int) {}
    val isSupportGms: Boolean get() = false
    fun isInstallGms(userId: Int): Boolean = false
    fun installGms(userId: Int): InstallResult = InstallResult().installError("Not supported")
    fun uninstallGms(userId: Int): Boolean = false
    fun sendLogs(caption: String, async: Boolean, listener: LogSendListener?) { listener?.onFailure("Not configured") }
}
