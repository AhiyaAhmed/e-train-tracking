# Keep MapLibre native classes
-keep class org.maplibre.** { *; }
-keep class com.mapbox.** { *; }

# Keep Firebase classes
-keep class com.google.firebase.** { *; }

# Room
-keep class androidx.room.** { *; }

# Gson / Kotlin reflection
-keepnames class kotlinx.coroutines.** { *; }

# Keep your data classes intact for Firestore/JSON
-keep class com.etrain.tracking.data.model.** { *; }

# Do not obfuscate model classes used by Room
-keepclassmembers class * {
    @androidx.room.* *;
}
