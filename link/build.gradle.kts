// A separate build so the car app's AGP 8 build stays untouched (docs/LINK.md). AGP 9 compiles Kotlin itself.
plugins {
    id("com.android.application") version "9.5.3" apply false
}
