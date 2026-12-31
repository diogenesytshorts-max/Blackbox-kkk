package top.niunaijun.blackbox.fake.frameworks

import top.niunaijun.blackbox.entity.location.BLocation

class BLocationManager {
    companion object {
        const val CLOSE_MODE = 0
        const val GLOBAL_MODE = 1
        const val OWN_MODE = 2
        private val instance = BLocationManager()
        @JvmStatic fun get(): BLocationManager = instance
        @JvmStatic fun isFakeLocationEnable(): Boolean = false
        @JvmStatic fun disableFakeLocation(userId: Int, pkg: String?) {}
    }
    fun setPattern(userId: Int, pkg: String?, pattern: Int) {}
    fun getPattern(userId: Int, pkg: String?): Int = CLOSE_MODE
    fun getLocation(userId: Int, pkg: String?): BLocation? = null
    fun setLocation(userId: Int, pkg: String?, location: BLocation?) {}
    fun updateLocation(location: BLocation?) {}
}
