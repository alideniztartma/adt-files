package com.alideniz.adtfiles.archive

import com.alideniz.adtfiles.ops.OverwriteMode

/**
 * Oluşturulabilen arşiv türleri (ZArchiver ile aynı liste).
 * [ext] dosya uzantısı, [label] arayüzde görünen ad.
 */
enum class ArchiveType(
    val ext: String,
    val label: String,
    /** Şifre destekler mi. */
    val canEncrypt: Boolean,
    /** Birden çok dosya alabilir mi (gz/bz2/xz/lz4/zst tek dosya sıkıştırır). */
    val multiFile: Boolean,
    /** Sıkıştırma düzeyi anlamlı mı. */
    val hasLevel: Boolean,
    /** Parçalara bölme (çok ciltli) destekler mi. */
    val canSplit: Boolean,
) {
    SEVEN_Z("7z", "7z", canEncrypt = true, multiFile = true, hasLevel = true, canSplit = true),
    ZIP("zip", "zip", canEncrypt = true, multiFile = true, hasLevel = true, canSplit = true),
    TAR("tar", "tar", canEncrypt = false, multiFile = true, hasLevel = false, canSplit = false),
    TAR_GZ("tar.gz", "tar.gz", canEncrypt = false, multiFile = true, hasLevel = true, canSplit = false),
    TAR_BZ2("tar.bz2", "tar.bz2", canEncrypt = false, multiFile = true, hasLevel = true, canSplit = false),
    TAR_XZ("tar.xz", "tar.xz", canEncrypt = false, multiFile = true, hasLevel = true, canSplit = false),
    TAR_LZ4("tar.lz4", "tar.lz4", canEncrypt = false, multiFile = true, hasLevel = false, canSplit = false),
    TAR_ZST("tar.zst", "tar.zst", canEncrypt = false, multiFile = true, hasLevel = true, canSplit = false),
    GZ("gz", "gzip", canEncrypt = false, multiFile = false, hasLevel = true, canSplit = false),
    BZ2("bz2", "bzip2", canEncrypt = false, multiFile = false, hasLevel = true, canSplit = false),
    XZ("xz", "xz", canEncrypt = false, multiFile = false, hasLevel = true, canSplit = false),
    LZ4("lz4", "lz4", canEncrypt = false, multiFile = false, hasLevel = false, canSplit = false),
    ZST("zst", "zstd", canEncrypt = false, multiFile = false, hasLevel = true, canSplit = false),
}

/** 7z / zip sıkıştırma yöntemi. */
enum class CompressMethod(val label: String) {
    LZMA2("LZMA2"), LZMA("LZMA"), PPMD("PPMd"), BZIP2("BZip2"), DEFLATE("Deflate"), DEFLATE64("Deflate64"), STORE("Kaydet (sıkıştırmasız)")
}

enum class ZipEncryption(val label: String) { AES256("AES-256"), ZIPCRYPTO("ZipCrypto (eski)") }

/** Sıkıştırma ayarları (Sıkıştır diyaloğundan gelir). */
data class CompressOptions(
    val type: ArchiveType = ArchiveType.SEVEN_Z,
    /** 0 = sıkıştırmasız (kaydet), 1 = en hızlı, 5 = normal, 9 = en iyi (ultra). */
    val level: Int = 5,
    /** null = türün varsayılanı (7z → LZMA2, zip → Deflate). */
    val method: CompressMethod? = null,
    val password: String? = null,
    /** 7z: dosya adlarını da şifrele (başlık şifreleme). */
    val encryptNames: Boolean = false,
    val zipEncryption: ZipEncryption = ZipEncryption.AES256,
    /** 7z katı (solid) arşiv. */
    val solid: Boolean = true,
    /** 0 = bölme yok; aksi halde her parçanın bayt cinsinden boyutu. */
    val volumeSize: Long = 0,
    /** 0 = otomatik. */
    val threads: Int = 0,
    /** Bittikten sonra kaynak dosyaları sil. */
    val deleteSource: Boolean = false,
    /** Her seçili öğeyi ayrı arşive koy. */
    val separateArchives: Boolean = false,
)

/** Çıkarma ayarları. */
data class ExtractOptions(
    /** Hedef klasör (yoksa oluşturulur). */
    val destDir: String,
    val password: String? = null,
    val overwrite: OverwriteMode = OverwriteMode.ASK,
    /**
     * Yalnızca bu girdiler (arşiv içi yollar). Klasör yolu verilirse altındaki her şey.
     * null = tümü.
     */
    val entries: List<String>? = null,
    /**
     * Girdiler çıkarılırken yollarından atılacak arşiv içi önek
     * (ör. "a/b/" klasöründen seçilenler hedefe "a/b/" olmadan yazılsın diye).
     */
    val stripPrefix: String = "",
    /** zip dosya adları için karakter kodlaması (ör. "CP866", "Shift_JIS"); null = otomatik/UTF-8. */
    val charset: String? = null,
    /** Bittikten sonra arşivi sil. */
    val deleteArchive: Boolean = false,
)

/** Arşiv içindeki tek girdi. [path] "/" ile ayrılmış, başında "/" olmayan yol. */
data class ArchiveEntry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val packedSize: Long,
    val modified: Long,
    val encrypted: Boolean,
    val crc: Long? = null,
    val method: String? = null,
    /** Motorun kendi sıra numarası (7-Zip indeksi); motor dışında anlamı yoktur. */
    val index: Int = -1,
)

/** Açılmış arşivin özeti. [entries] arşivdeki TÜM girdiler (klasörler sentezlenmiş olarak dahil). */
data class ArchiveInfo(
    val path: String,
    /** "7z", "ZIP", "RAR5", "ISO"… */
    val format: String,
    val entries: List<ArchiveEntry>,
    val encrypted: Boolean,
    val headerEncrypted: Boolean,
    val solid: Boolean,
    val multiVolume: Boolean,
    val comment: String?,
    val totalSize: Long,
    val packedSize: Long,
    /** Düzenlenebilir mi (dosya ekle / sil / yeniden adlandır): 7z, zip, tar ve tar.* için true. */
    val editable: Boolean,
)

data class TestResult(val ok: Boolean, val checked: Int, val errors: List<String>)

class PasswordRequiredException(msg: String = "Şifre gerekli") : Exception(msg)
class WrongPasswordException(msg: String = "Şifre yanlış") : Exception(msg)
class UnsupportedArchiveException(msg: String) : Exception(msg)
