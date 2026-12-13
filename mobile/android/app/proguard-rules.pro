# ============================================================================
# Fabushi Android (GPUI-Fabushi + Mahayana Rust JNI + Mika Phone Agent)
# Production R8 / ProGuard Rules
# ============================================================================

-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*,JavascriptInterface

# ----------------------------------------------------------------------------
# 1. Rust JNI Host Bridge (libmahayana_app_host.so -> MahayanaHost)
# ----------------------------------------------------------------------------
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

-keep class com.ombhrum.fabushi.core.MahayanaHost {
    public <init>(...);
    <methods>;
}

# ----------------------------------------------------------------------------
# 2. WebView @JavascriptInterface, MiniApp WebMCP & .fapp Host Bridges
# ----------------------------------------------------------------------------
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

-keep class com.ombhrum.fabushi.MiniAppNativeWebMcpBridge {
    *;
}

-keep class com.ombhrum.fabushi.MiniAppPlatformBridge** {
    *;
}

-keep class com.ombhrum.fabushi.FabushiFappHost** {
    *;
}

-keep class com.ombhrum.fabushi.**$*JsBridge {
    *;
}

-keep class com.ombhrum.fabushi.**$*JavascriptInterface {
    *;
}

-keep class com.ombhrum.fabushi.ui.plugins.FabushiPluginJsBridge {
    *;
}

-keep class com.ombhrum.fabushi.ui.swipe.SwipeLoopbackBridge {
    *;
}

# ----------------------------------------------------------------------------
# 2b. Google Play Billing 9.1.0 & CommonMark GFM Extensions
# ----------------------------------------------------------------------------
-keep class com.android.billingclient.api.** { *; }
-keep interface com.android.billingclient.api.** { *; }
-keep class com.ombhrum.fabushi.FabushiPayBilling** {
    *;
}
-keep class org.commonmark.ext.gfm.** { *; }

# ----------------------------------------------------------------------------
# 3. Headless Phone Control (:phone-control AccessibilityService)
# ----------------------------------------------------------------------------
-keep class com.wangzan101.mika.a11y.MikaAccessibilityService { *; }
-keep class com.ombhrum.fabushi.phonecontrol.** { *; }

# ----------------------------------------------------------------------------
# 4. Fabushi Android UI & ViewModels
# ----------------------------------------------------------------------------
-keep class * extends androidx.lifecycle.ViewModel {
    public <init>();
    public <init>(android.app.Application);
}

-keepclassmembers enum com.ombhrum.fabushi.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ----------------------------------------------------------------------------
# 7. OkHttp / Commons-Compress Optional Codecs & Safe Platform Warnings
# ----------------------------------------------------------------------------
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.**
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn sun.misc.Unsafe
-dontwarn com.google.errorprone.annotations.**
