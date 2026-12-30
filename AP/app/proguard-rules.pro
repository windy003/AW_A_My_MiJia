# Keep kotlinx.serialization generated serializers.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keep,includedescriptorclasses class miwu.**$$serializer { *; }
-keepclassmembers class miwu.** { *** Companion; }
-keepclasseswithmembers class miwu.** { kotlinx.serialization.KSerializer serializer(...); }
-keep class miwu.miot.model.** { *; }

-keep,includedescriptorclasses class com.mymijia.phone.model.**$$serializer { *; }
-keepclassmembers class com.mymijia.phone.model.** { *** Companion; }
-keepclasseswithmembers class com.mymijia.phone.model.** { kotlinx.serialization.KSerializer serializer(...); }
-keep class com.mymijia.phone.model.** { *; }

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
