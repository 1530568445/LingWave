"""Fetch only the official English recognition model, then pin its digest."""
from pathlib import Path
import hashlib, subprocess, zipfile

def fetch_model(dest):
    dest = Path(dest)
    dest.parent.mkdir(parents=True, exist_ok=True)
    expected = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
    if dest.exists() and hashlib.sha256(dest.read_bytes()).hexdigest() == expected:
        return
    failures = []
    for base in ("https://alphacephei.com/vosk/models/",
                 "https://huggingface.co/rhasspy/vosk-models/resolve/main/en/"):
        try:
            tmp = dest.with_suffix(".partial")
            subprocess.run(["curl","--proto","=https","--fail","--location","--silent",
                            "--show-error","--retry","2","--max-time","240",
                            base+"vosk-model-small-en-us-0.15.zip","-o",str(tmp)],check=True)
            if hashlib.sha256(tmp.read_bytes()).hexdigest() != expected:
                raise ValueError("英文模型校验失败")
            with zipfile.ZipFile(tmp) as z:
                z.getinfo("vosk-model-small-en-us-0.15/am/final.mdl")
            tmp.replace(dest)
            return
        except Exception as e:
            failures.append(str(e))
    raise RuntimeError("英文模型下载失败，请检查网络后重试。\n"+"\n".join(failures))

if __name__ == "__main__":
    fetch_model(Path(__file__).parent/"app/src/main/assets/en.zip")
