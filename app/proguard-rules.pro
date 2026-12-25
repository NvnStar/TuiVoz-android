# R8 keep rules for libraries that use reflection, annotations and generated code.

# Keep generic signatures and annotations used by serialization and Room.
-keepattributes Signature, InnerClasses, EnclosingMethod, Exceptions, RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault

# kotlinx.serialization generated serializers and Companion factories.
-dontwarn kotlinx.serialization.**
-keep,includedescriptorclasses class vn.tuivoz.app.**$$serializer { *; }
-keepclassmembers class vn.tuivoz.app.** {
    *** Companion;
}
-keepclasseswithmembers class vn.tuivoz.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation

# OkHttp and platform TLS providers it may probe reflectively.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# Room entities, DAOs and generated database implementations.
-dontwarn androidx.room.**
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep interface * extends androidx.room.Dao { *; }

# AppAuth uses reflection/annotations for OAuth configuration and browser flows.
-dontwarn net.openid.appauth.**
-keep class net.openid.appauth.** { *; }

# Coil resolves fetchers/decoders through its component registry.
-dontwarn coil.**

# Tink (via security-crypto) references compile-time error-prone annotations.
-dontwarn com.google.errorprone.annotations.**
