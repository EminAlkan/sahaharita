# JavaScript köprüsü küçültmede silinmesin
-keepclassmembers class com.sahaharita.app.Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
