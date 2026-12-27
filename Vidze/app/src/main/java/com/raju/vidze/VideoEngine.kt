package com.raju.vidze

import android.media.MediaMetadataRetriever
import java.io.File
import java.io.IOException

private val EXTENSIONS = setOf("mp4", "mkv", "avi", "mov", "m4v", "ts")
private val TARGETS = setOf("cut", "keep", "dlt")

data class Meta(val bps: Long, val horizontal: Boolean)
data class Queue(val pending: List<File>, val done: Int)

object VideoEngine {
    fun listVideos(dir: File): List<File> =
        dir.listFiles()?.filter { it.isFile && it.extension.lowercase() in EXTENSIONS }.orEmpty()

    fun readMeta(file: File): Meta? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            fun num(key: Int) = r.extractMetadata(key)?.toLongOrNull()
            var w = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) ?: return null
            var h = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) ?: return null
            val rotation = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0L
            if (rotation == 90L || rotation == 270L) w = h.also { h = w }
            var bps = num(MediaMetadataRetriever.METADATA_KEY_BITRATE) ?: 0L
            if (bps <= 0) {
                // Common with .ts and .avi: estimate from size and duration
                val ms = num(MediaMetadataRetriever.METADATA_KEY_DURATION) ?: 0L
                if (ms > 0) bps = file.length() * 8000 / ms
            }
            if (bps > 0) Meta(bps, w >= h) else null
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }

    private fun freeName(dir: File, name: String): File {
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.')
        return generateSequence(0) { it + 1 }
            .map { File(dir, if (it == 0) name else "$base ($it).$ext") }
            .first { !it.exists() }
    }

    private fun safeMove(src: File, dir: File, name: String = src.name) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create ${dir.name}")
        val dest = freeName(dir, name)
        if (src.renameTo(dest)) return
        try {
            src.copyTo(dest)
            if (dest.length() != src.length()) throw IOException("incomplete copy")
            if (!src.delete()) throw IOException("cannot delete original")
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
    }

    fun divide(root: File, progress: (Int, Int, String) -> Unit) {
        val files = listVideos(root)
        progress(0, files.size, "Found ${files.size} videos")
        files.forEachIndexed { i, f ->
            val message = runCatching {
                val m = readMeta(f) ?: throw IOException("unreadable metadata, left in place")
                val rate = if (m.bps > 1_250_000) "above_1250kbps" else "below_1250kbps"
                val sub = "$rate/" + if (m.horizontal) "horizontal" else "vertical"
                val name = if (f.extension.equals("ts", true)) "${f.nameWithoutExtension}.mp4" else f.name
                safeMove(f, File(root, sub), name)
                "${f.name} to $sub (${m.bps / 1000} kbps)"
            }.getOrElse { "${f.name}: ${it.message}" }
            progress(i + 1, files.size, message)
        }
    }

    private fun log(dir: File) = File(dir, "decisions.txt")

    private fun lines(dir: File) =
        log(dir).takeIf { it.exists() }?.readLines()?.filter { '|' in it }.orEmpty()

    private fun rewrite(dir: File, lines: List<String>) {
        val tmp = File(dir, "decisions.tmp")
        tmp.writeText(lines.joinToString("") { "$it\n" })
        if (!tmp.renameTo(log(dir))) throw IOException("cannot update decisions.txt")
    }

    fun load(dir: File): Queue {
        val decided = lines(dir).map { it.substringBeforeLast('|') }.toSet()
        val (done, pending) = listVideos(dir).partition { it.absolutePath in decided }
        return Queue(pending.sortedByDescending { it.length() }, done.size)
    }

    fun record(dir: File, file: File, target: String) =
        log(dir).appendText("${file.absolutePath}|$target\n")

    /** Removes the last decision and returns its file, if it still exists. */
    fun undo(dir: File): File? {
        val all = lines(dir)
        if (all.isEmpty()) return null
        rewrite(dir, all.dropLast(1))
        return File(all.last().substringBeforeLast('|')).takeIf { it.exists() }
    }

    fun execute(dir: File, progress: (Int, Int) -> Unit): String {
        val all = lines(dir)
        val counts = TARGETS.associateWith { 0 }.toMutableMap()
        val failed = mutableListOf<String>()
        all.forEachIndexed { i, line ->
            val src = File(line.substringBeforeLast('|'))
            val target = line.substringAfterLast('|')
            if (src.exists() && target in TARGETS) {
                runCatching { safeMove(src, File(dir, target)) }
                    .onSuccess { counts[target] = counts.getValue(target) + 1 }
                    .onFailure { failed += line }
            }
            progress(i + 1, all.size)
        }
        if (failed.isNotEmpty()) rewrite(dir, failed)
        else if (log(dir).exists()) log(dir).renameTo(File(dir, "decisions_${System.currentTimeMillis()}.bak"))
        return counts.entries.joinToString("\n") { "${it.key}: ${it.value} moved" } +
            if (failed.isEmpty()) "" else "\n${failed.size} failed (kept in decisions.txt)"
    }
}
