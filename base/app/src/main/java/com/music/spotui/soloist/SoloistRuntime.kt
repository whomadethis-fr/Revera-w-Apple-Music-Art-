// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import android.content.Context
import android.net.ConnectivityManager
import android.system.Os
import android.util.Log
import java.io.File

/**
 * Installs and configures Soloist's glibc runtime under filesDir/soloist/.
 *
 * The runtime is Debian's glibc (loader, libc and libraries Soloist links), adjusted for Android's
 * app sandbox, with libsqaudit (SIGSYS net), libsqguard, and libsqpulse (streams PCM to Revera).
 * They ship as native libraries (`libsq*.so`) extracted to nativeLibraryDir so Android API 29+
 * allows execution. Soloist itself is downloaded from Spotify's CDN and executed via memfd by
 * `libsqlaunch.so`.
 */
object SoloistRuntime {
    private const val TAG = "SoloistRuntime"

    private fun staged(context: Context) = File(context.getExternalFilesDir(null), "soloist")

    fun home(context: Context) = File(context.filesDir, "soloist")

    /** Soloist's own binary, where it runs from. */
    fun binary(context: Context) = File(home(context), "soloist")

    fun isInstalled(context: Context): Boolean =
        binary(context).exists() || File(staged(context), "soloist").exists()

    private fun native(context: Context) = File(context.applicationInfo.nativeLibraryDir)

    /** Soloist is built for arm64 only: elsewhere the APK carries no runtime. */
    fun isSupported(context: Context): Boolean =
        android.os.Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a") &&
            File(native(context), "libsqlaunch.so").exists()

    /** Links the runtime when the APK path changed, updates CA certs, and copies any staged files. */
    fun install(context: Context): File {
        val dst = home(context)
        dst.mkdirs()
        linkLibraries(context, dst)
        writeCertificates(dst)
        val src = staged(context)
        if (src.isDirectory) {
            src.walkTopDown()
                .filter { it.isFile && !it.relativeTo(src).path.startsWith("lib") }
                .forEach { file ->
                    val out = File(dst, file.relativeTo(src).path)
                    if (!out.exists() || out.length() != file.length() || out.lastModified() < file.lastModified()) {
                        out.parentFile?.mkdirs()
                        file.copyTo(out, overwrite = true)
                    }
                    out.setReadable(true, true)
                    out.setExecutable(true, true)
                }
        }
        File(dst, "data").mkdirs()
        File(dst, "cache").mkdirs()
        return dst
    }

    /** glibc's sonames mapped to the APK's libsq*.so files. */
    private val LINKS = linkedMapOf(
        "ld-linux-aarch64.so.1" to "libsqld.so",
        "libc.so.6" to "libsqc.so",
        "libm.so.6" to "libsqm.so",
        "libpthread.so.0" to "libsqpthread.so",
        "libdl.so.2" to "libsqdl.so",
        "librt.so.1" to "libsqrt.so",
        "libgcc_s.so.1" to "libsqgcc.so",
        "libatomic.so.1" to "libsqatomic.so",
        "libpulse.so.0" to "libsqpulse.so",
    )

    private fun linkLibraries(context: Context, dst: File) {
        val nativeDir = native(context)
        val marker = File(dst, "runtime.version")
        val lib = File(dst, "lib")
        if (marker.exists() && runCatching { marker.readText() }.getOrNull() == nativeDir.path &&
            File(lib, "libc.so.6").exists()
        ) return
        lib.deleteRecursively()
        lib.mkdirs()
        LINKS.forEach { (name, installed) ->
            runCatching { Os.symlink(File(nativeDir, installed).path, File(lib, name).path) }
                .onFailure { Log.w(TAG, "no link for $name: $it") }
        }
        runCatching { marker.writeText(nativeDir.path) }
    }

    private fun writeCertificates(dst: File) {
        val out = File(dst, "ca.pem")
        val dirs = listOf(File("/apex/com.android.conscrypt/cacerts"), File("/system/etc/security/cacerts"))
        val source = dirs.firstOrNull { it.isDirectory && !it.list().isNullOrEmpty() } ?: return
        val newest = source.listFiles().orEmpty().maxOfOrNull { it.lastModified() } ?: 0L
        if (out.exists() && out.length() > 0 && out.lastModified() >= newest) return
        val pem = StringBuilder()
        source.listFiles().orEmpty().sortedBy { it.name }.forEach { file ->
            val text = runCatching { file.readText() }.getOrNull() ?: return@forEach
            val begin = text.indexOf("-----BEGIN CERTIFICATE-----")
            val end = text.indexOf("-----END CERTIFICATE-----")
            if (begin >= 0 && end > begin) pem.append(text, begin, end + 25).append('\n')
        }
        if (pem.isNotEmpty()) runCatching { out.writeText(pem.toString()) }
    }

    fun key(context: Context): String =
        File(home(context), "key").takeIf { it.exists() }?.runCatching { readText().trim() }?.getOrNull().orEmpty()

    /** The listener's Soloist key, from Spotify for Developers; kept only in private app storage. */
    fun setKey(context: Context, key: String) {
        val file = File(home(context).apply { mkdirs() }, "key")
        if (key.isBlank()) file.delete() else file.writeText(key.trim())
        SoloistEngine.onConfigChanged(context)
    }

    fun command(context: Context, dir: File): List<String> {
        val nativeDir = native(context)
        return listOf(
            File(nativeDir, "libsqlaunch.so").path,
            File(dir, "soloist").path,
            File(nativeDir, "libsqld.so").path,
            "--library-path", File(dir, "lib").path,
            "@BIN",
        )
    }

    fun environment(context: Context, dir: File, env: MutableMap<String, String>) {
        val nativeDir = native(context)
        env["GLIBC_TUNABLES"] = "glibc.pthread.rseq=0"
        env["SQ_LD_AUDIT"] = File(nativeDir, "libsqaudit.so").path
        env["SQ_LD_PRELOAD"] = File(nativeDir, "libsqguard.so").path
        env["SSL_CERT_FILE"] = File(dir, "ca.pem").path
        env["HOME"] = dir.path
        env["TMPDIR"] = context.cacheDir.path
    }

    fun writeResolver(context: Context, dir: File) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val servers = runCatching {
            connectivity?.getLinkProperties(connectivity.activeNetwork)?.dnsServers
                ?.mapNotNull { it.hostAddress?.substringBefore('%') }
        }.getOrNull().orEmpty().ifEmpty { listOf("1.1.1.1", "1.0.0.1") }
        runCatching { File(dir, "r").writeText(servers.joinToString("") { "nameserver $it\n" }) }
    }

    /**
     * Writes Soloist's per-account audio quality prefs (read on start):
     * 5 = Lossless FLAC, 4 = Very High (320 kbps), 3 = High (160 kbps), 2 = Normal (96 kbps).
     */
    fun writeQuality(dir: File, level: Int, normalise: Boolean = true) {
        val users = File(dir, "data/settings/Users")
        val wanted = linkedMapOf(
            "audio.play_bitrate_enumeration" to "$level",
            "audio.play_bitrate_non_metered_enumeration" to "$level",
            "audio.play_bitrate_non_metered_migrated" to "true",
            "audio.normalize_v2" to "$normalise",
        )
        users.listFiles().orEmpty().map { File(it, "prefs") }.filter { it.isFile }.forEach { prefs ->
            runCatching {
                val kept = prefs.readLines().filter { it.isNotBlank() && it.substringBefore('=') !in wanted.keys }
                prefs.writeText((kept + wanted.map { (k, v) -> "$k=$v" }).joinToString("\n", postfix = "\n"))
            }
        }
    }
}
