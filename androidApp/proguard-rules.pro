# ===== kotlinx.serialization 保护规则 =====
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.jmcomic.kmp.**$$serializer { *; }
-keepclassmembers class com.jmcomic.kmp.** {
    *** Companion;
}
-keepclasseswithmembers class com.jmcomic.kmp.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ===== 领域模型与 SQLite/JSON 持久化枚举保护（防止枚举名被混淆导致历史数据反序列化失败） =====
-keep class com.jmcomic.kmp.core.model.** { *; }
-keep class com.jmcomic.kmp.core.export.LocalMetaJson { *; }
-keep class com.jmcomic.kmp.core.export.LocalMetaJson$** { *; }

-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ===== 保留可读堆栈行号 =====
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ===== OkHttp / 仅服务端可选 TLS 提供者忽略警告 =====
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
