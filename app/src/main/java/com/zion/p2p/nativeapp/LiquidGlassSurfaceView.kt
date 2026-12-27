package com.zion.p2p.nativeapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

data class GlassQuad(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val radius: Float,
    val isMe: Boolean,
    val isChrome: Boolean = false
)

data class GlassFrameState(
    val quads: List<GlassQuad>,
    val clipTop: Float,
    val clipBottom: Float
)

class LiquidGlassSurfaceView(context: Context) : GLSurfaceView(context) {

    private val renderer: LiquidGlassRenderer
    var onFpsUpdate: ((Int) -> Unit)? = null

    init {
        setEGLContextClientVersion(2)
        renderer = LiquidGlassRenderer(context.applicationContext) { fps ->
            post { onFpsUpdate?.invoke(fps) }
        }
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun updateGlassState(state: GlassFrameState) {
        renderer.glassState.set(state)
    }

    fun setThemeAndWallpaper(isFelix: Boolean, wallpaperId: String, glassMode: String, showBorders: Boolean) {
        queueEvent {
            renderer.applyConfig(isFelix, wallpaperId, glassMode, showBorders)
        }
    }
}

private class LiquidGlassRenderer(
    private val appContext: Context,
    private val fpsCallback: (Int) -> Unit
) : GLSurfaceView.Renderer {

    val glassState = AtomicReference(GlassFrameState(emptyList(), 0f, 10000f))

    private var viewW = 1
    private var viewH = 1
    private var blurW = 1
    private var blurH = 1

    private var isFelix = false
    private var wallpaperId = "rain"
    private var glassMode = ThemeManager.GLASS_ULTRA
    private var showBorders = false
    private var wallpaperDirty = true

    private var startTimeNs = System.nanoTime()
    private var fpsFrames = 0
    private var fpsLastNs = System.nanoTime()

    private var wpTexId = 0
    private var matrixAtlasTexId = 0
    private var felixAtlasTexId = 0
    private var wpAspect = 0.56f
    private var hasWallpaperTex = false

    private var fboSrc = 0
    private var texSrc = 0
    private var fboBlurA = 0
    private var texBlurA = 0
    private var fboBlurB = 0
    private var texBlurB = 0

    private var progBg = 0
    private var progRain = 0
    private var progKawase = 0
    private var progGlass = 0

    private val fullQuad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        .apply { position(0) }

    private val unitQuad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))
        .apply { position(0) }

    fun applyConfig(felix: Boolean, wpId: String, mode: String, borders: Boolean) {
        val wpChanged = (wpId != wallpaperId)
        isFelix = felix
        wallpaperId = wpId
        glassMode = mode
        showBorders = borders
        if (wpChanged) wallpaperDirty = true
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        progBg = buildProgram(VS_FULL, FS_WALLPAPER)
        progRain = buildProgram(VS_FULL, FS_RAIN)
        progKawase = buildProgram(VS_FULL, FS_KAWASE)
        progGlass = buildProgram(VS_GLASS, FS_GLASS)

        val ids = IntArray(3)
        GLES20.glGenTextures(3, ids, 0)
        wpTexId = ids[0]
        matrixAtlasTexId = ids[1]
        felixAtlasTexId = ids[2]

        uploadGlyphAtlas(
            texId = matrixAtlasTexId,
            grid = 8,
            cellPx = 64,
            chars = "01234567890123456789ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜ",
            bold = true
        )
        uploadGlyphAtlas(
            texId = felixAtlasTexId,
            grid = 4,
            cellPx = 64,
            chars = "✿❀✦♡✧❁❃⋆✿❀✦♡✧❁❃⋆",
            bold = false
        )
        wallpaperDirty = true
    }

    private fun uploadGlyphAtlas(texId: Int, grid: Int, cellPx: Int, chars: String, bold: Boolean) {
        val size = grid * cellPx
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = cellPx * 0.72f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        val fm = paint.fontMetrics
        val yOffset = (fm.descent + fm.ascent) * 0.5f

        for (i in 0 until grid * grid) {
            val ch = chars[i % chars.length].toString()
            val gx = i % grid
            val gy = i / grid
            val cx = gx * cellPx + cellPx * 0.5f
            val cy = gy * cellPx + cellPx * 0.5f - yOffset
            canvas.drawText(ch, cx, cy, paint)
        }

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = width.coerceAtLeast(1)
        viewH = height.coerceAtLeast(1)
        blurW = (viewW / 4).coerceAtLeast(64)
        blurH = (viewH / 4).coerceAtLeast(64)
        rebuildFbos()
    }

    private fun rebuildFbos() {
        val oldFbos = intArrayOf(fboSrc, fboBlurA, fboBlurB)
        GLES20.glDeleteFramebuffers(3, oldFbos, 0)
        val oldTex = intArrayOf(texSrc, texBlurA, texBlurB)
        GLES20.glDeleteTextures(3, oldTex, 0)

        val pairSrc = createFbo(blurW, blurH)
        fboSrc = pairSrc.first; texSrc = pairSrc.second

        val pairA = createFbo(blurW, blurH)
        fboBlurA = pairA.first; texBlurA = pairA.second

        val pairB = createFbo(blurW, blurH)
        fboBlurB = pairB.first; texBlurB = pairB.second
    }

    private fun createFbo(w: Int, h: Int): Pair<Int, Int> {
        val fbos = IntArray(1)
        val texs = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        GLES20.glGenTextures(1, texs, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texs[0])
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texs[0], 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return fbos[0] to texs[0]
    }

    private fun loadWallpaperIfNeeded() {
        if (!wallpaperDirty) return
        wallpaperDirty = false
        val item = ThemeManager.WALLPAPERS.find { it.id == wallpaperId }
        val asset = item?.assetFile
        if (asset == null) {
            hasWallpaperTex = false
            return
        }
        try {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            appContext.assets.open(asset).use { stream ->
                val bmp = BitmapFactory.decodeStream(stream, null, opts) ?: return
                wpAspect = bmp.width.toFloat() / bmp.height.toFloat().coerceAtLeast(1f)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, wpTexId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()
                hasWallpaperTex = true
            }
        } catch (_: Exception) {
            hasWallpaperTex = false
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        loadWallpaperIfNeeded()
        val nowNs = System.nanoTime()
        val timeSec = ((nowNs - startTimeNs) * 1e-9).toFloat()

        fpsFrames++
        if (nowNs - fpsLastNs >= 500_000_000L) {
            val fps = ((fpsFrames * 1_000_000_000.0) / (nowNs - fpsLastNs)).toInt()
            fpsFrames = 0
            fpsLastNs = nowNs
            fpsCallback(fps)
        }

        // 1. Render background to screen
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, viewW, viewH)
        GLES20.glDisable(GLES20.GL_BLEND)
        drawBackground(timeSec, viewW.toFloat(), viewH.toFloat())

        val state = glassState.get()
        if (glassMode == ThemeManager.GLASS_OFF || state.quads.isEmpty()) return

        // 2. Render background to 1/4-res FBO
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboSrc)
        GLES20.glViewport(0, 0, blurW, blurH)
        drawBackground(timeSec, blurW.toFloat(), blurH.toFloat())

        // 3. Dual Kawase blur (2 passes Ultra, 1 pass Eco)
        runKawasePass(texSrc, fboBlurA, 1.8f)
        val blurredTex = if (glassMode == ThemeManager.GLASS_ULTRA) {
            runKawasePass(texBlurA, fboBlurB, 3.4f)
            texBlurB
        } else {
            texBlurA
        }

        // 4. Draw instanced Liquid Glass quads over UI bubbles & bars
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, viewW, viewH)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        GLES20.glUseProgram(progGlass)
        val posLoc = GLES20.glGetAttribLocation(progGlass, "aPos")
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, unitQuad)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurredTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progGlass, "uBlurTex"), 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progGlass, "uRes"), viewW.toFloat(), viewH.toFloat())
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progGlass, "uFelix"), if (isFelix) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progGlass, "uShowBorder"), if (showBorders) 1f else 0f)

        val uRectLoc = GLES20.glGetUniformLocation(progGlass, "uRect")
        val uRadiusLoc = GLES20.glGetUniformLocation(progGlass, "uRadius")
        val uIsMeLoc = GLES20.glGetUniformLocation(progGlass, "uIsMe")
        val uIsChromeLoc = GLES20.glGetUniformLocation(progGlass, "uIsChrome")
        val uClipYLoc = GLES20.glGetUniformLocation(progGlass, "uClipY")

        for (q in state.quads) {
            val w = q.right - q.left
            val h = q.bottom - q.top
            if (w <= 2f || h <= 2f) continue
            GLES20.glUniform4f(uRectLoc, q.left, q.top, w, h)
            GLES20.glUniform1f(uRadiusLoc, q.radius)
            GLES20.glUniform1f(uIsMeLoc, if (q.isMe) 1f else 0f)
            GLES20.glUniform1f(uIsChromeLoc, if (q.isChrome) 1f else 0f)
            if (q.isChrome) {
                GLES20.glUniform2f(uClipYLoc, 0f, viewH.toFloat())
            } else {
                GLES20.glUniform2f(uClipYLoc, state.clipTop, state.clipBottom)
            }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES20.glDisableVertexAttribArray(posLoc)
    }

    private fun drawBackground(timeSec: Float, w: Float, h: Float) {
        if (wallpaperId == "off") {
            if (isFelix) GLES20.glClearColor(0.085f, 0.035f, 0.11f, 1f)
            else GLES20.glClearColor(0.01f, 0.03f, 0.015f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            return
        }
        if (wallpaperId == "rain" || !hasWallpaperTex) {
            GLES20.glUseProgram(progRain)
            val posLoc = GLES20.glGetAttribLocation(progRain, "aPos")
            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, fullQuad)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (isFelix) felixAtlasTexId else matrixAtlasTexId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(progRain, "uGlyphTex"), 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progRain, "uTime"), timeSec)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progRain, "uRes"), w, h)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progRain, "uFelix"), if (isFelix) 1f else 0f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(posLoc)
            return
        }
        GLES20.glUseProgram(progBg)
        val posLoc = GLES20.glGetAttribLocation(progBg, "aPos")
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, fullQuad)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, wpTexId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progBg, "uTex"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBg, "uViewAspect"), w / h.coerceAtLeast(1f))
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBg, "uTexAspect"), wpAspect)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBg, "uDim"), if (isFelix) 0.88f else 0.78f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
    }

    private fun runKawasePass(srcTex: Int, dstFbo: Int, offset: Float) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dstFbo)
        GLES20.glViewport(0, 0, blurW, blurH)
        GLES20.glUseProgram(progKawase)
        val posLoc = GLES20.glGetAttribLocation(progKawase, "aPos")
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, fullQuad)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progKawase, "uTex"), 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progKawase, "uTexel"), 1f / blurW.toFloat(), 1f / blurH.toFloat())
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progKawase, "uOffset"), offset)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
    }

    private fun buildProgram(vs: String, fs: String): Int {
        val v = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val f = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        return p
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        return s
    }

    companion object {
        private const val VS_FULL = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        private const val FS_WALLPAPER = """
            precision mediump float;
            varying vec2 vUv;
            uniform sampler2D uTex;
            uniform float uViewAspect;
            uniform float uTexAspect;
            uniform float uDim;
            void main() {
                vec2 uv = vec2(vUv.x, 1.0 - vUv.y);
                if (uViewAspect > uTexAspect) {
                    float scale = uTexAspect / uViewAspect;
                    uv.y = (uv.y - 0.5) * scale + 0.5;
                } else {
                    float scale = uViewAspect / uTexAspect;
                    uv.x = (uv.x - 0.5) * scale + 0.5;
                }
                vec3 col = texture2D(uTex, clamp(uv, 0.0, 1.0)).rgb * uDim;
                gl_FragColor = vec4(col, 1.0);
            }
        """

        // Real GPU Glyph Atlas Rain: Matrix digits/katakana & Felix sakura petals falling strictly TOP-TO-BOTTOM!
        private const val FS_RAIN = """
            precision mediump float;
            varying vec2 vUv;
            uniform sampler2D uGlyphTex;
            uniform float uTime;
            uniform vec2 uRes;
            uniform float uFelix;

            float hash(float n) { return fract(sin(n) * 43758.5453123); }

            void main() {
                // screenY = 0.0 at TOP of screen, 1.0 at BOTTOM of screen
                float screenY = 1.0 - vUv.y;
                float aspect = uRes.y / max(uRes.x, 1.0);

                if (uFelix > 0.5) {
                    // Dreamy pastel twilight + falling sakura blossoms (top -> bottom)
                    vec3 bg = mix(vec3(0.11, 0.04, 0.16), vec3(0.20, 0.08, 0.25), 1.0 - screenY);
                    float cols = 12.0;
                    float rows = floor(cols * aspect);
                    float sway = sin(uTime * 0.7 + screenY * 4.0) * 0.025;
                    float sx = fract(vUv.x + sway);
                    float colIdx = floor(sx * cols);
                    float cellX = fract(sx * cols);

                    float speed = 0.07 + hash(colIdx * 19.3) * 0.09;
                    float offset = hash(colIdx * 73.1);
                    float fallY = fract(screenY - uTime * speed + offset);
                    float rowIdx = floor(fallY * rows);
                    float cellY = fract(fallY * rows);

                    float active = step(0.62, hash(colIdx * 37.7 + rowIdx * 13.1));
                    float gIdx = floor(hash(colIdx * 11.3 + rowIdx * 29.7) * 16.0);
                    vec2 atlasUv = (vec2(mod(gIdx, 4.0), floor(gIdx / 4.0)) + vec2(cellX, cellY)) / 4.0;
                    float mask = texture2D(uGlyphTex, atlasUv).a * active;
                    float twinkle = 0.55 + 0.45 * sin(uTime * 2.2 + colIdx + rowIdx);

                    vec3 petalCol = mix(vec3(1.0, 0.52, 0.82), vec3(1.0, 0.84, 0.96), hash(rowIdx * 7.1));
                    vec3 col = bg + petalCol * mask * twinkle * 0.78;
                    gl_FragColor = vec4(col, 1.0);
                    return;
                }

                // Authentic Matrix 1999 digital rain: crisp digits & katakana falling TOP-TO-BOTTOM
                float cols = 26.0;
                float rows = max(16.0, floor(cols * aspect));
                float colIdx = floor(vUv.x * cols);
                float cellX = fract(vUv.x * cols);
                float rowIdx = floor(screenY * rows);
                float cellY = fract(screenY * rows);

                float speed = 0.16 + hash(colIdx * 17.3) * 0.28;
                float offset = hash(colIdx * 71.7);
                // headPos moves from 0.0 (top) to 1.0 (bottom) as uTime increases!
                float headPos = fract(uTime * speed + offset);
                float rowNorm = rowIdx / rows;
                // Distance ABOVE the falling head: 0.0 at head, grows upward along the tail
                float distBehind = fract(headPos - rowNorm);

                float head = smoothstep(0.055, 0.0, distBehind);
                float tail = smoothstep(0.58, 0.02, distBehind) * (1.0 - step(0.60, distBehind));

                // Second staggered stream per column for richer Matrix density
                float headPos2 = fract(uTime * (speed * 0.82) + offset + 0.53);
                float distBehind2 = fract(headPos2 - rowNorm);
                float head2 = smoothstep(0.045, 0.0, distBehind2) * 0.7;
                float tail2 = smoothstep(0.42, 0.02, distBehind2) * (1.0 - step(0.44, distBehind2)) * 0.55;

                float totalHead = max(head, head2);
                float totalTail = max(tail, tail2);

                // Pick crisp digit / katakana from 8x8 GPU glyph atlas (mutates periodically)
                float tick = floor(uTime * (2.5 + hash(colIdx * 5.3) * 3.5) + rowIdx * 0.7);
                float gIdx = floor(hash(colIdx * 31.7 + rowIdx * 97.3 + tick * 0.13) * 64.0);
                vec2 atlasUv = (vec2(mod(gIdx, 8.0), floor(gIdx / 8.0)) + vec2(cellX, cellY)) / 8.0;
                float glyphMask = texture2D(uGlyphTex, atlasUv).a;

                vec3 base = vec3(0.008, 0.024, 0.012);
                vec3 greenTail = vec3(0.0, 0.92, 0.26) * totalTail * glyphMask;
                vec3 whiteHead = vec3(0.82, 1.0, 0.88) * totalHead * glyphMask;
                vec3 softHalo = vec3(0.0, 0.22, 0.07) * totalTail * 0.28;

                gl_FragColor = vec4(base + greenTail + whiteHead + softHalo, 1.0);
            }
        """

        private const val FS_KAWASE = """
            precision mediump float;
            varying vec2 vUv;
            uniform sampler2D uTex;
            uniform vec2 uTexel;
            uniform float uOffset;
            void main() {
                vec2 o = uTexel * uOffset;
                vec4 c = texture2D(uTex, vUv) * 0.20;
                c += texture2D(uTex, vUv + vec2( o.x,  o.y)) * 0.20;
                c += texture2D(uTex, vUv + vec2(-o.x,  o.y)) * 0.20;
                c += texture2D(uTex, vUv + vec2( o.x, -o.y)) * 0.20;
                c += texture2D(uTex, vUv + vec2(-o.x, -o.y)) * 0.20;
                gl_FragColor = c;
            }
        """

        private const val VS_GLASS = """
            attribute vec2 aPos;
            uniform vec4 uRect;
            uniform vec2 uRes;
            varying vec2 vLocalPx;
            varying vec2 vScreenPx;
            varying vec2 vSizePx;
            void main() {
                vec2 px = uRect.xy + aPos * uRect.zw;
                vLocalPx = aPos * uRect.zw;
                vScreenPx = px;
                vSizePx = uRect.zw;
                vec2 ndc = vec2(
                    (px.x / uRes.x) * 2.0 - 1.0,
                    1.0 - (px.y / uRes.y) * 2.0
                );
                gl_Position = vec4(ndc, 0.0, 1.0);
            }
        """

        private const val FS_GLASS = """
            precision mediump float;
            varying vec2 vLocalPx;
            varying vec2 vScreenPx;
            varying vec2 vSizePx;
            uniform sampler2D uBlurTex;
            uniform vec2 uRes;
            uniform float uRadius;
            uniform float uIsMe;
            uniform float uIsChrome;
            uniform float uFelix;
            uniform float uShowBorder;
            uniform vec2 uClipY;

            float sdRoundBox(vec2 p, vec2 b, float r) {
                vec2 q = abs(p) - b + vec2(r);
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
            }

            void main() {
                if (vScreenPx.y < uClipY.x || vScreenPx.y > uClipY.y) discard;

                vec2 halfSize = vSizePx * 0.5;
                vec2 p = vLocalPx - halfSize;
                float r = min(uRadius, min(halfSize.x, halfSize.y));
                float d = sdRoundBox(p, halfSize, r);
                if (d > 1.5) discard;

                float alpha = 1.0 - smoothstep(-1.0, 1.0, d);

                // Organic Apple Liquid Glass curved bevel refraction
                float edgeBand = smoothstep(-28.0, 0.0, d);
                vec2 dir = normalize(p + vec2(0.0001));
                vec2 refractPx = vScreenPx - dir * (edgeBand * 11.0);
                vec2 uv = vec2(refractPx.x / uRes.x, 1.0 - refractPx.y / uRes.y);
                vec3 bg = texture2D(uBlurTex, clamp(uv, 0.002, 0.998)).rgb;

                // Subtle translucent tint
                vec3 tint = (uFelix > 0.5)
                    ? mix(vec3(0.24, 0.10, 0.28), vec3(0.42, 0.14, 0.36), uIsMe)
                    : mix(vec3(0.03, 0.11, 0.06), vec3(0.04, 0.22, 0.10), uIsMe);
                float tintMix = (uIsChrome > 0.5) ? 0.34 : 0.28;
                vec3 col = mix(bg, tint, tintMix);

                // Soft Apple specular sheen along top-left curve (always present, ultra-clean)
                vec2 normPos = p / max(halfSize, vec2(1.0));
                float topSheen = smoothstep(0.65, -0.95, normPos.y) * smoothstep(-16.0, -1.0, d) * 0.15;
                float diagGleam = smoothstep(0.9, -0.7, normPos.x * 0.45 + normPos.y * 0.85) * 0.06;
                col += vec3(1.0) * (topSheen + diagGleam);

                // Optional crisp neon rim border (OFF by default, toggled in Settings!)
                if (uShowBorder > 0.5 && uIsChrome < 0.5) {
                    float rim = smoothstep(-2.4, -0.5, d) * (1.0 - smoothstep(-0.3, 0.9, d));
                    vec3 rimCol = (uFelix > 0.5) ? vec3(1.0, 0.60, 0.86) : vec3(0.20, 1.0, 0.48);
                    col += rimCol * rim * 0.62;
                } else {
                    // Ultra-subtle natural glass edge highlight (not a harsh outline!)
                    float microEdge = smoothstep(-1.4, -0.2, d) * (1.0 - smoothstep(-0.1, 0.8, d));
                    col += vec3(1.0) * microEdge * 0.14;
                }

                gl_FragColor = vec4(col, alpha * 0.94);
            }
        """
    }
}
