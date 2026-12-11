package app.dsh.mobile

import android.content.Context
import android.util.Log
import com.norman.webviewup.lib.WebViewReplace
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

/**
 * 内置 WebView 渲染内核装机器。
 *
 * 内核 APK 由 CI 在构建时下载并放进 assets，不进 git 仓库。
 * 必须在 Application.onCreate 最早、任何 WebView 实例化之前同步执行：
 * WebViewReplace 要求主线程且 framework 的 provider 尚未初始化，
 * 错过这个时机就只能回落系统 WebView。
 */
object BundledWebViewKernel {
    private const val TAG = "BundledWebViewKernel"
    private const val ASSET = "webview-kernel.apk"

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        try {
            val dir = File(context.getDir("package_webview", Context.MODE_PRIVATE), "bundled-122")
            val apk = File(dir, "base.apk")
            val libs = File(dir, "libs")

            // 只在首启（或文件损坏时）复制一次；assets.open 对压缩/未压缩 asset 都能读。
            if (!apk.isFile || apk.length() < 1024 * 1024) {
                dir.mkdirs()
                context.assets.open(ASSET).use { input ->
                    FileOutputStream(apk).use { out -> input.copyTo(out, 1 shl 20) }
                }
            }

            // native 库布局与 WebViewUpgrade 的 ApksUtils 一致：libs/<abi>/<so>
            if (!libs.isDirectory || libs.listFiles().isNullOrEmpty()) {
                libs.mkdirs()
                ZipFile(apk).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val name = entry.name
                        if (entry.isDirectory || !name.startsWith("lib/") ||
                            !name.endsWith(".so") || name.contains("..")
                        ) continue
                        val parts = name.split("/")
                        if (parts.size < 3) continue
                        val out = File(libs, "${parts[1]}/${parts.last()}")
                        out.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { it.copyTo(FileOutputStream(out), 1 shl 20) }
                    }
                }
            }

            WebViewReplace.replace(context, apk.absolutePath, libs.absolutePath)
            installed = true
            Log.i(TAG, "bundled kernel ready: ${WebViewReplace.getReplaceWebViewPackageName()} / ${apk.length()} bytes")
        } catch (t: Throwable) {
            // 装不上就回落系统 WebView，绝不让 App 起不来
            Log.w(TAG, "bundled kernel install failed, fallback to system WebView", t)
        }
    }
}
