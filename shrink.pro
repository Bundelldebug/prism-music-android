# Only the Google Play services library is shrunk.
-dontobfuscate
-dontoptimize
-keepattributes *
-keep class com.oneuibook.** { *; }
# read by reflection when a parcel arrives
-keepclassmembers class * implements android.os.Parcelable { public static final ** CREATOR; }
-keep class com.google.android.gms.common.internal.safeparcel.SafeParcelable { *; }
-dontwarn androidx.**
-dontwarn javax.annotation.**
