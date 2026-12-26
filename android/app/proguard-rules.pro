# The book page calls these through the JavaScript bridge.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Credential Manager finds Google's side of itself by name.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }

# ONNX Runtime's native side finds its Java classes by name.
-keep class ai.onnxruntime.** { *; }
