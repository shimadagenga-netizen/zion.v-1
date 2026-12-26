package com.zion.p2p.nativeapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CopyOnWriteArrayList
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.random.Random

data class GlassQuad(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val radius: Float
)

class LiquidGlassSurfaceView(context: Context) : GLSurfaceView(context) {

    private val rendererImpl: LiquidGlassRenderer

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        rendererImpl = LiquidGlassRenderer(context)
        setRenderer(rendererImpl)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setThemeAndWallpaper(isFelix: Boolean, wallpaperAsset: String?, isRain: Boolean, glassMode: String) {
        queueEvent {
            rendererImpl.updateConfig(isFelix, wallpaperAsset, isRain, glassMode)
        }
    }

    fun updateGlassQuads(quads: List<GlassQuad>) {
        rendererImpl.setQuads(quads)
    }

    fun setFpsListener(listener: (Int) -> Unit) {
        rendererImpl.onFps = listener
    }

    private class LiquidGlassRenderer(private val ctx: Context) : Renderer {
        @Volatile var onFps: ((Int) -> Unit)? = null

        private val quads = CopyOnWriteArrayList<GlassQuad>()
        private var viewW = 1
        private var viewH = 1

        // Config
        @Volatile private var isFelix = false
        @Volatile private var wallpaperAsset: String? = null
        @Volatile private var isRain = true
        @Volatile private var glassMode = ThemeManager.GLASS_ULTRA
        @Volatile private var configDirty = true

        // GL handles
        private var bgProg = 0
        private var blurProg = 0
        private var glassProg = 0
        private var bgTex = 0
        private var fboA = 0
        private var fboTexA = 0
        private var fboB = 0
        private var fboTexB = 0
        private var fboW = 1
        private var fboH = 1
        private var blurDirty = true

        // Low-overhead Matrix rain bitmap (updated at ~15fps so Redmi CPU stays cool!)
        private var rainBmp: Bitmap? = null
        private var rainCanvas: Canvas? = null
        private var rainDrops = FloatArray(0)
        private val rainPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rainFadePaint = Paint()
        private var lastRainMs = 0L

        // FPS counter
        private var frameCount = 0
        private var fpsWindowStart = System.currentTimeMillis()

        private val fullQuad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
                position(0)
            }

        private val unitQuad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))
                position(0)
            }

        fun setQuads(newQuads: List<GlassQuad>) {
            quads.clear()
            quads.addAll(newQuads)
        }

        fun updateConfig(felix: Boolean, wpAsset: String?, rain: Boolean, gMode: String) {
            isFelix = felix
            wallpaperAsset = wpAsset
            isRain = rain
            glassMode = gMode
            configDirty = true
            blurDirty = true
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glClearColor(0.01f, 0.02f, 0.015f, 1f)
            bgProg = compileProgram(BG_VS, BG_FS)
            blurProg = compileProgram(BG_VS, KAWASE_FS)
            glassProg = compileProgram(GLASS_VS, GLASS_FS)

            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            bgTex = texIds[0]
            setupTexParams(bgTex)
            configDirty = true
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            viewW = width.coerceAtLeast(1)
            viewH = height.coerceAtLeast(1)
            // Downsampled 1/4 FBO for Telegram-grade 60fps Kawase blur on Redmi!
            fboW = (viewW / 4).coerceAtLeast(64)
            fboH = (viewH / 4).coerceAtLeast(64)
            initBlurFbos()
            initRainSurface()
            configDirty = true
            blurDirty = true
        }

        private fun initBlurFbos() {
            val fbos = IntArray(2)
            val texs = IntArray(2)
            if (fboA != 0) GLES20.glDeleteFramebuffers(2, intArrayOf(fboA, fboB), 0)
            if (fboTexA != 0) GLES20.glDeleteTextures(2, intArrayOf(fboTexA, fboTexB), 0)
            GLES20.glGenFramebuffers(2, fbos, 0)
            GLES20.glGenTextures(2, texs, 0)
            fboA = fbos[0]; fboB = fbos[1]
            fboTexA = texs[0]; fboTexB = texs[1]

            for (i in 0..1) {
                setupTexParams(texs[i])
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, fboW, fboH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[i])
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texs[i], 0)
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        private fun initRainSurface() {
            val rw = (viewW / 2).coerceIn(180, 420)
            val rh = (viewH / 2).coerceIn(320, 760)
            rainBmp?.recycle()
            rainBmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
            rainCanvas = Canvas(rainBmp!!)
            rainCanvas?.drawColor(Color.BLACK)
            val cols = (rw / 13).coerceAtLeast(14)
            rainDrops = FloatArray(cols) { Random.nextFloat() * -30f }
            rainPaint.textSize = 13f
            rainPaint.isFakeBoldText = true
        }

        private fun uploadWallpaperTexture() {
            configDirty = false
            val asset = wallpaperAsset
            if (asset != null) {
                try {
                    ctx.assets.open(asset).use { stream ->
                        val bmp = BitmapFactory.decodeStream(stream)
                        if (bmp != null) {
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTex)
                            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                            bmp.recycle()
                            blurDirty = true
                            return
                        }
                    }
                } catch (_: Exception) {}
            }
            // Solid dark fallback for "off" or initial rain frame
            val solid = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            solid.eraseColor(if (isFelix) Color.parseColor("#13061A") else Color.parseColor("#020804"))
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTex)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, solid, 0)
            solid.recycle()
            blurDirty = true
        }

        private fun stepRainIfNeeded(nowMs: Long) {
            if (!isRain || wallpaperAsset != null) return
            if (nowMs - lastRainMs < 65L) return // Smooth slow Matrix 1 Eco cadence (~15Hz)
            lastRainMs = nowMs
            val bmp = rainBmp ?: return
            val c = rainCanvas ?: return
            val w = bmp.width
            val h = bmp.height
            rainFadePaint.color = if (isFelix) Color.argb(34, 18, 6, 26) else Color.argb(36, 1, 6, 2)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), rainFadePaint)

            val glyphs = if (isFelix) "♡✦✿★♪❀✧" else "0123456789ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿ"
            val colStep = w.toFloat() / rainDrops.size.coerceAtLeast(1)
            for (i in rainDrops.indices) {
                val y = rainDrops[i] * 14f
                val ch = glyphs[Random.nextInt(glyphs.length)].toString()
                rainPaint.color = if (isFelix) {
                    if (Random.nextFloat() > 0.72f) Color.rgb(140, 215, 255) else Color.rgb(255, 130, 210)
                } else {
                    if (Random.nextFloat() > 0.85f) Color.rgb(195, 255, 215) else Color.rgb(0, 255, 65)
                }
                if (y > 0f && y < h + 16f) {
                    c.drawText(ch, i * colStep, y, rainPaint)
                }
                rainDrops[i] += 0.42f
                if (y > h && Random.nextFloat() > 0.975f) {
                    rainDrops[i] = Random.nextFloat() * -12f
                }
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTex)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            blurDirty = true
        }

        private fun runKawaseBlurPasses() {
            if (!blurDirty) return
            blurDirty = false

            // Pass 1: bgTex -> fboA (downsampled 1/4 + offset 1.2)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboA)
            GLES20.glViewport(0, 0, fboW, fboH)
            GLES20.glUseProgram(blurProg)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(blurProg, "uTex"), 0)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(blurProg, "uTexel"), 1f / fboW, 1f / fboH)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(blurProg, "uOffset"), 1.35f)
            drawFullscreenQuad(blurProg)

            // Pass 2: fboA -> fboB (offset 2.6 -> creamy frosted matte Liquid Glass!)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboB)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTexA)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(blurProg, "uOffset"), 2.65f)
            drawFullscreenQuad(blurProg)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        override fun onDrawFrame(gl: GL10?) {
            val nowMs = System.currentTimeMillis()
            if (configDirty) uploadWallpaperTexture()
            stepRainIfNeeded(nowMs)

            val useGlass = (glassMode != ThemeManager.GLASS_OFF)
            if (useGlass) runKawaseBlurPasses()

            // 1. Draw crisp full-screen background
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, viewW, viewH)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glUseProgram(bgProg)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(bgProg, "uTex"), 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProg, "uDim"), if (wallpaperAsset != null) 0.72f else 1.0f)
            drawFullscreenQuad(bgProg)

            // 2. Draw ONLY the visible Liquid Glass quads (zero wasted full-screen shader work!)
            if (useGlass && quads.isNotEmpty()) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glUseProgram(glassProg)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTex)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(glassProg, "uSharpTex"), 0)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTexB)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(glassProg, "uBlurTex"), 1)

                GLES20.glUniform2f(GLES20.glGetUniformLocation(glassProg, "uScreen"), viewW.toFloat(), viewH.toFloat())
                GLES20.glUniform1f(GLES20.glGetUniformLocation(glassProg, "uKawaii"), if (isFelix) 1f else 0f)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(glassProg, "uUltra"), if (glassMode == ThemeManager.GLASS_ULTRA) 1f else 0f)

                val posLoc = GLES20.glGetAttribLocation(glassProg, "aPos")
                val rectLoc = GLES20.glGetUniformLocation(glassProg, "uRect")
                val radLoc = GLES20.glGetUniformLocation(glassProg, "uRadius")

                GLES20.glEnableVertexAttribArray(posLoc)
                GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, unitQuad)

                for (q in quads) {
                    if (q.width < 12f || q.height < 12f) continue
                    GLES20.glUniform4f(rectLoc, q.left, q.top, q.width, q.height)
                    GLES20.glUniform1f(radLoc, q.radius)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                }
                GLES20.glDisableVertexAttribArray(posLoc)
                GLES20.glDisable(GLES20.GL_BLEND)
            }

            // FPS measurement
            frameCount++
            if (nowMs - fpsWindowStart >= 1000L) {
                val fps = frameCount
                frameCount = 0
                fpsWindowStart = nowMs
                onFps?.invoke(fps)
            }
        }

        private fun drawFullscreenQuad(prog: Int) {
            val posLoc = GLES20.glGetAttribLocation(prog, "aPos")
            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, fullQuad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(posLoc)
        }

        private fun setupTexParams(texId: Int) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        private fun compileProgram(vsSrc: String, fsSrc: String): Int {
            val vs = GLES20.glCreateShader(GLES20.GL_VERTEX_SHADER).also {
                GLES20.glShaderSource(it, vsSrc)
                GLES20.glCompileShader(it)
            }
            val fs = GLES20.glCreateShader(GLES20.GL_FRAGMENT_SHADER).also {
                GLES20.glShaderSource(it, fsSrc)
                GLES20.glCompileShader(it)
            }
            return GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, vs)
                GLES20.glAttachShader(it, fs)
                GLES20.glLinkProgram(it)
            }
        }

        companion object {
            private const val BG_VS = """
                attribute vec2 aPos;
                varying vec2 vUv;
                void main() {
                    vUv = vec2(aPos.x * 0.5 + 0.5, 1.0 - (aPos.y * 0.5 + 0.5));
                    gl_Position = vec4(aPos, 0.0, 1.0);
                }
            """

            private const val BG_FS = """
                precision mediump float;
                uniform sampler2D uTex;
                uniform float uDim;
                varying vec2 vUv;
                void main() {
                    vec3 col = texture2D(uTex, vUv).rgb * uDim;
                    gl_FragColor = vec4(col, 1.0);
                }
            """

            // Ultra-fast 4-tap Dual Kawase Blur (runs at 1/4 res = <1ms even on budget Redmi!)
            private const val KAWASE_FS = """
                precision mediump float;
                uniform sampler2D uTex;
                uniform vec2 uTexel;
                uniform float uOffset;
                varying vec2 vUv;
                void main() {
                    vec2 d = uTexel * uOffset;
                    vec3 s = texture2D(uTex, vUv + vec2(-d.x, -d.y)).rgb;
                    s += texture2D(uTex, vUv + vec2( d.x, -d.y)).rgb;
                    s += texture2D(uTex, vUv + vec2(-d.x,  d.y)).rgb;
                    s += texture2D(uTex, vUv + vec2( d.x,  d.y)).rgb;
                    gl_FragColor = vec4(s * 0.25, 1.0);
                }
            """

            // Instanced Liquid Glass Vertex Shader (draws ONLY over actual bubble rects!)
            private const val GLASS_VS = """
                attribute vec2 aPos;
                uniform vec4 uRect;    // left, top, width, height (px, top-left origin)
                uniform vec2 uScreen;  // viewW, viewH
                varying vec2 vLocalPx;
                varying vec2 vScreenUv;
                void main() {
                    vec2 px = uRect.xy + aPos * uRect.zw;
                    vLocalPx = aPos * uRect.zw;
                    vScreenUv = px / uScreen;
                    vec2 ndc = vec2((px.x / uScreen.x) * 2.0 - 1.0, 1.0 - (px.y / uScreen.y) * 2.0);
                    gl_Position = vec4(ndc, 0.0, 1.0);
                }
            """

            // Optical Liquid Glass Fragment Shader (HiDPI SDF + curved bevel refraction + Apple sheen!)
            private const val GLASS_FS = """
                precision highp float;
                uniform sampler2D uSharpTex;
                uniform sampler2D uBlurTex;
                uniform vec4 uRect;
                uniform vec2 uScreen;
                uniform float uRadius;
                uniform float uKawaii;
                uniform float uUltra;
                varying vec2 vLocalPx;
                varying vec2 vScreenUv;

                float sdRoundBox(vec2 p, vec2 b, float r) {
                    vec2 q = abs(p) - b + vec2(r);
                    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
                }

                void main() {
                    vec2 halfSize = uRect.zw * 0.5;
                    vec2 p = vLocalPx - halfSize;
                    float rad = min(uRadius, min(halfSize.x, halfSize.y));
                    float d = sdRoundBox(p, halfSize, rad);
                    float mask = smoothstep(0.85, -0.85, d);
                    if (mask <= 0.004) discard;

                    // Curved glass edge normal & optical lens refraction near rim
                    float rimBand = smoothstep(-28.0, 0.0, d);
                    vec2 nrm = normalize(p + vec2(0.0001));
                    vec2 refractOff = (uUltra > 0.5) ? (nrm * rimBand * 0.014) : vec2(0.0);

                    vec2 uvBase = clamp(vScreenUv - refractOff, 0.002, 0.998);
                    vec3 blurred = texture2D(uBlurTex, uvBase).rgb;

                    // Chromatic RGB dispersion along the curved bevel in Ultra mode
                    vec3 glassCol = blurred;
                    if (uUltra > 0.5 && rimBand > 0.02) {
                        float rC = texture2D(uSharpTex, clamp(uvBase - nrm * 0.0032 * rimBand, 0.002, 0.998)).r;
                        float gC = texture2D(uSharpTex, uvBase).g;
                        float bC = texture2D(uSharpTex, clamp(uvBase + nrm * 0.0032 * rimBand, 0.002, 0.998)).b;
                        vec3 refracted = vec3(rC, gC, bC);
                        glassCol = mix(blurred, refracted, rimBand * 0.42);
                    }

                    // Theme tint: Emerald Matrix vs Rose-Quartz Felix Kawaii
                    vec3 tint = mix(vec3(0.03, 0.14, 0.07), vec3(0.24, 0.08, 0.22), uKawaii);
                    glassCol = mix(glassCol * 0.86, tint, 0.36);

                    // Top-left glossy specular rim sheen + soft opposing bounce
                    float edgeLine = smoothstep(-2.4, -0.4, d) * mask;
                    float topLeftLight = clamp(dot(-nrm, normalize(vec2(0.7, 0.85))), 0.0, 1.0);
                    float bottomRightLight = clamp(dot(nrm, normalize(vec2(0.7, 0.85))), 0.0, 1.0);
                    vec3 rimTint = mix(vec3(0.55, 1.0, 0.72), vec3(1.0, 0.66, 0.88), uKawaii);
                    vec3 bounceTint = mix(vec3(0.0, 1.0, 0.42), vec3(0.54, 0.85, 1.0), uKawaii);

                    glassCol += vec3(1.0) * edgeLine * (0.22 + topLeftLight * 0.48);
                    glassCol += rimTint * rimBand * 0.14;
                    glassCol += bounceTint * edgeLine * bottomRightLight * 0.34;

                    gl_FragColor = vec4(glassCol, mask * 0.94);
                }
            """
        }
    }
}
