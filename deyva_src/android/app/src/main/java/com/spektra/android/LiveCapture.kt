package com.spektra.android

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer

/**
 * 真实 Live Photo 采集：把取景器最近的一串帧编码成 MP4，再交给 LiveMovie 封进 JPEG。
 *
 * 不用 MediaRecorder：我们需要的是"按快门前后的帧"，而不是按下之后才开始录。
 * 输入是 CamGl 的抓帧，输出是 H.264/AVC MP4。失败时返回 null，静图照常保存。
 */
object LiveCapture {

    fun encode(frames: List<Bitmap>, fps: Int = 15): ByteArray? {
        if (frames.size < 3) return null
        val first = frames.first()
        val w = first.width and 1.inv()
        val h = first.height and 1.inv()
        if (w <= 0 || h <= 0) return null
        val tmp = File.createTempFile("deyva-live", ".mp4")
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var surface: Surface? = null
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 2_500_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
            muxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()
            var trackIndex = -1
            var pts = 0L
            val stepUs = 1_000_000L / fps

            fun drain(endOfStream: Boolean) {
                while (true) {
                    val idx = codec!!.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (trackIndex < 0) trackIndex = muxer!!.addTrack(codec.outputFormat)
                        }
                        idx >= 0 -> {
                            if (trackIndex >= 0 && bufferInfo.size > 0) {
                                val buf: ByteBuffer = codec.getOutputBuffer(idx) ?: return
                                buf.position(bufferInfo.offset)
                                buf.limit(bufferInfo.offset + bufferInfo.size)
                                muxer!!.writeSampleData(trackIndex, buf, bufferInfo)
                            }
                            codec.releaseOutputBuffer(idx, false)
                        }
                        idx == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                        else -> return
                    }
                    if (endOfStream && bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }

            for (bmp in frames) {
                val canvas = surface!!.lockCanvas(null) ?: break
                canvas.drawBitmap(bmp, null, android.graphics.Rect(0, 0, w, h), null)
                surface.unlockCanvasAndPost(canvas)
                pts += stepUs
                drain(false)
            }
            codec.signalEndOfInputStream()
            drain(true)
            if (trackIndex >= 0) {
                muxer.stop()
                return tmp.readBytes()
            }
            return null
        } catch (t: Throwable) {
            Diagnostics.log("cam", "Live Photo 编码失败：${t.javaClass.simpleName} ${t.message ?: ""}")
            return null
        } finally {
            runCatching { surface?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { muxer?.release() }
            runCatching { tmp.delete() }
        }
    }
}
