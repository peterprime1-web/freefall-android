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
adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
adb("shell", "am", "start", "-W", "-n", "run.freefall.android/.MainActivity")
time.sleep(8)
tap("Wait")
shot("1-chat")
for i, tab in enumerate(["Files", "Settings", "Safety", "Activity"], 2):
    if tap(tab + " tab"):
        shot(f"{i}-{tab.lower()}")
adb("shell", "am", "start", "-a", "android.settings.APPLICATION_DETAILS_SETTINGS", "-d", "package:run.freefall.android")
time.sleep(4)
shot("6-appinfo")
