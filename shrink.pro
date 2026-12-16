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
# B1B4: Wear tile / complication libraries (Kotlin); annotations and optional parts they mention but never need
-dontwarn org.jetbrains.annotations.**
-dontwarn kotlin.**
-dontwarn kotlinx.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn org.jspecify.**
-dontwarn com.google.android.wearable.**
-dontwarn com.google.wear.**
-dontwarn android.support.wearable.**
