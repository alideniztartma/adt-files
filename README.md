<div align="center">

# ADT FILES

**Dosyaların ve arşivlerin, ADT tarzında.**

ZArchiver'ın yaptığı her şeyi yapan, ADT Music ile aynı tasarım dilinde (Minimal · keskin köşeler · Archivo · yeşil vurgu) bir Android dosya yöneticisi ve arşivleyici.

</div>

## ◼ Neler yapar

**Arşiv oluşturma:** 7z, zip, tar, tar.gz, tar.bz2, tar.xz, tar.lz4, tar.zst, gz, bz2, xz, lz4, zst
- Sıkıştırma düzeyi (Kaydet → Ultra), yöntem (LZMA2, LZMA, PPMd, BZip2, Deflate)
- Şifreleme: 7z AES-256 (dosya adları dahil), zip AES-256 / ZipCrypto
- Parçalara bölme (7z.001…, bölünmüş zip), katı arşiv, çoklu iş parçacığı
- Her öğeyi ayrı arşive koyma, bittikten sonra kaynakları silme

**Arşiv açma:** 7z, zip, zipx, rar, rar5, tar, gz, bz2, xz, lzma, lz4, zst, z, iso, img, cab, arj, lzh/lha, chm, cpio, rpm, deb, wim, xar, dmg, udf, vhd, apk, jar, epub, cbz/cbr…
- Arşivin içinde klasör gibi gezinme, tek dosyayı açma/önizleme
- Seçili dosyaları çıkarma, şifreli ve çok parçalı arşivler (part1.rar, 7z.001, z01)
- Arşivi düzenleme: dosya ekle, sil, yeniden adlandır, klasör oluştur
- Arşiv testi, zip dosya adı kodlaması seçimi (CP866, Shift_JIS, CP1254…)

**Dosya yöneticisi:** kopyala / kes / yapıştır, yeniden adlandır, sil, yeni klasör/dosya, çoklu seçim, arama, sıralama, liste/ızgara, gizli dosyalar, küçük resimler, klasör boyutları, yer imleri, son klasörler, depolama birimleri (dahili, SD, USB), özellikler ve sağlama toplamları (MD5, SHA-1, SHA-256, SHA-512, CRC32), metin düzenleyici, görsel görüntüleyici, APK ve bölünmüş APK (apks/xapk/apkm) kurulumu, paylaş, birlikte aç.

**Çöp kutusu:** silinen dosya önce çöpe gider; şeritteki "Geri al" ile ya da çöp ekranından eski yerine döner. 7 / 30 / 90 gün sonra kendiliğinden boşalır (ya da elle). İstersen kapat.

**Depolama analizi:** yeri ne kaplıyor? Türlere, klasörlere ve en büyük dosyalara göre; seçip doğrudan sil.

**Son dosyalar:** az önce indirdiğin, çektiğin, değiştirdiğin her şey güne göre tek listede.

**İşler arka planda sürer:** ilerleme bildirimi, iptal, çakışmada "üzerine yaz / atla / yeniden adlandır · hepsine uygula".

## ◼ Dosyaların güvende

- Taşırken kaynak, kopyanın tamamı yazılıp doğrulanmadan silinmez. Disk dolarsa ya da iptal edersen her şey eski hâlinde kalır.
- Arşiv önce geçici yerde hazırlanır; "kaynakları sil" yalnızca arşiv baştan sona açılıp denetlendikten sonra çalışır.
- Arşivden çıkan hiçbir dosya seçtiğin klasörün dışına yazamaz (`../`, mutlak yol, bağlantı). Şüpheli derecede büyüyen arşivde önce sorulur.
- Uygulama internete bağlanmaz; hiçbir dosya telefondan çıkmaz.

## ◼ Kurulum

1. [**Releases**](https://github.com/alideniztartma/adt-files/releases/latest) sayfasından son `ADT Files build N` APK'sını indir.
2. Telefonda aç, *"bilinmeyen kaynaklara izin ver"* de, kur.
3. İlk açılışta **tüm dosyalara erişim** iznini ver.

APK'yı GitHub Actions derler (`.github/workflows/build.yml`), bilgisayara bir şey kurman gerekmez. Her değişiklikte testler çalışır; yalnızca `main` dalı sürüm yayınlar.

**Teknolojiler:** Kotlin · Jetpack Compose (Material yok, her şey özel çizim) · 7-Zip-JBinding (p7zip) · zip4j · Apache Commons Compress · XZ for Java · zstd-jni · Coil

<sub>7-Zip © Igor Pavlov (LGPL). ADT Files, ZArchiver ile bağlantılı değildir.</sub>
