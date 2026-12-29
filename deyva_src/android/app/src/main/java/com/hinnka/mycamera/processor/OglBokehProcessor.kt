package com.hinnka.mycamera.processor

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.opengl.GLUtils
import com.hinnka.mycamera.lut.GlUtils
import com.hinnka.mycamera.lut.Shaders
import com.hinnka.mycamera.utils.PLog
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 离屏光学虚化（JBU 上采样 → 深度锐化 → PSF splatting → 全分辨率锐利回贴）。
 *
 * r171.9.107 稳定性改造：
 * 1. 复用同一个 EGL 上下文与 4 套 program，不再每次 applyBokeh 都 eglInitialize /
 *    eglTerminate（反复销毁重建 GL 上下文会把 Adreno 打丢，导出时表现成 VkResult -4）。
 * 2. 640 采样的 PSF 只在受控工作分辨率（长边 ≤ 1600、总像素 ≤ 2.0 MP）上跑，
 *    避免 4096×3072 × 640 ≈ 80 亿次纹理采样触发 GPU TDR。
 * 3. 最后用一个全分辨率合成 pass 把焦点主体按原生像素贴回，只有失焦区取虚化结果，
 *    因此降采样不影响主体清晰度。
 */
class OglBokehProcessor {
    companion object {
        private const val TAG = "OglBokehProcessor"
        private const val MAX_BOKEH_PX = 2_000_000
        private const val MAX_BOKEH_EDGE = 1600
    }

    private var blendProgramId = 0
    private var bokehProgramId = 0
    private var jbuUpsampleProgramId = 0
    private var depthSharpenProgramId = 0
    private var vertexBufferId = 0
    private var texCoordBufferId = 0
    private var indexBufferId = 0

    private var eglDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface = EGL14.EGL_NO_SURFACE

    private var initialized = false

    fun applyBokeh(
        originalImage: Bitmap,
        lowResDepthMap: Bitmap,
        focusX: Float,
        focusY: Float,
        aperture: Float
    ): Bitmap? {
        val fullW = originalImage.width
        val fullH = originalImage.height
        val scale = min(
            1.0,
            min(
                MAX_BOKEH_EDGE.toDouble() / max(fullW, fullH),
                sqrt(MAX_BOKEH_PX.toDouble() / (fullW.toDouble() * fullH))
            )
        )
        val w = max(1, (fullW * scale).roundToInt())
        val h = max(1, (fullH * scale).roundToInt())
        val workBitmap = if (w == fullW && h == fullH) {
            originalImage
        } else {
            Bitmap.createScaledBitmap(originalImage, w, h, true)
        }

        var inputTex = 0
        var workBlurTex = 0
        var sharpTex = 0
        var lowResDepthTex = 0
        var highResDepthTex = 0
        var refinedDepthTex = 0
        var outputTex = 0
        var fbo = 0
        try {
            if (!ensureGL()) {
                PLog.e(TAG, "EGL/GL init failed")
                return null
            }
            val maxBlurRadius = w.toFloat() / 45.0f
            val focusDepth = sampleDepth(lowResDepthMap, focusX, focusY)

            inputTex = createTexture(workBitmap, mipmap = true)
            lowResDepthTex = createTexture(lowResDepthMap, mipmap = false)
            val fbos = IntArray(1)
            GLES30.glGenFramebuffers(1, fbos, 0)
            fbo = fbos[0]

            // Step 1: JBU Upsample (Generate High-Res Refined Depth)
            highResDepthTex = createEmptyTexture(w, h, GLES30.GL_R8, GLES30.GL_RED)
            bindTarget(fbo, highResDepthTex, w, h)
            GLES30.glUseProgram(jbuUpsampleProgramId)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lowResDepthTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(jbuUpsampleProgramId, "uLowResDepth"), 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(jbuUpsampleProgramId, "uHighResGuide"), 1)
            GLES30.glUniform2f(
                GLES30.glGetUniformLocation(jbuUpsampleProgramId, "uLowResTexelSize"),
                1.0f / lowResDepthMap.width, 1.0f / lowResDepthMap.height
            )
            drawQuad(jbuUpsampleProgramId)

            // Step 2: Depth Edge Sharpening
            refinedDepthTex = createEmptyTexture(w, h, GLES30.GL_R8, GLES30.GL_RED)
            bindTarget(fbo, refinedDepthTex, w, h)
            GLES30.glUseProgram(depthSharpenProgramId)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, highResDepthTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(depthSharpenProgramId, "uDepthTexture"), 0)
            GLES30.glUniform2f(
                GLES30.glGetUniformLocation(depthSharpenProgramId, "uTexelSize"),
                1.0f / w.toFloat(), 1.0f / h.toFloat()
            )
            drawQuad(depthSharpenProgramId)

            // Step 3: PSF splatting on the bounded working resolution
            workBlurTex = createEmptyTexture(w, h, GLES30.GL_RGBA, GLES30.GL_RGBA)
            bindTarget(fbo, workBlurTex, w, h)
            GLES30.glUseProgram(bokehProgramId)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(bokehProgramId, "uInputTexture"), 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, refinedDepthTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(bokehProgramId, "uDepthTexture"), 1)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(bokehProgramId, "uMaxBlurRadius"), maxBlurRadius)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(bokehProgramId, "uAperture"), aperture)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(bokehProgramId, "uFocusDepth"), focusDepth)
            GLES30.glUniform2f(
                GLES30.glGetUniformLocation(bokehProgramId, "uTexelSize"),
                1.0f / w.toFloat(), 1.0f / h.toFloat()
            )
            val identity = FloatArray(16)
            android.opengl.Matrix.setIdentityM(identity, 0)
            GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(bokehProgramId, "uDepthMatrix"), 1, false, identity, 0)
            drawQuad(bokehProgramId)

            // Step 4: 全分辨率回贴，焦点主体保留原生清晰度。
            // 混合掩码必须用 Step 2 的 refinedDepthTex（JBU 引导上采样 + 边缘锐化），
            // 与 Step 3 的虚化同源；之前误用 lowResDepthTex，等于按 256/518 的粗深度
            // 双线性放大去切主体边缘，导致"抠图边缘糊、细节跟不上"。
            sharpTex = createTexture(originalImage, mipmap = false)
            outputTex = createEmptyTexture(fullW, fullH, GLES30.GL_RGBA, GLES30.GL_RGBA)
            bindTarget(fbo, outputTex, fullW, fullH)
            GLES30.glUseProgram(blendProgramId)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sharpTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(blendProgramId, "uSharpTexture"), 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, workBlurTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(blendProgramId, "uBlurTexture"), 1)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, refinedDepthTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(blendProgramId, "uDepthTexture"), 2)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(blendProgramId, "uFocusDepth"), focusDepth)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(blendProgramId, "uAperture"), aperture)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(blendProgramId, "uMaxBlurRadius"), maxBlurRadius)
            drawQuad(blendProgramId)
            GLES30.glFinish()

            val resultBitmap = Bitmap.createBitmap(
                fullW, fullH, Bitmap.Config.ARGB_8888, false,
                originalImage.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
            )
            val buffer = java.nio.ByteBuffer.allocateDirect(fullW * fullH * 4)
            GLES30.glReadPixels(0, 0, fullW, fullH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buffer)
            resultBitmap.copyPixelsFromBuffer(buffer)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            return resultBitmap
        } catch (e: Exception) {
            PLog.e(TAG, "Error applying OGL Bokeh: ${e.message}")
            // 上下文可能已被系统回收，下次调用重新建
            releaseGL()
            return null
        } finally {
            if (inputTex != 0) GLES30.glDeleteTextures(1, intArrayOf(inputTex), 0)
            if (workBlurTex != 0) GLES30.glDeleteTextures(1, intArrayOf(workBlurTex), 0)
            if (sharpTex != 0) GLES30.glDeleteTextures(1, intArrayOf(sharpTex), 0)
            if (lowResDepthTex != 0) GLES30.glDeleteTextures(1, intArrayOf(lowResDepthTex), 0)
            if (highResDepthTex != 0) GLES30.glDeleteTextures(1, intArrayOf(highResDepthTex), 0)
            if (refinedDepthTex != 0) GLES30.glDeleteTextures(1, intArrayOf(refinedDepthTex), 0)
            if (outputTex != 0) GLES30.glDeleteTextures(1, intArrayOf(outputTex), 0)
            if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            if (workBitmap !== originalImage && !workBitmap.isRecycled) workBitmap.recycle()
        }
    }

    private fun bindTarget(fbo: Int, tex: Int, w: Int, h: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    private fun createEmptyTexture(w: Int, h: Int, internalFormat: Int, format: Int): Int {
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFormat, w, h, 0, format, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return tex[0]
    }

    private fun sampleDepth(depthMap: Bitmap, x: Float, y: Float): Float {
        val px = (x * (depthMap.width - 1)).toInt().coerceIn(0, depthMap.width - 1)
        val py = (y * (depthMap.height - 1)).toInt().coerceIn(0, depthMap.height - 1)
        val radius = maxOf((minOf(depthMap.width, depthMap.height) * 0.028f).toInt(), 3)
        val samples = ArrayList<Float>((radius * 2 + 1) * (radius * 2 + 1))

        val xStart = maxOf(px - radius, 0)
        val xEnd = minOf(px + radius, depthMap.width - 1)
        val yStart = maxOf(py - radius, 0)
        val yEnd = minOf(py + radius, depthMap.height - 1)
        for (sampleY in yStart..yEnd) {
            for (sampleX in xStart..xEnd) {
                val color = depthMap.getPixel(sampleX, sampleY)
                samples.add(((color shr 16) and 0xFF) / 255.0f)
            }
        }

        if (samples.isEmpty()) return 0.5f
        samples.sort()
        return samples[samples.size / 2]
    }

    private fun createTexture(bitmap: Bitmap, filterNearest: Boolean = false, mipmap: Boolean = false): Int {
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
        val minFilter = if (filterNearest) GLES30.GL_NEAREST else if (mipmap) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR
        val magFilter = if (filterNearest) GLES30.GL_NEAREST else GLES30.GL_LINEAR
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, minFilter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, magFilter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        if (mipmap) {
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        }
        return tex[0]
    }

    /** 1×1 pbuffer 即可：真正的渲染目标都是 FBO 纹理，尺寸与 pbuffer 无关。 */
    private fun ensureGL(): Boolean {
        for (attempt in 0 until 2) {
            if (initialized) {
                if (EGL14.eglGetCurrentContext() == eglContext) return true
                if (EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return true
                releaseGL()
            }
            if (createGL()) return true
        }
        return false
    }

    private fun createGL(): Boolean {
        releaseGL()
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            releaseGL()
            return false
        }
        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
            numConfigs[0] <= 0 || configs[0] == null
        ) {
            releaseGL()
            return false
        }
        val config = configs[0]!!
        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        val surfaceAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, config, surfaceAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT || eglSurface == EGL14.EGL_NO_SURFACE ||
            !EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        ) {
            releaseGL()
            return false
        }
        initGL()
        initialized = true
        return true
    }

    private fun initGL() {
        val vs = GlUtils.compileShader(GLES30.GL_VERTEX_SHADER, Shaders.SIMPLE_VERTEX_SHADER)
        val fs = GlUtils.compileShader(GLES30.GL_FRAGMENT_SHADER, Shaders.PSF_SPLAT_FRAGMENT_SHADER)
        bokehProgramId = GlUtils.linkProgram(vs, fs)

        val jbuFs = GlUtils.compileShader(GLES30.GL_FRAGMENT_SHADER, Shaders.JBU_UPSAMPLE_FRAGMENT_SHADER)
        jbuUpsampleProgramId = GlUtils.linkProgram(vs, jbuFs)

        val sharpenFs = GlUtils.compileShader(GLES30.GL_FRAGMENT_SHADER, Shaders.DEPTH_SHARPEN_FRAGMENT_SHADER)
        depthSharpenProgramId = GlUtils.linkProgram(vs, sharpenFs)

        val blendFs = GlUtils.compileShader(GLES30.GL_FRAGMENT_SHADER, Shaders.BLEND_SHARP_FRAGMENT_SHADER)
        blendProgramId = GlUtils.linkProgram(vs, blendFs)

        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        GLES30.glDeleteShader(jbuFs)
        GLES30.glDeleteShader(sharpenFs)
        GLES30.glDeleteShader(blendFs)

        vertexBufferId = GlUtils.createBuffer(Shaders.FULL_QUAD_VERTICES)
        texCoordBufferId = GlUtils.createBuffer(Shaders.TEXTURE_COORDS)

        val indexBuffer = java.nio.ByteBuffer.allocateDirect(Shaders.DRAW_ORDER.size * 2)
            .order(java.nio.ByteOrder.nativeOrder())
            .asShortBuffer()
        indexBuffer.put(Shaders.DRAW_ORDER)
        indexBuffer.position(0)
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        indexBufferId = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBufferId)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, Shaders.DRAW_ORDER.size * 2, indexBuffer, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun drawQuad(program: Int) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vertexBufferId)
        val posLoc = GLES30.glGetAttribLocation(program, "aPosition")
        GLES30.glEnableVertexAttribArray(posLoc)
        GLES30.glVertexAttribPointer(posLoc, 2, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, texCoordBufferId)
        val texLoc = GLES30.glGetAttribLocation(program, "aTexCoord")
        GLES30.glEnableVertexAttribArray(texLoc)
        GLES30.glVertexAttribPointer(texLoc, 2, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBufferId)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, 6, GLES30.GL_UNSIGNED_SHORT, 0)

        GLES30.glDisableVertexAttribArray(posLoc)
        GLES30.glDisableVertexAttribArray(texLoc)
    }

    fun releaseGL() {
        initialized = false
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (blendProgramId != 0) GLES30.glDeleteProgram(blendProgramId)
            if (bokehProgramId != 0) GLES30.glDeleteProgram(bokehProgramId)
            if (jbuUpsampleProgramId != 0) GLES30.glDeleteProgram(jbuUpsampleProgramId)
            if (depthSharpenProgramId != 0) GLES30.glDeleteProgram(depthSharpenProgramId)
            if (vertexBufferId != 0) GLES30.glDeleteBuffers(1, intArrayOf(vertexBufferId), 0)
            if (texCoordBufferId != 0) GLES30.glDeleteBuffers(1, intArrayOf(texCoordBufferId), 0)
            if (indexBufferId != 0) GLES30.glDeleteBuffers(1, intArrayOf(indexBufferId), 0)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        blendProgramId = 0
        bokehProgramId = 0
        jbuUpsampleProgramId = 0
        depthSharpenProgramId = 0
        vertexBufferId = 0
        texCoordBufferId = 0
        indexBufferId = 0
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    fun close() = releaseGL()
}
