#!/usr/bin/env python3
"""Sanal telefonda ADT Files TEST: motor hızı (cihaz testi) ve ekranlar."""
import glob, os, re, subprocess, sys, time, traceback, xml.etree.ElementTree as ET
from PIL import Image

APK, CIKTI, BOLUM = sys.argv[1:4]
PKG = "com.alideniz.adtfiles.deneme"
ACT = f"{PKG}/com.alideniz.adtfiles.MainActivity"
os.makedirs(CIKTI, exist_ok=True)
rapor = open(f"{CIKTI}/rapor.txt", "w")

def yaz(*a):
    s = " ".join(str(x) for x in a); print(s, flush=True); rapor.write(s + "\n"); rapor.flush()

def adb(*a, bin=False, timeout=90):
    try:
        r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
        return r.stdout if bin else (r.stdout + r.stderr).decode(errors="replace")
    except subprocess.TimeoutExpired:
        return b"" if bin else "ZAMANASIMI"

def sh(c, **k): return adb("shell", c, **k)
def apk(parca): return [p for p in glob.glob(f"{APK}/**/*.apk", recursive=True) if parca in p][0]

def cokme(ad):
    l = adb("logcat", "-d", "-v", "brief", "*:E").splitlines()
    i = [k for k, x in enumerate(l) if ("FATAL EXCEPTION" in x or "ANR in" in x or "Fatal signal" in x)]
    i = [k for k in i if any("adtfiles" in x for x in l[k:k + 6])]
    if i: yaz("!!! ÇÖKME", ad); [yaz("   ", x) for x in l[i[0]:i[0] + 40]]
    else: yaz("çökme yok:", ad)
    adb("logcat", "-c")

def motor():
    yaz(adb("install", "-r", "-g", apk("/debug/app-debug.apk"), timeout=200).strip())
    yaz(adb("install", "-r", "-g", apk("androidTest"), timeout=200).strip())
    sh("appops set com.alideniz.adtfiles.debug MANAGE_EXTERNAL_STORAGE allow")
    adb("logcat", "-c")
    o = sh("am instrument -w com.alideniz.adtfiles.debug.test/androidx.test.runner.AndroidJUnitRunner", timeout=1500)
    yaz(o[-3000:])
    for x in adb("logcat", "-d", "-v", "raw", "-s", "HIZ:I").splitlines(): yaz("HIZ", x)
    g = adb("logcat", "-d", "-v", "raw", "-s", "art:I", "alideniz.adtfiles.debug:I")
    yaz("çöp toplama satırı:", len([x for x in g.splitlines() if "GC" in x and "freed" in x]))
    cokme("motor")

ekran_py = os.path.join(os.path.dirname(__file__), "ekran.py")
try:
    if BOLUM == "motor": motor()
    elif os.path.exists(ekran_py): exec(open(ekran_py).read())
except Exception:
    yaz("BETİK HATASI", traceback.format_exc())
