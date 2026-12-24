# Kotlinx Serialization (official keep patterns for generated serializers)
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.clipforge.**$$serializer { *; }
-keepclassmembers class com.clipforge.** {
    *** Companion;
}
-keepclasseswithmembers class com.clipforge.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers enum com.clipforge.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
# Keep named entry points for Android reflection/manifests
-keepclasseswithmembers class * { @androidx.annotation.Keep <methods>; }
