# MemoTrace R8 / ProGuard rules
# Keep only AMap 3D Map SDK classes & JNI bridges; unused Search and Location classes are allowed to be stripped.

-dontwarn com.amap.api.**
-dontwarn com.autonavi.**

-keep class com.amap.api.maps.** { *; }
-keep class com.amap.api.mapcore.** { *; }
-keep class com.amap.api.col.** { *; }
-keep class com.autonavi.amap.mapcore.** { *; }
-keep class com.autonavi.base.** { *; }
-keep class com.autonavi.extra.** { *; }
-keep class com.autonavi.ae.** { *; }
-keep class com.autonavi.aps.** { *; }
-keep class com.autonavi.config.** { *; }
