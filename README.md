# 截图清仓

帮你清理手机里攒了几年的截图、图片和大视频。安卓 11 及以上，不联网。

- 截图、图片：分堆后一页页看，**只点想留的**，其余放进待扔箱
- 视频：从大到小排，**点想扔的**，没点的不动
- 一键挑出一年前的购物、短视频、游戏类截图；聊天、付款、短信、车票和认不出来源的不动
- **重要截图提醒**：在手机上认出图里的字，转账、证件、车票、票据、病历、密码这类先拦下来给你看；文字不保存、不上传。会有漏掉的，不能全靠它
- AI 检查可以自己选：按类别选、在图片页里点几张，或整堆检查；也能选要找哪几种内容
- **手机回收站**：直接列出系统回收站里的东西并找回。有些牌子的相册不显示它们，在这里能看到
- 第一次扔时先扔 20 个，确认真的进了系统回收站再继续
- 只移进系统回收站，30 天内可以找回；相机照片不能整堆扔，收藏过的不会出现

能装：安卓 11 及以上的手机（含能装安卓应用的鸿蒙 4 及以下）。装不了：iPhone、纯血鸿蒙（HarmonyOS NEXT / 5 及以上）。
按来源分类要靠截图文件名里的应用信息，认得小米、华为等写包名的，和 OPPO、一加、realme 写 md5 的；文件名里没有的归到“看不出来源”，仍可按年份清。

安装包在 `release/`，图片教程在 `docs/tutorial.png`。

## 继续开发

- 界面和逻辑：`android/assets/index.html`（不带 `window.Native` 时用假图片，可以直接在浏览器里打开）
- 安卓外壳：`android/src`，负责列出文件、缩略图、播放和请系统移进回收站
- 打包工具：Ubuntu 软件包 `aapt zipalign apksigner dalvik-exchange`，JDK，以及 Maven Central 上的
  `org.robolectric:android-all` 两个版本：`15-robolectric-14663667-2`（FW）、`10-robolectric-5803371`（FW29）

```
bash android/fetch-ocr.sh   # 只需一次：下载认字引擎和模型
FW=/绝对路径/15.jar FW29=/绝对路径/10.jar KEY=/绝对路径/signing-key.jks KEY_PASS=密码 bash android/build.sh
```

- 想换成自己的插画：建一个文件夹，放 `assets/art/{shot,pic,vid,eat,done}.jpg`、
  三张很小的模糊背景 `{shot,pic,vid}-b.jpg` 和（可选）`res/` 里的图标，
  打包时加 `OVERLAY=文件夹路径`。应用发现有插画就会启用，没有就用小猫版。别人的作品不要提交到仓库。
- 加 `LITE=1` 打出不带认字模型的小体积版（没有 AI 检查）。
- 插画文件夹里再放一张 `assets/art/girl.png`（8 列 4 行的动作图，每格 148×204：前两行待机，第三行挥手，第四行开心）就会代替纸箱猫。
- 声音是页面里用 Web Audio 合成的，没有音频文件。
- 签名钥匙不在仓库里，在作者自己保存的 `截图清仓-备份.zip` 中。必须用同一把，新版才能覆盖安装。
- 每次发版把 `AndroidManifest.xml` 里的 `versionCode` 加 1。
- 认字在 `Reader.java`，判断哪类重要在页面里的 `RULES`。引擎 ONNX Runtime（MIT），模型 PP-OCRv4（Apache-2.0）。
- 手机上滑动太卡时页面会自动关掉玻璃特效（`lite`）。
- `localStorage` 里的 `keep`、`bin`、`gone`、`seen`（每张图认出的类别）是用户的记录，改版要保持兼容。
