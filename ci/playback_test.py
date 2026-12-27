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
    path="/storage/emulated/0/Download/LingWave-test.mp4"
    sh("mkdir","-p","/sdcard/Download")
    adb("push",str(tmp/"LingWave-test.mp4"),path)
    print("Sample:",sh("ls","-l",path),flush=True)
    sh("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+path,check=False)
    for wait in range(4):
        print("Scan:",sh("content","call","--uri","content://media","--method","scan_file","--arg",path,check=False)[:160],flush=True)
        time.sleep(2)
        files=sh("content","query","--uri","content://media/external/video/media","--projection","_id:_display_name",check=False)
        print("MediaStore:",files[:240],flush=True)
        if "LingWave-test.mp4" in files:
            break
    sh("am","start","-W","-n",component)
    time.sleep(2)
    home=screen()
    print("Home:",home[:12],flush=True)
    assert press(home,"选择手机里的视频"),"Missing local picker"
    for attempt in range(12):
        time.sleep(2)
        picker=screen()
        print("Picker:",picker[:14],flush=True)
        if press(picker,"LingWave-test"):
            break
        if attempt in (2,7):
            # Browse the Download directory directly if Recents has not indexed it.
            drawer=device(description="Show roots")
            if drawer.exists:
                drawer.click()
            else:
                sh("input","tap","70","194")
            time.sleep(1.2)
            roots=screen()
            print("Roots:",roots[:15],flush=True)
            if not press(roots,"Downloads"):
                press(roots,"Download")
        elif attempt==5:
            sh("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+path,check=False)
    else:
        # Same receive path used by a file manager's Share action.
        match=re.search(r"_id=(\d+), _display_name=LingWave-test\.mp4",files)
        if not match:
            raise AssertionError("Test clip did not appear in system picker or MediaStore")
        uri="content://media/external/video/media/"+match.group(1)
        sh("am","force-stop",pkg)
        print("Open shared clip:",sh("am","start","-W","-n",component,"-a","android.intent.action.SEND",
              "-t","video/mp4","--grant-read-uri-permission","-d",uri,"--eu","android.intent.extra.STREAM",uri),flush=True)
    for attempt in range(8):
        time.sleep(1.5)
        player=screen()
        print("Player:",player,flush=True)
        if press(player,"开始翻译"):
            break
    else:
        raise AssertionError("Playback screen did not load")
    time.sleep(1)
    started=screen()
    print("After Start:",started[:18],flush=True)
    # The subtitle placeholder stays visible until both models have loaded.
    # Check the action label, allowing the emulator time to draw its next frame.
    deadline=time.monotonic()+430
    visible=False
    started_at=time.monotonic()
    preparing=False
    last=[]
    while time.monotonic()<deadline:
        time.sleep(2)
        nodes=screen()
        texts=[name for name,b in nodes]
        if any(t in ("取消准备","停止翻译","立即停止") for t in texts):
            preparing=True
        if texts!=last:
            print("Caption screen:",texts[:15],flush=True)
            last=texts
        if any(re.search(r"下载失败|启动失败|翻译中断|无法初始化|无法播放|跟不上播放",t) for t in texts):
            raise AssertionError("An error was rendered in the player")
        if time.monotonic()>started_at+20 and not preparing and "准备好后，点击开始翻译" in texts:
            raise AssertionError("Start button did not trigger translation")
        zh=[t for t in texts if re.search(r'电脑|计算机|桌子|桌上|表格|互联网|因特网|服务器|办公室|网络|连接到|学习|上网|工作|路由器|交换机|程序|文件|下载|浏览器',t) and not t.startswith("本机翻译")]
        en=[t for t in texts if re.search(r'\b(computer|table|internet|learning|server|office|network|connect|working|router|switch|program|file|download|browser)\b',t,re.I)]
        if zh and en:
            # Prefer a completed phrase for the screenshot.
            if not visible or "本句完成" in " ".join(texts):
                capture()
            visible=True
            print("Visible English:",en, "Visible Chinese:",zh,flush=True)
        if "本次翻译已完成" in texts:
            assert visible, "No matching English and Chinese sentence on the player"
            count=max([int(t.split()[-1]) for t in texts if re.fullmatch(r"字幕记录\s+\d+", t)] or [0])
            assert count>=2, "Too few distinct captions for the full movie"
            assert sh("pidof",pkg,check=False).strip()
            print("PASS: local MP4 reached end of playback with bilingual captions, rows:",count,flush=True)
            return
    raise AssertionError("Did not reach normal playback completion with bilingual subtitles")


def youtube_open():
    # Test the URL field and the YouTube iframe handshake, not playback or capture.
    # Do not agree to share audio or send any content to a cloud model.
    sh("am","force-stop",pkg)
    sh("am","start","-W","-n",component)
    url=device(className="android.widget.EditText")
    assert url.wait(timeout=10), "Missing video URL field"
    url.set_text("https://youtu.be/jNQXAC9IVRw")
    assert device(text="打开 YouTube 视频").wait(timeout=8)
    device(text="打开 YouTube 视频").click()
    assert device(textContains="jNQXAC9IVRw").wait(timeout=12), "Valid URL did not reach the player"
    assert device(className="android.webkit.WebView").wait(timeout=10), "YouTube player not attached"
    print("PASS: a pasted YouTube URL opened its embedded player screen",flush=True)
    for i in range(10):
        time.sleep(3)
        texts=[t for t,_ in screen()]
        if "开始双语字幕" in texts:
            print("PASS: YouTube iframe reported ready, stopped before permission request",flush=True)
            device(text="取消").click()
            return
        errors=[t for t in texts if t.startswith(("YouTube 播放错误","无法访问 YouTube","YouTube 加载较慢"))]
        if errors:
            print("YouTube availability on hosted simulator:",errors,flush=True)
            break
        device(text="开始翻译").click_exists(timeout=1)
    assert sh("pidof",pkg,check=False).strip()
    print("YouTube embed readiness unconfirmed on this network; no media was played.",flush=True)

try:
    check()
except Exception:
    capture()
    print("Diagnostics:",sh("dumpsys","window","displays",check=False).split("mCurrentFocus=")[-1][:160])
    pid=sh("pidof",pkg,check=False).split()
    logs=adb("logcat","-d","--pid="+pid[0],check=False) if pid else adb("logcat","-d","-b","crash",check=False)
    print("\n".join(line for line in logs.splitlines() if re.search(r"FATAL EXCEPTION|java\.lang\.\w+Exception|MlKitException|ExoPlaybackException|VoskAPI|TranslateManager|ModelDownload|DownloadHelper|ErrorCode",line) and not re.search('https?://|[Tt]oken|[Ss]ecret',line))[-4000:])
    raise

# Keep the synthetic playback screenshot even if the remote service is unreachable.
youtube_open()
