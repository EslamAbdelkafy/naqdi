# ProGuard / R8 configuration for Naqdi (نقدي)

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Android components
-keep class com.example.MainActivity { *; }
-keep class com.example.Alarm { *; }
-keep class com.example.BootReceiver { *; }
-keep class com.example.SmsBroadcastReceiver { *; }
-keep class com.example.SmsLocalStore { *; }
-keep class com.example.SmsOriginValidator { *; }
-keep class com.example.SmsParserEngine { *; }
-keep class com.example.Reminders { *; }

# Room database, DAOs, and Entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keepclassmembers class * {
    @androidx.room.* <fields>;
    @androidx.room.* <methods>;
}

# Kotlin Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# Avoid stripping Compose / Parcelable / Enum values
-keepclassmembers class * extends java.lang.Enum {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Suppress noisy warnings from unused optional metadata
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.slf4j.**
