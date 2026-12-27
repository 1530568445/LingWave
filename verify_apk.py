"""Check the generated APK and the test result XMLs; run on Windows or Linux."""
import hashlib,os,re,subprocess,sys,zipfile
from pathlib import Path
from xml.etree import ElementTree

def require(value,message):
    if not value: raise RuntimeError(message)

def check(apk):
    bt=Path(os.environ["ANDROID_HOME"])/"build-tools"/"35.0.0"
    def tool(name,args):
        suffix=".bat" if name=="apksigner" else ".exe"
        exe=bt/(name+suffix if os.name=="nt" else name)
        return subprocess.check_output([str(exe),*args,str(apk)],text=True,encoding="utf-8",errors="replace")
    results=list(Path("app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"))
    n=0
    for result in results:
        report=ElementTree.parse(result).getroot()
        for field in ("failures","errors","skipped"):
            require(int(report.get(field,"0"))==0,"test did not pass: "+str(result))
        n+=int(report.get("tests","0"))
    require(n>=11,"test suite did not run in full")
    print("Passed unit tests:",n)
    sig=tool("apksigner",["verify","--verbose","--print-certs"])
    require(re.search(r"Verified using v[23] scheme.*: true",sig),"no v2/v3 signature")
    print(sig)
    print(tool("zipalign",["-c","-P","16","4"]))
    meta=tool("aapt",["dump","badging"])
    for label in ["package: name='app.lingwave.viewer'", "launchable-activity: name='app.lingwave.viewer.Main'",
                  "sdkVersion:'29'", "targetSdkVersion:'35'", "android.permission.INTERNET"]:
        require(label in meta,"Manifest check failed: "+label)
    print("\n".join(x for x in meta.splitlines() if x.startswith(("package:","sdkVersion:","targetSdkVersion:","launchable-activity:","native-code:"))))
    with zipfile.ZipFile(apk) as z:
        require(z.testzip() is None,"Corrupt APK")
        for name in ["classes.dex","AndroidManifest.xml","resources.arsc","assets/en.zip"]:
            require(z.getinfo(name).file_size>0,"Missing "+name)
        for cpu in ("arm64-v8a","x86_64"):
            for lib in ("libvosk.so","libjnidispatch.so"):
                require(z.getinfo("lib/"+cpu+"/"+lib).file_size>0,"Missing "+cpu+"/"+lib)
        require(hashlib.sha256(z.read("assets/en.zip")).hexdigest()=="30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498","Unexpected model digest")
        require(not any(x.endswith((".jks",".keystore",".pem",".env","temporary_token.py")) for x in z.namelist()),"Unexpected packaged secrets or developer files")
    print(apk,apk.stat().st_size,"bytes")
    print("SHA256",hashlib.sha256(apk.read_bytes()).hexdigest())

if __name__=="__main__":
    check(Path(sys.argv[1]))
