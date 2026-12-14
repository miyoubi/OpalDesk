package io.github.lengsukq.opaldesk.settings

import java.util.Locale

/** Stable navigation identity. Search text and translations never decide which row to reveal. */
internal enum class SettingId(
    val category: DexSettingsCategory,
    val titleZh: String,
    val titleEn: String,
    val keywords: String = "",
    private val needsConnection: Boolean = false,
) {
    PROFILE_SLOTS(DexSettingsCategory.APPEARANCE, "桌面配置插槽 (1–5)", "Profile Slots (1–5)"),
    AUTO_RESTORE(DexSettingsCategory.APPEARANCE, "自动恢复桌面布局", "Auto-restore Desktop Layout"),
    AUTO_MATCH(DexSettingsCategory.APPEARANCE, "按显示设备自动匹配插槽", "Auto-match slot by display"),
    WIDGETS(DexSettingsCategory.APPEARANCE, "桌面小组件", "Desktop Widgets"),
    WIDGET_STORE(DexSettingsCategory.APPEARANCE, "组件商店", "Widget Store"),
    EDIT_DESKTOP(DexSettingsCategory.APPEARANCE, "编辑桌面", "Edit Desktop"),
    LANGUAGE(DexSettingsCategory.APPEARANCE, "应用语言", "Language"),
    DOCK_POSITION(DexSettingsCategory.DOCK, "Dock 位置", "Dock Position"),
    BAR_LAYOUT(DexSettingsCategory.DOCK, "布局与工具栏", "Layout & toolbars"),
    BAR_APPEARANCE(DexSettingsCategory.DOCK, "菜单栏外观", "Menu bar appearance", "电池 时间 标题 battery time title"),
    DOCK_VISIBLE(DexSettingsCategory.DOCK, "显示 Dock 栏", "Show Dock"),
    TOP_VISIBLE(DexSettingsCategory.DOCK, "显示顶部菜单栏", "Show Top Menu Bar"),
    DOCK_EDGE(DexSettingsCategory.DOCK, "停靠边缘", "Dock Edge"),
    ORB(DexSettingsCategory.DOCK, "小白点模式", "Floating Orb"),
    ORB_ENABLE(DexSettingsCategory.DOCK, "启用小白点模式", "Enable Floating Orb"),
    ORB_OPACITY(DexSettingsCategory.DOCK, "小白点透明度", "Orb Opacity"),
    ORB_SNAP(DexSettingsCategory.DOCK, "靠边自动吸附", "Auto-snap to edge"),
    ORB_HOVER(DexSettingsCategory.DOCK, "鼠标悬浮自动展开", "Expand on pointer hover"),
    ORB_DIM(DexSettingsCategory.DOCK, "闲置半透明", "Dim when idle"),
    DOCK_STYLE(DexSettingsCategory.DOCK, "尺寸与外观", "Size & Style"),
    DOCK_SIZE(DexSettingsCategory.DOCK, "底栏尺寸", "Dock Size"),
    DOCK_GLASS(DexSettingsCategory.DOCK, "玻璃质感", "Glass Finish"),
    DOCK_PILL(DexSettingsCategory.DOCK, "悬浮胶囊样式", "Floating Pill Style"),
    DOCK_HIDE(DexSettingsCategory.DOCK, "自动隐藏底栏", "Auto-hide Dock"),
    DOCK_ELEMENTS(DexSettingsCategory.DOCK, "底栏元素", "Dock Elements"),
    DOCK_SEARCH(DexSettingsCategory.DOCK, "显示搜索图标", "Show Search Button"),
    DOCK_SETTINGS(DexSettingsCategory.DOCK, "显示设置图标", "Show Settings Button"),
    DOCK_RUNNING(DexSettingsCategory.DOCK, "显示运行中应用", "Show Running Apps"),
    DOCK_DOTS(DexSettingsCategory.DOCK, "显示运行指示点", "Show Running Dots"),
    DOCK_RESET(DexSettingsCategory.DOCK, "恢复默认 Dock", "Reset Default Dock"),
    DISPLAY(DexSettingsCategory.DISPLAY_CAST, "分辨率、DPI 与帧率", "Display & DPI", "清晰度 画质 resolution quality fps density"),
    FPS(DexSettingsCategory.DISPLAY_CAST, "目标帧率 (FPS)", "Target FPS"),
    WINDOW_DPI(DexSettingsCategory.DISPLAY_CAST, "窗口内容 DPI 缩放", "Window DPI Scale"),
    CUSTOM_DPI(DexSettingsCategory.DISPLAY_CAST, "全局自定义 DPI", "Global Custom DPI"),
    CLARITY(DexSettingsCategory.DISPLAY_CAST, "窗口渲染清晰度", "Window Clarity"),
    EXTERNAL_SCALE(DexSettingsCategory.DISPLAY_CAST, "外接桌面界面缩放", "External UI Scale"),
    DESKTOP_SCALE(DexSettingsCategory.DISPLAY_CAST, "桌面界面缩放", "Desktop UI scale"),
    LOCAL_SCALE(DexSettingsCategory.DISPLAY_CAST, "本机桌面界面缩放", "Local UI Scale"),
    NATIVE_OUTPUT(DexSettingsCategory.DISPLAY_CAST, "外接屏原生 1:1 输出", "External Native 1:1"),
    AUTO_RESOLUTION(DexSettingsCategory.DISPLAY_CAST, "自动应用自定义分辨率", "Auto-apply Custom Resolution"),
    WIRELESS(DexSettingsCategory.DISPLAY_CAST, "无线投屏与联动", "Wireless Cast"),
    WIFI(DexSettingsCategory.DISPLAY_CAST, "无线投屏服务 (Wi-Fi TLS)", "Wireless Cast (Wi-Fi TLS)"),
    BITRATE(DexSettingsCategory.DISPLAY_CAST, "默认投屏码率", "Default Cast Bitrate"),
    BLACKOUT(DexSettingsCategory.DISPLAY_CAST, "外接/投屏时自动息屏", "Auto screen-off on cast"),
    HOST_SCREEN_POWER(DexSettingsCategory.DISPLAY_CAST, "手机主屏电源", "Host Screen Power", needsConnection = true),
    TRACKPAD_AUTO(DexSettingsCategory.DISPLAY_CAST, "外接时自动打开触控板", "Auto-open Trackpad"),
    AUTO_DEX(DexSettingsCategory.DISPLAY_CAST, "打开应用自动进入 DeX 模式", "Auto-Enter DeX on Launch"),
    AUDIO_OUTPUT(DexSettingsCategory.AUDIO, "音频输出与投屏", "Audio Output"),
    AUDIO_ROUTE(DexSettingsCategory.AUDIO, "投屏音频分流模式", "Cast Audio Routing Mode"),
    MIC(DexSettingsCategory.AUDIO, "接收端麦克风回传", "Remote Microphone", "允许远端麦克风回传 mic uplink"),
    CAMERA(DexSettingsCategory.AUDIO, "虚拟摄像头回传", "Remote Camera", "允许 Root 摄像头映射 camera mapping"),
    NOTIFICATION_ACCESS(DexSettingsCategory.AUDIO, "通知与媒体权限", "Notification Access"),
    IME(DexSettingsCategory.INPUT_IME, "输入法", "Input Method"),
    IME_LOCATION(DexSettingsCategory.INPUT_IME, "输入法显示位置", "Keyboard Display Location"),
    PERIPHERALS(DexSettingsCategory.INPUT_IME, "外接设备与快捷键", "External Input & Shortcuts"),
    KEY_BINDINGS(DexSettingsCategory.INPUT_IME, "键鼠映射", "Key & Mouse Bindings"),
    TRACKPAD_SPEED(DexSettingsCategory.INPUT_IME, "虚拟触控板灵敏度", "Virtual Trackpad Speed", "触控板与指针灵敏度 Trackpad & Pointer Speed"),
    MOUSE_TARGET(DexSettingsCategory.INPUT_IME, "外接鼠标默认目标屏", "Default Mouse Target"),
    GAMEPAD_MAPPING(DexSettingsCategory.INPUT_IME, "手柄映射", "Gamepad Mapping", "gamepad controller mapping buttons"),
    PERIPHERAL_ROUTING(DexSettingsCategory.INPUT_IME, "原生外设路由（Beta）", "Native Peripheral Routing (Beta)"),
    PERIPHERAL_DIAG(DexSettingsCategory.INPUT_IME, "外接设备诊断", "Peripheral Diagnostics"),
    EXTERNAL_GESTURES(DexSettingsCategory.INPUT_IME, "外接屏导航手势（Beta）", "External Navigation Gestures (Beta)"),
    SHORTCUTS(DexSettingsCategory.INPUT_IME, "全局快捷键", "Global Shortcuts"),
    TOUCH_GESTURES(DexSettingsCategory.INPUT_IME, "桌面触控手势", "Desktop touch gestures"),
    MULTI_TOUCH(DexSettingsCategory.INPUT_IME, "启用多指手势", "Enable multi-touch gestures"),
    WINDOWS(DexSettingsCategory.WINDOWS, "窗口与多任务", "Windows & Multitasking"),
    WINDOW_SIZE(DexSettingsCategory.WINDOWS, "默认应用窗口尺寸", "Default App Window Size"),
    ORIENTATION(DexSettingsCategory.WINDOWS, "跟随应用方向请求", "Follow App Orientation"),
    WINDOW_MEMORY(DexSettingsCategory.WINDOWS, "窗口记忆", "Remember App Window"),
    STAGE(DexSettingsCategory.WINDOWS, "台前调度", "Stage Manager"),
    SWAP_HEADER(DexSettingsCategory.WINDOWS, "互换窗口左右按钮", "Swap Window Header Buttons"),
    KEEP_LAYOUT(DexSettingsCategory.WINDOWS, "退出时记住窗口布局", "Keep Layout on Exit"),
    WINDOW_QUOTA(DexSettingsCategory.WINDOWS, "并发活跃窗口配额 (VirtualDisplay)", "Active Window Pool Quota"),
    INPUT_BACKEND(DexSettingsCategory.WINDOWS, "窗口输入注入后端", "Window Input Backend"),
    MOUSE_INPUT(DexSettingsCategory.WINDOWS, "鼠标输入模式", "Mouse Input Mode", "鼠标兼容模式 Mouse Compatibility"),
    MAINTENANCE(DexSettingsCategory.WINDOWS, "桌面与维护", "Desktop & Maintenance"),
    SORT_APPS(DexSettingsCategory.WINDOWS, "按常用频率排序应用", "Sort Apps by Usage"),
    GUIDE_ICON(DexSettingsCategory.WINDOWS, "显示桌面使用指南图标", "Show Guide Icon"),
    ENGINE(DexSettingsCategory.SYSTEM_DIAG, "引擎与激活", "Engine & Activation"),
    PERF_HUD(DexSettingsCategory.SYSTEM_DIAG, "性能监控 HUD（Metal 风格）", "Performance Monitor HUD (Metal Style)"),
    FPS_HOOK(DexSettingsCategory.SYSTEM_DIAG, "FPS 挂钩目标", "FPS Hook Target"),
    SHIZUKU(DexSettingsCategory.SYSTEM_DIAG, "启动时自动通过 Shizuku 激活", "Auto-activate via Shizuku"),
    ROOT(DexSettingsCategory.SYSTEM_DIAG, "启动时自动尝试 Root 激活", "Auto-activate via Root"),
    DIAGNOSTICS(DexSettingsCategory.SYSTEM_DIAG, "诊断与帮助", "Diagnostics & Help"),
    LOGS(DexSettingsCategory.SYSTEM_DIAG, "上传诊断日志", "Upload Logs"),
    FAQ(DexSettingsCategory.SYSTEM_DIAG, "常见问题 FAQ", "FAQ"),
    PROTOCOL(DexSettingsCategory.SYSTEM_DIAG, "协议版本", "Protocol version"),
    UPDATES(DexSettingsCategory.ABOUT, "在主控台管理更新", "Manage updates in console", "检查升级 版本更新 check update"),
    VERSION(DexSettingsCategory.ABOUT, "应用版本", "Version"),
    BUILD(DexSettingsCategory.ABOUT, "构建号", "Build number"),
    REPO(DexSettingsCategory.ABOUT, "GitHub 仓库", "GitHub repository"),
    PLUGIN_CENTER(DexSettingsCategory.PLUGINS, "插件中心", "Plugin Center", "官方插件中心 Official plugins"),
    MOONLIGHT(DexSettingsCategory.PLUGINS, "Moonlight 串流", "Moonlight streaming"),
    IPV6(DexSettingsCategory.PLUGINS, "IPv6 公网远程控制", "IPv6 public remote access"),
    DDNS(DexSettingsCategory.PLUGINS, "DDNS 动态域名", "DDNS Dynamic DNS"),
    ACCENT(DexSettingsCategory.THEME, "主题强调色", "Accent color"),
    RESET_ACCENT(DexSettingsCategory.THEME, "恢复默认强调色", "Reset accent"),
    APPEARANCE_WALLPAPER(DexSettingsCategory.APPEARANCE, "主题与壁纸", "Theme & Wallpaper"),
    THEME_WALLPAPER(DexSettingsCategory.THEME, "主题与壁纸", "Theme & Wallpaper"),
    ICON_STYLE(DexSettingsCategory.THEME, "应用图标风格", "App icon style"),
    SCHEMES(DexSettingsCategory.THEME, "主题方案", "Theme schemes"),
    CUSTOM_WALLPAPER(DexSettingsCategory.THEME, "自定义壁纸", "Custom wallpaper"),
    VIDEO_WALLPAPER(DexSettingsCategory.THEME, "动态视频壁纸", "Video wallpaper"),
    CHROME_SPEED(DexSettingsCategory.THEME, "窗口动画速度", "Window animation speed", "动效速度 动画倍率 motion speed"),
    CHROME_SHRINK(DexSettingsCategory.THEME, "关闭时收缩", "Shrink on close", "收缩幅度 缩小 close shrink amount"),
    CHROME_GLASS(DexSettingsCategory.THEME, "玻璃通透度", "Glass transparency", "玻璃透明度 毛玻璃 磨砂 opacity frosted glass");

    // Several routes intentionally lead to the same control.
    val anchor: SettingId get() = when (this) {
        APPEARANCE_WALLPAPER -> THEME_WALLPAPER
        VIDEO_WALLPAPER -> CUSTOM_WALLPAPER
        DDNS -> IPV6
        else -> this
    }

    fun title(isZh: Boolean) = if (isZh) titleZh else titleEn
    fun available(connected: Boolean) = !needsConnection || connected
    val searchText = "$titleZh $titleEn $keywords".lowercase(Locale.ROOT)
}

internal object DexSettingsSearchIndex {
    fun search(query: String, connected: Boolean = false): List<SettingId> {
        val normalized = query.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return emptyList()
        val terms = normalized.split(Regex("\\s+"))
        return SettingId.entries.filter { result ->
            result.available(connected) && terms.all { it in result.searchText }
        }.sortedBy { result ->
            when {
                result.titleZh.equals(normalized, true) || result.titleEn.equals(normalized, true) -> 0
                result.titleZh.startsWith(normalized, true) || result.titleEn.startsWith(normalized, true) -> 1
                else -> 2
            }
        }
    }
}
