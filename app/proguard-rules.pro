# VoxDub R8 Full Shrinkage, Optimization & Compression Rules
# Preserve stack trace line numbers with renamed source files for lean release APKs.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses,EnclosingMethod,Exceptions,*Annotation*

# Aggressive R8 optimization passes while keeping runtime reflection contracts safe.
-optimizationpasses 5
-allowaccessmodification

# --- Native C++ ONNX Runtime (JNI brain) ---
-keep class ai.onnxruntime.** { *; }
-keepclassmembers class ai.onnxruntime.** {
    native <methods>;
}
-dontwarn ai.onnxruntime.**

# --- Room Database & Entities ---
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keepclassmembers class com.example.data.local.** { *; }

# --- Moshi JSON DTOs (Colab GPU API & domain configs) ---
-keep @com.squareup.moshi.JsonClass class * { *; }
-keepclassmembers class com.example.network.** { *; }
-keepclassmembers class com.example.domain.model.** { *; }
-dontwarn com.squareup.moshi.**
-dontwarn kotlin.reflect.**

# --- Retrofit / OkHttp / Coroutines ---
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# --- Firebase AI Logic & App Check ---
-keep class com.google.firebase.ai.** { *; }
-keep class com.google.firebase.appcheck.** { *; }
-keep class com.google.android.recaptcha.** { *; }
-keep class com.google.android.gms.tasks.** { *; }
-dontwarn com.google.firebase.**
-dontwarn com.google.android.recaptcha.**

# --- Media3 ExoPlayer / Transformer ---
-keepclassmembers class androidx.media3.** {
    *;
}
-dontwarn androidx.media3.**

# --- Android TTS & Audio Framework ---
-keep class android.speech.tts.** { *; }
