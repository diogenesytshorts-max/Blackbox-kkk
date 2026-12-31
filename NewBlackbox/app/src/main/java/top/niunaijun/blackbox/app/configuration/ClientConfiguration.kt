package top.niunaijun.blackbox.app.configuration

import java.io.File

abstract class ClientConfiguration {
    open fun isHideRoot(): Boolean = false
    abstract fun getHostPackageName(): String
    open fun isEnableDaemonService(): Boolean = true
    open fun isEnableLauncherActivity(): Boolean = true
    open fun isUseVpnNetwork(): Boolean = false
    open fun isDisableFlagSecure(): Boolean = false
    open fun requestInstallPackage(file: File?, userId: Int): Boolean = false
    open fun getLogSenderChatId(): String = ""
}
