# telefon.py içinden çalışır: TEST APK'sını elle kullanır gibi dener.
import io, random, tempfile, hashlib
SD = "/sdcard"
sonuc = []
def denetle(ad, ok, ek=""):
    sonuc.append((ad, bool(ok))); yaz("TAMAM " if ok else "!!! OLMADI", ad, ek)

def dok():
    for _ in range(4):
        sh("rm -f /sdcard/.ui.xml; uiautomator dump /sdcard/.ui.xml", timeout=40)
        x = adb("shell", "cat /sdcard/.ui.xml", bin=True)
        try: return ET.fromstring(x.decode(errors="replace"))
        except Exception: time.sleep(0.6)
    return ET.fromstring("<h/>")

def bul(yazi, kok=None, tam=True, son=False):
    kok = dok() if kok is None else kok
    r = []
    for n in kok.iter("node"):
        for v in (n.get("text", ""), n.get("content-desc", "")):
            if (v == yazi) if tam else (yazi in v):
                a = list(map(int, re.findall(r"-?\d+", n.get("bounds", "[0,0][0,0]"))))
                if a[2] > a[0] and a[3] > a[1]: r.append(((a[0] + a[2]) // 2, (a[1] + a[3]) // 2)); break
    return (r[-1] if son else r[0]) if r else None

def bekle(yazi, sure=12, **k):
    b = time.time() + sure
    while time.time() < b:
        p = bul(yazi, **k)
        if p: return p
        time.sleep(0.4)
    return None

def dokun(yazi, sure=12, uzun=False, **k):
    p = bekle(yazi, sure, **k)
    if not p:
        yaz("   bulunamadı:", yazi, "| ekranda:", [n.get("text") or n.get("content-desc") for n in dok().iter("node") if n.get("text") or n.get("content-desc")][:40])
        cek("bulunamadi-" + re.sub(r"\W", "", yazi)[:20]); return False
    sh(f"input swipe {p[0]} {p[1]} {p[0]} {p[1]} 900" if uzun else f"input tap {p[0]} {p[1]}")
    time.sleep(0.9); return True

def cek(ad):
    b = adb("exec-out", "screencap", "-p", bin=True)
    try: Image.open(io.BytesIO(b)).convert("RGB").resize((540, 1200)).save(f"{CIKTI}/{ad}.jpg", quality=88)
    except Exception as e: yaz("resim yok", ad, e)

def git(yol):
    sh(f"am start -n {ACT} --es com.alideniz.adtfiles.KLASOR '{yol}'"); time.sleep(1.4)
def geri(): sh("input keyevent 4"); time.sleep(0.9)
def say(yol): return int((sh(f"find '{yol}' -type f 2>/dev/null | wc -l").strip() or "0").split()[-1])
def artik(yol): return [x for x in sh(f"find '{yol}' -name '.adt-*' -o -name '*.adtpart' 2>/dev/null").split("\n") if x.strip()]
def ozet(yol): return sh(f"cd '{yol}' && find . -type f | sort | xargs -d '\\n' md5sum | md5sum").split()[0]

def ornekler():
    d = tempfile.mkdtemp(); rnd = random.Random(5)
    def w(p, b):
        p = os.path.join(d, p); os.makedirs(os.path.dirname(p), exist_ok=True); open(p, "wb").write(b)
    for i in range(60):
        im = Image.linear_gradient("L").resize((800, 600)).convert("RGB")
        im = Image.blend(im, Image.new("RGB", (800, 600), tuple(rnd.randrange(40, 230) for _ in range(3))), 0.7)
        os.makedirs(f"{d}/DCIM/Camera", exist_ok=True); im.save(f"{d}/DCIM/Camera/IMG_{2026}{1200 + i}.jpg", quality=85)
    for i, n in enumerate(["Fizik notları.txt", "Çalışma planı.txt", "İğne deliği.md"]): w(f"Ders/{n}", (f"satır {i}\n" * 300).encode())
    w("Ders/sunum.pptx", rnd.randbytes(900_000)); w("Ders/kitap.pdf", rnd.randbytes(2_500_000)); w("Ders/kitap kopya.pdf", open(f"{d}/Ders/kitap.pdf", "rb").read())
    for i in range(3000): w(f"Buyuk/k{i % 20}/dosya {i}.txt", rnd.randbytes(rnd.randrange(200, 6000)))
    subprocess.run(["7z", "a", "-tzip", "../odev.zip", "."], cwd=f"{d}/Ders", capture_output=True)
    subprocess.run(["7z", "a", "-tzip", "-r", f"{d}/hepsi.zip", "Buyuk", "DCIM", "Ders"], cwd=d, capture_output=True)
    subprocess.run(["7z", "a", "-pokul", "-mhe=on", f"{d}/sifreli.7z", "Ders"], cwd=d, capture_output=True)
    subprocess.run(["zip", "-q", "-r", f"{d}/hepsi2.zip", "Buyuk", "DCIM", "Ders"], cwd=d, capture_output=True) if not os.path.exists(f"{d}/hepsi.zip") else None
    for f in ("hepsi.zip", "sifreli.7z"): adb("push", f"{d}/{f}", f"{SD}/{f}", timeout=200)
    adb("push", os.path.join(d, "odev.zip"), f"{SD}/Download/odev.zip", timeout=60)
    sh(f"cd {SD} && unzip -q -o hepsi.zip && mkdir -p Arsivler Hedef && mv hepsi.zip Arsivler/ && mv sifreli.7z Arsivler/", timeout=300)
    yaz("örnek dosya:", say(SD + "/Buyuk"), say(SD + "/DCIM"), say(SD + "/Ders"), "|", sh(f"ls {SD}").split())

def soguk(n=6):
    t = []
    for _ in range(n):
        sh(f"am force-stop {PKG}"); time.sleep(1.2)
        m = re.search(r"TotalTime: (\d+)", sh(f"am start -W -n {ACT}")); t.append(int(m.group(1)) if m else -1); time.sleep(1.5)
    yaz("açılış (ms):", t, "ortanca", sorted(t)[len(t) // 2])

def akicilik(ad, hareket):
    sh(f"dumpsys gfxinfo {PKG} reset"); hareket()
    g = sh(f"dumpsys gfxinfo {PKG}")
    al = lambda p: (re.search(p, g) or [0, "?"])[1]
    yaz("akıcılık", ad, "kare", al(r"Total frames rendered: (\d+)"), "takılan", al(r"Janky frames: (\d+ \([\d.]+%\))"), "50%", al(r"50th percentile: (\d+)"), "90%", al(r"90th percentile: (\d+)"), "99%", al(r"99th percentile: (\d+)"))

def kaydir():
    for bas, son in ((1700, 500),) * 5 + ((600, 1800),) * 5:
        sh(f"input swipe 540 {bas} 540 {son} 220"); time.sleep(0.25)

def ekran():
    yaz(adb("install", "-r", "-g", apk("/deneme/"), timeout=200).strip())
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow"); sh("settings put system font_scale 1.0"); sh("cmd uimode night no")
    for k in ("window_animation_scale", "transition_animation_scale"): sh(f"settings put global {k} 0")
    adb("logcat", "-c"); ornekler(); soguk()
    git(SD); cek("01-ana"); denetle("ana klasör açıldı", bekle("Ders"))
    dokun("Menü"); time.sleep(0.8); cek("02-menu"); geri()
    # büyük klasör
    git(SD + "/DCIM/Camera"); time.sleep(2); cek("03-foto"); akicilik("fotoğraf listesi", kaydir)
    git(SD + "/Buyuk/k1"); akicilik("dosya listesi", kaydir)
    cokme("gezinme")

    # klasör kopyalama + galeri
    git(SD)
    if dokun("Ders", uzun=True) and dokun("Kopyala"):
        git(SD + "/Hedef"); cek("04-yapistir"); dokun("Buraya yapıştır")
        for _ in range(20):
            if say(SD + "/Hedef/Ders") == 6: break
            time.sleep(0.5)
        denetle("klasör kopyalandı, içeriği aynı", ozet(SD + "/Hedef/Ders") == ozet(SD + "/Ders")); denetle("geçici klasör kalmadı", not artik(SD), artik(SD))
        time.sleep(4)
        m = sh("content query --uri content://media/external/file --projection _data --where \"_data LIKE '%Hedef/Ders%'\"")
        denetle("telefonun dosya dizini kopyayı görüyor", "Hedef/Ders/kitap.pdf" in m, m.count("Row:"))
        denetle("dizinde geçici ad yok", ".adt-" not in m)

    # kopyalama ortasında uygulama öldürülür
    git(SD)
    if dokun("Buyuk", uzun=True) and dokun("Kopyala"):
        git(SD + "/Hedef"); once = ozet(SD + "/Buyuk"); dokun("Buraya yapıştır"); time.sleep(1.2)
        yarim = artik(SD); sh(f"am force-stop {PKG}"); time.sleep(0.8)
        denetle("öldürülünce yarım klasör görünmüyor", say(SD + "/Hedef/Buyuk") in (0, 3000), f"gizli geçici: {len(yarim)}")
        denetle("kaynak eksiksiz", ozet(SD + "/Buyuk") == once)
        git(SD + "/Hedef"); time.sleep(5); denetle("yeniden açılınca geçici klasör silindi", not artik(SD), artik(SD))
    cokme("kopyalama")

    # telefon dolunca
    bos = int(re.findall(r"\s(\d+)\s+\d+%", sh("df -k /data"))[0])
    sh(f"fallocate -l {(bos - 6000) * 1024} /data/local/tmp/dolu", timeout=60); yaz("bırakılan yer (KB):", re.findall(r"\s(\d+)\s+\d+%", sh("df -k /data")))
    git(SD)
    if dokun("Buyuk", uzun=True) and dokun("Kopyala"):
        git(SD + "/Hedef"); dokun("Buraya yapıştır"); time.sleep(3); cek("05-yer-yok")
        denetle("yer yokken yarım kopya yok", say(SD + "/Hedef/Buyuk") == 0 and not artik(SD))
        denetle("yer yok diye söylüyor", bul("yer yok", tam=False) or bul("Yeterli yer", tam=False))
    sh("rm -f /data/local/tmp/dolu"); sh(f"am force-stop {PKG}")

    # arşiv: aç, içindeki metni düzenle, geri kaydet
    git(SD + "/Download"); dokun("odev.zip"); time.sleep(1.5)
    if bul("Aç") : dokun("Aç")
    elif bul("İçeriği görüntüle"): dokun("İçeriği görüntüle")
    cek("06-arsiv"); eski = sh(f"unzip -p {SD}/Download/odev.zip 'Fizik notları.txt' | md5sum")
    if dokun("Fizik notları.txt"):
        time.sleep(2); cek("07-duzenleyici"); sh("input tap 500 900"); time.sleep(0.8); sh("input text DENEMEYAZISI"); time.sleep(0.8)
        dokun("Kaydet"); time.sleep(1); geri()
        if not bul("Arşive kaydedilsin mi?"): geri()
        time.sleep(1); cek("08-arsive-kaydet")
        denetle("arşive kaydetmeyi soruyor", bekle("Arşive kaydedilsin mi?", 6))
        dokun("Kaydet", son=True); time.sleep(3)
        denetle("değişiklik arşivin içinde", "DENEMEYAZISI" in sh(f"unzip -p {SD}/Download/odev.zip 'Fizik notları.txt'"))
        adb("pull", f"{SD}/Download/odev.zip", f"{CIKTI}/x.zip"); t = subprocess.run(["7z", "t", f"{CIKTI}/x.zip"], capture_output=True).stdout.decode()
        denetle("arşiv 7-Zip ile sağlam", "Everything is Ok" in t, re.findall(r"Files: \d+", t)); os.remove(f"{CIKTI}/x.zip")
    cokme("arşiv düzenleme")

    # şifreli 7z: bir kez sorar
    git(SD + "/Arsivler"); dokun("sifreli.7z"); time.sleep(1.2)
    for y in ("Aç", "İçeriği görüntüle"):
        if bul(y): dokun(y); break
    time.sleep(1); cek("09-sifre"); sh("input text okul"); sh("input keyevent 66"); time.sleep(2)
    if not bul("Ders"): dokun("Aç", son=True); time.sleep(2)
    denetle("şifreli arşiv açıldı", bekle("Ders", 6)); cek("10-sifreli-icerik")
    geri(); geri(); git(SD + "/Arsivler"); dokun("sifreli.7z"); time.sleep(1.2)
    for y in ("Aç", "İçeriği görüntüle"):
        if bul(y): dokun(y); break
    denetle("ikinci açışta şifre sormadı", bekle("Ders", 6))

    # büyük arşivi çıkar
    git(SD + "/Arsivler"); dokun("hepsi.zip"); time.sleep(1.2); cek("11-arsiv-menu")
    b = time.time()
    if dokun("./hepsi/ klasörüne çıkar", 4, tam=False) or dokun("Buraya çıkar", 4):
        while time.time() - b < 90 and say(SD + "/Arsivler/hepsi") < 3066: time.sleep(1)
        yaz("3066 dosyalık zip çıkarma (sn):", round(time.time() - b, 1))
        denetle("zip eksiksiz çıktı", ozet(SD + "/Arsivler/hepsi/Buyuk") == ozet(SD + "/Buyuk"))
    cokme("arşiv çıkarma")

    # toplu ad, aynı dosyalar, ayarlar
    git(SD + "/Hedef/Ders"); dokun("kitap.pdf", uzun=True); dokun("Tümünü seç"); dokun("Diğer")
    if dokun("Toplu ad değiştir…"):
        dokun("Tatil"); sh("input text Not"); time.sleep(0.5); sh("input keyevent 111"); time.sleep(0.8); cek("12-toplu-ad")
        dokun("adı değiştir", tam=False); time.sleep(1.5)
        l = sh(f"ls {SD}/Hedef/Ders").split("\n"); denetle("toplu ad değişti, dosya kaybolmadı", len([x for x in l if x.startswith("Not ")]) == 6, l)
    git(SD); dokun("Menü"); dokun("Depolama", 5, tam=False); time.sleep(3); cek("13-analiz")
    if dokun("Aynı dosyaları bul"): bekle("fazladan kopyaların kapladığı yer", 40); cek("14-ayni"); denetle("aynı dosyalar listelendi", bul("kitap kopya.pdf"))
    git(SD); dokun("Menü"); dokun("Ayarlar"); cek("15-ayarlar"); geri()
    sh("cmd uimode night yes"); time.sleep(1.5); git(SD); cek("16-koyu-ana"); dokun("Menü"); cek("17-koyu-menu"); geri()
    git(SD + "/DCIM/Camera"); time.sleep(1.5); cek("18-koyu-foto")
    cokme("araçlar")
    yaz("SONUÇ", sum(o for _, o in sonuc), "/", len(sonuc), "| olmayan:", [a for a, o in sonuc if not o])

ekran()
