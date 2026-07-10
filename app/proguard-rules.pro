# Media3 / ExoPlayer keeps extension renderers wired via reflection — keep their entry points.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-dontwarn androidx.media3.decoder.ffmpeg.**

# Google Cast: the OptionsProvider is referenced only by name from the manifest, so keep it.
-keep class com.vibeon.player.cast.CastOptionsProvider { *; }

# Keep Compose / Kotlin metadata defaults (handled by AGP/R8 baseline rules in most cases).
