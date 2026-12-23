# MediaPipe (Siren Alert, Pixel Vision objects): its native graph calls back into Java classes by name and reads protobuf-lite messages by
# reflection, so R8 must keep them as they are. ML Kit and CameraX ship their own consumer rules.
-keep class com.google.mediapipe.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
# Referenced only by the graph profiler and graph templates, which the Tasks API never calls; not in tasks-audio (R8's
# missing_rules.txt, 2026-12-22).
-dontwarn com.google.mediapipe.proto.CalculatorProfileProto$CalculatorProfile
-dontwarn com.google.mediapipe.proto.GraphTemplateProto$CalculatorGraphTemplate
# tasks-vision (Pixel Vision objects, 1.0.0 final): only ImageEmbedder's LiteRT-LM executor refers to these, from the
# POM's optional litertlm-android (22 MB of native code), which Gradle leaves out and ObjectDetector never calls (R8's
# missing_rules.txt, 2026-12-22).
-dontwarn com.google.ai.edge.litertlm.Backend$CPU
-dontwarn com.google.ai.edge.litertlm.Backend$GPU
-dontwarn com.google.ai.edge.litertlm.Backend$NPU
-dontwarn com.google.ai.edge.litertlm.Backend
-dontwarn com.google.ai.edge.litertlm.EmbeddingEngine
-dontwarn com.google.ai.edge.litertlm.EmbeddingEngineConfig
-dontwarn com.google.ai.edge.litertlm.EmbeddingOptions
-dontwarn com.google.ai.edge.litertlm.EmbeddingResponse
-dontwarn com.google.ai.edge.litertlm.InputData$Image
# Release builds drop Log.d and Log.v calls (ours and the libraries'): debug chatter and anything it might carry stay out
# of logcat. Only d and v: i, w and e stay, as the field logs (`siren: listening`, crash and link lines) depend on them.
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
# WorkManager (pulled in transitively) builds its Room database by reflection: Room.databaseBuilder calls
# WorkDatabase_Impl's no-arg constructor by name. room-runtime 2.5.0's consumer rule keeps the class only, and R8 full
# mode then strips the constructor, so 1.0.0 (8) crashed at start in androidx.startup (2026-12-23). Keep it.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
