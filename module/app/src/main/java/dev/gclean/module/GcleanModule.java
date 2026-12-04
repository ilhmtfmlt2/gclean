package dev.gclean.module;

import android.content.pm.ApplicationInfo;
import android.os.Process;

import dev.gclean.module.hooks.AdConfigHook;
import dev.gclean.module.hooks.AdConfigRewriter;
import dev.gclean.module.hooks.AdPositionHook;
import dev.gclean.module.hooks.BottomTabHook;
import dev.gclean.module.hooks.FloatCleanHook;
import dev.gclean.module.hooks.RefreshRateHook;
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

        HookPrefs.readNow();
        GcleanLog.i("install summary: config=" + configHooks + " gate=" + facadeHooks
                + " refresh=" + refreshHooks + " purify=" + purifyHooks
                + " tabs=" + tabHooks + " splash=" + splashHooks
                + " | " + HookPrefs.summary());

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
