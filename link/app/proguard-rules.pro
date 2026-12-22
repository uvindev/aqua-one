# MediaPipe (Siren Alert): its native graph calls back into Java classes by name and reads protobuf-lite messages by
# reflection, so R8 must keep them as they are. ML Kit and CameraX ship their own consumer rules.
-keep class com.google.mediapipe.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
# Referenced only by the graph profiler and graph templates, which the Tasks API never calls; not in tasks-audio (R8's
# missing_rules.txt, 2026-12-22).
-dontwarn com.google.mediapipe.proto.CalculatorProfileProto$CalculatorProfile
-dontwarn com.google.mediapipe.proto.GraphTemplateProto$CalculatorGraphTemplate
