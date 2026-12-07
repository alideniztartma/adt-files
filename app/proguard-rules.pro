# ADT Files — R8 kuralları
-dontobfuscate
-ignorewarnings
# 7-Zip-JBinding JNI ile Java sınıflarına isimle erişir
-keep class net.sf.sevenzipjbinding.** { *; }
-keep class com.github.luben.zstd.** { *; }
-keep class net.lingala.zip4j.** { *; }
-keep class org.apache.commons.compress.** { *; }
-keep class org.tukaani.xz.** { *; }
-dontwarn **
