package top.niunaijun.blackbox

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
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

    private fun isMainProcess(context: Context): Boolean {
        return try {
            val proc = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                Application.getProcessName()
            } else {
                java.io.File("/proc/self/cmdline").readText().trim('\u0000', ' ', '\n')
            }
            proc.isNullOrBlank() || proc == context.packageName
        } catch (_: Throwable) { true }
    }

    fun doCreate() {
        val ctx = sContext ?: return
        try { MetaActivityManager.initialize(ctx) } catch (e: Throwable) { Log.e(TAG, "init: ${e.message}", e) }
        if (!isMainProcess(ctx)) return
        val savedKey = getSavedKey()
        if (!savedKey.isNullOrBlank()) {
            Thread {
                try { MetaActivationManager.activateSdk(savedKey) } catch (e: Throwable) { Log.e(TAG, "activate: ${e.message}", e) }
            }.start()
        }
    }

    fun getSavedKey(): String? {
        val prefsKey = try {
            getContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_SDK, null)
        } catch (_: Exception) { null }
        if (!prefsKey.isNullOrBlank()) return prefsKey
        val builtIn = try { top.niunaijun.blackboxa.BuildConfig.MUNDO_SDK_KEY } catch (_: Throwable) { "" }
        return if (builtIn.isNotBlank()) builtIn else null
    }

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

    fun getPackageInfo(packageName: String, flags: Int = 0): PackageInfo? {
        return try {
            MetaPackageManager.getInnerAppPackageInfo(packageName, flags)
                ?: MetaPackageManager.getPackageInfo(packageName)
                ?: getPackageManager().getPackageInfo(packageName, flags)
        } catch (_: Throwable) {
            try { getPackageManager().getPackageInfo(packageName, flags) } catch (_: Throwable) { null }
        }
    }

    private fun resolveApplicationInfo(pkgName: String): ApplicationInfo {
        val fromMeta = try { MetaPackageManager.getApplicationInfo(pkgName) } catch (_: Throwable) { null }
            ?: try { MetaPackageManager.getInnerAppPackageInfo(pkgName, 0)?.applicationInfo } catch (_: Throwable) { null }
            ?: try { MetaPackageManager.getPackageInfo(pkgName)?.applicationInfo } catch (_: Throwable) { null }
        if (fromMeta != null) return fromMeta
        val fromHost = try { getPackageManager().getApplicationInfo(pkgName, 0) } catch (_: Throwable) { null }
        if (fromHost != null) return fromHost
        return ApplicationInfo().apply {
            packageName = pkgName
            name = pkgName
        }
    }

    fun getInstalledApplications(flags: Int, userId: Int): List<ApplicationInfo> {
        return try {
            try { MetaPackageManager.waitForBackgroundScanner() } catch (_: Throwable) {}
            val map = LinkedHashMap<String, ApplicationInfo>()
            val directList = try { MetaPackageManager.getInstalledApplicationInfos() } catch (_: Throwable) { null }
            if (directList != null) {
                for (info in directList) {
                    val pkg = info.packageName
                    if (!pkg.isNullOrBlank()) map[pkg] = info
                }
            }
            val innerPkgs = try { MetaPackageManager.getInstalledInnerApps() } catch (_: Throwable) { null }
            if (innerPkgs != null) {
                for (pkg in innerPkgs) {
                    if (!pkg.isNullOrBlank() && !map.containsKey(pkg)) {
                        map[pkg] = resolveApplicationInfo(pkg)
                    }
                }
            }
            map.values.filter { app ->
                val ids = try { MetaPackageManager.getInstalledUserId(app.packageName) } catch (_: Throwable) { null }
                if (userId == 0) ids == null || ids.isEmpty() || ids.contains(0)
                else ids != null && ids.contains(userId)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "getInstalledApplications: ${e.message}", e)
            emptyList()
        }
    }

    private fun ensureActivatedReady() {
        if (isActivated()) return
        val saved = getSavedKey()
        if (!saved.isNullOrBlank()) {
            activateWithKey(saved)
        }
    }

    fun installPackageAsUser(source: String, userId: Int): InstallResult {
        return try {
            when {
                source.startsWith("content://") -> installPackageAsUser(Uri.parse(source), userId)
                File(source).exists() -> installPackageAsUser(File(source), userId)
                else -> {
                    ensureActivatedReady()
                    val code = MetaApplicationInstaller.cloneApp(source)
                    ensureUser(source, userId)
                    buildInstallResult(source, code)
                }
            }
        } catch (e: Throwable) { InstallResult().installError(source, e.message ?: "Clone failed") }
    }

    fun installPackageAsUser(apkFile: File, userId: Int): InstallResult {
        return try {
            ensureActivatedReady()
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
        if (code == 1 || code == 0) {
            try { MetaPackageManager.waitForBackgroundScanner() } catch (_: Throwable) {}
            if (!pkgName.isNullOrBlank()) {
                for (i in 0 until 8) {
                    val ok = try { MetaPackageManager.isInnerAppInstalled(pkgName) } catch (_: Throwable) { false }
                    if (ok) break
                    try { Thread.sleep(100) } catch (_: InterruptedException) { break }
                }
            }
        }
        val installed = !pkgName.isNullOrBlank() && try { MetaPackageManager.isInnerAppInstalled(pkgName) } catch (_: Throwable) { false }
        val success = installed || code == 1
        val result = InstallResult()
        result.success = success
        result.packageName = pkgName
        result.msg = when {
            success -> "OK"
            code == -11 -> "Mundo SDK not activated (check Settings)"
            code == -10 -> "App or APK not found"
            else -> try { MetaApplicationInstaller.convertResultToString(code) } catch (_: Throwable) { "Error: $code" }
        }
        return result
    }

    fun uninstallPackageAsUser(packageName: String, userId: Int) {
        try { MetaActivityManager.killAppByPkg(userId, packageName) } catch (_: Throwable) {}
        try { MetaPackageManager.uninstallAppFully(packageName) } catch (_: Throwable) {}
    }
    fun clearPackage(packageName: String, userId: Int) {
        try { MetaActivityManager.killAppByPkg(userId, packageName) } catch (_: Throwable) {}
        try { MetaPackageManager.cleanPackageDataAsUser(packageName, userId) } catch (_: Throwable) {}
    }
    fun stopPackage(packageName: String, userId: Int) {
        try { MetaActivityManager.killAppByPkg(userId, packageName) } catch (_: Throwable) {}
    }
    @Volatile private var lastLaunchPkg: String? = null
    @Volatile private var lastLaunchTime: Long = 0L

    fun neutralizePointerTagging() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            try {
                android.system.Os.prctl(55, 0L, 0L, 0L, 0L)
            } catch (_: Throwable) {}
        }
        try {
            val vmRuntimeClass = Class.forName("dalvik.system.VMRuntime")
            val getRuntime = vmRuntimeClass.getDeclaredMethod("getRuntime")
            getRuntime.isAccessible = true
            val runtime = getRuntime.invoke(null)
            val setTargetSdk = vmRuntimeClass.getDeclaredMethod("setTargetSdkVersion", Int::class.javaPrimitiveType)
            setTargetSdk.isAccessible = true
            setTargetSdk.invoke(runtime, 28)
        } catch (_: Throwable) {}
        try {
            val w9Cls = Class.forName("top.bienvenido.date_24323.w9")
            val s2Cls = Class.forName("top.bienvenido.date_24323.s2")
            for (f in w9Cls.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers) && s2Cls.isAssignableFrom(f.type)) {
                    f.isAccessible = true
                    val s2Obj = f.get(null) ?: continue
                    for (mf in s2Obj.javaClass.declaredFields) {
                        if (mf.type == java.lang.reflect.Method::class.java) {
                            mf.isAccessible = true
                            val m = mf.get(s2Obj) as? java.lang.reflect.Method
                            if (m != null && m.name == "setTargetSdkVersion") {
                                val dummyS2 = s2Cls.getDeclaredConstructor().newInstance()
                                f.set(null, dummyS2)
                                Log.i(TAG, "Neutralized w9 setTargetSdkVersion wrapper")
                                break
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    fun clampVirtualAppTargetSdk(targetSdk: Int = 28) {
        try {
            val o5Cls = Class.forName("top.bienvenido.date_24323.o5")
            var o5Instance: Any? = null
            for (f in o5Cls.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers) && f.type == o5Cls) {
                    f.isAccessible = true
                    o5Instance = f.get(null)
                    if (o5Instance != null) break
                }
            }
            if (o5Instance == null) return
            for (f in o5Cls.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                f.isAccessible = true
                val obj = f.get(o5Instance) ?: continue
                val values: Collection<*> = when (obj) {
                    is Map<*, *> -> obj.values
                    is Collection<*> -> obj
                    else -> {
                        val valuesMethod = obj.javaClass.methods.firstOrNull { it.name == "values" && it.parameterTypes.isEmpty() }
                        (valuesMethod?.invoke(obj) as? Collection<*>) ?: emptyList<Any>()
                    }
                }
                for (item in values) {
                    if (item == null) continue
                    for (itemField in item.javaClass.declaredFields) {
                        itemField.isAccessible = true
                        val v = itemField.get(item) ?: continue
                        if (v is PackageInfo) {
                            v.applicationInfo?.targetSdkVersion = targetSdk
                            v.applicationInfo?.flags = v.applicationInfo?.flags?.or(ApplicationInfo.FLAG_LARGE_HEAP) ?: 0
                        } else if (v is ApplicationInfo) {
                            v.targetSdkVersion = targetSdk
                            v.flags = v.flags or ApplicationInfo.FLAG_LARGE_HEAP
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "clampVirtualAppTargetSdk error: ${e.message}")
        }
    }

    @JvmOverloads
    fun launchApk(packageName: String?, userId: Int, forceRestart: Boolean = false): Boolean {
        if (packageName.isNullOrBlank()) return false
        return try {
            neutralizePointerTagging()
            clampVirtualAppTargetSdk(28)
            ensureActivatedReady()
            val now = System.currentTimeMillis()
            val tappedAgainSoon = (lastLaunchPkg == packageName && (now - lastLaunchTime) < 8000L)
            val isRunning = try { MetaActivityManager.isAppRunning(packageName, userId) } catch (_: Throwable) { false }
            if (forceRestart || tappedAgainSoon || !isRunning) {
                try { MetaActivityManager.killAppByPkg(userId, packageName) } catch (_: Throwable) {}
                try { Thread.sleep(250) } catch (_: InterruptedException) {}
            }
            lastLaunchPkg = packageName
            lastLaunchTime = System.currentTimeMillis()
            if (userId == 0) MetaActivityManager.launchApp(packageName) else MetaActivityManager.launchApp(userId, packageName)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "launchApk failed for $packageName: ${e.message}", e)
            false
        }
    }

    val users: List<BUserInfo>
        get() {
            val idSet = sortedSetOf(0)
            try {
                val pkgs = LinkedHashSet<String>()
                for (app in (MetaPackageManager.getInstalledApplicationInfos() ?: emptyList())) {
                    if (!app.packageName.isNullOrBlank()) pkgs.add(app.packageName)
                }
                for (pkg in (MetaPackageManager.getInstalledInnerApps() ?: emptyList())) {
                    if (!pkg.isNullOrBlank()) pkgs.add(pkg)
                }
                for (pkg in pkgs) {
                    for (id in (MetaPackageManager.getInstalledUserId(pkg) ?: continue)) idSet.add(id)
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
