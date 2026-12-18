package com.dataeater.app.ai

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.dataeater.app.chat.ChatMessage
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Optional source-built CPU expert streaming. No local server, network or executable download. */
class StreamedMoeAiEngine internal constructor(
    private val context: Context, private val modelFile: File, private val profile: MoeProfile,
    private val approvedDigest: String? = null,
) : LocalAiEngine {
    constructor(context: Context, modelFile: File) : this(context, modelFile, MoeModel.find(modelFile.name)?.baseline ?: MoeProfile.ADAPTIVE)
    @Volatile internal var lastCounters: Map<String, Number>? = null
        private set
    override val modelName: String get() = Gguf.displayName(modelFile)
    @Volatile private var loadedProfile = profile
    @Volatile private var loadedPlan: Gguf.Plan? = null
    val backendInUse get() = loadedPlan?.let {
        "GGUF · ${it.arch} · CPU · " + when (it.mode) {
            "resident" -> "resident"
            "cached" -> "${it.cache} MiB expert cache"
            else -> "streaming"
        }
    } ?: "Experimental MoE · CPU" + if (loadedProfile.cacheMiB > 0)
        " · ${loadedProfile.cacheMiB} MiB cache" else " · streaming"
    /** Native peak RSS includes file-backed pages; it is not private RAM or total app PSS. */
    @Volatile var nativePeakRssKiB = 0L; private set
    @Volatile internal var successfulLoads = 0
        private set
    private val lock = Mutex()
    private val ids = AtomicLong()
    @Volatile private var child: Process? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var closed = false
    private var events = LinkedBlockingQueue<JSONObject>(128)
    private fun send(value: String) { synchronized(this) { check(!closed); writer!!.apply { write(value); newLine(); flush() } } }
    private fun checkHealth() {
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (Build.VERSION.SDK_INT >= 29) check(power.currentThermalStatus < PowerManager.THERMAL_STATUS_SEVERE) { "The phone needs to cool down. Reload the model when it is cooler." }
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temperature = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        check(temperature < 430) { "The phone needs to cool down. Reload the model when it is cooler." }
    }
    private suspend fun event(process: Process, queue: LinkedBlockingQueue<JSONObject>, deadline: Long): JSONObject {
        var healthAt = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            if (System.nanoTime() >= healthAt) { checkHealth(); healthAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(1) }
            check(System.nanoTime() < deadline) { "The experimental model timed out." }
            queue.poll(200, TimeUnit.MILLISECONDS)?.let {
                nativePeakRssKiB = maxOf(nativePeakRssKiB, it.optLong("peakRssKiB", 0))
                return it
            }
            check(process.isAlive) { "The model stopped unexpectedly. Try closing other apps and reload it." }
        }
    }
    private suspend fun open() {
        check(!closed) { "Model is closed." }
        if (child?.isAlive == true) return
        require(supportedDevice()) { "GGUF needs Android 10+ and an ARM64 CPU with FP16, dot-product and i8mm support." }
        val model = MoeModel.find(modelFile.name)
        val adaptive = profile == MoeProfile.ADAPTIVE
        require(isModel(modelFile) && adaptive == (model == null))
        if (model != null) require(modelFile.length() == model.bytes) { "Wrong file size. Check ${model.filename}." }
        require((model == MoeModel.LFM2) == (profile == MoeProfile.LFM_AUTO || profile == MoeProfile.LFM_STREAM))
        Gguf.checkHeader(modelFile)
        val originalSize = modelFile.length()
        val originalTime = modelFile.lastModified()
        fun currentProfile(): MoeProfile {
            val info = DeviceMemory.read(context)
            val chosen = if (profile == MoeProfile.LFM_AUTO) requireNotNull(model).select(true, info) else profile
            chosen.admit(info)
            return chosen
        }
        checkHealth()
        currentProfile()
        // Verify this exact quantization on every fresh process. Streaming input does not allocate the file in RAM.
        val hash = MessageDigest.getInstance("SHA-256")
        modelFile.inputStream().buffered(1024 * 1024).use { input ->
            val bytes = ByteArray(1024 * 1024)
            while (true) { currentCoroutineContext().ensureActive(); val n = input.read(bytes); if (n < 0) break; hash.update(bytes, 0, n) }
        }
        val digest = hash.digest().joinToString("") { "%02x".format(it) }
        fun checkFile() = check(modelFile.length() == originalSize && modelFile.lastModified() == originalTime) {
            "Model changed during loading. Check the original file."
        }
        checkFile()
        if (model != null) require(digest == model.sha256) { "${model.filename} verification failed. Replace the incomplete or different file." }
        else if (digest != (approvedDigest ?: Gguf.trusted(context, modelFile))) throw GgufReviewRequired(digest)
        val executable = File(context.applicationInfo.nativeLibraryDir, "libdataeater_moe.so")
        require(executable.isFile && executable.canExecute()) { "This build does not include the experimental MoE engine." }
        val queue = LinkedBlockingQueue<JSONObject>(128); events = queue
        checkHealth()
        val selected = currentProfile()
        val budget = DeviceMemory.read(context).availableMegabytes
        val args = mutableListOf(executable.absolutePath, modelFile.canonicalPath, selected.argument)
        if (adaptive) args.add(budget.toString())
        var plan: Gguf.Plan? = null
        val process = ProcessBuilder(args).apply {
            environment()["TMPDIR"] = context.cacheDir.absolutePath
        }.start()
        synchronized(this) { if (closed) { process.destroy(); error("Model is closed.") }; child = process; writer = process.outputStream.bufferedWriter(Charsets.UTF_8) }
        // Discard native diagnostics: never persist prompts, model output or document excerpts in logs.
        Thread({ runCatching { process.errorStream.use { input -> val bytes=ByteArray(8192); while(input.read(bytes)>=0) { /* discarded */ } } } }, "moe-diagnostics").apply { isDaemon=true; start() }
        Thread({
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                    while(true) {
                        val line = StringBuilder()
                        while (true) {
                            val ch = input.read()
                            if (ch < 0) return@use
                            if (ch == 10) break
                            check(line.length < MoeProtocol.MAX_LINE)
                            line.append(ch.toChar())
                        }
                        check(queue.offer(JSONObject(line.toString()), 2, TimeUnit.SECONDS))
                    }
                }
            } catch (_: Exception) { process.destroy() }
        }, "moe-events").apply { isDaemon=true; start() }
        try {
            val deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(5)
            while(true) {
                val value=event(process,queue,deadline)
                when(value.getString("event")) {
                    "plan" -> {
                        check(adaptive && plan == null)
                        plan = Gguf.plan(value, budget)
                    }
                    "loading" -> Unit
                    "ready" -> {
                        val actual = if (selected == MoeProfile.LFM_AUTO && value.getInt("cacheMiB") == 0)
                            MoeProfile.LFM_STREAM else selected
                        check(value.getLong("id") == 0L && value.getInt("context") == MoeProtocol.CONTEXT)
                        checkFile()
                        if (model != null) {
                            actual.verifyReady(value)
                            model.checkRouting(value.getString("arch"), value.getInt("expertsPerLayer"))
                        } else {
                            checkNotNull(plan).verifyReady(value)
                            if (approvedDigest != null) Gguf.remember(context, modelFile, digest)
                        }
                        loadedPlan = plan
                        loadedProfile = actual
                        successfulLoads++
                        return
                    }
                    else -> error(value.optString("message", "Could not open the model."))
                }
            }
        } catch (problem: Throwable) { disposeProcess(process); throw problem }
    }
    override suspend fun load() = withContext(Dispatchers.IO) { lock.withLock { open() } }
    override suspend fun generate(prompt: String, mode: AnswerMode, history: List<ChatMessage>, behavior: ReplyBehavior, onNewText: (String) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            lastCounters = null
            open()
            val process=child!!; val queue=events; val id=ids.incrementAndGet()
            val request=MoeProtocol.request(id,prompt,history,mode,behavior)
            val reply = MoeProtocol.Reply(id)

            try {
                send(request)
                val deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(30)
                while(!reply.terminal) {
                    val value=event(process,queue,deadline)
                    if(value.optBoolean("fatal")) disposeProcess(process)
                    reply.accept(value)?.takeIf { it.isNotEmpty() }?.let(onNewText)
                    // Missing diagnostics must never invalidate a completed user answer.
                    if (reply.terminal) lastCounters = runCatching { moeCounters(value) }.getOrNull()
                }
            } catch(cancelled: CancellationException) {
                // Cancellation is request-scoped. Wait briefly for acknowledgement before considering reuse.
                withContext(NonCancellable) {
                    runCatching {
                        send(JSONObject().put("op","cancel").put("id",id).toString())
                        val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5)
                        while(true) {
                            val value=event(process,queue,deadline)
                            check(value.getLong("id")==id)
                            if(value.getString("event") in listOf("done","error")) break
                        }
                    }.onFailure { disposeProcess(process) }
                }
                throw cancelled
            } catch(problem: Throwable) {
                if(BoundedGeneration.overflow(problem)==null) disposeProcess(process)
                throw problem
            }
        }
    }
    private fun disposeProcess(process: Process) {
        synchronized(this) { if(child===process) { writer=null; child=null } }
        runCatching { process.outputStream.close() }; process.destroy()
    }
    override fun close() { closed=true; child?.let(::disposeProcess) }
    companion object {
        const val FILE_NAME = "Qwen4-35B-A3B-Q4_K_M.gguf"
        const val FILE_BYTES = 37308182816L
        const val FILE_SHA256 = "e460b427a02773d2efb8f7c267460763333991ef46fb7e6db632894f7a2da3e7"
        const val MIN_FREE_MIB = 3584
        fun supportedDevice(): Boolean {
            if (Build.VERSION.SDK_INT < 29 || Build.SUPPORTED_ABIS.firstOrNull() != "arm64-v8a") return false
            // This optional build uses ARM dot-product/FP16/i8mm instructions. LiteRT is unaffected.
            val flags = runCatching { File("/proc/cpuinfo").readText().split(Regex("\\s+" )).toSet() }.getOrDefault(emptySet())
            return flags.containsAll(setOf("fphp", "asimddp", "i8mm"))
        }
        fun isModel(file: File): Boolean = file.extension.equals("gguf", true)
    }
}
