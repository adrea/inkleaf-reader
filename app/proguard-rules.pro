# Room
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Model enums used with Room TypeConverters / Preferences valueOf()
-keepclassmembers enum com.inkleaf.reader.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# OkHttp & optional TLS providers
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# Jsoup
-dontwarn org.jspecify.**
