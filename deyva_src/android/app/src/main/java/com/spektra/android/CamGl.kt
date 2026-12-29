package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * 取景器画布。
 *
 * ## 方向：把这件事彻底交给 SurfaceTexture
 *
 * `SurfaceTexture.getTransformMatrix()` 返回的是"**屏幕上的归一化坐标 → 相机缓冲的纹理坐标**"
 * 的映射，HAL 给的旋转与镜像（例如 `270° + flip`）全在里面。
 *
 * 问题在于：**同一份矩阵不能既当答案、又被当成"已经转过的量"再抵消一次**。前几版在
 * 这里反复翻车（一次转 180°、一次侧躺、一次 4:3 塞进 3:4 看着被拉长），根因都是
 * 把矩阵里的旋转减了/加了错的符号。真机对齐后的结论写在 `onDrawFrame` 里：
 * 从 2×2 读出的角度是旋转的**反向值**，要**加上**它才能把 HAL 那层抵消掉。
 *
 * 现在的分工：
 *
 *  · **姿态**：`uST` 原样乘上去；
 *  · **抵消 HAL 层**：加读出来的角度（纯平移时为 0，一个像素不动）；
 *  · **占满屏幕**：`uCrop` 只做**等比**缩放（center-crop），像素宽高比永不改变；
 *  · **额外旋转**：只有两种来源 —— 机身姿态（横屏时）与用户手动校正的角度；
 *  · **镜像**：前摄/手动镜像一律排在旋转**之后**（屏幕空间的左右翻）。
 *
 * 这套做法与 PhotonCamera 的 LutRenderer 一致（它同样只用 `uTextureMatrix` + MVP 做裁切）。
 */
class CamGl(ctx: Context) : GLSurfaceView(ctx) {

    val renderer = Renderer()

    @Volatile var onSurfaceReady: ((Surface) -> Unit)? = null
    /** 高光优先测光用：从 32×18 离屏小图里找最亮的一点（屏幕左上为原点的 0..1）。 */
    @Volatile var onHighlightPoint: ((Float, Float) -> Unit)? = null

    fun setFocusPeaking(on: Boolean) {
        renderer.focusPeak = on
        requestRender()
    }

    /** DCP 相机矩阵（camera RGB → 工作 RGB）。null 就退回原机直出。 */
    fun setDcpMatrix(m: FloatArray?) {
        renderer.dcp = m
        requestRender()
    }

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun previewSurface(): Surface? = renderer.surface

    /**
     * 离开相机页时立刻撤掉取景 Surface（r171.9.96）。
     *
     * GLSurfaceView 是独立的窗口层：只靠 Compose 从树里移除它，底层黑色 Surface
     * 要等 EGL 上下文异步销毁才消失，真机上会留一块黑框 3~4 秒盖在调节界面上。
     * 这里先 GONE 让黑层立即退出，再关掉保留上下文并显式释放相机纹理。
     */
    @Volatile private var closed = false

    fun shutdown() {
        if (closed) return
        closed = true
        onSurfaceReady = null
        onHighlightPoint = null
        visibility = GONE
        runCatching { preserveEGLContextOnPause = false }
        runCatching { onPause() }
        renderer.release()
    }

    /**
     * 已经收到多少帧。
     *
     * 诊断用，也是"黑屏"这件事唯一能分清两种成因的证据：
     * 计数不动 = 相机没往这块纹理里写；计数在涨 = 有帧但没画出来（着色器/几何/遮挡）。
     * 没有这个数，两种故障在日志里长得一模一样。
     */
    fun framesSeen(): Int = renderer.frames

    /** 取景着色器是否就绪（诊断：区分"相机没出帧"与"着色器没编过"）。 */
    fun shaderStatus(): String = renderer.shaderStatus()

    /** 抓当前取景帧（异步）。用于真实 Live Photo 的帧环形缓冲。 */
    fun capture(cb: (android.graphics.Bitmap?) -> Unit) {
        renderer.requestCapture(cb)
    }

    /** 取景画布当前是横是竖（姿态判定的旁证：窗口横着，姿态就该是 90/270）。 */
    fun viewLandscape(): Boolean = renderer.viewW >= renderer.viewH

    /** 相机缓冲尺寸。必须与相机输出一致，否则驱动每次多一次缩放拷贝。 */
    fun setBufferSize(w: Int, h: Int) {
        renderer.setBufferSize(w, h)
    }

    /**
     * 取景姿态。
     *
     * @param sensorOrientation 传感器安装角（后摄一般 90）
     * @param displayRotation   屏幕相对自然方向的旋转（竖屏 0）
     * @param front             前摄：需要镜像，且屏幕旋转的符号相反
     * @param calibration       用户手动校正角（0 = 不校正）
     */
    fun setGeometry(
        sensorOrientation: Int,
        displayRotation: Int,
        front: Boolean,
        mirror: Boolean,
        calibration: Int,
    ) = queueEvent { renderer.setGeometry(sensorOrientation, displayRotation, front, mirror, calibration) }

    fun setLut(lut: ByteArray?) = queueEvent { renderer.setLut(lut) }

    fun setLook(
        mix: Float, grain: Float, halation: Float, glow: Float, vignette: Float,
        couplers: Float = 1f, rich: Float = 0f,
    ) = queueEvent {
        renderer.rich = rich
        renderer.mix = mix
        renderer.grain = grain
        renderer.halation = halation
        renderer.glow = glow
        renderer.vignette = vignette
        renderer.couplers = couplers
        requestRender()
    }

    /** 抓一帧当前画面（切档过渡用）。必须在绘制之后读，否则内容未定义。 */
    fun snapshot(onDone: (Bitmap?) -> Unit) = queueEvent {
        renderer.requestCapture { bmp -> post { onDone(bmp) } }
    }

    /**
     * 取一份亮度直方图（取景器右下角那条）。
     *
     * 不是画的装饰条：这里把同一帧重新渲染到一个 32×18 的离屏纹理，读回来统计 24 格。
     * 576 个像素的读回可以忽略不计，但换来的是"曝光到底偏到哪边"的真实反馈 ——
     * 参考机上那条柱子就是这么来的。
     */
    fun histogram(cb: (IntArray) -> Unit) = queueEvent { renderer.requestHistogram(cb) }

    /** 屏幕像素 → 相机归一化坐标（0..1，原点左上）。点按对焦用。 */
    fun tapNorm(x: Float, y: Float): Pair<Float, Float>? = renderer.bufferNorm(x, y)

    inner class Renderer : GLSurfaceView.Renderer {

        @Volatile var surface: Surface? = null
            private set

        /** 收到过多少帧（相机往 SurfaceTexture 里写了多少次）。诊断见 [framesSeen]。 */
        @Volatile var frames = 0
            private set
        /** 取帧失败的次数，只用来节流日志。 */
        private var readFails = 0

        private var texId = 0
        private var tex: SurfaceTexture? = null
        private var prog = 0
        private var lutTex = 0
        private var lutReady = false
        private var pendingLut: ByteArray? = null
        /** 3D LUT 着色器不可用时降级为无 LUT 取景；诊断用。 */
        @Volatile var shaderFallback = false
            private set

        fun shaderStatus(): String = when {
            prog == 0 -> "失败"
            shaderFallback -> "降级无LUT"
            else -> "OK"
        }

        private var bufW = 1440
        private var bufH = 1080
        @Volatile var viewW = 1
        @Volatile var viewH = 1

        @Volatile private var sensorOrientation = 90
        @Volatile private var displayRotation = 0
        @Volatile private var front = false
        @Volatile private var mirror = false
        @Volatile private var calibration = 0

        private var cropX = 1f
        private var cropY = 1f
        private var calMat = floatArrayOf(1f, 0f, 0f, 1f)
        /** 上一次真正生效的旋转量，只在变化时写一行日志（每帧都写会把日志冲爆）。 */
        private var lastTotal = -1

        var mix = 1f
        var grain = 0.022f
        /**
         * DIR 成色剂强度。引擎在成片里是真算的（含扩散），取景器只能补逐像素那一半，
         * 所以这里固定 1.0 —— 与成片默认的 dir_couplers_amount 对齐，不再单独给滑杆。
         */
        var couplers = 1f
        /** r171.4 方案2：静态"完整胶片味"强度（0=档1，1=档2）。 */
        var rich = 0f
        var halation = 0.35f
        var glow = 0.18f
        var vignette = 0.16f
        @Volatile var focusPeak = false
        @Volatile var dcp: FloatArray? = null
        // 高光优先测光的历史高光点（照搬 Photon LutRenderer 的滞后逻辑）。GL 线程内访问。
        private var lastBestX = -1
        private var lastBestY = -1

        private var uSrc = 0
        private var uLut = 0
        private var uST = 0
        private var uCal = 0
        private var uCrop = 0
        private var uView = 0
        private var uMirror = 0
        private var uMix = 0
        private var uGrain = 0
        private var uCoupler = 0
        private var uRichLoc = 0
        private var uHal = 0
        private var uGlow = 0
        private var uVig = 0
        private var uSeed = 0
        private var uInv = 0
        private var uPeak = 0
        private var uDcp = 0
        private var uDcpMix = 0

        private var histFbo = 0
        private var histTex = 0
        @Volatile private var histCb: ((IntArray) -> Unit)? = null

        private val stMatrix = FloatArray(16)
        @Volatile private var matrixCopy = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
        @Volatile private var captureCb: ((Bitmap?) -> Unit)? = null

        fun setBufferSize(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            if (w == bufW && h == bufH) return
            bufW = w
            bufH = h
            tex?.setDefaultBufferSize(w, h)
            requestRender()
        }

        fun setGeometry(sensor: Int, display: Int, f: Boolean, mir: Boolean, cal: Int) {
            sensorOrientation = ((sensor % 360) + 360) % 360
            displayRotation = ((display % 360) + 360) % 360
            front = f
            mirror = mir
            calibration = ((cal % 360) + 360) % 360
            Diagnostics.log("cam", "取景姿态 传感器=$sensorOrientation 屏幕=$displayRotation " +
                "前摄=$front 镜像=$mirror 校正=$calibration buf=${bufW}x$bufH view=${viewW}x$viewH")
            requestRender()
        }

        /**
         * 屏幕像素 → 相机归一化坐标。
         *
         * 算式与片元着色器逐行对应（同一套 crop / calibration / stMatrix），
         * 所以点哪就对哪，不会因为某处符号不同而偏出去。
         */
        fun bufferNorm(x: Float, y: Float): Pair<Float, Float>? {
            if (viewW <= 1 || viewH <= 1) return null
            val sx = x / viewW * 2f - 1f
            val sy = 1f - y / viewH * 2f
            // 与着色器同一个算式：画面坐标 = 屏幕坐标 × 可见比例
            val px = (sx * cropX.coerceIn(1e-4f, 1f)).coerceIn(-1f, 1f)
            val py = (sy * cropY.coerceIn(1e-4f, 1f)).coerceIn(-1f, 1f)
            val qx0 = calMat[0] * px + calMat[2] * py
            val qy0 = calMat[1] * px + calMat[3] * py
            // 镜像在旋转之后（与片元着色器逐行对应）
            val qx = if (mirror) -qx0 else qx0
            val qy = qy0
            val u0 = qx * 0.5f + 0.5f
            val v0 = qy * 0.5f + 0.5f
            val m = matrixCopy
            val tu = m[0] * u0 + m[4] * v0 + m[12]
            val tv = m[1] * u0 + m[5] * v0 + m[13]
            // 纹理坐标原点在左下；MeteringRectangle 原点在左上
            return tu.coerceIn(0f, 1f) to (1f - tv).coerceIn(0f, 1f)
        }

        fun requestHistogram(cb: (IntArray) -> Unit) {
            histCb = cb
            requestRender()
        }

        /** 离屏 32×18 小图 → 24 格亮度直方图。失败返回 null，界面就不画。 */
        private fun readHistogram(): IntArray? {
            if (!ensureHistTarget()) return null
            return try {
                val w = HIST_W
                val h = HIST_H
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, histFbo)
                GLES30.glViewport(0, 0, w, h)
                GLES30.glUniform2f(uView, w.toFloat(), h.toFloat())
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
                val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                GLES30.glViewport(0, 0, viewW, viewH)
                GLES30.glUniform2f(uView, viewW.toFloat(), viewH.toFloat())
                buf.rewind()
                val bins = IntArray(HIST_BINS)
                var peak = 1
                // 高光优先：照搬 PhotonCamera 1.17.1.1 / LutRenderer.calculateMeteringResults
                // 的"最亮簇核定位"。单找最亮像素会被两个分离光源带偏到中间暗处；
                // 先按直方图取 Top 2% 动态阈值，再在 5x5 窗口里找亮度总和最大的簇。
                val fullHist = IntArray(256)
                val lumaGrid = IntArray(w * h)
                for (i in 0 until w * h) {
                    val r = buf.get().toInt() and 0xFF
                    val g = buf.get().toInt() and 0xFF
                    val b = buf.get().toInt() and 0xFF
                    // 一个像素 4 个字节（RGBA）。这里原来多读了一个 —— 每像素吃 5 字节，
                    // 走完 4/5 就 BufferUnderflow，整条直方图一直是空的（从来没画出来过）。
                    buf.get()
                    // Rec.709 亮度，与 Photon 的 (0.2126,0.7152,0.0722) 一致。
                    val y = ((r * 54 + g * 183 + b * 19) shr 8).coerceIn(0, 255)
                    fullHist[y]++
                    lumaGrid[i] = y
                    bins[(y * HIST_BINS / 256).coerceIn(0, HIST_BINS - 1)]++
                }
                // Top 2% 动态阈值，且不低于 128；32x18=576 像素，2%≈12。
                var countP98 = 0
                var dynamicThreshold = 128
                for (v in 255 downTo 0) {
                    countP98 += fullHist[v]
                    if (countP98 >= (w * h) / 50) {
                        dynamicThreshold = v.coerceAtLeast(128)
                        break
                    }
                }
                // 离屏图太小（宽 32 高 18），5x5 内核放不下；按短边收敛到半径 2。
                val k = minOf(2, (minOf(w, h) - 1) / 2).coerceAtLeast(1)
                var maxCluster = -1.0
                var bestX = -1
                var bestY = -1
                for (y in k until h - k) {
                    for (x in k until w - k) {
                        if (lumaGrid[y * w + x] < dynamicThreshold) continue
                        var sum = 0.0
                        for (ky in -k..k) for (kx in -k..k) sum += lumaGrid[(y + ky) * w + (x + kx)]
                        // 历史偏置：靠近上一帧高光点给 20% 加成，避免来回跳。
                        val historyBias = if (lastBestX >= 0 && lastBestY >= 0) {
                            val dx = x - lastBestX; val dy = y - lastBestY
                            if (dx * dx + dy * dy < 4) 1.2 else 1.0
                        } else 1.0
                        val score = sum * historyBias
                        if (score > maxCluster) { maxCluster = score; bestX = x; bestY = y }
                    }
                }
                if (bestX >= 0) {
                    lastBestX = bestX; lastBestY = bestY
                    onHighlightPoint?.invoke(
                        bestX.toFloat() / (w - 1).coerceAtLeast(1),
                        1f - bestY.toFloat() / (h - 1).coerceAtLeast(1),
                    )
                }
                for (v in bins) if (v > peak) peak = v
                for (i in bins.indices) bins[i] = bins[i] * 100 / peak
                bins
            } catch (t: Throwable) {
                runCatching {
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                    GLES30.glViewport(0, 0, viewW, viewH)
                }
                null
            }
        }

        private fun ensureHistTarget(): Boolean {
            if (histFbo != 0) return true
            return try {
                val ids = IntArray(1)
                GLES30.glGenTextures(1, ids, 0)
                histTex = ids[0]
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, histTex)
                GLES30.glTexImage2D(
                    GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, HIST_W, HIST_H, 0,
                    GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null,
                )
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glGenFramebuffers(1, ids, 0)
                histFbo = ids[0]
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, histFbo)
                GLES30.glFramebufferTexture2D(
                    GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                    GLES30.GL_TEXTURE_2D, histTex, 0,
                )
                val ok = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                ok
            } catch (t: Throwable) {
                histFbo = 0
                false
            }
        }

        fun requestCapture(cb: (Bitmap?) -> Unit) {
            captureCb = cb
            requestRender()
        }

        private fun readBackBuffer(): Bitmap? {
            val w = viewW
            val h = viewH
            if (w <= 1 || h <= 1) return null
            return try {
                val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
                buf.rewind()
                val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                raw.copyPixelsFromBuffer(buf)
                val flip = android.graphics.Matrix().apply { postScale(1f, -1f) }
                val out = Bitmap.createBitmap(raw, 0, 0, w, h, flip, false)
                raw.recycle()
                out
            } catch (t: Throwable) {
                Diagnostics.log("cam", "抓帧失败：${t.javaClass.simpleName}")
                null
            }
        }

        /** 释放相机纹理与 BufferQueue，避免退出相机页后仍占着取景帧。 */
        fun release() {
            runCatching { surface?.release() }
            runCatching { tex?.release() }
            surface = null
            tex = null
            lutReady = false
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            // 上下文重建 = 上一次的 SurfaceTexture 已经没人用了，但它的 BufferQueue
            // 还挂着（相机那一侧仍可能往里送帧）。不显式 release，反复进出相机页
            // 会一路累积。先还旧的，再建新的。
            runCatching { surface?.release() }
            runCatching { tex?.release() }
            surface = null
            tex = null
            // EGL 上下文可能已经换过：旧的 GL 对象名全部作废，必须重新生成。
            prog = 0
            lutTex = 0
            histFbo = 0
            histTex = 0
            lutReady = false
            shaderFallback = false
            prog = buildProgram(VERT, FRAG)
            if (prog == 0) {
                // 某些 GPU 对 sampler3D / 扩展组合更严格：退回不带 3D LUT 的取景着色器，
                // 保证"画面至少出得来"，只是关掉取景滤镜，绝不静默黑屏。
                Diagnostics.log("cam", "取景器 LUT 着色器不可用，降级为无 LUT 取景")
                shaderFallback = true
                prog = buildProgram(VERT, FRAG_PLAIN)
            }
            if (prog == 0) {
                Diagnostics.log("cam", "取景器着色器全部编译失败，取景不可用")
                return
            }
            uSrc = GLES30.glGetUniformLocation(prog, "uSrc")
            uLut = GLES30.glGetUniformLocation(prog, "uLut")
            uST = GLES30.glGetUniformLocation(prog, "uST")
            uCal = GLES30.glGetUniformLocation(prog, "uCal")
            uCrop = GLES30.glGetUniformLocation(prog, "uCrop")
            uView = GLES30.glGetUniformLocation(prog, "uView")
            uMirror = GLES30.glGetUniformLocation(prog, "uMirror")
            uMix = GLES30.glGetUniformLocation(prog, "uMix")
            uGrain = GLES30.glGetUniformLocation(prog, "uGrain")
            uCoupler = GLES30.glGetUniformLocation(prog, "uCouplers")
            uRichLoc = GLES30.glGetUniformLocation(prog, "uRich")
            uHal = GLES30.glGetUniformLocation(prog, "uHalation")
            uGlow = GLES30.glGetUniformLocation(prog, "uGlow")
            uVig = GLES30.glGetUniformLocation(prog, "uVignette")
            uSeed = GLES30.glGetUniformLocation(prog, "uSeed")
            uInv = GLES30.glGetUniformLocation(prog, "uInv")
            uPeak = GLES30.glGetUniformLocation(prog, "uPeak")
            uDcp = GLES30.glGetUniformLocation(prog, "uDcp")
            uDcpMix = GLES30.glGetUniformLocation(prog, "uDcpMix")

            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            texId = ids[0]
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            val st = SurfaceTexture(texId)
            st.setDefaultBufferSize(bufW, bufH)
            st.setOnFrameAvailableListener {
                frames++
                requestRender()
            }
            tex = st
            surface = Surface(st)
            onSurfaceReady?.invoke(surface!!)

            lutReady = false
            pendingLut?.let { uploadLut(it) }
        }

        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
            viewW = w.coerceAtLeast(1)
            viewH = h.coerceAtLeast(1)
            GLES30.glViewport(0, 0, viewW, viewH)
            requestRender()
        }

        fun setLut(lut: ByteArray?) {
            pendingLut = lut
            if (lut == null) lutReady = false else uploadLut(lut)
            requestRender()
        }

        private fun uploadLut(lut: ByteArray) {
            // 先清掉此前残留的 GL 错误，确保下面读到的 glError 确实来自 glTexImage3D
            while (GLES30.glGetError() != GLES30.GL_NO_ERROR) {}
            if (shaderFallback || lut.size != CamLut.BYTES) {
                // 尺寸不符时绝不标记 lutReady：采样不完整 3D 纹理在部分 GPU 上会整帧发黑。
                if (lut.size != CamLut.BYTES) {
                    Diagnostics.log("cam", "LUT 字节数不符：${lut.size} != ${CamLut.BYTES}，跳过")
                }
                lutReady = false
                return
            }
            if (lutTex == 0) {
                val ids = IntArray(1)
                GLES30.glGenTextures(1, ids, 0)
                lutTex = ids[0]
            }
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
            val n = CamLut.N
            val buf = ByteBuffer.allocateDirect(lut.size).order(ByteOrder.nativeOrder())
            buf.put(lut).position(0)
            GLES30.glTexImage3D(
                GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, n, n, n, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf
            )
            val err = GLES30.glGetError()
            if (err != GLES30.GL_NO_ERROR) {
                Diagnostics.log("cam", "3D LUT 上传失败：glError=$err")
                lutReady = false
            } else {
                lutReady = true
            }
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES30.glClearColor(0f, 0f, 0f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            val st = tex ?: return
            if (prog == 0) return
            try {
                st.updateTexImage()
                st.getTransformMatrix(stMatrix)
            } catch (t: Throwable) {
                // 这里过去是静默 return：`updateTexImage` 抛一次就整屏黑，日志里一个字都没有。
                // 取帧失败按帧计，前三次与之后每 120 次记一条，别把日志冲爆也不至于查不到。
                if (readFails < 3 || readFails % 120 == 0) {
                    Diagnostics.log("cam", "取景取帧失败（第 ${readFails + 1} 次）：" +
                        "${t.javaClass.simpleName} ${t.message ?: ""}")
                }
                readFails++
                return
            }
            System.arraycopy(stMatrix, 0, matrixCopy, 0, 16)

            // ---- 取景旋转 ----
            //
            // 只有两条算式，其余一律不加：
            //   后摄：顺时针转 (传感器安装角 − 机身姿态)
            //   前摄：顺时针转 (传感器安装角 + 机身姿态)，镜像在**旋转之后**做
            // 这两条是 Camera2 的通用解，它只有一个前提：传进来的 `displayRotation`
            // 必须是**机身真实的姿态**。
            //
            // 前几版都栽在这个前提上，而且每次栽法不同：
            //   · r85 把 sensor 安装角漏在着色器外，竖持少转 90°；
            //   · r86 为了防"锁屏窗口里 display.rotation 报错"，又加了一道
            //     "旋转结果必须和取景窗同向"的兜底 —— 那道兜底会把一个正确的 90°
            //     强行拧成 0°/180°（横窗只认这两个），于是画面整幅侧躺。
            // 现在兜底删掉，姿态改由重力传感器给（见 CameraScreen 的 DevicePosture）。
            // 姿态对了，`swapped` 自然对，裁切也就自然对 —— 不需要再猜。
            //
            // 镜像的位置也有讲究：屏幕上的镜像是在**画面坐标系**里翻 x，
            // 所以它必须排在旋转之后。排在前面的话，转了 90° 就会变成上下翻转。
            // 前摄与后摄**用同一条算式**。屏幕上的镜像在旋转之后做（见片元着色器），
            // 而镜像本身就是一个 180° 的"手性翻转"——它会把 `sensor + display` 这条
            // 教科书式给换成 `sensor − display`。真机上的证据很直接：前置只开镜像时
            // 画面是上下倒的，再补 180° 才对。所以这里不再给前摄单独一套加减号。
            val base = ((sensorOrientation - displayRotation) % 360 + 360) % 360
            // 画面"应该"被转的角度（含用户校正）。
            val want = ((base + calibration) % 360 + 360) % 360

            // ---- HAL 自己转过的角度 ----
            //
            // `uST` 是 HAL 给的"屏幕坐标 → 缓冲纹理坐标"映射，多数机器是纯平移，
            // 但**有些 HAL 会先把画面转正再交出来** —— 那个 90°/270° 已经在矩阵里了。
            //
            // 这里踩了整整三轮坑，根因是一个符号：这个矩阵映射的方向是
            // **屏幕 → 纹理**，所以从它 2×2 里读出来的角度是**旋转的反向值**。
            // 上一版按"减去"处理，等于把 HAL 已经转过的角度又抵消成反方向，
            // 净效果正好差 180° —— 用户看到的就是"要手动校正 180° 才正"。
            // 真机日志对齐过：传感器=90 姿态=90 HAL=270 → 转 90° 是倒的，
            // 校正 180（即转 270°）才正；也就是说必须 **加上** 这个角度。
            val stDeg = when {
                abs(stMatrix[1]) > 0.7f -> if (stMatrix[1] > 0f) 90 else 270
                abs(stMatrix[4]) > 0.7f -> if (stMatrix[4] > 0f) 270 else 90
                else -> 0
            }
            // ---- 采样要额外转多少（r139 / r141） ----
            //
            //  **坑一：安装角被算两遍（只在前摄暴露）。**
            //   `want` = 安装角 − 姿态，`stDeg` 是 HAL 预旋转过的角度。旧式
            //   `total = want + stDeg`：后摄（安装角 90、HAL 270）正好抵消成 0°，
            //   前摄（安装角 270、HAL 同样 270）却得到 180° —— 画面上下颠倒。
            //   真机日志摆在那儿：
            //     后摄 传感器=90  姿态=0 HAL=270 → 转 0°   正
            //     前摄 传感器=270 姿态=0 HAL=270 → 转 180° 倒
            //   HAL 给的预旋转是**同一份**（两颗镜头 ST 都是 [0,-1,-1,0]），它已经把
            //   画面摆到"屏幕朝上"了，再叠加安装角等于算两次。
            //
            //  **坑二：姿态根本不该进这一步（r140 的错，r141 改回）。**
            //   r139 先按 `−姿态`、r140 又按 `+姿态` 去"抵消机身转动"，两次都不对 ——
            //   因为相机页是**锁竖屏**的：整个界面不跟着机身转，取景画面一旦自己转，
            //   用户看到的就是"我横过来，画面反而变竖了"。相机要的是**所见即所得**：
            //   机身转多少，画面跟着屏幕一起转多少，人自己也转过去了，看上去才是正的。
            //   所以这里只留用户的手动校正，姿态一个字节都不进采样矩阵。
            //
            //   · HAL 预旋转过（stDeg != 0）→ total = 校正。
            //   · HAL 没预旋转（纯平移的机器）→ 老实算 安装角 − 姿态 + 校正。
            val total = if (stDeg != 0) {
                ((calibration % 360) + 360) % 360
            } else {
                ((want + stDeg) % 360 + 360) % 360
            }
            // 裁切方向看的是**画面实际被摆到什么方向**：HAL 的预旋转也算在内。
            // 只按 `want` 判断的话，横持时 want 是偶数、实际净旋转是奇数，
            // 裁切就会按"横画面"去切一幅竖的 —— 画面被切窄成一条。
            val swapped = ((stDeg + total) % 180) != 0
            if (total != lastTotal) {
                lastTotal = total
                Diagnostics.log(
                    "cam",
                    "取景旋转 传感器=$sensorOrientation 姿态=$displayRotation 校正=$calibration " +
                        "HAL=${stDeg}° ST=[${fmt2(stMatrix[0])},${fmt2(stMatrix[1])}," +
                        "${fmt2(stMatrix[4])},${fmt2(stMatrix[5])}] → 转 $total° " +
                        "取景窗=${if (viewH > viewW) "竖" else "横"} buf=${bufW}x$bufH " +
                        "裁切=${if (swapped) "竖" else "横"}",
                )
            }
            val imgAspect = if (swapped) bufH.toFloat() / bufW else bufW.toFloat() / bufH
            val viewAspect = viewW.toFloat() / viewH

            // center-crop：只等比放大，宽高比一个字都不动
            cropX = if (imgAspect > viewAspect) viewAspect / imgAspect else 1f
            cropY = if (imgAspect > viewAspect) 1f else imgAspect / viewAspect

            // 采样坐标转 +total 度（y 向上坐标系里逆时针为正）= 画面顺时针转 total 度。
            val phi = Math.toRadians(total.toDouble())
            val cs = Math.cos(phi).toFloat()
            val sn = Math.sin(phi).toFloat()
            calMat = floatArrayOf(cs, sn, -sn, cs)

            GLES30.glUseProgram(prog)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            GLES30.glUniform1i(uSrc, 0)
            GLES30.glUniformMatrix4fv(uST, 1, false, stMatrix, 0)
            GLES30.glUniformMatrix2fv(uCal, 1, false, calMat, 0)
            GLES30.glUniform2f(uCrop, cropX, cropY)
            GLES30.glUniform2f(uView, viewW.toFloat(), viewH.toFloat())
            GLES30.glUniform2f(uInv, 1f / bufW, 1f / bufH)
            GLES30.glUniform1f(uMirror, if (mirror) 1f else 0f)
            GLES30.glUniform1f(uMix, if (lutReady) mix.coerceIn(0f, 1f) else 0f)
            GLES30.glUniform1f(uGrain, grain.coerceIn(0f, 0.2f))
            GLES30.glUniform1f(uCoupler, couplers.coerceIn(0f, 2f))
            GLES30.glUniform1f(uRichLoc, rich.coerceIn(0f, 1f))
            GLES30.glUniform1f(uHal, halation.coerceIn(0f, 1f))
            GLES30.glUniform1f(uGlow, glow.coerceIn(0f, 1f))
            GLES30.glUniform1f(uVig, vignette.coerceIn(0f, 1f))
            GLES30.glUniform1f(uSeed, (System.nanoTime() % 100000L).toFloat())
            GLES30.glUniform1f(uPeak, if (focusPeak) 1f else 0f)
            val dm = dcp
            GLES30.glUniformMatrix3fv(uDcp, 1, false,
                dm ?: floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), 0)
            GLES30.glUniform1f(uDcpMix, if (dm != null) 1f else 0f)

            if (lutReady && lutTex != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex)
                GLES30.glUniform1i(uLut, 1)
            }

            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            checkGl("draw")

            histCb?.let { cb ->
                histCb = null
                readHistogram()?.let { bins -> post { cb(bins) } }
            }

            captureCb?.let { cb ->
                captureCb = null
                cb(readBackBuffer())
            }
            checkGl("frameEnd")
        }

        private var glErrCount = 0
        private fun checkGl(step: String) {
            val e = GLES30.glGetError()
            if (e != GLES30.GL_NO_ERROR) {
                if (glErrCount < 4 || glErrCount % 120 == 0) {
                    Diagnostics.log("cam", "GL 错误 $step：0x${e.toString(16)} 第${glErrCount + 1}次 prog=$prog lutReady=$lutReady")
                }
                glErrCount++
            }
        }
    }

    private companion object {

        const val HIST_W = 32
        const val HIST_H = 18
        const val HIST_BINS = 24

        /** 日志里只留两位小数：0.00 / -1.00 / 0.71 足够判断这个矩阵是旋转还是纯平移。 */
        fun fmt2(v: Float): String = String.format(java.util.Locale.US, "%.2f", v)

        const val VERT = """#version 300 es
void main() {
    vec2 p[4] = vec2[4](vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(-1.0, 1.0), vec2(1.0, 1.0));
    gl_Position = vec4(p[gl_VertexID], 0.0, 1.0);
}
"""

        /**
     * 采样链只有四步，顺序不能动：
     *
     *   屏幕坐标 → 等比裁切 → 旋转 → （前摄镜像）→ stMatrix → 采样
         *
         * 任何一步被"优化"掉，画面就会翻或变形 —— 这正是上一版的两个症状。
         * 光晕/眩光必须在查表**之前**（它们是乳剂层里的横向散射，也参与显影）。
         */
        const val FRAG = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
precision highp sampler3D;

uniform samplerExternalOES uSrc;
uniform sampler3D uLut;
uniform mat4 uST;
uniform mat2 uCal;
uniform vec2 uCrop;
uniform vec2 uView;
uniform vec2 uInv;
uniform float uMirror;
uniform float uMix;
uniform float uGrain;
uniform float uCouplers;
uniform float uRich;
uniform float uHalation;
uniform float uGlow;
uniform float uVignette;
uniform float uSeed;
uniform float uPeak;
uniform mat3 uDcp;
uniform float uDcpMix;

out vec4 fragColor;

float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }

/*
 * 颗粒场。
 *
 * 真实乳剂的卤化银晶体尺寸是长尾分布，显影后的团簇因此有大有小、疏密不均。
 * 所以这里做两件事：
 *
 *  1. 用 `-log(u)` 把均匀分布拉成指数分布 —— 对数正态的骨架，长尾；
 *  2. **三个尺度**叠加：1 像素（单个晶体的大小）、2 像素（团簇）、4 像素（一团
 *     一团的疏密不均）。三层都要，少一层就只剩"细砂纸"或者只剩"云斑"。
 *
 * r92 为了照顾移动 GPU 的填充率，把它压成了"两个尺度混成一个值 + 一次通道扰动"，
 * 结果是细的那层方差被摊薄，颗粒变淡、变平 —— 用户看到的就是"降了效果"。
 * 这一次不再压缩：三个尺度都在，三个通道各自独立（彩色负片三层乳剂分别结晶）。
 *
 * 代价靠换哈希函数抵回来：`sin(dot())` 在移动 GPU 上是很贵的指令，这里改成整数
 * 位运算哈希（PCG 的变体），四个整数指令一次，比一次 sin 还便宜，质量反而更好
 * （sin 哈希在大的坐标值上会退化成明显的条纹）。
 */
uint hashU(uint x) {
    x ^= x >> 16; x *= 0x7feb352du;
    x ^= x >> 15; x *= 0x846ca68bu;
    x ^= x >> 16;
    return x;
}

/* 一格的均匀随机数。ch 区分三个通道，让三层乳剂各结各的晶。 */
float rnd(vec2 p, int ch) {
    ivec2 q = ivec2(floor(p));
    uint h = hashU(uint(q.x) * 1597334677u ^ hashU(uint(q.y) * 3812015801u ^ uint(ch) * 2654435761u));
    return float(h) * (1.0 / 4294967295.0);
}

/* 单个尺度的长尾场：指数分布，均值 1、长尾到 8 以上。 */
float grainOct(vec2 p, int ch) {
    return -log(max(rnd(p, ch), 1e-4));
}

/* 三尺度叠加：0.52 细 / 0.31 中 / 0.17 粗。权重按"粗的方差大"配，别让粗尺度压掉质感。 */
float grainField(vec2 p, int ch) {
    return grainOct(p, ch) * 0.52
         + grainOct(p * 0.5 + 31.7, ch + 1) * 0.31
         + grainOct(p * 0.25 + 71.3, ch + 2) * 0.17;
}

/*
 * 质量守恒的颗粒偏差：场值减掉 4 邻域均值。
 *
 * 为什么要减：乘性噪声若不去均值，整幅画面的平均密度会被抬高一截 —— 高光先糊，
 * 暗部再蒙一层灰，看起来就是"脏"。减掉局部均值之后，颗粒只重新分配密度、
 * 不改变局部平均，这正是 spektrafilm 里 mass-conserving grain 的做法。
 *
 * 邻域取 1 像素（不是 1.7）：细尺度是最容易被平均掉的一层，采样点离得远了，
 * 减均值就等于只减掉了粗尺度，细颗粒照样抬密度。
 */
float grainDev(vec2 p, int ch) {
    float g0 = grainField(p, ch);
    float gm = 0.25 * (
        grainField(p + vec2(1.0, 0.0), ch) + grainField(p - vec2(1.0, 0.0), ch) +
        grainField(p + vec2(0.0, 1.0), ch) + grainField(p - vec2(0.0, 1.0), ch));
    return g0 - gm;
}

/*
 * 逐通道的色度颗粒：只取最细那一层。
 *
 * 三层乳剂各自结晶，所以红绿蓝的颗粒图案不该完全一样；但它们也不能各走各的 ——
 * 三个通道完全独立就变成彩色雪花。取最细一层、再和公共成分按比例混合，得到的是
 * "同一片颗粒里带一点点色差"，这才是彩色负片的样子。
 *
 * 只做一个尺度是省算力：色度那点差异肉眼分辨不出粗细，但亮度那层必须是三层。
 */
float grainDevFine(vec2 p, int ch) {
    float g0 = grainOct(p, ch);
    float gm = 0.25 * (
        grainOct(p + vec2(1.0, 0.0), ch) + grainOct(p - vec2(1.0, 0.0), ch) +
        grainOct(p + vec2(0.0, 1.0), ch) + grainOct(p - vec2(0.0, 1.0), ch));
    return g0 - gm;
}

void main() {
    // gl_FragCoord 原点在左下（y 向上），SurfaceTexture 的变换矩阵也按 y 向上约定。
    // 所以这里**一次翻转都不做**：屏幕上方 → t.y = 1 → 矩阵给出缓冲的上边缘。
    // r77 在这里加过一次 `-q.y`，结果整幅画面上下翻转、自拍还叠上镜像，看着就是
    // "上下左右全反" —— 那一次的教训：这条链上任何一次多余翻转都会翻倍成 180°。
    vec2 s = gl_FragCoord.xy / uView * 2.0 - 1.0;
    vec2 p = s * uCrop;
    vec2 q = uCal * p;
    // 镜像在**旋转之后**：屏幕上的镜像永远是"左右翻"，与画面转了多少度无关。
    // 写在旋转之前就成了"先在底片上翻 x 再转" —— 转 90° 之后那次翻变成了上下翻。
    q.x = mix(q.x, -q.x, uMirror);

    vec2 t = q * 0.5 + 0.5;
    vec2 uv = (uST * vec4(t, 0.0, 1.0)).xy;

    vec3 rawBase = texture(uSrc, uv).rgb;
    vec3 base = mix(rawBase, clamp(uDcp * rawBase, 0.0, 1.0), uDcpMix);

    vec3 spill = vec3(0.0);
    if (uHalation > 0.001 || uGlow > 0.001) {
        vec2 r1 = uInv * 7.0;
        vec2 r2 = uInv * 26.0;
        vec3 near = texture(uSrc, uv + vec2( r1.x, 0.0)).rgb
                  + texture(uSrc, uv + vec2(-r1.x, 0.0)).rgb
                  + texture(uSrc, uv + vec2(0.0,  r1.y)).rgb
                  + texture(uSrc, uv + vec2(0.0, -r1.y)).rgb;
        near *= 0.25;
        vec3 far = texture(uSrc, uv + vec2( r2.x, 0.0)).rgb
                 + texture(uSrc, uv + vec2(-r2.x, 0.0)).rgb
                 + texture(uSrc, uv + vec2(0.0,  r2.y)).rgb
                 + texture(uSrc, uv + vec2(0.0, -r2.y)).rgb;
        far *= 0.25;
        float hn = smoothstep(0.55, 1.0, luma(near));
        float hf = smoothstep(0.72, 1.05, luma(far));
        spill += near * hn * uHalation * vec3(1.0, 0.42, 0.22);
        spill += far  * hf * uGlow * vec3(1.0, 0.82, 0.60);
    }
    vec3 lit = base + spill;

    vec3 c = lit;
    if (uMix > 0.001) {
        c = mix(lit, texture(uLut, clamp(lit, 0.0, 1.0)).rgb, uMix);
    }

    /*
     * DIR 成色剂（逐像素的那一半）。
     *
     * 显影时释放的抑制剂与局部密度成正比，可用 Langmuir 吸附描述：d / (d + K)。
     * 它抑制邻层继续显影，宏观效果是**色纯度上升、中间调分离度变大**，而高光与
     * 暗部几乎不动 —— 这也是为什么胶片的饱和不是"整体加饱和度"。
     *
     * 空间扩散那一半（抑制剂横向走动）取景器里做不了，色立方里也做不了（一个像素
     * 的输出取决于邻居）。成片由引擎真算，这里只补逐像素项，让取景器和成片的
     * 色彩分离度不至于差一截。幅度刻意保守：0.18 的色度增益在中间调约合 6%。
     */
    float cc = uCouplers * uMix;   // 「取景滤镜」关掉时整条胶片链都不该留痕
    if (cc > 0.001) {
        float d = clamp(luma(c), 0.0, 1.0);
        float inhib = d / (d + 0.35);
        float l = luma(c);
        c = mix(vec3(l), c, 1.0 + 0.18 * cc * inhib);
        c += (c - 0.5) * (0.05 * cc * inhib);
    }

    if (uGrain > 0.0005) {
        /*
         * 坐标加一次固定偏移：颗粒是**这颗乳剂**的，不该跟着屏幕像素走 ——
         * 否则每张照片的颗粒图案都一模一样，一看就是贴上去的纹理。
         */
        vec2 g = gl_FragCoord.xy + vec2(mod(uSeed, 97.0), mod(uSeed * 1.7, 89.0));
        float d = clamp(luma(c), 0.0, 1.0);
        /*
         * RMS 颗粒度曲线：真实乳剂在 1/3～2/3 密度之间最粗，两端收敛。抛物线
         * 4d(1-d) 的峰值太尖，指数 0.65 把它压成平顶，更接近实测的 RMS 曲线。
         */
        float amp = pow(max(4.0 * d * (1.0 - d), 0.0), 0.65);
        float k = 0.62 * uGrain * (0.28 + amp);
        float dl = grainDev(g, 9);                 // 公共（亮度）成分，三个尺度的质量守恒
        vec3 chroma = vec3(
            grainDevFine(g, 0),
            grainDevFine(g, 1),
            grainDevFine(g, 2)) - vec3(dl);
        c *= 1.0 + (vec3(dl) + chroma * 0.45) * k;
    }

    // r171.4 方案2：「完整 LUT」的静态胶片味。LUT 烘不进空间效果，
    // 这里用逐像素的伪空间项补：亮处向邻域溢出（伪光晕）+ 更强的色纯度 + S 曲线。
    if (uRich > 0.001) {
        float l = luma(c);
        // 伪光晕：高光在暗部一侧的暖色溢出，位置相关但只需当前像素的亮度，
        // 可在片元着色器里逐像素算 —— 比真卷积便宜几个数量级。
        float hi = smoothstep(0.55, 0.95, l);
        vec2 fromCenter = p - vec2(0.5);
        float spillMask = smoothstep(0.12, 0.75, length(fromCenter));
        c += vec3(0.16, 0.085, 0.035) * hi * spillMask * (1.0 - l) * uRich;
        // 色纯度（DIR couplers 的静态近似）
        float inhib = l / (l + 0.32);
        c = mix(vec3(l), c, 1.0 + 0.42 * uRich * inhib);
        // 轻微的胶片 S 曲线：暗部压一点、亮部提一点，中段保持。
        c = clamp((c - 0.5) * (1.0 + 0.14 * uRich) + 0.5, 0.0, 1.0);
    }

    // 峰值对焦：照搬 PhotonCamera 1.17.1.1 / Shaders.FRAGMENT_SHADER_FOCUS_PEAKING。
    // 3x3 Sobel 求亮度边缘，smoothstep(threshold, threshold*1.5) 出合焦掩膜。
    // 之前用的两点差分会把平坦色块误判成"合焦"，Sobel 的 8 邻域才是验证过的写法。
    if (uPeak > 0.5) {
        vec2 px = uInv * 1.5;
        float l00 = luma(texture(uSrc, uv + vec2(-px.x, -px.y)).rgb);
        float l10 = luma(texture(uSrc, uv + vec2( 0.0, -px.y)).rgb);
        float l20 = luma(texture(uSrc, uv + vec2( px.x, -px.y)).rgb);
        float l01 = luma(texture(uSrc, uv + vec2(-px.x,  0.0)).rgb);
        float l21 = luma(texture(uSrc, uv + vec2( px.x,  0.0)).rgb);
        float l02 = luma(texture(uSrc, uv + vec2(-px.x,  px.y)).rgb);
        float l12 = luma(texture(uSrc, uv + vec2( 0.0,  px.y)).rgb);
        float l22 = luma(texture(uSrc, uv + vec2( px.x,  px.y)).rgb);
        float gx = l00 + 2.0 * l01 + l02 - l20 - 2.0 * l21 - l22;
        float gy = l00 + 2.0 * l10 + l20 - l02 - 2.0 * l12 - l22;
        float edge = sqrt(gx * gx + gy * gy);
        float peakFactor = smoothstep(0.10, 0.15, edge);
        c = mix(c, vec3(0.08, 0.86, 0.52), peakFactor * 0.9);
    }

    if (uVignette > 0.0005) {
        c *= 1.0 - uVignette * dot(p, p) * 0.42;
    }

    fragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""

        /** 无 3D LUT 的保底片元着色器：只去掉 sampler3D，其余胶片味链路与主版逐行一致。 */
        private val FRAG_PLAIN = FRAG
            .replace("precision highp sampler3D;\n", "")
            .replace("uniform sampler3D uLut;\n", "")
            .replace("texture(uLut, clamp(lit, 0.0, 1.0)).rgb", "lit")

        fun buildProgram(vs: String, fs: String): Int {
            val v = compile(GLES30.GL_VERTEX_SHADER, vs)
            val f = compile(GLES30.GL_FRAGMENT_SHADER, fs)
            if (v == 0 || f == 0) {
                if (v != 0) GLES30.glDeleteShader(v)
                if (f != 0) GLES30.glDeleteShader(f)
                return 0
            }
            val p = GLES30.glCreateProgram()
            GLES30.glAttachShader(p, v)
            GLES30.glAttachShader(p, f)
            GLES30.glLinkProgram(p)
            val ok = IntArray(1)
            GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) {
                Diagnostics.log("cam", "取景器着色器链接失败：${GLES30.glGetProgramInfoLog(p)}")
                GLES30.glDeleteProgram(p)
                GLES30.glDeleteShader(v)
                GLES30.glDeleteShader(f)
                return 0
            }
            GLES30.glDeleteShader(v)
            GLES30.glDeleteShader(f)
            return p
        }

        fun compile(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, src)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) {
                Diagnostics.log("cam", "取景器着色器编译失败：${GLES30.glGetShaderInfoLog(s)}")
                GLES30.glDeleteShader(s)
                return 0
            }
            return s
        }
    }
}
