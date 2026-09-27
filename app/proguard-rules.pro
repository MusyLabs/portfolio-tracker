# R8 (minify + shrink) — safe targeted rules. No blanket -keep on our code:
# every Moshi model uses codegen (@JsonClass generateAdapter=true) and moshi 1.15
# ships consumer rules that keep the models + their generated adapters. Retrofit,
# WorkManager, Compose all ship their own consumer rules.

# --- Moshi codegen (belt & suspenders on top of the bundled rules) ---
-keep class com.pouya.portfolio.data.remote.** {
    <init>();
}
-if @com.squareup.moshi.JsonClass class *
-keep class <1> {
    <init>();
}
-keep class <1>JsonAdapter {
    <init>(...);
    <fields>;
}

# --- Retrofit service interfaces are created via reflection proxy ---
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation

# --- AppWidget providers + activities referenced from AndroidManifest are kept
# by AAPT automatically; nothing extra needed here.

# OkHttp/Okio silence optional-check warnings on newer JDKs
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
