# Keep Capacitor custom plugin methods and callbacks from R8/ProGuard shrinking
-keep class dev.flydreamkm.stirlingpdf.plugin.** { *; }
-keepclassmembers class * extends com.getcapacitor.Plugin {
    @com.getcapacitor.PluginMethod <methods>;
    @com.getcapacitor.annotation.ActivityCallback <methods>;
    @com.getcapacitor.annotation.PermissionCallback <methods>;
}
