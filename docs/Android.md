# 听译伴 0.1.3

在 Android 10 及以上手机上播放英文视频并显示简体中文和英文字幕。保留原声。个人测试版。

## 安装包

在仓库的 Actions 里打开 LingWave APK 任务。编译、单元测试、APK 内容和签名检查通过后，任务会提供一个独立的 LingWave-0.1.3.apk 测试包。在启用 KVM 的构建机上还会在 Android 15 模拟器中安装，播放完整的合成英语样片，检查双语字幕和正常结束。还会检查粘贴链接后能否进入 YouTube 播放页面并记录播放器就绪状态。此流程不检查 YouTube 的实际播放、千问服务或翻译准确率。首次启动本机模式仍需联网下载翻译语言包。

## 观看

1. 选择“本机翻译”后打开一段本机 MP4。点“开始翻译”，首次等待语言包下载。手机需能访问 Google 模型下载服务。如果首次下载较慢，应用会继续等待或重试，最多三轮。识别优先按语音停顿切句，连续讲话时最长约 8.5 秒提交一次。长句可能截断。若设备处理速度暂时跟不上，应用会短暂暂停本地视频，待字幕跟上后继续播放。
2. 粘贴 YouTube 链接或从 YouTube 分享。播放器就绪后点“开始翻译”，同意系统录音和播放音频共享提示。如出现共享范围选项，仅选择听译伴。若未自动播放，点视频的播放键。系统或内容方拒绝采集、WebView 音频不属于本应用或不允许嵌入时无法翻译。不会自动打开麦克风。YouTube 或云端模式下无声 12 秒会停止翻译。本地视频的本机模式会继续等待声音。
3. 进入“字幕记录”查看旧句，点句子可跳转。横屏时视频和字幕左右排列。切后台会停止翻译。先停止翻译并等待最后一句返回，再导出双语 SRT，只含已译完成的片段，时间按播放位置估算。广告、快进、重复观看和网络延迟可能影响同步。换片、关闭应用前请导出。
4. 部分设备可通过系统设置更新 Android System WebView。YouTube 需要手机网络可以访问 YouTube。仅处理有权翻译的内容。

## 联网大模型

百炼控制台开通 qwen3.8-livetranslate-flash-realtime 并获取对应工作空间的 API Host。北京格式为 工作空间ID.cn-beijing.maas.aliyuncs.com，新加坡格式为 工作空间ID.ap-southeast-1.maas.aliyuncs.com。按服务商实际规则计费。
在可信个人电脑的终端运行 python temporary_token.py，按提示获得临时令牌。仅在手机的千问模式填写 Host 与 st- 临时令牌，正式密钥不要写入 APK、笔记本或聊天。临时令牌继承原密钥权限，过期后重新生成。为个人测试使用独立的受限密钥并设置用量预警。若部署给多人，应使用自己的受认证后端动态签发令牌。
选择千问模式后，正在播放的声音重采样到 16 kHz，单声道 PCM16，按 100 毫秒分帧经加密连接发给所填百炼工作空间，不发送视频画面。连接中断时不自动切换模型。服务器返回原文和译文增量，实际延迟取决于网络、停顿和模型。网络课程术语开关会附带 8 个术语。仅输出字幕。
https://help.aliyun.com/zh/model-studio/livetranslate-realtime-websocket-access
https://help.aliyun.com/zh/model-studio/generate-temporary-api-key

## 从源码构建

使用 JDK 17、Android SDK 35、Build Tools 35.0.0、Gradle 8.11.1 和 Python 3。先在此目录执行 python get_model.py 准备英文识别模型，再执行 gradle :app:testDebugUnitTest :app:assembleDebug，或用 Android Studio 打开此目录。安装包在 app/build/outputs/apk/debug/。未使用永久签名证书。不同临时构建环境的测试签名可能不同，覆盖安装前请先导出字幕。
本工程不包含正式密钥、签名文件、视频或用户字幕。源码压缩包不含 40 MB 英语模型，构建时从 Vosk 或同文件镜像下载并校验 SHA-256。

## 人工验收

- 播放约一分钟英语讲解，试用有线或蓝牙耳机，核对第一句、静音、最后一句、暂停和拖动。导出 SRT 后核对时间轴。
- 核对普通链接、短链接和分享入口。拒绝音频权限时仍可播放。切后台和系统撤销共享后检查音频采集通知和连接已停止。
- 用获准的短视频测试千问同传。未授权、断网、令牌过期时应出现提示。验证不会在设置、日志、工程和导出字幕中遗留临时令牌。

## 组件与说明

Media3 / Vosk API / vosk-model-small-en-us-0.15 / OkHttp 采用 Apache-2.0，JNA 双许可可选 Apache-2.0。ML Kit Translation 及 YouTube 播放器使用各自服务条款。生成的测试包供个人验证。在发布前请审核相应服务条款、隐私声明和依赖许可及署名。
https://www.apache.org/licenses/LICENSE-2.0
https://alphacephei.com/vosk/models
https://developers.google.com/ml-kit/language/translation/android
https://developers.google.com/youtube/terms/developer-policies
