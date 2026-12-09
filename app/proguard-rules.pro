# MangaWeave release 混淆规则
# 原则：只保留反射/Gson/数据库需要的元数据，其余代码正常混淆与裁剪。

# 保留泛型签名、注解与内部类信息：Gson、Kotlin、Compose 运行时都依赖。
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,AnnotationDefault
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ---------------- Gson ----------------
# 数据模型与规则模型由 Gson 直接反射字段，字段名必须保持。
-keep class app.mangaweave.data.** { *; }
-keep class app.mangaweave.rule.** { *; }

-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-dontwarn com.google.gson.**

# ---------------- SQLite ----------------
# SQLiteOpenHelper 子类由框架按类名反射实例化，构造与回调都不能被裁掉。
-keep class * extends android.database.sqlite.SQLiteOpenHelper { *; }
-keepclassmembers class * extends android.database.sqlite.SQLiteOpenHelper {
    <init>(...);
    public void onConfigure(android.database.sqlite.SQLiteDatabase);
    public void onCreate(android.database.sqlite.SQLiteDatabase);
    public void onUpgrade(android.database.sqlite.SQLiteDatabase, int, int);
    public void onDowngrade(android.database.sqlite.SQLiteDatabase, int, int);
    public void onOpen(android.database.sqlite.SQLiteDatabase);
}

# ---------------- OkHttp / Okio ----------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ---------------- Compose / Kotlin ----------------
# Compose 编译产物与 Kotlin 元数据需要保留注解和 Metadata。
-keep class kotlin.Metadata { *; }
-keepclassmembers class **$WhenMappings { <fields>; }
-dontwarn androidx.compose.**

# ---------------- 协程 ----------------
# ServiceLoader 发现 MainDispatcherFactory，实现类不能被重命名/裁掉。
-keep class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keep class kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keepnames class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# ---------------- ZXing / 扫码 ----------------
-keep class com.google.zxing.** { *; }
-keep class com.journeyapps.barcodescanner.** { *; }
-dontwarn com.google.zxing.**

# ---------------- json-path / jsoup ----------------
# json-path 通过 ServiceLoader/反射加载 JsonProvider 与 MappingProvider。
-keep class * implements com.jayway.jsonpath.spi.json.JsonProvider { *; }
-keep class * implements com.jayway.jsonpath.spi.mapper.MappingProvider { *; }
-keep class com.jayway.jsonpath.** { *; }
-dontwarn com.jayway.jsonpath.**
-dontwarn org.slf4j.**
-dontwarn net.minidev.**
-dontwarn com.fasterxml.jackson.**

# ---------------- 应用入口 ----------------
-keep class app.mangaweave.MangaWeaveApp { *; }
-keep class app.mangaweave.MainActivity { *; }
-keep class app.mangaweave.ui.scan.QrScanActivity { *; }

-dontwarn org.jetbrains.annotations.**
