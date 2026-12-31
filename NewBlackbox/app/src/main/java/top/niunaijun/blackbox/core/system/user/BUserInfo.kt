package top.niunaijun.blackbox.core.system.user

import android.os.Parcel
import android.os.Parcelable

class BUserInfo() : Parcelable {
    @JvmField var id: Int = 0
    @JvmField var name: String? = null
    @JvmField var createTime: Long = 0L

    constructor(id: Int, name: String?) : this() {
        this.id = id
        this.name = name
    }
    constructor(parcel: Parcel) : this() {
        id = parcel.readInt()
        name = parcel.readString()
        createTime = parcel.readLong()
    }
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeInt(id)
        parcel.writeString(name)
        parcel.writeLong(createTime)
    }
    override fun describeContents(): Int = 0
    companion object CREATOR : Parcelable.Creator<BUserInfo> {
        override fun createFromParcel(parcel: Parcel): BUserInfo = BUserInfo(parcel)
        override fun newArray(size: Int): Array<BUserInfo?> = arrayOfNulls(size)
    }
}
