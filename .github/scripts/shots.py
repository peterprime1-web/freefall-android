import os, re, subprocess, time

def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, check=False).stdout

def tap(pattern):
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    xml = adb("shell", "cat", "/sdcard/ui.xml").decode("utf-8", "replace")
    for node in re.findall(r"<node [^>]*>", xml):
        if re.search(r'(text|content-desc)="(%s)' % pattern, node):
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            time.sleep(2)
            return True
    print("not found:", pattern)
    return False

def shot(name):
    with open(f"shots/{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p"))

os.makedirs("shots", exist_ok=True)
def dump():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    return adb("shell", "cat", "/sdcard/ui.xml").decode("utf-8", "replace")

def texts(name):
    shot(name)
    print("=== " + name, re.findall(r'text="([^"]+)"', dump())[:40], flush=True)

PKG = "run.freefall.android"
adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
for perm in ("RECORD_AUDIO", "POST_NOTIFICATIONS"):
    adb("shell", "pm", "grant", PKG, "android.permission." + perm)
adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")
adb("shell", "settings", "put", "secure", "enabled_accessibility_services", PKG + "/" + PKG + ".FreefallAccessibilityService")
adb("shell", "settings", "put", "secure", "accessibility_enabled", "1")
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
time.sleep(8)
tap("Wait")
tap("Settings tab")
tap("Paste your Gemini key")
adb("shell", "input", "text", "FAKEKEY123")
adb("shell", "input", "keyevent", "111")
time.sleep(1)
tap("Safety tab")
tap("Drive: .*")
tap("Allow screen control in Drive mode")
tap("Chat tab")
texts("a-before")
tap(".*Start")
texts("b-dialog")
tap("Continue|CONTINUE")
time.sleep(3)
texts("c-after-3s")
time.sleep(25)
texts("d-after-30s")
for tab in ("Settings", "Safety", "Chat"):
    tap(tab + " tab")
    texts("e-" + tab)
tap(".*Pause|.*Start|.*Resume")
texts("f-header-button")
log = adb("logcat", "-d").decode("utf-8", "replace")
print("=== LOGCAT")
keep = re.compile("FATAL|AndroidRuntime|ANR in|Primus|freefall|python|Skipped \\d+ frames|Input dispatching", re.I)
print("\n".join([l for l in log.splitlines() if keep.search(l)][-150:]))
