package app.litepdf.compress

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.litepdf.MainActivity
import app.litepdf.R
import app.litepdf.container
import app.litepdf.pdf.DocSession
import app.litepdf.pdf.PasswordRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/**
 * Runs one compression as a WorkManager job in a foreground service, so a 1000-page book keeps
 * going with the screen off. Batches are queued one after another (APPEND) to keep memory low.
 */
class CompressWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // One compression at a time keeps memory low on small phones; queued jobs wait here
        // but can still be cancelled one by one.
        setProgress(workDataOf(P_PCT to 0, P_MSG to "Waiting for the previous job…", K_NAME to inputData.getString(K_NAME)))
        return queue.withLock { work() }
    }

    private suspend fun work(): Result {
        val c = applicationContext.container
        val uri = Uri.parse(inputData.getString(K_URI) ?: return fail("No file"))
        val name = inputData.getString(K_NAME) ?: "document.pdf"
        val password = inputData.getString(K_PASSWORD)
        val bookKey = inputData.getString(K_BOOK_KEY)
        val options = readOptions(inputData)
        val low = c.lowMemory.value
        val id = id.toString()

        setForegroundSafely(0, "Starting $name")
        c.ensurePdfBox()
        val temp = OutputStore.tempFile(applicationContext, "out.pdf")
        val notes = ArrayList<String>()
        try {
            val before = runCatching {
                applicationContext.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            }.getOrNull() ?: -1L

            var lastPct = -1
            val progress: suspend (Int, Int, String) -> Unit = { done, total, msg ->
                val pct = if (total <= 0) 0 else (done * 100 / total)
                setProgress(workDataOf(P_PCT to pct, P_MSG to msg, K_NAME to name))
                if (pct != lastPct) { lastPct = pct; setForegroundSafely(pct, msg) }
            }

            SourceFile.open(applicationContext, uri).use { src ->
                when (options.mode) {
                    Mode.KEEP_TEXT -> {
                        val r = KeepTextCompressor(options, low, progress).run(src.file, temp, password)
                        notes += "${r.imagesRecompressed} of ${r.imagesSeen} images recompressed" +
                            (if (r.duplicatesMerged > 0) ", ${r.duplicatesMerged} duplicates merged" else "")
                    }
                    Mode.SCANNED -> {
                        val session = DocSession(c.engine.open(applicationContext, uri, password), "job-$id") { c.memoryCache.clear() }
                        try {
                            ScannedCompressor(options, low, progress) { page, result ->
                                if (bookKey != null) c.textIndex.saveOcr(bookKey, page, result)
                            }.run(session, src.file, temp, password)
                        } finally { session.close() }
                        if (options.ocr) notes += "Searchable text layer added (OCR)"
                    }
                }
            }

            var final = temp
            if (options.optimizeStructure) {
                setProgress(workDataOf(P_PCT to 97, P_MSG to "Optimizing structure…", K_NAME to name))
                val optimized = OutputStore.tempFile(applicationContext, "opt.pdf")
                val err = Qpdf.optimize(temp, optimized)
                if (err == null && optimized.length() in 1 until temp.length() + temp.length() / 20) {
                    temp.delete(); final = optimized
                    notes += "Structure optimized (linearized for fast opening)"
                } else {
                    optimized.delete()
                    notes += err ?: "Optimize structure didn't help, kept the plain result"
                }
            }

            val after = final.length()
            if (after <= 0) return fail("The compressed file came out empty.")
            if (before in 1..after) {
                final.delete()
                return Result.success(workDataOf(
                    K_NAME to name, R_BEFORE to before, R_AFTER to after, R_ALREADY_SMALL to true,
                    R_NOTES to "This file is already well optimized; the result wasn't smaller, so nothing was saved.",
                ))
            }

            setProgress(workDataOf(P_PCT to 98, P_MSG to "Checking quality…", K_NAME to name))
            val quality = runCatching {
                QualityCheck.run(
                    applicationContext, c.engine, uri, password, final,
                    options.pageIndices(c.engine.open(applicationContext, Uri.fromFile(final), null).use { it.pageCount }),
                    File(applicationContext.filesDir, "previews"), id, low,
                )
            }.getOrNull()

            setProgress(workDataOf(P_PCT to 99, P_MSG to "Saving to Downloads/LitePDF…", K_NAME to name))
            val outName = OutputStore.liteName(name)
            val outUri = OutputStore.publish(applicationContext, final, outName)
            final.delete()

            notify(done = true, "$outName is ready", "${CompressionLogic.humanBytes(before)} → ${CompressionLogic.humanBytes(after)}")
            return Result.success(workDataOf(
                K_NAME to name, R_OUT_URI to outUri.toString(), R_OUT_NAME to outName,
                R_BEFORE to before, R_AFTER to after,
                R_VERDICT to (quality?.verdict?.name ?: ""), R_RATIO to (quality?.worstRatio ?: 1.0),
                R_SAMPLE_PAGE to (quality?.samplePage ?: 0),
                R_PREVIEW_BEFORE to quality?.beforePreview?.path, R_PREVIEW_AFTER to quality?.afterPreview?.path,
                R_NOTES to notes.joinToString("\n"),
            ))
        } catch (e: CancellationException) {
            temp.delete(); throw e
        } catch (e: PasswordRequiredException) {
            temp.delete(); return fail("This PDF is password-protected. Open it in LitePDF first and enter the password.")
        } catch (e: OutOfMemoryError) {
            temp.delete(); c.memoryCache.clear()
            return fail("Ran out of memory. Turn on Low-memory mode in Settings, or compress a smaller page range.")
        } catch (e: Throwable) {
            temp.delete()
            return fail("Compression failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun fail(msg: String): Result {
        notify(done = true, "Compression failed", msg)
        return Result.failure(workDataOf(R_ERROR to msg, K_NAME to inputData.getString(K_NAME)))
    }

    private suspend fun setForegroundSafely(pct: Int, msg: String) {
        runCatching { setForeground(foregroundInfo(pct, msg)) }
    }

    private fun foregroundInfo(pct: Int, msg: String): ForegroundInfo {
        ensureChannel(applicationContext)
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_compress)
            .setContentTitle("Compressing ${inputData.getString(K_NAME) ?: "PDF"}")
            .setContentText(msg)
            .setProgress(100, pct, pct == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(0, "Cancel", cancel)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ForegroundInfo(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIF_ID, n)
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        applicationContext, 0,
        Intent(applicationContext, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_JOBS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun notify(done: Boolean, title: String, text: String) {
        runCatching {
            ensureChannel(applicationContext)
            val n = NotificationCompat.Builder(applicationContext, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_compress)
                .setContentTitle(title).setContentText(text)
                .setAutoCancel(done)
                .setContentIntent(openAppIntent())
                .build()
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(id.hashCode(), n)
        }
    }

    companion object {
        const val TAG = "compress"
        const val CHANNEL = "compress"
        const val NOTIF_ID = 4242
        private val queue = Mutex()

        const val K_URI = "uri"; const val K_NAME = "name"; const val K_PASSWORD = "password"; const val K_BOOK_KEY = "book"
        const val K_MODE = "mode"; const val K_DPI = "dpi"; const val K_Q = "q"; const val K_SMART = "smart"
        const val K_GRAY = "gray"; const val K_BW = "bw"; const val K_OCR = "ocr"; const val K_FROM = "from"; const val K_TO = "to"
        const val K_OPT = "opt"
        const val P_PCT = "pct"; const val P_MSG = "msg"
        const val R_OUT_URI = "out"; const val R_OUT_NAME = "outName"; const val R_BEFORE = "before"; const val R_AFTER = "after"
        const val R_VERDICT = "verdict"; const val R_RATIO = "ratio"; const val R_SAMPLE_PAGE = "samplePage"
        const val R_PREVIEW_BEFORE = "pvA"; const val R_PREVIEW_AFTER = "pvB"; const val R_NOTES = "notes"; const val R_ERROR = "error"
        const val R_ALREADY_SMALL = "already"

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Compression", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress of PDF compression"
                })
            }
        }

        fun readOptions(d: Data): CompressOptions {
            val from = d.getInt(K_FROM, 0); val to = d.getInt(K_TO, 0)
            return CompressOptions(
                mode = Mode.valueOf(d.getString(K_MODE) ?: Mode.KEEP_TEXT.name),
                dpi = d.getInt(K_DPI, 130), quality = d.getInt(K_Q, 70),
                smart = d.getBoolean(K_SMART, true), allowGray = d.getBoolean(K_GRAY, true), allowBw = d.getBoolean(K_BW, true),
                ocr = d.getBoolean(K_OCR, false),
                range = if (from > 0 && to >= from) from..to else null,
                optimizeStructure = d.getBoolean(K_OPT, false),
            )
        }

        fun enqueue(context: Context, uri: Uri, name: String, options: CompressOptions, password: String? = null, bookKey: String? = null): UUID {
            val data = workDataOf(
                K_URI to uri.toString(), K_NAME to name, K_PASSWORD to password, K_BOOK_KEY to bookKey,
                K_MODE to options.mode.name, K_DPI to options.dpi, K_Q to options.quality, K_SMART to options.smart,
                K_GRAY to options.allowGray, K_BW to options.allowBw, K_OCR to options.ocr,
                K_FROM to (options.range?.first ?: 0), K_TO to (options.range?.last ?: 0), K_OPT to options.optimizeStructure,
            )
            val req = OneTimeWorkRequestBuilder<CompressWorker>()
                .setInputData(data)
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context).enqueue(req)
            return req.id
        }
    }
}
