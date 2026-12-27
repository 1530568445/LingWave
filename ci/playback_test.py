"""Black-box playback check using just the APK and a locally generated example."""
import os, re, subprocess as sp, time
import uiautomator2 as u2
from pathlib import Path
from xml.etree import ElementTree as ET

tmp=Path(os.environ['RUNNER_TEMP'])
pkg="app.lingwave.viewer"
component=pkg+"/.Main"
def adb(*args,check=True):
    return sp.run(["adb",*args],stdout=sp.PIPE,stderr=sp.STDOUT,text=True,
                  errors='replace',check=check,timeout=32).stdout.strip()

def sh(*args,**kwargs):
    return adb("shell",*args,**kwargs)

def capture():
    shot=sp.check_output(["adb","exec-out","screencap","-p"],timeout=20)
    (tmp/"playback-test.png").write_bytes(shot)

device=u2.connect(os.environ['ANDROID_SERIAL'])
def screen():
    for attempt in range(3):
        try:
            doc=ET.fromstring(device.dump_hierarchy(compressed=False))
            nodes=[(n.get("text","").strip(),n.get("bounds","")) for n in doc.iter("node") if n.get("text","").strip()]
            if nodes:
                return nodes
        except Exception as err:
            print("Read screen retry",type(err).__name__)
        time.sleep(.6)
    return []

def press(nodes,needle):
    # Prefer the exact button over a longer hint containing its label.
    for label,bounds in sorted(nodes,key=lambda n:n[0]!=needle):
        if label==needle or (needle=="LingWave-test" and label.startswith(needle)):
            x,y,u,v=map(int,re.findall(r'\d+',bounds))
            sh("input","tap",str((x+u)//2),str((y+v)//2))
            return True
    return False

def check():
    # Use a completely new emulator without any private files or accounts.
    sh("settings","put","system","screen_off_timeout","600000")
    sh("wm","size","1080x2400")
    sh("wm","density","400")
    sh("svc","power","stayon","true")
    path="/sdcard/Movies/LingWave-test.mp4"
    sh("mkdir","-p","/sdcard/Movies")
    adb("push",str(tmp/"LingWave-test.mp4"),path)
    sh("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+path,check=False)
    time.sleep(3)
    sh("am","start","-W","-n",component)
    time.sleep(2)
    home=screen()
    print("Home:",home[:12],flush=True)
    assert press(home,"选择手机里的视频"),"Missing local picker"
    for attempt in range(18):
        time.sleep(2)
        picker=screen()
        print("Picker:",picker[:14],flush=True)
        if press(picker,"LingWave-test"):
            break
        if attempt==1:
            press(picker,"Videos")
        elif attempt in (5,11) and any(name=="No items" for name,_ in picker):
            sh("input","keyevent","4")
            time.sleep(1)
            press(screen(),"选择手机里的视频")
        elif attempt==2:
            press(picker,"Movies")
    else:
        raise AssertionError("Test clip did not appear in system picker")
    time.sleep(3)
    player=screen()
    print("Player:",player,flush=True)
    assert press(player,"开始翻译"),"Playback screen did not load"
    time.sleep(1)
    started=screen()
    print("After Start:",started[:18],flush=True)
    assert not any(t.startswith("准备好后") for t,_ in started), "Start button did not trigger translation"
    deadline=time.monotonic()+210
    last=[]
    while time.monotonic()<deadline:
        time.sleep(2)
        nodes=screen()
        texts=[name for name,b in nodes]
        if texts!=last:
            print("Caption screen:",texts[:15],flush=True)
            last=texts
        if any(re.search(r"失败|中断|无法初始化|无法播放|跟不上播放",t) for t in texts):
            raise AssertionError("An error was rendered in the player")
        zh=[t for t in texts if re.search(r'电脑|计算机|桌子|桌上|互联网|因特网|服务器|办公室|网络|连接到|学习',t) and not t.startswith("本机翻译")]
        en=[t for t in texts if re.search(r'\b(computer|table|internet|learning|server|office|network|connect)\b',t,re.I)]
        if zh and en:
            capture()
            print("PASS: the exact downloaded APK decoded a local MP4 and displayed both languages.",flush=True)
            print("Visible English:",en, "Visible Chinese:",zh,flush=True)
            assert sh("pidof",pkg,check=False).strip()
            return
    raise AssertionError("No bilingual subtitle detected before timeout")

try:
    check()
except Exception:
    capture()
    print("Diagnostics:",sh("dumpsys","window","displays",check=False).split("mCurrentFocus=")[-1][:160])
    pid=sh("pidof",pkg,check=False).split()
    logs=adb("logcat","-d","--pid="+pid[0],check=False) if pid else adb("logcat","-d","-b","crash",check=False)
    print("\n".join(line for line in logs.splitlines() if re.search(r"FATAL EXCEPTION|java\.lang\.\w+Exception|MlKitException|ExoPlaybackException|VoskAPI|TranslateManager|ModelDownload|DownloadHelper|ErrorCode",line) and not re.search('https?://|[Tt]oken|[Ss]ecret',line))[-4000:])
    raise
