package top.niunaijun.blackbox.entity.pm

import android.os.Parcel
import android.os.Parcelable

class InstallResult() : Parcelable {
    @JvmField var success: Boolean = true
    @JvmField var packageName: String? = null
    @JvmField var msg: String? = null

    constructor(parcel: Parcel) : this() {
        success = parcel.readByte() != 0.toByte()
        packageName = parcel.readString()
        msg = parcel.readString()
    }
    fun installError(packageName: String?, msg: String?): InstallResult {
        this.packageName = packageName
        this.msg = msg
        this.success = false
        return this
    }
    fun installError(msg: String?): InstallResult {
        this.msg = msg
        this.success = false
        return this
    }
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeByte(if (success) 1 else 0)
        parcel.writeString(packageName)
        parcel.writeString(msg)
    }
    override fun describeContents(): Int = 0
    companion object CREATOR : Parcelable.Creator<InstallResult> {
        override fun createFromParcel(parcel: Parcel): InstallResult = InstallResult(parcel)
        override fun newArray(size: Int): Array<InstallResult?> = arrayOfNulls(size)
    }
}
