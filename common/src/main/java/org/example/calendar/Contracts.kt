package org.example.calendar

import android.content.*
import android.os.Binder
import android.os.IBinder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

object Apps {
    const val PREFIX = "org.example.calendar."
    const val ASSISTANT = PREFIX + "assistant"
    const val BROKER = PREFIX + "broker"
    const val HELPER = PREFIX + "helper"
    const val SLOTS = "10:00,11:00,14:00"
    fun intent(pkg: String, cls: String) = Intent().setClassName(pkg, "$pkg.$cls")
    fun requireCaller(context: Context, vararg packages: String): String {
        val uid = Binder.getCallingUid()
        return packages.singleOrNull { pkg ->
            context.packageManager.getPackageUid(pkg, 0) == uid &&
                context.packageManager.checkSignatures(pkg, context.packageName) ==
                    android.content.pm.PackageManager.SIGNATURE_MATCH
        } ?: throw SecurityException("Unexpected Binder caller")
    }
}

fun <T> Context.withService(pkg: String, cls: String, block: (IBinder) -> T): T {
    val connected = CompletableFuture<IBinder>()
    val link = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { connected.complete(binder) }
        override fun onServiceDisconnected(name: ComponentName) {}
        override fun onNullBinding(name: ComponentName) { connected.completeExceptionally(IllegalStateException("Empty binding")) }
    }
    check(bindService(Apps.intent(pkg, cls), link, Context.BIND_AUTO_CREATE)) { "Install $pkg first" }
    try { return block(connected.get(8, TimeUnit.SECONDS)) } finally { unbindService(link) }
}

fun <T> Context.withBroker(block: (IBroker) -> T): T =
    withService(Apps.BROKER, "BrokerService") { block(IBroker.Stub.asInterface(it)) }
