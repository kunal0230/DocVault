# DocVault Release R8 / ProGuard Rules

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class com.docvault.app.**$$serializer { *; }
-keepclassmembers class com.docvault.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.docvault.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}

# Preserve crash/log readability line numbers
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Biometric / ML Kit / Zip4j safety
-keep class androidx.biometric.** { *; }
-keep class net.lingala.zip4j.** { *; }
-dontwarn net.lingala.zip4j.**
-dontwarn okio.**
-dontwarn okhttp3.**
-dontwarn java.lang.invoke.**
-dontwarn com.gemalto.jp2.**
