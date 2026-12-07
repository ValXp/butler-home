package dev.butlerhome.launcher

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.ImageDecoder.DecodeException
import android.graphics.ImageDecoder.ImageInfo
import android.graphics.ImageDecoder.OnPartialImageListener
import android.graphics.ImageDecoder.Source
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.function.BooleanSupplier
import java.util.function.Consumer
import kotlin.concurrent.Volatile
import kotlin.math.max
import kotlin.math.min

/** Scoped folder input, one serialized image pipeline, and one last-good crop shared with glass. */
internal class WallpaperRotation(c: Context, @JvmField val clock: Clock, @JvmField val sink: Sink) {
    fun interface Clock {
        fun now(): Long
    }

    fun interface Sink {
        @Throws(IOException::class)
        fun apply(image: File, width: Int, height: Int): Int
    }

    internal class SystemSink(c: Context) : Sink {
        val manager: WallpaperManager = c.getSystemService(WallpaperManager::class.java)

        @Throws(IOException::class)
        override fun apply(image: File, width: Int, height: Int): Int {
            if (!manager.isWallpaperSupported || !manager.isSetWallpaperAllowed) {
                throw IOException("Wallpaper changes are unavailable")
            }
            // Home only. Android replaces the home engine; never target FLAG_LOCK or call clear().
            return image.inputStream().use { input ->
                manager.setStream(
                    input,
                    Rect(0, 0, width, height),
                    false,
                    WallpaperManager.FLAG_SYSTEM
                )
            }
        }
    }

    internal class Frame(
        @JvmField val lens: LensImage,
        @JvmField val generation: String?,
        @JvmField val width: Int,
        @JvmField val height: Int
    ) {
        @JvmField val colors: WallpaperColors = WallpaperColors.fromBitmap(lens.sharp)

        init {
            lens.sharp.prepareToDraw()
            lens.frosted.prepareToDraw()
        }
    }

    class Result(
        @JvmField val frame: Frame?,
        @JvmField val error: String?,
        @JvmField val changed: Boolean
    )

    @JvmField val context: Context = c.applicationContext
    private val settingsGeneration = HomeSettings.restoreGeneration

    @JvmField val prefs: SharedPreferences = HomeSettings.preferences(context, "wallpaper_rotation")
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var generation = 0

    @Volatile private var closed = false

    constructor(
        context: Context
    ) : this(context, Clock { System.currentTimeMillis() }, SystemSink(context))

    fun enabled(): Boolean = prefs.getBoolean("enabled", false)

    fun configured(): Boolean = !prefs.getString("tree", "")!!.isEmpty()

    fun hasImage(): Boolean = !prefs.getString("file", "").isNullOrEmpty()

    fun nextDelay(): Long {
        val now = clock.now()
        val next = prefs.getLong("nextAt", now + INTERVAL)
        return max(1000.0, min(INTERVAL.toDouble(), (next - now).toDouble())).toLong()
    }

    fun close() {
        closed = true
        generation++
        main.removeCallbacksAndMessages(null)
    }

    fun folderIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        )

    fun choose(tree: Uri?, flags: Int, width: Int, height: Int, done: Consumer<Result>) {
        if (tree == null || (flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
            done.accept(Result(null, "No readable folder was selected", false))
            return
        }
        try {
            context.contentResolver.takePersistableUriPermission(
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            done.accept(
                Result(null, "This folder cannot keep read access. Choose another folder.", false)
            )
            return
        }
        submit({ rotate(tree, width, height, true) { true } }, done)
    }

    fun chooseImage(
        uri: Uri,
        width: Int,
        height: Int,
        preview: Consumer<Bitmap>,
        done: Consumer<Result>
    ) {
        submit({
            try {
                val crop = decode(uri, width, height)
                main.post { if (!closed) preview.accept(crop) }
                saveImage(crop, uri, width, height, null, false) { true }
            } catch (e: Exception) {
                Result(null, "Couldn’t use this photo. Choose another image.", false)
            }
        }, done)
    }

    fun restore(width: Int, height: Int, done: Consumer<Result>) {
        submit({ Result(load(width, height), null, false) }, done)
    }

    fun refresh(width: Int, height: Int, done: Consumer<Result>) {
        refresh(width, height, { !transitionProtected }, done)
    }

    fun refresh(width: Int, height: Int, allowed: BooleanSupplier, done: Consumer<Result>) {
        submit(
            {
                if (closed || !allowed.asBoolean) return@submit Result(null, null, false)
                val now = clock.now()
                val next = prefs.getLong("nextAt", 0)
                if (enabled() && configured() &&
                    (now >= next || now < prefs.getLong("changedAt", 0))
                ) {
                    return@submit rotate(
                        Uri.parse(prefs.getString("tree", "")),
                        width,
                        height,
                        false,
                        allowed
                    )
                }
                Result(load(width, height), null, false)
            },
            done
        )
    }

    fun pause() {
        synchronized(HomeSettings::class.java) {
            prefs.edit().putBoolean("enabled", false).commit()
        }
        schedule(context)
    }

    fun resume() {
        prefs.edit().putBoolean("enabled", true).apply()
        schedule(context)
    }

    private fun submit(work: Callable<Result>, done: Consumer<Result>) {
        val ticket = generation
        WORK.execute {
            var result: Result
            try {
                result = work.call()
            } catch (e: Exception) {
                result =
                    Result(
                        null,
                        "Couldn't read the wallpaper folder. The last image is kept.",
                        false
                    )
                Log.w("ButlerHome", "Wallpaper input", e)
            }
            val value = result
            main.post { if (ticket == generation) done.accept(value) }
        }
    }

    private fun hasGrant(tree: Uri): Boolean {
        for (grant in context.contentResolver.persistedUriPermissions) {
            if (grant.isReadPermission && tree == grant.uri) {
                return true
            }
        }
        return false
    }

    @Throws(IOException::class)
    private fun images(tree: Uri): ArrayList<Uri?> {
        if (!hasGrant(tree)) {
            throw IOException("Folder access was removed. Choose the folder again.")
        }
        val children =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                tree,
                DocumentsContract.getTreeDocumentId(tree)
            )
        val result = ArrayList<Uri?>()
        val columns =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
        try {
            context.contentResolver.query(children, columns, null, null, null).use { cursor ->
                if (cursor == null) throw IOException("Folder is unavailable")
                var inspected = 0
                while (cursor.moveToNext()) {
                    if (inspected++ >= 2048) {
                        throw IOException("Choose a folder with at most 2,048 items")
                    }
                    val mime = cursor.getString(1)
                    if (mime != null && mime.startsWith("image/")) {
                        result.add(
                            DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                        )
                    }
                }
            }
        } catch (e: SecurityException) {
            throw IOException("Folder access was removed. Choose the folder again.", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("Folder access was removed. Choose the folder again.", e)
        }
        return result
    }

    private fun rotate(
        tree: Uri,
        screenWidth: Int,
        screenHeight: Int,
        choosing: Boolean,
        allowed: BooleanSupplier
    ): Result {
        val oldTree = prefs.getString("tree", "")
        try {
            val candidates = images(tree)
            if (candidates.isEmpty()) {
                throw IOException("No readable images in this folder. The last wallpaper is kept.")
            }
            Collections.shuffle(candidates)
            val previous = prefs.getString("source", "")
            if (candidates.size > 1) candidates.removeIf { uri: Uri? -> uri.toString() == previous }
            if (!allowed.asBoolean) return Result(null, null, false)
            var crop: Bitmap? = null
            var selected: Uri? = null
            var decodeFailure: IOException? = null
            for (n in 0..<min(16.0, candidates.size.toDouble()).toInt()) {
                val uri = candidates[n]
                try {
                    crop = decode(uri, screenWidth, screenHeight)
                    selected = uri
                    break
                } catch (e: IOException) {
                    decodeFailure = IOException("Some images could not be opened", e)
                } catch (e: RuntimeException) {
                    decodeFailure = IOException("Some images could not be opened", e)
                }
            }
            if (crop == null) {
                throw IOException(
                    "No supported image could be decoded. The last wallpaper is kept.",
                    decodeFailure
                )
            }
            if (!allowed.asBoolean) return Result(null, null, false)
            return saveImage(
                crop,
                requireNotNull(selected),
                screenWidth,
                screenHeight,
                tree,
                choosing,
                allowed
            )
        } catch (error: Exception) {
            val message: String
            // Keep the last-good cache and current folder on failed selection/rotation.
            synchronized(HomeSettings::class.java) {
                if (settingsGeneration != HomeSettings.restoreGeneration) {
                    return Result(null, null, false)
                }
                if (choosing && tree.toString() != oldTree) release(tree)
                message =
                    if (error.message == null) {
                        "Wallpaper unavailable; the last image is kept."
                    } else {
                        error.message!!
                    }
                prefs
                    .edit()
                    .putString("error", message)
                    .putLong("nextAt", clock.now() + INTERVAL)
                    .commit()
            }
            var old: Frame? = null
            try {
                old = load(screenWidth, screenHeight)
            } catch (ignored: IOException) {
                // The previous image is unavailable.
            }
            return Result(old, message, false)
        }
    }

    private fun saveImage(
        crop: Bitmap,
        selected: Uri,
        screenWidth: Int,
        screenHeight: Int,
        tree: Uri?,
        choosing: Boolean,
        allowed: BooleanSupplier
    ): Result {
        val oldTree = prefs.getString("tree", "")
        val now = clock.now()
        val prepared: LensImage =
            LensImage.prepare(crop, context.resources.displayMetrics.density, screenWidth)
        val directory = File(context.filesDir, "wallpaper_rotation")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Wallpaper cache is unavailable")
        }
        val nextFile = File(directory, UUID.randomUUID().toString() + ".png")
        try {
            FileOutputStream(nextFile).use { output ->
                if (!crop.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    throw IOException("Couldn't save image")
                }
                output.fd.sync()
            }
            // A restore can finish while a previous folder's image is being decoded.
            synchronized(HomeSettings::class.java) {
                if (
                    settingsGeneration != HomeSettings.restoreGeneration ||
                    closed ||
                    !allowed.asBoolean ||
                    (tree != null && !choosing && !enabled())
                ) {
                    nextFile.delete()
                    return Result(null, null, false)
                }
                val wallpaperId = sink.apply(nextFile, crop.width, crop.height)
                if (wallpaperId <= 0) {
                    throw IOException(
                        "Android did not apply the wallpaper. The last image is kept."
                    )
                }
                val saved =
                    prefs
                        .edit()
                        .putString("tree", tree?.toString() ?: oldTree)
                        .putString("source", selected.toString())
                        .putString("file", nextFile.name)
                        .putInt("wallpaperId", wallpaperId)
                        .putInt("width", screenWidth)
                        .putInt("height", screenHeight)
                        .putLong("changedAt", now)
                        .putLong("nextAt", now + INTERVAL)
                        .putBoolean("enabled", tree != null)
                        .remove("error")
                        .commit()
                if (!saved) {
                    throw IOException(
                        "Wallpaper applied, but rotation could not be saved. Reopen the " +
                            "folder chooser."
                    )
                }
                val key = nextFile.name
                val cached = directory.listFiles()
                if (cached != null) {
                    for (file in cached) {
                        if (file != nextFile) file.delete()
                    }
                }
                if (choosing && !oldTree!!.isEmpty() && (oldTree != tree.toString())) {
                    release(Uri.parse(oldTree))
                }
                schedule(context)
                cachedFrame = Frame(prepared, key, screenWidth, screenHeight)
                return Result(cachedFrame, null, true)
            }
        } finally {
            if (nextFile.name != prefs.getString("file", "")) nextFile.delete()
        }
    }

    private fun release(uri: Uri) {
        try {
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (ignored: SecurityException) {
            // The folder grant was already released.
        }
    }

    @Throws(IOException::class)
    private fun decode(uri: Uri?, width: Int, height: Int): Bitmap {
        val target = bounded(width, height)
        val input =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri!!)) {
                    decoder: ImageDecoder,
                    info: ImageInfo,
                    source: ImageDecoder.Source?
                ->
                val w = info.size.width
                val h = info.size.height
                val factor = min(1.0, min((3072f / w).toDouble(), (3072f / h).toDouble())).toFloat()
                decoder.setTargetSize(
                    max(1.0, Math.round(w * factor).toDouble()).toInt(),
                    max(1.0, Math.round(h * factor).toDouble()).toInt()
                )
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.onPartialImageListener = OnPartialImageListener { e: DecodeException? ->
                    false
                }
            }
        val result = Bitmap.createBitmap(target[0], target[1], Bitmap.Config.ARGB_8888)
        val scale =
            max(
                (target[0] / input.width.toFloat()).toDouble(),
                (target[1] / input.height.toFloat()).toDouble()
            )
                .toFloat()
        val w = input.width * scale
        val h = input.height * scale
        val canvas = Canvas(result)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(
            input,
            null,
            RectF(
                (target[0] - w) / 2,
                (target[1] - h) / 2,
                (target[0] + w) / 2,
                (target[1] + h) / 2
            ),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        input.recycle()
        return result
    }

    private fun bounded(width: Int, height: Int): IntArray {
        val scale =
            min(
                1.0,
                min(
                    (1440f / max(1.0, width.toDouble())).toDouble(),
                    (2560f / max(1.0, height.toDouble())).toDouble()
                )
            )
                .toFloat()
        return intArrayOf(
            max(1.0, Math.round(width * scale).toDouble()).toInt(),
            max(1.0, Math.round(height * scale).toDouble()).toInt()
        )
    }

    @Throws(IOException::class)
    private fun load(width: Int, height: Int): Frame? {
        val file = prefs.getString("file", "")
        if (file!!.isEmpty()) return null
        if (
            cachedFrame != null &&
            cachedFrame!!.generation == file &&
            cachedFrame!!.width == width &&
            cachedFrame!!.height == height
        ) {
            return cachedFrame
        }
        val path = File(File(context.filesDir, "wallpaper_rotation"), file)
        val bitmap =
            BitmapFactory.decodeFile(path.path)
                ?: throw IOException("Saved wallpaper is unavailable. Choose the folder again.")
        cachedFrame =
            Frame(
                LensImage.prepare(bitmap, context.resources.displayMetrics.density, width),
                file,
                width,
                height
            )
        return cachedFrame
    }

    companion object {
        const val INTERVAL: Long = 30 * 60 * 1000L
        const val JOB: Int = 61428
        const val REQUEST_IMAGE: Int = 62
        const val REQUEST_FOLDER: Int = 61
        private val WORK: ExecutorService = Executors.newSingleThreadExecutor()

        // The periodic job shares this process and may already be preparing a photo on Home entry.
        @Volatile private var transitionProtected = false

        @JvmStatic
        fun protectTransition(protect: Boolean) {
            transitionProtected = protect
        }

        private var cachedFrame: Frame? = null

        @JvmStatic
        fun schedule(context: Context) {
            val prefs = HomeSettings.preferences(context, "wallpaper_rotation")
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!prefs.getBoolean("enabled", false) || prefs.getString("tree", "")!!.isEmpty()) {
                jobs.cancel(JOB)
                return
            }
            if (jobs.getPendingJob(JOB) == null) {
                jobs.schedule(
                    JobInfo.Builder(JOB, ComponentName(context, WallpaperRotationJob::class.java))
                        .setPeriodic(INTERVAL, 5 * 60 * 1000L)
                        .setPersisted(true)
                        .build()
                )
            }
        }
    }
}
