package dev.gclean.module;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import java.util.Map;

/**
 * 配置读写的跨进程入口。
 *
 * <p>为什么需要它：注入进程（红果里）的 {@code openRemoteFile} 是**只读**的
 * （libxposed 文档明写 "opened in read-only mode"），所以在宿主里弹出的设置面板改不了配置。
 * 模块 App 提供这个 provider，注入进程通过 {@code ContentResolver.call} 读写。
 *
 * <p>数据落在模块 App 的 SharedPreferences，格式与 remote file 一致（{@code <scope>.<key>=1}），
 * 这样两边共用一套解析逻辑。
 *
 * @author HarrySuta (GitHub: ilhmtfmlt2)
 */
public class ConfigProvider extends ContentProvider {

    public static final String AUTHORITY = "io.github.ilhmtfmlt2.gclean.config";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);

    /** provider 里存的那份 SharedPreferences 名字。 */
    public static final String PREF_NAME = "gclean_conf";

    /** 方法名常量（注入进程侧也引用）。 */
    public static final String M_GET_ALL = "getAll";
    public static final String M_PUT = "put";
    public static final String M_PUT_ALL = "putAll";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context ctx = getContext();
        Bundle out = new Bundle();
        if (ctx == null) {
            return out;
        }
        SharedPreferences sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);

        if (M_GET_ALL.equals(method)) {
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                Object v = e.getValue();
                out.putString(e.getKey(), v == null ? "" : String.valueOf(v));
            }
            return out;
        }

        if (M_PUT.equals(method)) {
            String value = extras == null ? "" : extras.getString("value", "");
            boolean ok = sp.edit().putString(arg, value).commit();
            out.putBoolean("ok", ok);
            return out;
        }

        if (M_PUT_ALL.equals(method) && extras != null) {
            SharedPreferences.Editor ed = sp.edit();
            for (String key : extras.keySet()) {
                ed.putString(key, extras.getString(key));
            }
            out.putBoolean("ok", ed.commit());
            return out;
        }
        return out;
    }

    // 下面四个是 ContentProvider 的必选实现，这里不走 query/insert 语义

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
