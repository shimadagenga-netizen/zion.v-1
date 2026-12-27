package com.zion.p2p.nativeapp

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class WaveformView(context: Context) : View(context) {
    private var bars: List<Int> = listOf(35, 65, 50, 85, 60, 78, 45, 70, 58, 42, 68, 52, 74, 48, 82, 56)
    private var progress: Float = 0f
    private var activeColor: Int = Color.parseColor("#00FF41")
    private var inactiveColor: Int = Color.parseColor("#55FFFFFF")
    var onSeek: ((Float) -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rect = RectF()

    fun configure(samples: List<Int>, accent: Int, dim: Int, prog: Float = 0f) {
        if (samples.isNotEmpty()) {
            bars = if (samples.size > 26) {
                val step = samples.size.toFloat() / 26f
                List(26) { i -> samples[(i * step).toInt().coerceIn(0, samples.lastIndex)] }
            } else {
                samples
            }
        }
        activeColor = accent
        inactiveColor = dim
        progress = prog.coerceIn(0f, 1f)
        invalidate()
    }

    fun setProgress(prog: Float) {
        progress = prog.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            if (width > 0) {
                val p = (event.x / width.toFloat()).coerceIn(0f, 1f)
                onSeek?.invoke(p)
            }
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val count = bars.size.coerceAtLeast(1)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val slotW = w / count
        val barW = max(3f, slotW * 0.56f)
        val radius = barW * 0.5f
        for (i in 0 until count) {
            val frac = (i.toFloat() + 0.5f) / count.toFloat()
            paint.color = if (frac <= progress) activeColor else inactiveColor
            val amp = (bars[i].coerceIn(14, 100) / 100f)
            val barH = max(barW * 1.4f, h * amp * 0.88f)
            val cx = i * slotW + slotW * 0.5f
            val top = (h - barH) * 0.5f
            rect.set(cx - barW * 0.5f, top, cx + barW * 0.5f, top + barH)
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }
}

class CircleRingView(context: Context) : View(context) {
    private var progress = 0f
    private var ringColor = Color.parseColor("#00FF41")
    private var trackColor = Color.parseColor("#33FFFFFF")
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcRect = RectF()

    fun setStyle(color: Int, track: Int, prog: Float) {
        ringColor = color
        trackColor = track
        progress = prog.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sw = resources.displayMetrics.density * 3.5f
        strokePaint.strokeWidth = sw
        val pad = sw * 0.6f
        arcRect.set(pad, pad, width - pad, height - pad)
        strokePaint.color = trackColor
        canvas.drawOval(arcRect, strokePaint)
        if (progress > 0.005f) {
            strokePaint.color = ringColor
            canvas.drawArc(arcRect, -90f, progress * 360f, false, strokePaint)
        }
    }
}

class CircleVideoView(context: Context) : FrameLayout(context) {
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val circleContainer: FrameLayout
    private val textureView: TextureView
    private val thumbView: ImageView
    private val playBadge: TextView
    private val durationBadge: TextView
    private lateinit var ringView: CircleRingView

    private var videoPath: String? = null
    private var mediaPlayer: MediaPlayer? = null
    private var isPlaying = false
    private var accentColor = Color.parseColor("#00FF41")
    private val uiHandler = Handler(Looper.getMainLooper())
    private val progressTicker = object : Runnable {
        override fun run() {
            val mp = mediaPlayer
            if (isPlaying && mp != null) {
                try {
                    val dur = mp.duration.coerceAtLeast(1)
                    val pos = mp.currentPosition.coerceAtLeast(0)
                    ringView.setStyle(accentColor, Color.parseColor("#38FFFFFF"), pos.toFloat() / dur.toFloat())
                } catch (_: Exception) {}
                uiHandler.postDelayed(this, 50L)
            }
        }
    }

    init {
        val sizePx = dp(216)
        layoutParams = LayoutParams(sizePx, sizePx)

        circleContainer = FrameLayout(context).apply {
            layoutParams = LayoutParams(sizePx - dp(8), sizePx - dp(8), Gravity.CENTER)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            setBackgroundColor(Color.parseColor("#22000000"))
        }

        textureView = TextureView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        thumbView = ImageView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        playBadge = TextView(context).apply {
            text = "▶"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = ThemeManager.circleDrawable(Color.parseColor("#88000000"))
            layoutParams = LayoutParams(dp(54), dp(54), Gravity.CENTER)
        }
        durationBadge = TextView(context).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            typeface = Typeface.MONOSPACE
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = ThemeManager.pillDrawable(Color.parseColor("#99000000"), radiusPx = dp(12).toFloat())
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(10)
            }
        }
        circleContainer.addView(textureView)
        circleContainer.addView(thumbView)
        circleContainer.addView(playBadge)
        circleContainer.addView(durationBadge)

        ringView = CircleRingView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        addView(circleContainer)
        addView(ringView)

        setOnClickListener { togglePlay() }
    }

    fun bind(path: String?, durationSec: Int, accent: Int) {
        if (videoPath != path) {
            stopPlayback()
            videoPath = path
            thumbView.visibility = View.VISIBLE
            thumbView.setImageBitmap(null)
            if (!path.isNullOrBlank()) {
                Thread {
                    val bmp: Bitmap? = ZionMediaStore.getVideoThumbnail(path)
                    if (bmp != null && videoPath == path) {
                        post { thumbView.setImageBitmap(bmp) }
                    }
                }.apply { isDaemon = true; start() }
            }
        }
        accentColor = accent
        durationBadge.text = String.format("0:%02d", durationSec.coerceAtLeast(1))
        playBadge.visibility = if (isPlaying) View.GONE else View.VISIBLE
        if (!isPlaying) {
            ringView.setStyle(accentColor, Color.parseColor("#44FFFFFF"), 0f)
        }
    }

    private fun togglePlay() {
        val path = videoPath ?: return
        if (!File(path).exists()) return
        if (isPlaying) {
            stopPlayback()
            return
        }
        if (textureView.isAvailable) {
            startMediaPlayer(path, textureView.surfaceTexture!!)
        } else {
            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    startMediaPlayer(path, st)
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    stopPlayback()
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
    }

    private fun startMediaPlayer(path: String, st: SurfaceTexture) {
        stopPlayback()
        try {
            val mp = MediaPlayer()
            mp.setDataSource(path)
            mp.setSurface(Surface(st))
            mp.isLooping = false
            mp.setOnPreparedListener {
                isPlaying = true
                thumbView.visibility = View.GONE
                playBadge.visibility = View.GONE
                it.start()
                uiHandler.post(progressTicker)
            }
            mp.setOnCompletionListener {
                stopPlayback()
            }
            mp.setOnErrorListener { _, _, _ ->
                stopPlayback()
                true
            }
            mp.prepareAsync()
            mediaPlayer = mp
        } catch (_: Exception) {
            stopPlayback()
        }
    }

    fun stopPlayback() {
        isPlaying = false
        uiHandler.removeCallbacks(progressTicker)
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        try { mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
        thumbView.visibility = View.VISIBLE
        playBadge.visibility = View.VISIBLE
        ringView.setStyle(accentColor, Color.parseColor("#44FFFFFF"), 0f)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopPlayback()
    }
}

class CircleRecorderOverlay(
    context: Context,
    private val onResult: (filePath: String, durationSec: Int) -> Unit,
    private val onCancel: () -> Unit
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val textureView: TextureView
    private lateinit var ringView: CircleRingView
    private lateinit var timerText: TextView
    private val btnFlip: TextView
    private val btnCancel: TextView
    private val btnSend: TextView

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var mediaRecorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var useFrontCamera = true
    private var isRecording = false
    private var recordStartMs = 0L
    private val maxDurationMs = 15_000L
    private val uiHandler = Handler(Looper.getMainLooper())
    private val accentColor = ThemeManager.accentColor(context)

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isRecording) return
            val elapsed = System.currentTimeMillis() - recordStartMs
            val sec = (elapsed / 1000L).toInt()
            timerText.text = String.format("● 0:%02d / 0:15", sec)
            ringView.setStyle(accentColor, Color.parseColor("#44FFFFFF"), elapsed.toFloat() / maxDurationMs.toFloat())
            if (elapsed >= maxDurationMs) {
                finishAndSend()
            } else {
                uiHandler.postDelayed(this, 60L)
            }
        }
    }

    init {
        setBackgroundColor(Color.parseColor("#DD05050A"))
        isClickable = true

        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        val title = TextView(context).apply {
            text = "ВИДЕОКРУЖОЧЕК (E2EE)"
            textSize = 14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(accentColor)
            gravity = Gravity.CENTER
        }
        col.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(18)
        })

        val previewSize = dp(268)
        val previewBox = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(previewSize, previewSize)
        }
        val circleClip = FrameLayout(context).apply {
            layoutParams = LayoutParams(previewSize - dp(12), previewSize - dp(12), Gravity.CENTER)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            setBackgroundColor(Color.BLACK)
        }
        textureView = TextureView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        circleClip.addView(textureView)
        ringView = CircleRingView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setStyle(accentColor, Color.parseColor("#44FFFFFF"), 0f)
        }
        previewBox.addView(circleClip)
        previewBox.addView(ringView)
        col.addView(previewBox)

        timerText = TextView(context).apply {
            text = "● 0:00 / 0:15"
            textSize = 15f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        col.addView(timerText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(18)
            bottomMargin = dp(26)
        })

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        btnCancel = TextView(context).apply {
            text = "✕"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = ThemeManager.circleDrawable(Color.parseColor("#55FF5277"), Color.parseColor("#AAFF5277"), dp(1))
            setOnClickListener {
                cleanup(deleteFile = true)
                onCancel()
            }
        }
        btnFlip = TextView(context).apply {
            text = "↻"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = ThemeManager.circleDrawable(Color.parseColor("#33FFFFFF"), Color.parseColor("#66FFFFFF"), dp(1))
            setOnClickListener {
                useFrontCamera = !useFrontCamera
                cleanup(deleteFile = true)
                startCameraAndRecord()
            }
        }
        btnSend = TextView(context).apply {
            text = "➤"
            textSize = 22f
            setTextColor(ThemeManager.onAccentText(context))
            gravity = Gravity.CENTER
            background = ThemeManager.circleDrawable(accentColor)
            setOnClickListener { finishAndSend() }
        }

        btnRow.addView(btnCancel, LinearLayout.LayoutParams(dp(56), dp(56)).apply { rightMargin = dp(24) })
        btnRow.addView(btnFlip, LinearLayout.LayoutParams(dp(52), dp(52)).apply { rightMargin = dp(24) })
        btnRow.addView(btnSend, LinearLayout.LayoutParams(dp(64), dp(64)))
        col.addView(btnRow)

        addView(col)

        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                startCameraAndRecord()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                cleanup(deleteFile = false)
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
    }

    @SuppressLint("MissingPermission")
    private fun startCameraAndRecord() {
        try {
            val camMgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val desiredFacing = if (useFrontCamera) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            var camId = camMgr.cameraIdList.firstOrNull { id ->
                camMgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == desiredFacing
            } ?: camMgr.cameraIdList.firstOrNull() ?: return

            camMgr.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    beginRecordingSession(camera)
                }
                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                }
            }, uiHandler)
        } catch (_: Exception) {
            onCancel()
        }
    }

    @Suppress("DEPRECATION")
    private fun beginRecordingSession(camera: CameraDevice) {
        try {
            val outFile = ZionMediaStore.newTempFile(context, "cir", "mp4")
            outputFile = outFile
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setOutputFile(outFile.absolutePath)
            mr.setVideoEncodingBitRate(480_000)
            mr.setVideoFrameRate(24)
            mr.setVideoSize(480, 480)
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(32_000)
            mr.setAudioSamplingRate(24_000)
            mr.setOrientationHint(if (useFrontCamera) 270 else 90)
            mr.prepare()
            mediaRecorder = mr

            val st = textureView.surfaceTexture ?: return
            st.setDefaultBufferSize(480, 480)
            val previewSurface = Surface(st)
            val recorderSurface = mr.surface

            val reqBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(previewSurface)
                addTarget(recorderSurface)
            }
            camera.createCaptureSession(listOf(previewSurface, recorderSurface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        session.setRepeatingRequest(reqBuilder.build(), null, uiHandler)
                        mr.start()
                        isRecording = true
                        recordStartMs = System.currentTimeMillis()
                        ZionMediaStore.playSfx(context, "record_start")
                        uiHandler.post(tickRunnable)
                    } catch (_: Exception) {}
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    cleanup(deleteFile = true)
                    onCancel()
                }
            }, uiHandler)
        } catch (_: Exception) {
            cleanup(deleteFile = true)
            onCancel()
        }
    }

    private fun finishAndSend() {
        val elapsedSec = max(1, ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt())
        val file = outputFile
        isRecording = false
        uiHandler.removeCallbacks(tickRunnable)
        ZionMediaStore.playSfx(context, "record_stop")
        try { captureSession?.stopRepeating() } catch (_: Exception) {}
        try { mediaRecorder?.stop() } catch (_: Exception) {}
        cleanup(deleteFile = false)
        if (file != null && file.exists() && file.length() > 1024) {
            onResult(file.absolutePath, elapsedSec)
        } else {
            onCancel()
        }
    }

    private fun cleanup(deleteFile: Boolean) {
        isRecording = false
        uiHandler.removeCallbacks(tickRunnable)
        try { captureSession?.close() } catch (_: Exception) {}
        captureSession = null
        try { cameraDevice?.close() } catch (_: Exception) {}
        cameraDevice = null
        try { mediaRecorder?.reset() } catch (_: Exception) {}
        try { mediaRecorder?.release() } catch (_: Exception) {}
        mediaRecorder = null
        if (deleteFile) {
            try { outputFile?.delete() } catch (_: Exception) {}
            outputFile = null
        }
    }
}

class SplashOverlayView(context: Context, private val isFelix: Boolean, private val onFinished: () -> Unit) : View(context) {
    private val startMs = System.currentTimeMillis()
    private val totalDurationMs = 1150L
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    init {
        ZionMediaStore.playSfx(context, "intro")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val elapsed = (System.currentTimeMillis() - startMs).toFloat()
        val t = (elapsed / totalDurationMs).coerceIn(0f, 1f)
        val fadeOut = if (t > 0.70f) 1f - ((t - 0.70f) / 0.30f) else 1f

        val bgAlpha = (fadeOut * 255f).toInt().coerceIn(0, 255)
        bgPaint.color = if (isFelix) Color.argb(bgAlpha, 22, 8, 28) else Color.argb(bgAlpha, 2, 8, 4)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val cx = width * 0.5f
        val cy = height * 0.48f
        val baseR = min(width, height) * 0.16f
        val accent = if (isFelix) Color.parseColor("#FF80CF") else Color.parseColor("#00FF41")

        // Dual concentric water-droplet ripples
        for (i in 0..1) {
            val rt = ((t * 1.4f) - i * 0.22f).coerceIn(0f, 1f)
            if (rt > 0f) {
                val r = baseR * (0.6f + rt * 2.4f)
                val a = ((1f - rt) * fadeOut * 165f).toInt().coerceIn(0, 255)
                ringPaint.color = Color.argb(a, Color.red(accent), Color.green(accent), Color.blue(accent))
                ringPaint.strokeWidth = resources.displayMetrics.density * (2.6f - rt * 1.6f).coerceAtLeast(0.8f)
                canvas.drawCircle(cx, cy, r, ringPaint)
            }
        }

        // Matrix "0" or Felix floral "0" (✿ ❀ ✦ ♡)
        val scale = 0.85f + 0.15f * sin(min(1f, t * 2f) * PI * 0.5).toFloat()
        glyphPaint.textSize = baseR * 1.45f * scale
        glyphPaint.color = Color.argb((fadeOut * 255f).toInt().coerceIn(0, 255), Color.red(accent), Color.green(accent), Color.blue(accent))
        canvas.drawText("0", cx, cy + glyphPaint.textSize * 0.34f, glyphPaint)

        if (isFelix) {
            val petals = arrayOf("✿", "❀", "✦", "♡", "✿", "❀", "✦", "♡")
            glyphPaint.textSize = baseR * 0.28f
            val orbitR = baseR * (1.05f + t * 0.25f)
            for (i in petals.indices) {
                val ang = (i.toDouble() / petals.size) * 2.0 * PI + t * 1.1
                val px = cx + (cos(ang) * orbitR).toFloat()
                val py = cy + (sin(ang) * orbitR).toFloat()
                canvas.drawText(petals[i], px, py, glyphPaint)
            }
        }

        glyphPaint.textSize = resources.displayMetrics.density * 14f
        glyphPaint.color = Color.argb((fadeOut * 210f).toInt().coerceIn(0, 255), 255, 255, 255)
        canvas.drawText(if (isFelix) "ZION // FELIX KAWAII" else "ZION // P2P NATIVE", cx, cy + baseR * 1.65f, glyphPaint)

        if (t < 1f) {
            postInvalidateOnAnimation()
        } else {
            onFinished()
        }
    }
}
