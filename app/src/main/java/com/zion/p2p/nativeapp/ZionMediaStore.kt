package com.zion.p2p.nativeapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

object ZionMediaStore {

    private val thumbCache = ConcurrentHashMap<String, Bitmap>()
    private val wallpaperThumbCache = ConcurrentHashMap<String, Bitmap>()

    fun mediaDir(ctx: Context): File {
        val dir = File(ctx.filesDir, "zion_media")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun newTempFile(ctx: Context, prefix: String, ext: String): File {
        return File(mediaDir(ctx), "${prefix}_${System.currentTimeMillis()}.$ext")
    }

    fun saveDataUrlToFile(ctx: Context, dataUrl: String, prefix: String): Pair<String, String>? {
        return try {
            val comma = dataUrl.indexOf(',')
            if (comma <= 0) return null
            val header = dataUrl.substring(0, comma)
            val b64 = dataUrl.substring(comma + 1)
            val mime = Regex("data:([^;]+);").find(header)?.groupValues?.get(1) ?: "application/octet-stream"
            val ext = when {
                mime.contains("webm") -> "webm"
                mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> if (mime.startsWith("audio")) "m4a" else "mp4"
                mime.contains("ogg") || mime.contains("opus") -> "ogg"
                mime.contains("mpeg") || mime.contains("mp3") -> "mp3"
                mime.contains("png") -> "png"
                mime.contains("webp") -> "webp"
                mime.contains("gif") -> "gif"
                mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
                else -> "bin"
            }
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val hash = sha1Short(bytes)
            val outFile = File(mediaDir(ctx), "${prefix}_${hash}.$ext")
            if (!outFile.exists()) {
                FileOutputStream(outFile).use { it.write(bytes) }
            }
            outFile.absolutePath to mime
        } catch (_: Exception) {
            null
        }
    }

    fun fileToDataUrl(filePath: String, mime: String): String? {
        return try {
            val f = File(filePath)
            if (!f.exists()) return null
            val bytes = f.readBytes()
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            "data:$mime;base64,$b64"
        } catch (_: Exception) {
            null
        }
    }

    fun compressImageUriToFile(ctx: Context, uri: Uri): String? {
        return try {
            val rawBytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
            val maxDim = 1280
            var sample = 1
            while (opts.outWidth / sample > maxDim * 2 || opts.outHeight / sample > maxDim * 2) {
                sample *= 2
            }
            val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decOpts) ?: return null
            val scale = minOf(1f, maxDim.toFloat() / max(bmp.width, bmp.height).toFloat())
            val finalBmp = if (scale < 0.99f) {
                Bitmap.createScaledBitmap(
                    bmp,
                    max(1, (bmp.width * scale).toInt()),
                    max(1, (bmp.height * scale).toInt()),
                    true
                ).also { bmp.recycle() }
            } else {
                bmp
            }
            val baos = ByteArrayOutputStream()
            var q = 82
            finalBmp.compress(Bitmap.CompressFormat.JPEG, q, baos)
            while (baos.size() > 700_000 && q > 40) {
                baos.reset()
                q -= 12
                finalBmp.compress(Bitmap.CompressFormat.JPEG, q, baos)
            }
            finalBmp.recycle()
            val outBytes = baos.toByteArray()
            val outFile = newTempFile(ctx, "img", "jpg")
            FileOutputStream(outFile).use { it.write(outBytes) }
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun copyVideoUriToFile(ctx: Context, uri: Uri, maxBytes: Long = 2_650_000L): Pair<String?, Long> {
        return try {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null to 0L
            if (bytes.size.toLong() > maxBytes) {
                return null to bytes.size.toLong()
            }
            val outFile = newTempFile(ctx, "vid", "mp4")
            FileOutputStream(outFile).use { it.write(bytes) }
            outFile.absolutePath to bytes.size.toLong()
        } catch (_: Exception) {
            null to 0L
        }
    }

    fun getVideoThumbnail(path: String): Bitmap? {
        thumbCache[path]?.let { if (!it.isRecycled) return it }
        return try {
            val f = File(path)
            if (!f.exists()) return null
            val mmr = MediaMetadataRetriever()
            mmr.setDataSource(path)
            val frame = mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            mmr.release()
            if (frame != null) {
                val scale = minOf(1f, 480f / max(frame.width, frame.height).toFloat())
                val scaled = if (scale < 0.99f) {
                    Bitmap.createScaledBitmap(
                        frame,
                        max(1, (frame.width * scale).toInt()),
                        max(1, (frame.height * scale).toInt()),
                        true
                    ).also { frame.recycle() }
                } else frame
                thumbCache[path] = scaled
                scaled
            } else null
        } catch (_: Exception) {
            null
        }
    }

    fun getImageBitmap(path: String, maxSize: Int = 720): Bitmap? {
        val key = "$path:$maxSize"
        thumbCache[key]?.let { if (!it.isRecycled) return it }
        return try {
            val f = File(path)
            if (!f.exists()) return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            var sample = 1
            while (opts.outWidth / sample > maxSize * 2 || opts.outHeight / sample > maxSize * 2) {
                sample *= 2
            }
            val dec = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            if (dec != null) thumbCache[key] = dec
            dec
        } catch (_: Exception) {
            null
        }
    }

    fun getWallpaperThumbnail(ctx: Context, assetFile: String): Bitmap? {
        wallpaperThumbCache[assetFile]?.let { if (!it.isRecycled) return it }
        return try {
            val raw = ctx.assets.open(assetFile).use { it.readBytes() }
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
            var sample = 1
            while (opts.outWidth / sample > 260 || opts.outHeight / sample > 400) {
                sample *= 2
            }
            val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            })
            if (bmp != null) wallpaperThumbCache[assetFile] = bmp
            bmp
        } catch (_: Exception) {
            null
        }
    }

    fun playSfx(ctx: Context, kind: String) {
        if (!ThemeManager.isSfxEnabled(ctx)) return
        val isFelix = ThemeManager.isFelix(ctx)
        Thread {
            try {
                val sampleRate = 22050
                val durSec = when (kind) {
                    "intro" -> 0.55
                    "receive" -> 0.16
                    "record_start" -> 0.10
                    "record_stop" -> 0.12
                    else -> 0.11
                }
                val numSamples = (sampleRate * durSec).toInt()
                val pcm = ShortArray(numSamples)
                for (i in 0 until numSamples) {
                    val t = i.toDouble() / sampleRate
                    val env = exp(-t * (if (kind == "intro") 4.2 else 18.0)) * minOf(1.0, t / 0.008)
                    val sample = when (kind) {
                        "send" -> {
                            val f = if (isFelix) 740.0 + t * 900.0 else 520.0 + t * 1100.0
                            sin(2.0 * PI * f * t) * 0.22
                        }
                        "receive" -> {
                            val f1 = if (isFelix) 659.25 else 440.0
                            val f2 = if (isFelix) 987.77 else 660.0
                            (sin(2.0 * PI * f1 * t) * 0.16 + sin(2.0 * PI * f2 * t) * 0.14)
                        }
                        "record_start" -> {
                            val f = if (isFelix) 880.0 else 640.0
                            sin(2.0 * PI * f * t) * 0.20
                        }
                        "record_stop" -> {
                            val f = if (isFelix) 587.33 else 420.0
                            sin(2.0 * PI * f * t) * 0.20
                        }
                        else -> { // intro
                            if (isFelix) {
                                // Dreamy rose-quartz 90s anime shimmer chord
                                (sin(2.0 * PI * 523.25 * t) * 0.14 +
                                    sin(2.0 * PI * 659.25 * t) * 0.12 +
                                    sin(2.0 * PI * 783.99 * t) * 0.10 +
                                    sin(2.0 * PI * 1046.5 * t) * 0.07)
                            } else {
                                // Deep Matrix digital lock-in sub + crystalline fifth
                                (sin(2.0 * PI * 110.0 * t) * 0.22 +
                                    sin(2.0 * PI * 220.0 * t) * 0.12 +
                                    sin(2.0 * PI * 659.25 * t) * 0.08 * exp(-t * 6.0))
                            }
                        }
                    }
                    pcm[i] = (sample * env * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep((durSec * 1000).toLong() + 80L)
                track.stop()
                track.release()
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }
    }

    private fun sha1Short(bytes: ByteArray): String {
        val d = MessageDigest.getInstance("SHA-1").digest(bytes)
        return d.take(8).joinToString("") { "%02x".format(it) }
    }
}
