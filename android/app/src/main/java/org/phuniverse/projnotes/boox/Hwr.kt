package org.phuniverse.projnotes.boox

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.MemoryFile
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.FileInputStream

/**
 * Reads handwriting with the Boox's own recognizer: the one its keyboard uses (MyScript, run
 * by Onyx's `ksync` app as `KCommonHwrService`). The strokes go to that app over a binder
 * and the text comes back; nothing leaves the device, and this app still has no network.
 *
 * The interface is undocumented. It was reconstructed from the keyboard (`com.onyx.kime`):
 * `IHWRService` call 1 is `init(HWRInputArgs, reset, callback)`, call 6 is
 * `batchRecognize(fd, callback)`, where the fd is a memory file holding an `HWRInputProto`
 * (protobuf: settings plus every pen point as DOWN/MOVE/UP), and the answer comes to
 * `HWROutputCallback.read(HWROutputArgs)` as JSON with the text in `result.label`. A
 * firmware update may change any of it; then questions simply stay ink only.
 */
class Hwr(private val ctx: Context) {
    companion object {
        private const val TAG = "BooxHwr"
        private const val PKG = "com.onyx.android.ksync"
        private const val CLS = "com.onyx.android.ksync.service.KCommonHwrService"
        private const val SERVICE = "com.onyx.android.sdk.hwr.service.IHWRService"
        private const val CALLBACK = "com.onyx.android.sdk.hwr.service.HWROutputCallback"
        private const val INPUT_DATA = "com.onyx.android.sdk.hwr.bean.HWRInputData"
        private const val INIT = 1
        private const val BATCH = 6
        /** The keyboard's default; MyScript resources for it come with the Boox. */
        const val LANG = "en_US"

        fun available(ctx: Context): Boolean =
            runCatching { ctx.packageManager.getServiceInfo(ComponentName(PKG, CLS), 0); true }.getOrDefault(false)

        /** The text in the recognizer's JSON answer. */
        fun label(json: String): String? = runCatching {
            val o = JSONObject(json)
            val r = o.optJSONObject("result") ?: o
            r.optString("label").takeIf { it.isNotBlank() }
                ?: r.optJSONArray("words")?.let { w -> (0 until w.length()).joinToString("") { w.getJSONObject(it).optString("label") } }
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private val main = Handler(Looper.getMainLooper())
    private var service: IBinder? = null
    private var bound = false
    private var ready = false
    private var closed = false
    /** Work waiting for the service to connect and initialise. */
    private val waiting = ArrayList<() -> Unit>()
    private var seq = 0

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, b: IBinder?) {
            service = b
            init()
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null; ready = false }
    }

    /** Bind and initialise ahead of the first recognition, so it answers at once. */
    fun warm() { whenReady {} }

    /**
     * Recognise [strokes] (view pixels) as one piece of text. [done] runs on the main thread
     * with the text, or null when the recognizer is missing, fails or takes too long.
     */
    fun recognize(strokes: List<Stroke>, done: (String?) -> Unit) {
        if (strokes.isEmpty()) { done(null); return }
        val id = ++seq
        var answered = false
        fun finish(text: String?) { if (!answered) { answered = true; done(text) } }
        main.postDelayed({ if (!answered) Log.w(TAG, "no answer in time ($id)"); finish(null) }, 6000)
        val bytes = proto(strokes)
        whenReady { ok ->
            val b = service
            if (!ok || b == null) { finish(null); return@whenReady }
            val pfd = runCatching { memoryFile(bytes) }.onFailure { Log.w(TAG, "memory file", it) }.getOrNull()
                ?: run { finish(null); return@whenReady }
            val cb = Callback { out ->
                val json = out?.result
                Log.i(TAG, "answer $id: ${json?.take(300)}")
                val text = json?.let { label(it) }
                main.post { finish(text) }
            }
            val data = Parcel.obtain()
            try {
                data.writeInterfaceToken(SERVICE)
                data.writeInt(1)
                pfd.writeToParcel(data, 0)
                data.writeStrongBinder(cb)
                b.transact(BATCH, data, null, IBinder.FLAG_ONEWAY)
            } catch (t: Throwable) {
                Log.w(TAG, "batchRecognize", t); finish(null)
            } finally {
                data.recycle()
                runCatching { pfd.close() }
            }
        }
    }

    fun close() {
        closed = true
        waiting.clear()
        if (bound) runCatching { ctx.unbindService(conn) }
        bound = false; ready = false; service = null
    }

    private fun whenReady(work: (Boolean) -> Unit) {
        if (closed) { work(false); return }
        if (ready) { work(true); return }
        waiting.add { work(ready) }
        if (!bound) {
            bound = runCatching {
                ctx.bindService(Intent().setComponent(ComponentName(PKG, CLS)), conn, Context.BIND_AUTO_CREATE)
            }.onFailure { Log.w(TAG, "bind", it) }.getOrDefault(false)
            if (!bound) flush()
        }
    }

    private fun flush() {
        val w = ArrayList(waiting); waiting.clear()
        w.forEach { it() }
    }

    /** `init`: the same settings the keyboard opens its handwriting box with. */
    private fun init() {
        val b = service ?: return
        val cb = Callback { out ->
            Log.i(TAG, "init answered, recognizer activated: ${out?.activated}")
            main.post { ready = true; flush() }
        }
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE)
            data.writeInt(1)                 // HWRInputArgs follows
            data.writeString(INPUT_DATA)     // its inputData, as Parcel.writeParcelable writes it
            data.writeString(LANG)
            data.writeString("Text")         // contentType
            data.writeString("RECOGNIZER")   // editorType
            data.writeString("Text")         // recognizerType
            data.writeFloat(0f); data.writeFloat(0f)   // view size
            data.writeFloat(0f); data.writeFloat(0f)   // offset
            data.writeByte(0); data.writeByte(0); data.writeByte(0); data.writeByte(0) // gesture, text, shape, incremental
            data.writeString(null)           // its pfd: none
            data.writeInt(0)                 // don't reset a recognizer that is already open
            data.writeStrongBinder(cb)
            b.transact(INIT, data, null, IBinder.FLAG_ONEWAY)
        } catch (t: Throwable) {
            Log.w(TAG, "init", t)
            main.post { flush() }
        } finally {
            data.recycle()
        }
        // an older service may never answer init: go ahead anyway after a while
        main.postDelayed({ if (!ready && service != null) { ready = true; flush() } }, 2500)
    }

    private class Out(val activated: Boolean, val result: String?)

    /** `HWROutputCallback`: one call, `read(HWROutputArgs)`. */
    private class Callback(val onRead: (Out?) -> Unit) : Binder() {
        init { attachInterface(null, CALLBACK) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != 1) return super.onTransact(code, data, reply, flags)
            val out = runCatching {
                data.enforceInterface(CALLBACK)
                if (data.readInt() == 0) null else {
                    @Suppress("DEPRECATION")
                    val pfd = data.readParcelable<ParcelFileDescriptor>(ParcelFileDescriptor::class.java.classLoader)
                    val activated = data.readByte().toInt() != 0
                    data.readByte()          // compileSuccess
                    var result = data.readString()
                    if (result.isNullOrBlank() && pfd != null) result = readAll(pfd)
                    runCatching { pfd?.close() }
                    Out(activated, result)
                }
            }.onFailure { Log.w(TAG, "callback", it) }.getOrNull()
            reply?.writeNoException()
            onRead(out)
            return true
        }

        private fun readAll(pfd: ParcelFileDescriptor): String =
            FileInputStream(pfd.fileDescriptor).use { it.readBytes() }.toString(Charsets.UTF_8).trimEnd('\u0000', '\n')
    }

    /** The input as a memory file, the way the keyboard hands it over. */
    private fun memoryFile(bytes: ByteArray): ParcelFileDescriptor {
        val mf = MemoryFile("hwr", bytes.size)
        try {
            mf.writeBytes(bytes, 0, 0, bytes.size)
            val m = MemoryFile::class.java.getDeclaredMethod("getFileDescriptor").apply { isAccessible = true }
            return ParcelFileDescriptor.dup(m.invoke(mf) as FileDescriptor)
        } finally {
            mf.close()
        }
    }

    /** `HWRInputProto`, written by hand (proto3 wire format; zero values left out). */
    private fun proto(strokes: List<Stroke>): ByteArray {
        val msg = Pb()
        msg.str(1, LANG)
        msg.str(2, "Text")
        msg.str(3, "RECOGNIZER")
        msg.str(4, "Text")
        for (s in strokes) {
            val n = s.pts.size / 3
            for (i in 0 until n) {
                val p = Pb()
                p.float(1, s.pts[3 * i])
                p.float(2, s.pts[3 * i + 1])
                p.sint(3, s.time - (n - 1 - i) * 8L)          // points are ~8 ms apart
                p.float(4, s.pts[3 * i + 2] * 4095f)           // raw pen pressure, as the keyboard sends
                p.sint(5, -1L)                                 // pointerId
                p.enum(6, when (i) { 0 -> 0; n - 1 -> 2; else -> 1 })   // DOWN, UP, MOVE
                // pointerType PEN is 0
                msg.bytes(15, p.toByteArray())
            }
        }
        return msg.toByteArray()
    }

    private class Pb {
        private val out = ByteArrayOutputStream()
        fun toByteArray(): ByteArray = out.toByteArray()
        private fun varint(v: Long) {
            var x = v
            while (x and 0x7FL.inv() != 0L) { out.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7 }
            out.write(x.toInt())
        }
        private fun tag(field: Int, wire: Int) = varint(((field shl 3) or wire).toLong())
        fun str(field: Int, s: String) = bytes(field, s.toByteArray(Charsets.UTF_8))
        fun bytes(field: Int, b: ByteArray) { tag(field, 2); varint(b.size.toLong()); out.write(b) }
        fun float(field: Int, v: Float) {
            if (v == 0f) return
            tag(field, 5)
            val i = java.lang.Float.floatToIntBits(v)
            for (k in 0..3) out.write((i ushr (8 * k)) and 0xFF)
        }
        fun sint(field: Int, v: Long) { if (v == 0L) return; tag(field, 0); varint((v shl 1) xor (v shr 63)) }
        fun enum(field: Int, v: Int) { if (v == 0) return; tag(field, 0); varint(v.toLong()) }
    }
}
