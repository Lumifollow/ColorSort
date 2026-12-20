package io.github.lumifollow.colorsort

import android.content.Context
import android.util.Log
import io.github.lumifollow.colorsort.data.PrefsContract
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 将 drawer_config prefs 快照导出到 LSPosed 模块远程目录，
 * 供 launcher 进程内的 hook 通过 `openRemoteFile("prefs.json")` 读取。
 *
 * ColorOS 会阻止 launcher 唤起模块的 ConfigProvider，因此需要该持久化通道。
 * 写入优先直接写；不可写时使用 `su` 复制文件。异常均在内部处理。
 */
object RemotePrefsExporter {

    private const val TAG = "ColorSort"
    private const val REMOTE_DIR_TEMPLATE = "/data/adb/lspd/modules/%d/%s/files"
    const val REMOTE_FILE_NAME = "prefs.json"

    /** 最近一次成功导出的内容签名：内容未变则跳过后续写入（含 su 调用）。 */
    @Volatile
    private var lastExportSignature: Int = 0

    /** 阻塞导出，必须在 IO 线程调用。返回是否已确保远程文件与当前 prefs 一致。 */
    fun exportBlocking(context: Context): Boolean {
        return runCatching {
            val prefs = context.getSharedPreferences(PrefsContract.FILE_NAME, Context.MODE_PRIVATE)
            val all = prefs.all
            if (all.isEmpty()) return false
            val json = JSONObject()
            for ((key, value) in all) json.put(key, value)
            val text = json.toString()
            val signature = text.hashCode()
            if (signature == lastExportSignature) return true
            val ok = writeRemote(context, text)
            if (ok) lastExportSignature = signature
            ok
        }.getOrElse { t ->
            Log.w(TAG, "remote prefs export failed: ${t.javaClass.name}: ${t.message}")
            false
        }
    }

    /** 后台线程导出（幂等、节流）。 */
    fun exportAsync(context: Context) {
        runCatching {
            Thread({ exportBlocking(context.applicationContext ?: context) }, "DrawerRemoteExport")
                .apply { isDaemon = true }
                .start()
        }
    }

    private fun remoteFile(context: Context): File {
        val userId = android.os.Process.myUid() / 100000
        val dir = File(String.format(Locale.US, REMOTE_DIR_TEMPLATE, userId, context.packageName))
        return File(dir, REMOTE_FILE_NAME)
    }

    private fun writeRemote(context: Context, text: String): Boolean {
        val target = remoteFile(context)
        val dir = target.parentFile ?: return false

        // 1) 直接写：先尝试创建模块目录（/data/adb/lspd/modules/0 为 777），
        // 成功且当前 uid 有写权限时即可落盘，无需依赖 root 授权。
        val direct = runCatching {
            if (!dir.exists()) dir.mkdirs()
            if (!dir.exists()) return@runCatching false
            target.writeText(text, Charsets.UTF_8)
            target.length() > 0
        }.getOrDefault(false)
        if (direct) {
            Log.i(TAG, "remote prefs written directly: ${target.absolutePath}")
            return true
        }

        // 2) root 兜底：先落临时文件（app 私有目录），再由 su 复制到 lspd 目录
        val tmp = File(context.cacheDir, "remote_prefs.json")
        tmp.writeText(text, Charsets.UTF_8)
        val command = "mkdir -p '${dir.absolutePath}' && " +
            "cp '${tmp.absolutePath}' '${target.absolutePath}' && " +
            "chmod 644 '${target.absolutePath}'"
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        val finished = process.waitFor(SU_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (!finished) {
            runCatching { process.destroyForcibly() }
            Log.w(TAG, "remote prefs export via su timed out (waiting for root grant?)")
            return false
        }
        val ok = process.exitValue() == 0 && runCatching {
            target.exists() && target.length() > 0
        }.getOrDefault(false)
        Log.i(TAG, "remote prefs export via su: ok=$ok exit=${process.exitValue()} path=${target.absolutePath}")
        return ok
    }

    private const val SU_TIMEOUT_SECONDS = 8L
}
