package dev.gclean.module.hooks;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Method;

import dev.gclean.module.Constants;
import dev.gclean.module.GcleanLog;
import dev.gclean.module.InHostPanel;
import io.github.libxposed.api.XposedInterface;

/**
 * 漫剧（{@code com.kylin.read}）设置页顶部插入一行「净果设置」。
 *
 * <h3>为什么不是插 RecyclerView</h3>
 * 试过往 Adapter 里塞匿名 {@code ViewHolder}，宿主的 {@code onViewRecycled} / 附加回调
 * 会把它强转成自己的子类 → {@code ClassCastException}，而且 RecyclerView 内部调用路径
 * 太多，堵不完（实测多次崩溃）。**不碰 Adapter** 是硬约束。
 *
 * <h3>做法（brief 的路线 E）</h3>
 * {@code onResume} 后遍历 View 树，找到设置页的 RecyclerView（{@code id/kz}）的**父容器**，
 * 用**宿主 Context + 从现有行复制的样式**构造一行，{@code addView(parent, row, 0)} 插到
 * RecyclerView 上方的兄弟位。
 * <ul>
 *   <li>零崩溃面：完全不碰 Adapter / ViewHolder</li>
 *   <li>皮是宿主的：字号、颜色、行高、箭头全部从现有行读出来，深浅色自动一致</li>
 *   <li>不随列表滚动——设置页一屏放得下，可接受</li>
 * </ul>
 *
 * <h3>安全</h3>
 * 全链路 try/catch，失败只打日志并自动退回浮层（{@code SettingsEntryHook}）。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public final class KylinSettingsEntry {

    /** 设置页 RecyclerView 的资源 id（勘察漫剧 7.4.7.32 得到）。 */
    private static final String ID_RECYCLER = "kz";
    private static final String ID_TITLE = "title";
    private static final String ID_ARROW = "d_";
    private static final String ID_SUB = "dwn";

    /** 插过的容器打个标记，避免重复插入。 */
    private static final int TAG_INSERTED = 0x7F5E0010;

    private KylinSettingsEntry() {
    }

    public static int install(XposedInterface xposed, ClassLoader cl) {
        Class<?> activity = HookUtil.load(cl, Constants.CLS_HONGGUO_SETTINGS);
        if (activity == null) {
            GcleanLog.d("漫剧入口: 找不到 " + Constants.CLS_HONGGUO_SETTINGS);
            return 0;
        }
        Method onResume = HookUtil.methodOf(activity, "onResume");
        if (onResume == null) {
            return 0;
        }
        try {
            xposed.deoptimize(onResume);
        } catch (Throwable ignored) {
            // 退化
        }
        try {
            xposed.hook(onResume)
                    .setId("gclean.entry.kylin")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        Object self = chain.getThisObject();
                        if (self instanceof Activity) {
                            Activity a = (Activity) self;
                            // 等这一帧布局完
                            a.getWindow().getDecorView().post(() -> insert(a));
                        }
                        return result;
                    });
            GcleanLog.i("漫剧入口: 已挂到 " + Constants.CLS_HONGGUO_SETTINGS);
            return 1;
        } catch (Throwable t) {
            GcleanLog.w("漫剧入口安装失败: " + t);
            return 0;
        }
    }

    private static void insert(Activity activity) {
        try {
            ViewGroup recycler = findRecycler(activity);
            if (recycler == null) {
                GcleanLog.d("漫剧入口: 没找到 RecyclerView");
                return;
            }
            Object parent = recycler.getParent();
            if (!(parent instanceof ViewGroup)) {
                return;
            }
            ViewGroup container = (ViewGroup) parent;
            if (container.getTag(TAG_INSERTED) != null) {
                return;   // 已经插过
            }

            // 从宿主现有的行读样式：字号、颜色、行高、箭头，全部借它的
            Style style = readStyle(activity, recycler);
            View row = buildRow(activity, style, () -> InHostPanel.show(activity));

            // 插到 RecyclerView 上方的兄弟位（index 0 就是它前面）
            int idx = container.indexOfChild(recycler);
            container.addView(row, Math.max(0, idx));
            container.setTag(TAG_INSERTED, Boolean.TRUE);
            GcleanLog.i("漫剧入口: 已在设置页顶部插入「净果设置」");
        } catch (Throwable t) {
            GcleanLog.w("漫剧入口: 插入失败，退回浮层（" + t.getClass().getSimpleName()
                    + ": " + t.getMessage() + "）");
        }
    }

    /** 找设置页的 RecyclerView（按资源 id，找不到就按类名）。 */
    private static ViewGroup findRecycler(Activity activity) {
        int id = resId(activity, ID_RECYCLER);
        if (id != 0) {
            View v = activity.findViewById(id);
            if (v instanceof ViewGroup) {
                return (ViewGroup) v;
            }
        }
        // 兜底：找类名是 RecyclerView 的
        return findRecyclerByClass(activity.getWindow().getDecorView(), 0);
    }

    private static ViewGroup findRecyclerByClass(View root, int depth) {
        if (root == null || depth > 15) {
            return null;
        }
        String name = root.getClass().getName();
        if ("androidx.recyclerview.widget.RecyclerView".equals(name)) {
            return (ViewGroup) root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                ViewGroup rv = findRecyclerByClass(g.getChildAt(i), depth + 1);
                if (rv != null) {
                    return rv;
                }
            }
        }
        return null;
    }

    /**
     * 从宿主现有的行读样式：整套 LayoutParams + background 都复制。
     *
     * <p>**缓存**：同一个宿主版本下行的样式是稳定的，不用每次 onResume 都读。
     */
    private static Style readStyle(Activity activity, ViewGroup recycler) {
        if (sCachedStyle != null) {
            return sCachedStyle;
        }
        Style s = new Style();
        if (recycler.getChildCount() > 0) {
            View first = recycler.getChildAt(0);
            ViewGroup.LayoutParams lp = first.getLayoutParams();
            s.rowHeight = lp != null && lp.height > 0 ? lp.height : dp(activity, 56);
            s.rowBg = first.getBackground();
            // margin 也要（宿主行有左右边距，看起来是「卡片」的效果）
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mp = (ViewGroup.MarginLayoutParams) lp;
                s.rowMarginLeft = mp.leftMargin;
                s.rowMarginRight = mp.rightMargin;
                s.rowMarginTop = mp.topMargin;
                s.rowMarginBottom = mp.bottomMargin;
            }
            // 完整复制 padding
            s.padLeft = first.getPaddingLeft();
            s.padRight = first.getPaddingRight();
            s.padTop = first.getPaddingTop();
            s.padBottom = first.getPaddingBottom();
        } else {
            s.rowHeight = dp(activity, 56);
        }
        // 标题：字号、颜色
        int titleId = resId(activity, ID_TITLE);
        if (titleId != 0 && recycler.getChildCount() > 0) {
            View t = recycler.getChildAt(0).findViewById(titleId);
            if (t instanceof TextView) {
                TextView tv = (TextView) t;
                s.titleSize = tv.getTextSize();
                s.titleColor = tv.getCurrentTextColor();
                s.titleStyle = tv.getTypeface() != null && tv.getTypeface().isBold()
                        ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
            }
        }
        // 箭头：宽度 + 它的 drawable（宿主画的箭头，深浅色自动一致）
        int arrowId = resId(activity, ID_ARROW);
        if (arrowId != 0 && recycler.getChildCount() > 0) {
            View a = recycler.getChildAt(0).findViewById(arrowId);
            if (a != null) {
                s.arrowWidth = a.getWidth() > 0 ? a.getWidth() : dp(activity, 24);
                s.arrowHeight = a.getHeight() > 0 ? a.getHeight() : dp(activity, 24);
                s.arrowBg = a.getBackground();
            }
        }
        sCachedStyle = s;
        return s;
    }

    private static volatile Style sCachedStyle;

    /** 用宿主的样式构造一行「净果设置」。 */
    private static View buildRow(Activity activity, Style s, Runnable onClick) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        // 背景：优先用宿主那个 drawable；取不到就手动设白底圆角（从勘察的 bounds 推断）
        if (s.rowBg != null) {
            row.setBackground(s.rowBg.getConstantState() != null
                    ? s.rowBg.getConstantState().newDrawable() : s.rowBg);
            row.setPadding(s.padLeft, s.padTop, s.padRight, s.padBottom);
        } else {
            // 深浅色都跟着系统走（宿主取不到背景时的兜底）
            boolean night = (activity.getResources().getConfiguration().uiMode & 0x30) == 0x20;
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setColor(night ? 0xFF1F2225 : 0xFFFFFFFF);
            bg.setCornerRadius(dp(activity, 12));
            row.setBackground(bg);
            row.setPadding(dp(activity, 24), 0, dp(activity, 24), 0);
        }
        int h = s.rowHeight > 0 ? s.rowHeight : dp(activity, 82);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, h);
        lp.setMargins(s.rowMarginLeft != 0 ? s.rowMarginLeft : dp(activity, 19),
                s.rowMarginTop, s.rowMarginRight != 0 ? s.rowMarginRight : dp(activity, 19),
                s.rowMarginBottom);
        row.setLayoutParams(lp);

        boolean night = (activity.getResources().getConfiguration().uiMode & 0x30) == 0x20;
        TextView title = new TextView(activity);
        title.setText("净果设置");
        if (s.titleSize > 0) {
            title.setTextSize(0, s.titleSize);
        } else {
            title.setTextSize(15);
        }
        title.setTextColor(s.titleColor != 0 ? s.titleColor
                : (night ? 0xFFF5F7FA : 0xFF141414));
        title.setTypeface(s.titleStyle);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(title);

        // 箭头：优先用宿主那个 drawable；取不到就用「›」字符（灰色，和原生一致）
        if (s.arrowBg != null) {
            View arrow = new View(activity);
            int arrowW = s.arrowWidth > 0 ? s.arrowWidth : dp(activity, 24);
            int arrowH = s.arrowHeight > 0 ? s.arrowHeight : dp(activity, 24);
            arrow.setLayoutParams(new LinearLayout.LayoutParams(arrowW, arrowH));
            arrow.setBackground(s.arrowBg.getConstantState() != null
                    ? s.arrowBg.getConstantState().newDrawable() : s.arrowBg);
            row.addView(arrow);
        } else {
            TextView arrow = new TextView(activity);
            arrow.setText("›");
            arrow.setTextSize(18);
            arrow.setTextColor(night ? 0xFFA7AFBA : 0xFF9A9AA0);
            row.addView(arrow);
        }

        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private static int resId(Activity a, String name) {
        try {
            return a.getResources().getIdentifier(name, "id", a.getPackageName());
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 从宿主行里读出来的样式。 */
    private static final class Style {
        int rowHeight;
        Drawable rowBg;
        float titleSize;
        int titleColor;
        Typeface titleStyle;
        int arrowWidth;
        int arrowHeight;
        Drawable arrowBg;
        int padLeft;
        int padTop;
        int padRight;
        int padBottom;
        int rowMarginLeft;
        int rowMarginTop;
        int rowMarginRight;
        int rowMarginBottom;
    }

    private static int dp(android.content.Context ctx, int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }
}
