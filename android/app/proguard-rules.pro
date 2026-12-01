# ONYX BOOX Pen & Device SDKs. The pen AAR's own consumer rules are ignored (see build.gradle.kts), so these
# keeps are what protects the SDK: its JNI resolves pen and MMKV classes by name, and device selection
# reflects over the device classes.
-keep class com.onyx.android.sdk.api.device.** { *; }
-keep class com.onyx.android.sdk.device.** { *; }
-keep class com.onyx.android.sdk.pen.** { *; }
-keep class com.onyx.android.sdk.data.note.** { *; }
-keep class com.tencent.mmkv.** { *; }
-dontwarn com.onyx.android.sdk.**
-dontwarn com.tencent.mmkv.**
-dontwarn com.alibaba.fastjson2.**
-dontwarn com.fasterxml.jackson.**
-dontwarn org.nustaq.**
-dontwarn net.lingala.zip4j.**
-dontwarn javassist.**
-dontwarn org.objenesis.**
-dontwarn okio.**
-dontwarn retrofit2.**
-dontwarn com.squareup.**
-dontwarn com.facebook.**
-dontwarn org.apache.**
-dontwarn com.alibaba.**
-dontwarn javax.xml.bind.**
-dontwarn android.test.**
-dontwarn sun.misc.**
-keepclassmembers class ** { @org.greenrobot.eventbus.Subscribe <methods>; }

# Readable stack traces from minified builds
-keepattributes SourceFile,LineNumberTable,Exceptions
-renamesourcefileattribute SourceFile

# Google ML Kit Digital Ink Recognition (consumer rules bundled in AAR; suppress optional warnings)
-dontwarn com.google.mlkit.**

# Room entities, DAOs, and database
-keep class com.neonboox.ink.data.** { *; }

# Avoid ART lock verification slowdown on Compose SnapshotStateList under R8 optimization
-keep class androidx.compose.runtime.snapshots.SnapshotStateList { *; }

# Preserve generic signatures & annotations for Room / Compose / Kotlin metadata
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-keep class kotlin.Metadata { *; }

# Optional OkHttp / TLS / Tink / Joda / SLF4J / Gson transitive classes not present on Android
-dontwarn com.google.gson.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn com.google.api.client.http.**
-dontwarn org.joda.convert.**
-dontwarn org.slf4j.impl.**

# Hidden-API exemption used to reach the BOOX firmware (see BooxEpdController.unlockOnyxFramework).
# It works through Unsafe and reflection on its own stub classes, so nothing in it may be renamed or removed.
-keep class org.lsposed.hiddenapibypass.** { *; }
-keep class stub.** { *; }
-dontwarn org.lsposed.hiddenapibypass.**
-dontwarn stub.**
