package com.videodl.app

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.CancellationException

/**
 * 把下載的聲音（YouTube 的 AAC / Opus）轉成 MP3：系統 MediaCodec 解碼成 PCM，再交給 LAME（libmp3enc.so）編碼。
 * 手機上沒有 ffmpeg，系統也沒有內建 MP3 編碼器，所以自己帶一個。
 */
object Mp3Encoder {
    init { System.loadLibrary("mp3enc") }

    @JvmStatic private external fun nativeInit(rate: Int, channels: Int, kbps: Int): Long
    @JvmStatic private external fun nativeEncode(h: Long, pcm: ShortArray, frames: Int, out: ByteArray): Int
    @JvmStatic private external fun nativeFlush(h: Long, out: ByteArray): Int
    @JvmStatic private external fun nativeClose(h: Long)

    fun convert(input: File, output: File, kbps: Int = 192, isCancelled: () -> Boolean = { false },
                onProgress: (Float) -> Unit = {}) {
        val ex = MediaExtractor()
        ex.setDataSource(input.absolutePath)
        val track = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run { ex.release(); error("檔案裡沒有聲音") }
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()
        var handle = 0L
        var inCh = 2
        var isFloat = false
        var pcm = ShortArray(0)
        var mp3 = ByteArray(16 * 1024)
        val info = MediaCodec.BufferInfo()
        var inEos = false
        var outEos = false
        try {
            output.outputStream().buffered().use { out ->
                while (!outEos) {
                    if (isCancelled()) throw CancellationException("已取消")
                    if (!inEos) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inEos = true
                            } else {
                                codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    if (o < 0) continue
                    if (info.size > 0) {
                        if (handle == 0L) {
                            val of = codec.outputFormat
                            inCh = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                            isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                            handle = nativeInit(of.getInteger(MediaFormat.KEY_SAMPLE_RATE), minOf(inCh, 2), kbps)
                            if (handle == 0L) error("MP3 編碼器啟動失敗")
                        }
                        val outCh = minOf(inCh, 2)
                        val bb = codec.getOutputBuffer(o)!!.apply {
                            position(info.offset); limit(info.offset + info.size)
                        }.slice().order(ByteOrder.nativeOrder())
                        val samples = if (isFloat) info.size / 4 else info.size / 2
                        val frames = samples / inCh
                        if (pcm.size < frames * outCh) pcm = ShortArray(frames * outCh)
                        if (isFloat) {
                            val fb = bb.asFloatBuffer()
                            for (f in 0 until frames) for (c in 0 until outCh) {
                                pcm[f * outCh + c] = (fb.get(f * inCh + c).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                            }
                        } else {
                            val sb = bb.asShortBuffer()
                            if (inCh == outCh) sb.get(pcm, 0, frames * outCh)
                            else for (f in 0 until frames) for (c in 0 until outCh) pcm[f * outCh + c] = sb.get(f * inCh + c)
                        }
                        val cap = frames * 5 / 4 + 7200
                        if (mp3.size < cap) mp3 = ByteArray(cap)
                        val n = nativeEncode(handle, pcm, frames, mp3)
                        if (n < 0) error("MP3 編碼失敗（$n）")
                        out.write(mp3, 0, n)
                        if (durUs > 0) onProgress((info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f))
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outEos = true
                }
                if (handle == 0L) error("沒有讀到聲音資料")
                val n = nativeFlush(handle, mp3)
                if (n > 0) out.write(mp3, 0, n)
            }
        } catch (e: Exception) {
            output.delete()
            throw e
        } finally {
            runCatching { codec.stop() }
            codec.release()
            ex.release()
            if (handle != 0L) nativeClose(handle)
        }
    }
}
