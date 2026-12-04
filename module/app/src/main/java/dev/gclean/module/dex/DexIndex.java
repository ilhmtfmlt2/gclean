package dev.gclean.module.dex;

import android.content.pm.ApplicationInfo;

import dev.gclean.module.PerfStats;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 极简 DEX 索引：只做一件事——找出「实现了某个接口」的类。
 *
 * <p>宿主把 {@code NsAdConfigManagerApi} 的实现类混淆成了 {@code ri2.a} 这类名字，且随版本漂移，
 * 写死类名必然失效。这里直接解析 APK 里的 classes*.dex：先按字节搜接口描述符做剪枝，
 * 命中后才解析 class_def 的 interfaces 列表，从而在任何版本上稳定拿到实现类名。
 *
 * <p>不依赖 DexKit、不依赖隐藏 API、不加载任何宿主类。
 */
public final class DexIndex {

    private final List<String> mDexSources;
    private final List<String> mSplitDirs;
    private final String mDataDir;

    public DexIndex(ApplicationInfo info) {
        mDataDir = info != null ? info.dataDir : null;
        List<String> sources = new ArrayList<>();
        if (info != null && info.sourceDir != null) {
            sources.add(info.sourceDir);
        }
        List<String> splits = new ArrayList<>();
        if (info != null && info.splitSourceDirs != null) {
            Collections.addAll(splits, info.splitSourceDirs);
        }
        mDexSources = sources;
        mSplitDirs = splits;
    }

    /**
     * 返回实现指定接口的类名（如 {@code ri2.a}）。
     *
     * @param interfaceName 完整类名，如 {@code com.dragon.read.ad.manager.NsAdConfigManagerApi}
     */
    public Set<String> implementationsOf(String interfaceName) {
        return implementationsOf(interfaceName, false);
    }

    /**
     * @param stopOnFirstHit 找到一个就停止扫描（接口实现通常唯一，可省掉绝大部分 IO）
     */
    public Set<String> implementationsOf(String interfaceName, boolean stopOnFirstHit) {
        // 同一个接口只扫一次：位置过滤和开屏各要一个接口，不缓存就要扫两遍 APK。
        // 进程内用内存缓存，跨进程（宿主每次冷启动都是新进程）用文件缓存。
        String key = key() + "|" + interfaceName;
        Set<String> cached = sCache.get(key);
        if (cached != null) {
            return cached;
        }
        Set<String> disk = readDiskCache(key);
        if (disk != null) {
            sCache.put(key, disk);
            return disk;
        }
        long start = System.nanoTime();
        String descriptor = "L" + interfaceName.replace('.', '/') + ";";
        byte[] needle = descriptor.getBytes(java.nio.charset.StandardCharsets.US_ASCII);

        Set<String> result = new LinkedHashSet<>();
        try {
            for (String apk : mDexSources) {
                if (scanApk(new File(apk), needle, interfaceName, result) && stopOnFirstHit) {
                    break;
                }
            }
            for (String split : mSplitDirs) {
                if (scanApk(new File(split), needle, interfaceName, result) && stopOnFirstHit) {
                    break;
                }
            }
            Set<String> out = Collections.unmodifiableSet(result);
            sCache.put(key, out);
            writeDiskCache(key, result);
            return out;
        } finally {
            PerfStats.DEX_NANOS.addAndGet(System.nanoTime() - start);
        }
    }

    private static final String DISK_PREFIX = "gclean_dex_";

    private String diskPath(String key) {
        if (mDataDir == null) {
            return null;
        }
        return mDataDir + "/" + DISK_PREFIX + Math.abs(key.hashCode()) + ".cache";
    }

    private Set<String> readDiskCache(String key) {
        String path = diskPath(key);
        if (path == null) {
            return null;
        }
        try {
            File f = new File(path);
            if (!f.isFile()) {
                return null;
            }
            String s = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            // 首行是指纹，用来确认缓存还对得上（宿主升级后大小/时间变了就失效）
            int nl = s.indexOf('\n');
            if (nl <= 0 || !key.equals(s.substring(0, nl))) {
                return null;
            }
            Set<String> set = new LinkedHashSet<>();
            for (String line : s.substring(nl + 1).split("\n")) {
                String t = line.trim();
                if (!t.isEmpty()) {
                    set.add(t);
                }
            }
            return Collections.unmodifiableSet(set);
        } catch (Throwable t) {
            return null;
        }
    }

    private void writeDiskCache(String key, Set<String> classes) {
        String path = diskPath(key);
        if (path == null) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder(key).append('\n');
            for (String c : classes) {
                sb.append(c).append('\n');
            }
            java.nio.file.Files.write(new File(path).toPath(),
                    sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            // 写不进去只是下次多扫一遍
        }
    }

    private static final java.util.Map<String, Set<String>> sCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** APK 指纹：大小 + 修改时间，宿主升级后自然失效。 */
    private String key() {
        StringBuilder sb = new StringBuilder();
        for (String p : mDexSources) {
            File f = new File(p);
            sb.append(f.length()).append(':').append(f.lastModified()).append(';');
        }
        for (String p : mSplitDirs) {
            File f = new File(p);
            sb.append(f.length()).append(':').append(f.lastModified()).append(';');
        }
        return sb.toString();
    }

    /** @return 本 APK 内是否已找到实现类 */
    private boolean scanApk(File file, byte[] needle, String interfaceName, Set<String> out) {
        if (file == null || !file.isFile()) {
            return false;
        }
        boolean found = false;
        try (ZipFile zip = new ZipFile(file)) {
            List<? extends ZipEntry> entries = Collections.list(zip.entries());
            for (ZipEntry entry : entries) {
                String name = entry.getName();
                if (!name.endsWith(".dex")) {
                    continue;
                }
                byte[] data = readAll(zip.getInputStream(entry), (int) entry.getSize());
                if (data == null || data.length < 112) {
                    continue;
                }
                PerfStats.DEX_FILES.incrementAndGet();
                PerfStats.DEX_BYTES.addAndGet(data.length);
                if (!contains(data, needle)) {
                    continue; // 该 dex 没有这个接口，直接跳过解析
                }
                Set<String> hit = scanBytes(data, interfaceName);
                if (!hit.isEmpty()) {
                    out.addAll(hit);
                    found = true;
                    break; // 同一 APK 内不再继续找
                }
            }
        } catch (Throwable t) {
            // 解析失败不影响主流程：调用方还有稳定类名的兜底 hook 点
        }
        return found;
    }

    /**
     * 直接扫描一份 dex 字节，返回其中实现了指定接口的类名。
     * 抽成静态方法是为了能在 PC 上离线验证解析逻辑。
     */
    public static Set<String> scanBytes(byte[] d, String interfaceName) {
        Set<String> out = new LinkedHashSet<>();
        collectImplementations(d, ("L" + interfaceName.replace('.', '/') + ";")
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII), out);
        return out;
    }

    private static void collectImplementations(byte[] d, byte[] ifaceDescriptor, Set<String> out) {
        int stringIdsSize = readInt(d, 0x38);
        int stringIdsOff = readInt(d, 0x3C);
        int typeIdsOff = readInt(d, 0x44);
        int classDefsSize = readInt(d, 0x60);
        int classDefsOff = readInt(d, 0x64);

        if (!valid(stringIdsOff, stringIdsSize * 4L, d.length)
                || !valid(typeIdsOff, 4L, d.length)
                || !valid(classDefsOff, classDefsSize * 32L, d.length)) {
            return;
        }

        String iface = new String(ifaceDescriptor, 0, ifaceDescriptor.length,
                java.nio.charset.StandardCharsets.US_ASCII);

        for (int i = 0; i < classDefsSize; i++) {
            int base = classDefsOff + i * 32;
            int classIdx = readInt(d, base);
            int interfacesOff = readInt(d, base + 12);
            if (interfacesOff == 0 || !valid(interfacesOff, 4, d.length)) {
                continue;
            }
            int size = readInt(d, interfacesOff);
            if (size <= 0 || size > 4096 || !valid(interfacesOff + 4L, size * 2L, d.length)) {
                continue;
            }
            boolean hit = false;
            for (int j = 0; j < size; j++) {
                int typeIdx = readShort(d, interfacesOff + 4 + j * 2);
                String desc = descriptorOf(d, typeIdsOff, stringIdsOff, typeIdx);
                if (iface.equals(desc)) {
                    hit = true;
                    break;
                }
            }
            if (hit) {
                String className = descriptorOf(d, typeIdsOff, stringIdsOff, classIdx);
                String dotted = toClassName(className);
                if (dotted != null) {
                    out.add(dotted);
                }
            }
        }
    }

    private static String descriptorOf(byte[] d, int typeIdsOff, int stringIdsOff, int typeIdx) {
        if (typeIdx < 0) {
            return null;
        }
        long typeOff = typeIdsOff + (long) typeIdx * 4;
        if (!valid(typeOff, 4, d.length)) {
            return null;
        }
        int stringIdx = readInt(d, (int) typeOff);
        long strOff = stringIdsOff + (long) stringIdx * 4;
        if (!valid(strOff, 4, d.length)) {
            return null;
        }
        int dataOff = readInt(d, (int) strOff);
        return readString(d, dataOff);
    }

    private static String toClassName(String descriptor) {
        if (descriptor == null || descriptor.length() < 3 || descriptor.charAt(0) != 'L') {
            return null;
        }
        String body = descriptor.substring(1, descriptor.length() - 1);
        return body.replace('/', '.');
    }

    private static String readString(byte[] d, int offset) {
        if (!valid(offset, 1, d.length)) {
            return null;
        }
        int p = offset;
        // uleb128 utf16_size
        while (p < d.length) {
            int b = d[p] & 0xFF;
            p++;
            if ((b & 0x80) == 0) {
                break;
            }
        }
        int start = p;
        while (p < d.length && d[p] != 0) {
            p++;
        }
        return new String(d, start, p - start, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0, n = haystack.length - needle.length; i <= n; i++) {
            if (haystack[i] != needle[0]) {
                continue;
            }
            for (int j = 1; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static boolean valid(long offset, long length, int fileSize) {
        return offset >= 0 && length >= 0 && offset + length <= fileSize;
    }

    private static int readInt(byte[] d, int off) {
        return (d[off] & 0xFF)
                | ((d[off + 1] & 0xFF) << 8)
                | ((d[off + 2] & 0xFF) << 16)
                | ((d[off + 3] & 0xFF) << 24);
    }

    private static int readShort(byte[] d, int off) {
        return (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8);
    }

    private static byte[] readAll(InputStream in, int sizeHint) throws IOException {
        try (InputStream is = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(sizeHint > 0 ? sizeHint : 8192);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }
}
