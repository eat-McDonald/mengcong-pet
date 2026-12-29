# 萌宠 · mengcong-pet

小鹏 P7（E28U / XmartOS / Android 12 / 2400×1200）车机桌面萌宠 App。

> **作者**：噜噜大王、Zgaiss
> **仓库**：https://github.com/eat-McDonald/mengcong-pet
> **开源免费**：分文不取。若有人向你收钱，定是冒名行骗，切勿上当。
> **许可证**：MIT（附禁止倒卖声明，见 [LICENSE](./LICENSE)）

- 4 套纯色渐变背景（薰衣草雾 / 深空蓝灰 / 石墨黑 / 暖咖灰），夜间跟随系统深色模式自动换夜间色；选色卡的左右两半分别预览白天 / 晚上
- 内置 7 段视频背景（宝可梦 5 段 + 噜噜&噜妹 2 段），静音循环、等比放大铺满整屏不留黑边；1/3 分屏不播视频，回退到萌宠画面
- 自定义背景：手机扫码进网页上传视频 / 图片，素材存本地，可在面板里点卡片使用、点 × 删除
- 13 只内置萌宠：小P / 白云猫 / 小柴犬 / 小熊猫 / 小浣熊 / 大熊猫 / 噜噜 / 噜妹 / 噜噜&噜妹 / 皮卡丘 / 可达鸭 / 蜡笔小新 / 银发女孩（第 13 只，半身立绘 + 121 帧真视频唱歌）；换宠面板分「默认萌宠」+「6.4 要 9.9元萌宠」两行
- 「我的萌宠」：换宠面板第二行最后一张「＋ 加我的萌宠」→ 弹出二维码 → 手机扫码上传图片 → 存进 `filesDir/my_pets` → 自动切到这只；卡片右上角 × 可删除；上传时统一转成 PNG（高度上限 1400）
- 扫码上传两个入口分目录：加萌宠落 `my_pets` 且只收图片，加背景素材落 `custom`；两者用不同的上传页文案
- 上传网址优先用「车机作为客户端连着的 Wi-Fi」地址（`ConnectivityManager` 活动网络 + STA 网卡），排除 ap0/softap、蜂窝 rmnet/ccmni、虚拟 tun/veth/p2p；172 段只认 172.16–172.31
- 崩溃可查：全局异常写 `filesDir/crash.log`，绘制/换宠有 try-catch 兜底（坏了退回默认萌宠不杀进程），上传页底部「看崩溃日志」可直接在手机浏览器读
- 退后台挂桌面悬浮窗：前台 `ACTION_WARM` 预热服务，退后台发 `ACTION_SHOW`，绕开 Android 8+ 后台启动服务限制；`addView` 失败重试两次并 toast 原因
- 1/3 分屏窄窗：圆角方框刻度表盘时钟（时间 / 日期 / 指针 / 刻度）；不加按钮，**双击时钟**弹出只含「定制萌宠」的 3 列网格面板
- 全屏横版：左上角大号时间（站酷庆科黄油体）+ 一行「12/25 周五」；长按左上角可调字号 / 边距 / 行距 / 日期字号；**双击左上角时间**进「自定义按键」菜单，左下角圆形按钮已取消
- 「自定义按键」顶层菜单：顶部黄色防骗通栏（开源免费提示）+ 两行入口卡——第一行「桌面壁纸」（真新镇抽帧封面）/「萌宠定制」（奶油橙 + 噜噜探头），第二行「关于」扁条
- 「桌面壁纸」页三张封面卡：宝可梦主题（小智骑单车抽帧）/ 噜噜&噜妹主题（樱花合照）/ 我的主题（薄荷卡片）
- 「萌宠定制」页：萌宠（11 只大合照，噜噜&噜妹居中、紫底）/ 背景（四色条，每列白天→夜间渐变），卡名用庆科黄油体居中显示
- 「关于」页：浅色卡片分左右两栏（开源声明 / 免责声明 / 鸣谢 / 第三方素材 / 隐私），只署名作者、不写版权年份，点空白处关闭
- 5 行滚动歌词（当前句最大最亮，栏位固定、不随句长左右飘）：**词源直接调车机自带的 XuiService 跨进程取 LRC 原文 + 播放进度**，不需要 root / ADB / 通知使用权，装完就有词；车机没报词时退回按歌名联网找（网易云），再不行用通知使用权通道兜底。详见 [docs/歌词读取方案.md](./docs/歌词读取方案.md)
- 歌词可换 5 款字体（默认 / 马善政 / 志莽行书 / 龙藏 / 刘建毛草，OFL 可商用）；可解锁后在画面里横向+纵向拖动；**双击歌词**即切换锁定 / 可拖动，与设置页开关双向同步
- 时间 + 日期的显示位置有 5 个可选：左上 / 左下 / 中上 / 右下 / 右上，四边留白统一 3.5%，右侧按字形墨迹对齐；下排位置日期在上、时间在下
- 菜单里的「设置」页：歌词显示 / 歌词大小 / 歌词锁定 / 歌词字体 / 时间大小 / 日期大小 / 时间位置 / 退后台悬浮 / 悬浮大小 / 天气特效 / 效果预览 + 一键恢复；内容超长时整页可上下滑，调参时面板半透明并实时预览
- 天气特效（仅萌宠定制模式）：按出口 IP 反查城市，下雨三档雨量（涟漪铺满地面带、雨丝按强度分档并覆盖右下角），下雪整片薄积雪、雪转雨 1.5 秒内快速融化
- 分屏铺满策略：内置视频按「铺满不补边」裁切，小智骑单车这类主体靠右的画面贴右裁；全屏 / 2/3 分屏各自记忆自定义背景的位置与缩放
- 单张立绘 `drawBitmapMesh` 网格形变做呼吸、重心摇摆、抬头、跳跃；双人同框图为两张立绘合成，关闭头部网格摆动以免手臂处撕开
- 包名 `com.xpeng.mengcong`，应用名「萌宠」

## 目录

```
app/AndroidManifest.xml          清单（1/3 分屏 metadata、悬浮窗服务、沉浸式窗口）
app/src/com/pet/raccoon/         Java 源码（目录名与包名不同，package 仍是 com.xpeng.mengcong）
    MainActivity.java            入口 + 沉浸全屏 + 厂商 areaType=immersion 绑定 + 视频/自定义背景
    PetView.java                 全部绘制与动画（背景 / 表盘 / 萌宠形变 / 换宠面板 / 自定义菜单 / 设置页 / 调参面板 / 歌词 / 天气）
    XuiMedia.java                车机 XuiService（IMediaCenter）binder 直连：歌名 / 歌手 / LRC / 进度 / 播放状态
    Lrc.java                     LRC 解析 + 当前行选取（800ms 前视，只进不退）
    MediaWatcher.java            通知监听（读媒体通知里的歌名 / 歌手 / 进度，备用通道）
    LyricsRepo.java              网易云搜索 + 歌词拉取与时间轴（备用通道）
    Weather.java                 出口 IP 反查城市 + 雨雪粒子与地面积雪
    BgFit.java                   自定义背景的全屏 / 2/3 分屏裁切与缩放参数
    QPetStudio.java              上传照片生成 Q 版形象
    PetOverlayService.java       桌面悬浮窗服务（WARM 预热 / SHOW 显示 / HIDE 收起）
    UploadServer.java            局域网 8899 端口上传网页（multipart 收视频/图片；双模式：custom 背景 / my_pets 萌宠）
    QrUtil.java                  zxing 生成上传地址二维码
    CrashLog.java                全局异常与软异常写 crash.log
    SingFrames.java              121 帧唱歌贴图的资源 id 表
app/res/drawable-nodpi/          立绘：pet 噜妹 / pet2 白云猫 / pet3 小柴犬 / pet4 小熊猫 / pet5 双人同框 / pet6 小浣熊 / pet7 噜噜 / pet8 大熊猫 / pet9 小P / pet10 皮卡丘 / pet11 可达鸭 / pet12 蜡笔小新 / pet13 银发女孩 / eye.webp 眨眼贴片
                                 菜单封面：cover_wall（真新镇抽帧）/ cover_poke（小智骑单车抽帧）/ cover_pair（樱花合照）/ cover_c3（薄荷卡片）/ petgroup（萌宠大合照）/ lulu_probe（噜噜探头）
app/res/raw/                     sing_000…sing_120.webp：银发女孩唱歌逐帧
app/res/font/                    站酷庆科黄油体（OFL 免费商用）
app/res/mipmap-xxxhdpi/          黑底白爪印启动图标
build.ps1                        命令行打包：aapt2 → javac → d8 → 7z → zipalign → apksigner
docs/歌词读取方案.md               歌词通道的实现说明（词源优先级 / binder 调用 / 解析选行 / 绘制）
```

> 内置视频背景 `app/assets/bg1…bg7.mp4`（共约 32MB）已入库，clone 下来即可打包。
> 这些视频是第三方素材（宝可梦 / 影视片段），仓库公开，请注意版权风险，别对外分发 APK。

## 构建

需要 JDK17、Android build-tools（aapt2 / d8 / zipalign / apksigner）、android.jar (API 34)。
`build.ps1` 顶部的 `$JDK` / `$BT` / `$AJ` 指向这些工具，按自己的路径改。

```powershell
Set-Location .\mengcong-pet
.\build.ps1          # 产出 萌宠-vX.Y.Z.apk
```

版本号在 `app/AndroidManifest.xml` 的 `versionCode` / `versionName`，输出文件名在 `build.ps1` 的 `$OUT`。
当前版本 **v3.0.18（versionCode 165）**。

## 许可与免责

- 本项目以 MIT 许可证发布，附加「禁止倒卖、加价转售、付费分发」声明，详见 [LICENSE](./LICENSE)；二次开发请保留作者署名。
- 本项目为个人作品，与汽车厂商无关，非官方出品。开启 ADB、安装第三方应用的风险由使用者自行承担。
- 界面内文案（防骗通栏、关于页声明）与代码一起打包，但 APK 仍可被反编译改写，**只认签名为官方证书的包**，来路不明的安装包请勿安装。

## 鸣谢

感谢技术支持：可达鸭、很好吃、Hades；以及所有帮忙测试、反馈问题的车友。

## 说明

- 签名密钥不入库。自己打包请生成新 keystore 并改 `build.ps1` 里的签名参数。
- 换宠卡片与命中框必须按 `PET_RES.length` 动态分配，加角色时不要写死数量；「我的萌宠」索引从 `MY_BASE=1000` 起，凡是用 `PET_RES/PET_NAME/PET_TAG/PET_HALF/PET_GEO` 取值的都要先 `isMy(i)` 或走 `petBmpAt/petNameAt/petNeckAt` 这类取值函数，否则会数组越界闪退。
- 换宠面板的所有命中区必须挂在 `handleBgTap()` 的 `PG_PETS` 分支里（`pickerOpen/handlePickerTap` 是历史死代码）。
- 上传页网址只能用「车机连别人 Wi-Fi 的 STA 地址」；`ap0/softap` 是车机自己热点的地址，手机连着别的热点时到不了，蜂窝 `rmnet` 同理。
- 左侧 dock 与底部空调条是系统桌面层，普通全屏窗口会被压在下面；要「萌宠铺满整块屏、dock 浮在上面」，需要把本应用声明为虚拟主屏（`com.xiaopeng.intent.category.VIRTUAL_HOME_*`）。
- 表盘与时间比例按实车参考截图量出来的相对占比实现（时间数字高 ≈10.3% 屏高、宽 ≈17.7% 屏宽），不是等比放大字号。
