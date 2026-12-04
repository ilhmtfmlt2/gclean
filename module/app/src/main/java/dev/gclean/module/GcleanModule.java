package dev.gclean.module;

import android.content.pm.ApplicationInfo;
import android.os.Process;

import dev.gclean.module.hooks.AdConfigHook;
import dev.gclean.module.hooks.AdConfigRewriter;
import dev.gclean.module.hooks.AdPositionHook;
import dev.gclean.module.hooks.BottomTabHook;
import dev.gclean.module.hooks.AntiTamperHook;
import dev.gclean.module.hooks.ExtraPurifyHook;
import dev.gclean.module.hooks.NetAdBlockHook;
import dev.gclean.module.hooks.DialogPurifyHook;
import dev.gclean.module.hooks.ExtraAdHook;
import dev.gclean.module.hooks.FloatCleanHook;
import dev.gclean.module.hooks.KylinSettingsEntry;
import dev.gclean.module.hooks.NativeSettingsEntry;
import dev.gclean.module.hooks.RecyclerViewEntryHook;
import dev.gclean.module.hooks.RefreshRateHook;
import dev.gclean.module.hooks.SettingsEntryHook;
import dev.gclean.module.hooks.SplashAdHook;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * 净果（Gclean）—— 红果短剧 / 红果漫剧 中插广告拦截模块。
 *
 * <p>只改本地广告配置的判定结果，不伪造会员、不请求服务端、不联网，
 * 也不碰用户主动点击的激励视频与金币入口。
 *
 * @author HarrySuta (GitHub: <a href="https://github.com/ilhmtfmlt2">ilhmtfmlt2</a>)
 * @version 1.0.0
 */
public class GcleanModule extends XposedModule {

    private static final String BUILD_TAG = "gclean-1.0.0 by HarrySuta";

    private final AdConfigRewriter mRewriter = new AdConfigRewriter();

    private volatile String mProcessName = "";
    private volatile boolean mInstalled;

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        GcleanLog.attach(this);
        HookPrefs.attach(this);
        mProcessName = param.getProcessName();
        GcleanLog.i(BUILD_TAG + " loaded in " + mProcessName
                + ", framework=" + getFrameworkName() + " " + getFrameworkVersion()
                + ", api=" + getApiVersion());
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        String pkg = param.getPackageName();
        if (!Constants.TARGET_PACKAGES.contains(pkg)) {
            return;
        }
        if (!param.isFirstPackage()) {
            return;
        }
        if (!pkg.equals(mProcessName)) {
            // 只处理主进程，:push / :sandbox 等子进程不装 hook
            GcleanLog.d("跳过非主进程: " + mProcessName);
            return;
        }
        if (mInstalled) {
            return;
        }
        mInstalled = true;

        ClassLoader cl = param.getClassLoader();
        ApplicationInfo ai = param.getApplicationInfo();
        // 告诉配置层「当前是哪个 App」，分应用配置靠它决定读哪一组 key
        HookPrefs.setPackage(pkg);
        GcleanLog.i("开始安装 hooks, pkg=" + pkg + ", apk=" + ai.sourceDir);

        int configHooks = 0;
        try {
            configHooks = AdConfigHook.install(this, cl, mRewriter);
        } catch (Throwable t) {
            GcleanLog.e("配置层安装失败", t);
        }

        int facadeHooks = 0;
        try {
            facadeHooks = AdPositionHook.installFacade(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("位置层门面安装失败", t);
        }

        int refreshHooks = 0;
        try {
            refreshHooks = RefreshRateHook.install(this);
        } catch (Throwable t) {
            GcleanLog.e("高刷安装失败", t);
        }

        int purifyHooks = 0;
        try {
            purifyHooks = FloatCleanHook.install(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("界面净化安装失败", t);
        }

        int tabHooks = 0;
        try {
            tabHooks = BottomTabHook.install(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("底部导航安装失败", t);
        }

        int splashHooks = 0;
        try {
            // 只装不依赖 dex 反查的部分；反查实现类放到后台（见下面的扫描线程）
            splashHooks = SplashAdHook.install(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("开屏广告安装失败", t);
        }

        int extraHooks = 0;
        try {
            extraHooks = ExtraAdHook.install(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("补充广告闸门安装失败", t);
        }

        try {
            NetAdBlockHook.install(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("网络层安装失败", t);
        }

        try {
            ExtraPurifyHook.install(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("补充净化安装失败", t);
        }

        try {
            AntiTamperHook.install(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("防反制安装失败", t);
        }

        try {
            DialogPurifyHook.install(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("弹窗净化安装失败", t);
        }

        // 漫剧的设置页是原生 RecyclerView（红果短剧是 Compose），走另一条插入路径
        try {
            // 暫时停用：往宿主的 RecyclerView 里插项，ViewHolder 类型不匹配会把设置页搞崩。
        // 等找到可靠的插法再开。漫剧的入口先走浮层兜底（SettingsEntryHook）。
        // RecyclerViewEntryHook.install(this, cl);
        } catch (Throwable t) {
            GcleanLog.e("设置入口(RecyclerView)安装失败", t);
        }

        // 设置页入口：优先做成宿主原生的一行（改 Compose 的数据源），
        // 结构对不上才退回「底部浮层卡片」这个次优方案。
        // 入口按宿主分流：
        //   红果短剧（Compose 设置页）→ 原生行，hongguo 那套
        //   红果漫剧（RecyclerView 设置页）→ 路线 E，插到 RecyclerView 上方兄弟位
        //   其它 → 浮层兜底
        int entryHooks = 0;
        try {
            if ("com.phoenix.read".equals(pkg)) {
                entryHooks = NativeSettingsEntry.install(this, cl);
            } else {
                entryHooks = KylinSettingsEntry.install(this, cl);
                if (entryHooks == 0) {
                    entryHooks = SettingsEntryHook.install(this, cl);
                }
            }
        } catch (Throwable t) {
            GcleanLog.e("入口安装失败", t);
        }
        // 注意：不要再装 InHostPanelPageHook——二级页现在是「数据源直接返回宿主的开关行」，
        // 由宿主自己渲染；再套一层自绘 View 反而会把它盖掉。

        HookPrefs.readNow();

        // onPackageReady 时 Application 还没挂上，拿不到 Context 就读不到宿主里的配置。
        // 稍微等一会儿再拿一次，拿到后 HookPrefs 会立刻重读（hook 内部都是运行时判断，
        // 所以晚一点读到不影响最终行为）。
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            try {
                Class<?> thread = Class.forName("android.app.ActivityThread");
                java.lang.reflect.Method m = thread.getDeclaredMethod("currentApplication");
                m.setAccessible(true);
                Object app = m.invoke(null);
                if (app instanceof android.content.Context) {
                    HookPrefs.attachContext((android.content.Context) app);
                }
            } catch (Throwable t) {
                GcleanLog.d("延迟拿 Context 失败: " + t);
            }
        }, 300L);
        GcleanLog.i("install summary: config=" + configHooks + " gate=" + facadeHooks
                + " refresh=" + refreshHooks + " purify=" + purifyHooks
                + " tabs=" + tabHooks + " splash=" + splashHooks + " extra=" + extraHooks
                + " entry=" + entryHooks + " | " + HookPrefs.summary());

        // DEX 反查需要读 APK，放后台并降到后台优先级，避免和首屏渲染抢 IO/CPU
        final ClassLoader classLoader = cl;
        final ApplicationInfo appInfo = ai;
        Thread scan = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            try {
                // 首次（或宿主升级后）要扫 APK 里的 dex，实测 12 个文件约 1.9s。
                // 推迟 10s，避开首屏渲染；之后命中缓存，第二个进程起直接 0 开销。
                Thread.sleep(10000L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                int n = AdPositionHook.installDiscovered(this, classLoader, appInfo);
                // 全屏广告管理器要按接口反查实现类，同样需要扫 APK，一起放后台
                int m = SplashAdHook.installManagerHooks(this, classLoader, appInfo);
                GcleanLog.i("install summary: gate-discovered=" + n + " splash-manager=" + m
                        + " | " + PerfStats.summary());
            } catch (Throwable th) {
                GcleanLog.e("位置层反查安装失败", th);
            }
        }, "gclean-dex-scan");
        scan.setDaemon(true);
        scan.start();

        Thread perf = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            for (int i = 0; i < 2; i++) {
                try {
                    Thread.sleep(i == 0 ? 8000L : 12000L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return;
                }
                GcleanLog.i(PerfStats.summary());
            }
        }, "gclean-perf");
        perf.setDaemon(true);
        perf.start();
    }

}
