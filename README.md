# 萌宠 · mengcong-pet

小鹏 P7（E28U / XmartOS / Android 12 / 2400×1200）车机桌面萌宠 App。

- 淡紫渐变背景
- 1/3 分屏窄窗：圆角方框刻度表盘时钟（时间 / 日期 / 指针 / 刻度）
- 全屏横版：左上角大号时间（站酷庆科黄油体）+ 一行「12/25 周五」；长按左上角可调字号 / 边距 / 行距 / 日期字号
- 全屏横版左下角换宠按钮（1/3 分屏不显示），点开是 5 张卡片：噜噜 / 噜妹 / 噜噜&噜妹 / 白云猫 / 小柴犬
- 单张立绘 `drawBitmapMesh` 网格形变做呼吸、重心摇摆、抬头、跳跃；双人同框图为两张立绘合成，关闭头部网格摆动以免手臂处撕开
- 包名 `com.xpeng.mengcong`，应用名「萌宠」

## 目录

```
app/AndroidManifest.xml          清单（1/3 分屏 metadata、悬浮窗服务、沉浸式窗口）
app/src/com/pet/raccoon/         Java 源码（目录名与包名不同，package 仍是 com.xpeng.mengcong）
    MainActivity.java            入口 + 沉浸全屏 + 厂商 areaType=immersion 绑定
    PetView.java                 全部绘制与动画（背景 / 表盘 / 萌宠形变 / 换宠面板 / 调参面板）
    PetOverlayService.java       桌面悬浮窗服务
app/res/drawable-nodpi/          立绘：pet.webp 噜噜 / pet4.webp 噜妹 / pet5.webp 双人同框 / pet2.webp 白云猫 / pet3.webp 小柴犬 / eye.webp 眨眼贴片
app/res/font/                    站酷庆科黄油体（OFL 免费商用）
app/res/mipmap-xxxhdpi/          黑底白爪印启动图标
build.ps1                        命令行打包：aapt2 → javac → d8 → 7z → zipalign → apksigner
```

## 构建

需要 JDK17、Android build-tools（aapt2 / d8 / zipalign / apksigner）、android.jar (API 34)。
`build.ps1` 顶部的 `$JDK` / `$BT` / `$AJ` 指向这些工具，按自己的路径改。

```powershell
Set-Location .\mengcong-pet
.\build.ps1          # 产出 pet-vX.Y.apk
```

版本号在 `app/AndroidManifest.xml` 的 `versionCode` / `versionName`，输出文件名在 `build.ps1` 的 `$OUT`。

## 说明

- 签名密钥不入库。自己打包请生成新 keystore 并改 `build.ps1` 里的签名参数。
- 换宠卡片与命中框必须按 `PET_RES.length` 动态分配，加角色时不要写死数量。
- 左侧 dock 与底部空调条是系统桌面层，普通全屏窗口会被压在下面；要「萌宠铺满整块屏、dock 浮在上面」，需要把本应用声明为虚拟主屏（`com.xiaopeng.intent.category.VIRTUAL_HOME_*`）。
- 表盘与时间比例按实车参考截图量出来的相对占比实现（时间数字高 ≈10.3% 屏高、宽 ≈17.7% 屏宽），不是等比放大字号。
