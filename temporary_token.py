"""Run on a trusted computer only. Never enter a permanent key into Colab or the APK."""
import getpass, re, json, http.client, sys

if "google.colab" in sys.modules or not sys.stdin.isatty():
    raise SystemExit("请只在个人电脑的本地终端运行。")
host=input("百炼 API Host（不含 https://） ").strip().lower()
if not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,61}[a-z0-9]\.(cn-beijing|ap-southeast-1)\.maas\.aliyuncs\.com",host):
    raise SystemExit("只支持北京或新加坡百炼工作空间域名。")
secret=getpass.getpass("百炼 API Key（输入时不显示） ").strip()
conn=http.client.HTTPSConnection(host,timeout=15)
try:
    conn.request("POST","/api/v1/tokens?expire_in_seconds=1800",body=b"",
                 headers={"Authorization":"Bearer "+secret})
    reply=conn.getresponse()
    if reply.status!=200:
        raise SystemExit("申请失败，HTTP "+str(reply.status)+"。检查工作空间和密钥。")
    token=json.loads(reply.read())["token"]
    print("把下方临时令牌填入听译伴，30 分钟内使用。请勿转发。")
    print(token)
finally:
    conn.close()
