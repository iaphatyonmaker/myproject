# Kotlinx serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.iacreationart.vibe.**$$serializer { *; }
-keepclassmembers class com.iacreationart.vibe.** {
    *** Companion;
}
-keepclasseswithmembers class com.iacreationart.vibe.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Media3 / ExoPlayer
-keep class androidx.media3.** { *; }

# Coil
-dontwarn coil.**

# Jaudiotagger (lectura de letras embebidas)
-keep class org.jaudiotagger.** { *; }
-dontwarn org.jaudiotagger.**
