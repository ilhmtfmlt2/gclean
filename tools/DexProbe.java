import java.io.File;
import java.nio.file.Files;
import java.util.Set;

/**
 * PC 侧离线验证 DexIndex 的接口反查逻辑。
 *
 * <pre>
 * javac -encoding UTF-8 -cp android.jar -d probe ^
 *       module\app\src\main\java\dev\gclean\module\dex\DexIndex.java tools\DexProbe.java
 * java -cp "probe;android.jar" DexProbe &lt;dex文件&gt; &lt;接口全名&gt;
 * </pre>
 */
public class DexProbe {

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("用法: DexProbe <dex文件|目录> <接口全名>");
            System.exit(2);
        }
        File target = new File(args[0]);
        String iface = args[1];

        File[] dexFiles;
        if (target.isDirectory()) {
            dexFiles = target.listFiles((dir, name) -> name.endsWith(".dex"));
        } else {
            dexFiles = new File[]{target};
        }
        if (dexFiles == null || dexFiles.length == 0) {
            System.err.println("没有找到 dex");
            System.exit(1);
        }

        int total = 0;
        for (File dex : dexFiles) {
            byte[] data = Files.readAllBytes(dex.toPath());
            long start = System.nanoTime();
            Set<String> impls = dev.gclean.module.dex.DexIndex.scanBytes(data, iface);
            long ms = (System.nanoTime() - start) / 1_000_000;
            if (!impls.isEmpty()) {
                System.out.printf("%-16s %4dms  %s%n", dex.getName(), ms, impls);
                total += impls.size();
            }
        }
        System.out.println("合计实现类 " + total + " 个");
        if (total == 0) {
            System.exit(1);
        }
    }
}
