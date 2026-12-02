# Vosk calls into native code through JNA, which finds classes, fields and callbacks by name.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
# The player's vehicle service API: our compile stubs must keep their names so the player's real classes match.
-keep class com.imotor.framework.vehicle.** { *; }
-dontwarn com.imotor.framework.**
