# MemoryFlow R8 / ProGuard keep rules

# Keep Firestore POJOs & @DocumentId reflection metadata
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.example.data.** { *; }

# Keep @Serializable type-safe Navigation Compose routes & kotlinx.serialization serializers
-keep,includedescriptorclasses class com.example.ui.navigation.**$$serializer { *; }
-keepclassmembers class com.example.ui.navigation.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.ui.navigation.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep WorkManager CoroutineWorker constructors invoked via reflection
-keep public class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep MediaPipe JNI native hooks
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn org.slf4j.**
