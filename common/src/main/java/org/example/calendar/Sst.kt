package org.example.calendar

import android.content.Context
import com.caoccao.javet.annotations.V8Function
import com.caoccao.javet.enums.V8AwaitMode
import com.caoccao.javet.interop.NodeRuntime
import com.caoccao.javet.interop.V8Host
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicLong

typealias Release = (String, String, String, String, String, String, String) -> String

/** One Node event loop per Android process. All JS access stays on its owning thread. */
class Sst private constructor(private val context: Context) {
    @Volatile var release: Release? = null
    private val ready = CompletableFuture<Unit>()
    private val commands = LinkedBlockingQueue<(NodeRuntime) -> Unit>()
    private val serial = AtomicLong()
    private val pending = ConcurrentHashMap<String, CompletableFuture<String>>()

    init {
        Thread({
            try {
                val script = File(context.filesDir, "transport.cjs")
                context.assets.open("transport.cjs").use { src -> script.outputStream().use { src.copyTo(it) } }
                val node: NodeRuntime = V8Host.getNodeInstance().createV8Runtime()
                node.globalObject.bind(this)
                val path = JSONObject.quote(script.absolutePath)
                val dir = JSONObject.quote(context.filesDir.absolutePath)
                node.getExecutor("""
                    console.log=console.warn=console.debug=console.error=()=>{};
                    globalThis.transport=require($path);
                    transport.init($dir,'10.0.2.2',(...args)=>releaseToPeer(...args));
                    globalThis.invoke=(id,op,args)=>Promise.resolve().then(()=>transport[op](...args))
                      .then(value=>completed(id,true,String(value)),error=>completed(id,false,String(error.message)));
                """.trimIndent()).executeVoid()
                ready.complete(Unit)
                while (true) {
                    commands.poll(3, TimeUnit.MILLISECONDS)?.invoke(node)
                    node.await(V8AwaitMode.RunNoWait)
                }
            } catch (e: Throwable) {
                android.util.Log.e("CalendarSST", "Entity runtime stopped")
                ready.completeExceptionally(e)
                pending.values.forEach { it.completeExceptionally(e) }
            }
        }, "SST entity").apply { isDaemon = true; start() }
    }

    @V8Function
    fun completed(id: String, success: Boolean, value: String) {
        val result = pending.remove(id) ?: return
        if (success) result.complete(value) else result.completeExceptionally(IllegalStateException(value))
    }

    @V8Function
    fun releaseToPeer(entity: String, key: String, task: String, ticket: String, order: String, operation: String, phase: String): String =
        release?.invoke(entity, key, task, ticket, order, operation, phase) ?: """{"denied":"broker_unavailable"}"""

    fun call(op: String, vararg args: Any): String {
        ready.get(15, TimeUnit.SECONDS)
        val id = serial.incrementAndGet().toString()
        val result = CompletableFuture<String>()
        pending[id] = result
        commands.put { node ->
            try {
                val js = "invoke(" + JSONObject.quote(id) + "," + JSONObject.quote(op) + "," + JSONArray(args.toList()) + ")"
                node.getExecutor(js).executeVoid()
            } catch (e: Throwable) { result.completeExceptionally(e) }
        }
        try { return result.get(15, TimeUnit.SECONDS) } finally { pending.remove(id) }
    }

    companion object {
        private var instance: Sst? = null
        @Synchronized fun get(context: Context): Sst = instance ?: Sst(context.applicationContext).also { instance = it }
    }
}

class Peer(private val context: Context) {
    private val sst get() = Sst.get(context)
    fun open() = context.withBroker { it.ready(); sst.call("connect") }
    fun exchange(session: String, task: String, order: String = ""): String {
        val ticket = context.withBroker { it.bindSession(task, session) }
        return sst.call("exchange", session, task, ticket, order)
    }
    fun close(session: String) { sst.call("close", session) }
    fun receive(task: String): String {
        val session = open()
        try { return exchange(session, task) } finally { close(session) }
    }
}
