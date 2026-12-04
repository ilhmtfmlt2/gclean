package dev.gclean.module.hooks;

import java.lang.reflect.Method;

import dev.gclean.module.GcleanLog;
import io.github.libxposed.api.XposedInterface;

/**
 * hook 小工具：按「类名 + 方法名 + 参数类型名」定位，找不到就安静跳过。
 *
 * <p>为什么不直接引用宿主的类：那些类只在宿主 ClassLoader 里，编译期不可见；
 * 参数类型一律按**字符串比**（{@code Class#getName()}），避免加载失败。
 *
 * <p>所有 hook 一律 `deoptimize`：ART 会把被高频调用的短方法内联进调用方，
 * 内联出去的副本不经过 hook —— 表现就是「大部分时候生效、偶尔漏一条，日志里还没记录」。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
final class HookUtil {

    private HookUtil() {
    }

    static Class<?> load(ClassLoader cl, String name) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 按「方法名 + 参数类型名」找方法。 */
    static Method methodOf(Class<?> clazz, String name, String... paramNames) {
        if (clazz == null) {
            return null;
        }
        for (Method m : clazz.getDeclaredMethods()) {
            if (!m.getName().equals(name)) {
                continue;
            }
            Class<?>[] p = m.getParameterTypes();
            if (p.length != paramNames.length) {
                continue;
            }
            boolean match = true;
            for (int i = 0; i < p.length; i++) {
                if (!p[i].getName().equals(paramNames[i])) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return m;
            }
        }
        return null;
    }

    /** 让方法固定返回 false。 */
    static int hookReturnFalse(XposedInterface xposed, Method method, String id) {
        if (method == null) {
            return 0;
        }
        if (method.getReturnType() != boolean.class && method.getReturnType() != Boolean.class) {
            GcleanLog.d("跳过（返回类型不是 boolean）: " + id);
            return 0;
        }
        try {
            xposed.deoptimize(method);
        } catch (Throwable ignored) {
            // 取不到就退化成普通 hook，不影响正确性
        }
        try {
            xposed.hook(method)
                    .setId(id)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> Boolean.FALSE);
            return 1;
        } catch (Throwable t) {
            GcleanLog.d("hook 失败(跳过): " + id + " " + t);
            return 0;
        }
    }

    /** 让方法什么都不做（不调用 proceed）。 */
    static int hookNoOp(XposedInterface xposed, Method method, String id) {
        if (method == null) {
            return 0;
        }
        try {
            xposed.deoptimize(method);
        } catch (Throwable ignored) {
            // 同上
        }
        try {
            xposed.hook(method)
                    .setId(id)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> null);
            return 1;
        } catch (Throwable t) {
            GcleanLog.d("hook 失败(跳过): " + id + " " + t);
            return 0;
        }
    }

    /** 批量的 {@link #hookReturnFalse}。 */
    static int hookFalse(XposedInterface xposed, ClassLoader cl, String className,
                         String methodName, String id) {
        return hookReturnFalse(xposed, methodOf(load(cl, className), methodName), id);
    }
}
