package com.termux.app;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Build;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 把 APK 里的 agent 资源解压到 Termux 家目录。
 *
 * <p>两样东西：{@code kilux-agent}（每个 ABI 一份）和 {@code ui/}（kilux-agent 托管的前端）。
 * 页面与二进制都放在 {@code $HOME/.kilux} 下，kilux-agent 启动时直接从这里读，
 * 升级 APK 后靠 {@code VERSION} 戳判断是否重新解压。
 */
public final class KiluxAssets {

    private static final String LOG_TAG = "KiluxAssets";

    /** 相对 {@code $HOME} 的 agent 目录。 */
    static final String AGENT_DIR = ".kilux";
    /** 相对 {@code $HOME} 的 kilux-agent 路径，{@link KiluxAgentActivity} 用它当可执行文件。 */
    static final String AGENT_BINARY_PATH = AGENT_DIR + "/kilux-agent";

    static final int RESULT_OK = 0;
    static final int RESULT_FAILED = 1;

    private static String sLastError = "";

    private KiluxAssets() {
    }

    /** 上一次解压失败的原因，供界面显示。 */
    static String lastError(Context context) {
        return sLastError;
    }

    /** APK 内的资源版本戳；页面通过 {@code KiluxBridge.assetVersion()} 读取。 */
    static String version(Context context) {
        try (InputStream in = context.getAssets().open("kilux/VERSION")) {
            byte[] buffer = new byte[64];
            int read = in.read(buffer);
            return read <= 0 ? "" : new String(buffer, 0, read).trim();
        } catch (IOException ignored) {
            return "";
        }
    }

    /** 需要时解压 agent 资源；已是最新则直接返回。 */
    static int extract(Context context) {
        File home = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
        // $HOME 由 bootstrap 首次建 shell 时才创建；这里先建出来再解压。
        if (!home.isDirectory() && !home.mkdirs()) {
            sLastError = "cannot create " + home;
            return RESULT_FAILED;
        }
        File agentDir = new File(home, AGENT_DIR);
        File stampFile = new File(agentDir, "VERSION");
        // 版本戳必须带上 APK 的安装时间：同一个版本号重打包（打补丁、只换内核
        // 二进制）时 VERSION 内容不变，只看版本号会一直用旧的内核。
        String wanted = version(context) + "+" + installStamp(context);

        File binary = new File(home, AGENT_BINARY_PATH);
        if (binary.isFile() && !wanted.isEmpty() && wanted.equals(readFile(stampFile))) {
            ensureExecutable(binary);
            return RESULT_OK;
        }

        try {
            if (!agentDir.isDirectory() && !agentDir.mkdirs()) {
                throw new IOException("cannot create " + agentDir);
            }
            copyFile(context.getAssets(), "kilux/" + abiDir() + "/kilux-agent", binary);
            ensureExecutable(binary);
            writeFile(stampFile, wanted);
            Logger.logInfo(LOG_TAG, "Extracted agent assets " + wanted + " for " + abiDir());
            return RESULT_OK;
        } catch (Exception error) {
            sLastError = String.valueOf(error.getMessage());
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to extract agent assets", error);
            return RESULT_FAILED;
        }
    }

    /** APK 的安装时间，用作版本戳的一部分；取不到时退化为 0。 */
    private static long installStamp(Context context) {
        try {
            return context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0)
                .lastUpdateTime;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /** assets 里的 ABI 目录名，与 Gradle 的 ABI 过滤一致。 */
    private static String abiDir() {
        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
        switch (abi) {
            case "x86_64":
            case "x86":
            case "arm64-v8a":
            case "armeabi-v7a":
                return abi;
            default:
                return "arm64-v8a";
        }
    }

    private static void ensureExecutable(File file) {
        if (!file.setExecutable(true, false)) {
            Logger.logWarn(LOG_TAG, "Could not mark " + file + " executable");
        }
    }

    private static String readFile(File file) {
        try {
            byte[] data = java.nio.file.Files.readAllBytes(file.toPath());
            return new String(data).trim();
        } catch (IOException ignored) {
            return "";
        }
    }

    private static void writeFile(File file, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes());
        }
    }

    private static void copyFile(AssetManager assets, String assetPath, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent);
        }
        try (InputStream in = assets.open(assetPath);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
    }

    /** 递归复制 assets 目录；空目录也会建出来。 */
    private static void copyTree(AssetManager assets, String assetPath, File target) throws IOException {
        String[] children = assets.list(assetPath);
        if (children == null || children.length == 0) {
            // assets.list 对文件返回空数组，按文件复制。
            copyFile(assets, assetPath, target);
            return;
        }
        if (!target.isDirectory() && !target.mkdirs()) {
            throw new IOException("cannot create " + target);
        }
        List<String> nested = new ArrayList<>();
        for (String child : children) {
            String next = assetPath + "/" + child;
            if (isDirectory(assets, next)) nested.add(child);
            else copyFile(assets, next, new File(target, child));
        }
        for (String child : nested) {
            copyTree(assets, assetPath + "/" + child, new File(target, child));
        }
    }

    private static boolean isDirectory(AssetManager assets, String assetPath) {
        try {
            String[] children = assets.list(assetPath);
            return children != null && children.length > 0;
        } catch (IOException ignored) {
            return false;
        }
    }
}
