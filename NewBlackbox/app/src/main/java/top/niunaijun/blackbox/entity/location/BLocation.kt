package top.niunaijun.blackbox.entity.location

import android.os.Parcel
import android.os.Parcelable

class BLocation() : Parcelable {
    private var mLatitude: Double = 0.0
    private var mLongitude: Double = 0.0
    constructor(latitude: Double, longitude: Double) : this() {
        this.mLatitude = latitude
        this.mLongitude = longitude
    }
    constructor(parcel: Parcel) : this() {
        mLatitude = parcel.readDouble()
        mLongitude = parcel.readDouble()
    }
    fun getLatitude(): Double = mLatitude
    fun getLongitude(): Double = mLongitude
    fun isEmpty(): Boolean = mLatitude == 0.0 && mLongitude == 0.0
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeDouble(mLatitude)
        parcel.writeDouble(mLongitude)
    }
    override fun describeContents(): Int = 0
    companion object CREATOR : Parcelable.Creator<BLocation> {
        override fun createFromParcel(parcel: Parcel): BLocation = BLocation(parcel)
        override fun newArray(size: Int): Array<BLocation?> = arrayOfNulls(size)
    }
}
