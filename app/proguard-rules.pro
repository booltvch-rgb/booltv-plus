# אין כללים מיוחדים: הספריות מגיעות עם כללי R8 משלהן.

# נגן הגיבוי VLC (קוד מקומי קורא למחלקות האלה בשם)
-keep class org.videolan.libvlc.** { *; }
-dontwarn org.videolan.libvlc.**

# ממשק JavaScript של נגן היוטיוב המוטמע
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# TDLib JNI and generated Java types
-keep class org.drinkless.tdlib.** { *; }
-dontwarn org.drinkless.tdlib.**
