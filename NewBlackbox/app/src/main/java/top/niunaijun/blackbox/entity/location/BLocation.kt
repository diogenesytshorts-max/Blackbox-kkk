package top.niunaijun.blackbox.entity.location

import android.os.Parcel
import android.os.Parcelable

class BLocation() : Parcelable {
    @JvmField var latitude: Double = 0.0
    @JvmField var longitude: Double = 0.0
    constructor(latitude: Double, longitude: Double) : this() {
        this.latitude = latitude
        this.longitude = longitude
    }
    constructor(parcel: Parcel) : this() {
        latitude = parcel.readDouble()
        longitude = parcel.readDouble()
    }
    fun isEmpty(): Boolean = latitude == 0.0 && longitude == 0.0
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeDouble(latitude)
        parcel.writeDouble(longitude)
    }
    override fun describeContents(): Int = 0
    companion object CREATOR : Parcelable.Creator<BLocation> {
        override fun createFromParcel(parcel: Parcel): BLocation = BLocation(parcel)
        override fun newArray(size: Int): Array<BLocation?> = arrayOfNulls(size)
    }
}
