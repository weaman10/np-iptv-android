# Keep the app's own classes intact. The UI is built programmatically and
# activities are referenced from the manifest.
-keep class com.npiptv.app.** { *; }
-dontwarn org.conscrypt.**
