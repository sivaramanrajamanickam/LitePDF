package app.litepdf.compress

import java.io.File

/**
 * Optional "Optimize structure" step: qpdf (Apache-2.0) compiled with the NDK, called over JNI to
 * linearize the file ("fast web view") and pack objects into compressed object streams.
 *
 * The native library is only built with `-Plitepdf.qpdf=true` (see docs/QPDF.md). When it is
 * missing, [available] is false and the step is skipped with a friendly message.
 */
object Qpdf {
    val available: Boolean by lazy { runCatching { System.loadLibrary("qpdfjni"); true }.getOrDefault(false) }

    const val UNAVAILABLE_MESSAGE =
        "\"Optimize structure\" was skipped: this build doesn't include qpdf. The compressed file is still fine to use."

    /** @return null on success, or an error message. */
    fun optimize(input: File, output: File): String? {
        if (!available) return UNAVAILABLE_MESSAGE
        return runCatching { nativeOptimize(input.path, output.path) }.getOrElse { it.message ?: "qpdf failed" }
            .takeIf { it.isNotEmpty() }
    }

    /** Returns "" on success or an error message. */
    @JvmStatic private external fun nativeOptimize(input: String, output: String): String
}
