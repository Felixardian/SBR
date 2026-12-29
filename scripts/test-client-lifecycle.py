#!/usr/bin/env python3
"""JDK 21, kotlinc and JVM_TEST_CP (stdlib, coroutines, JSON, JUnit 4, Hamcrest).
Run from SBR root. Extract complete production bodies, stub Android boundaries.
Use SBR_UNDER_TEST to compare exactly the same probes against the parent tree.
"""
import os
import re
import subprocess
import tempfile
from pathlib import Path

root = Path(os.getenv('SBR_UNDER_TEST', '.')).resolve()
src = root / 'app/src/main/java/io/nekohasekai/sfa'
bg = src / 'bg'
box = (bg / 'BoxService.kt').read_text()
cp = os.environ['JVM_TEST_CP']

def method(name, indent=4):
    pad = ' ' * indent
    # Only start at the declared method, never at an earlier class member.
    match = re.search('^'+pad+r'[^ \n][^\n]*?fun '+name+r'\(.*?^'+pad+r'\}$', box, re.M | re.S)
    assert match, name
    return match.group().replace('Dispatchers.Main.immediate','Dispatchers.Unconfined').replace('Dispatchers.Main','Dispatchers.Unconfined')

# Simulate a main-thread close arriving before Service.onStartCommand.
early = ""
if "fun receiveStop(" in box:
    early = method("receiveStop", 8)
    early += "\n    private fun launchStart(t:Long) { onStartCommand(t) }"
else:
    early = """
    private fun receiveStop(t:Long) { if (listening) stopService() }
    private fun launchStart(t:Long) { onStartCommand() }
    """
files = {}
files['Lifecycle'] = '''
@file:OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
package io.nekohasekai.sfa.bg
import kotlinx.coroutines.*
import io.nekohasekai.sfa.constant.Status
import java.util.concurrent.*
import org.junit.Test
import org.junit.Assert.*
private const val TAG="probe"
private const val START_TIMEOUT_MS=180000L
private object Service { const val START_STICKY=1; const val START_NOT_STICKY=2 }
private object Log {
    fun i(t:String,m:String) {}
    fun w(t:String,m:String,e:Throwable?=null) {}
    fun e(t:String,m:String,e:Throwable?=null) { if (e != null) throw e }
}
private enum class Alert { StartService, StartCommandServer }
private data class PendingAlert(val alert:Alert,val message:String?,val generation:Long)
private object RustCore { object VpnLifecycle {
    const val STOPPED=4; const val STOPPING=3; const val STARTING=1
} }
private object Settings {
    var startedByUser=true
    object dataStore { fun flush() {} }
}
private object Application { val application=this; fun setupLibbox() {} }
private object RecoveryWatchdog { fun cancel(a:Any) {}; fun schedule(a:Any) {} }
private object ServiceWidgetProvider { fun refreshAll(a:Any,s:Status,g:Long) {} }
private object R { object string { const val status_starting=1; const val status_stopping=3 } }
private class VPNService { fun stopSelf() {} }
private object DefaultNetworkMonitor { fun stop() {} }
internal class BoxService(initial:Status=Status.Stopped) {
    companion object {
        val hasActiveService=false
        val currentSnapshot=ServiceStatusSnapshot.INITIAL
        val currentStatus=Status.Stopped
    }
    private val currentSnapshot get()=statusSnapshot
    private val lifecycleLock=Any()
    private val events=CopyOnWriteArrayList<String>()
    private val lifecycleQueue=SerialLifecycleQueue { events.add("ERROR:"+it) }
    private var pendingStartGeneration:Long?=8L
    private val cancelledGenerations=mutableSetOf<Long>()
    private var activeGeneration=0L
    private var activeService:BoxService?=this
    private var destroyed=false
    private var statusSnapshot=ServiceStatusSnapshot(initial,7L)
    private val statusLiveData=object { fun postValue(s:ServiceStatusSnapshot) { events.add("UI:"+s.status+":"+s.generation) } }
    private val service=VPNService()
    private var pendingAlert:PendingAlert?=null
    private var watchdogJob:Job?=null
    private var fileDescriptor:Long?=null
    private var serverGeneration=0L
    private var commandCount=0
    private var startStage="idle"
        set(value) {
            field=value
            if (hold) { entered.countDown(); check(release.await(5,TimeUnit.SECONDS)) }
        }
    private val entered=CountDownLatch(1)
    private val release=CountDownLatch(1)
    private var hold=false
    private var blockNative=false
    private val trafficRecorder=DefaultNetworkMonitor
    private val idleModeScope=Job()
    private val idleModeUpdates=Job()
    private val binder=object { fun close() {} }
    private val _dashboardConfig=kotlinx.coroutines.flow.MutableStateFlow<Dashboard?>(null)
    private val dashboardConfig=_dashboardConfig
    private class Dashboard(val server:Server)
    private var dashboardServer:Server?=null
    private fun bumpDashboardGeneration() {}
    private var listening=false
    private fun unregisterStopReceiver() { listening=false }
    private fun registerStopReceiver() { listening=true }
    private var hostedInThisProcess=true
    private var generationCounter=7L
    private var lastStopNanos=0L
    private var lastStartNanos=0L
    private var failDelivery=false
    private fun broadcastPendingAlert() { if (failDelivery) error("alert injection") }
    private fun notificationShow(g:Long,t:Int):Boolean {
        if (failDelivery) error("notification injection")
        return true
    }
    private fun notificationClose(g:Long) {}
    private fun closeVpnFd(generation:Long?=null):Boolean {
        if (generation != null && generation != fileDescriptor) return false
        if (fileDescriptor == null) return false
        fileDescriptor=null; events.add("fd-close"); return true
    }
    private fun closeVpnFdThrough(g:Long)=closeVpnFd(g)
    private fun isGenerationCancelled(g:Long)=synchronized(lifecycleLock) { g in cancelledGenerations }
    private fun activeGenerationValue()=synchronized(lifecycleLock) { activeGeneration }
    private suspend fun stopAndAlert(g:Long,a:Alert,m:String?,e:Exception?=null):Unit=error("unexpected alert")
    private inner class Server {
        fun close() { events.add("destroy") }
    }
    private lateinit var commandServer:Server
    private fun closeService(server:Server) { events.add("nativeStop") }
    private fun startCommandServer(g:Long) {
        commandCount++; serverGeneration=g; commandServer=Server()
    }
    private fun startService(g:Long) {
        if (blockNative) {
            fileDescriptor=g
            entered.countDown()
            check(release.await(5,TimeUnit.SECONDS))
        }
        if (!isGenerationCancelled(g)) { fileDescriptor=g; events.add("started"); publishStatus(g, Status.Started) }
    }
    private fun reportVpnLifecycle(s:Int, withdrawn:Boolean,g:Long) {
        events.add("gate:$s:$g:$withdrawn")
        if (failDelivery) error("report injection")
    }
''' + early + '\n' + method('onStartCommand') + '\n' + method('publishStatus',8) + '\n' + '\n'.join(method(n) for n in (
    'stopService','settleStoppedResidue','executeStart','teardown','pruneCancelledGenerations','onDestroy')) + '''
    suspend fun run(mode:String) {
        Settings.startedByUser=true
        if (mode=="restart-chain") {
            pendingStartGeneration=null
            val pause=CompletableDeferred<Unit>()
            lifecycleQueue.enqueue { pause.await() }
            launchStart(300L)
            stopService()
            launchStart(400L)
            pause.complete(Unit)
            withTimeout(5000) { lifecycleQueue.enqueue {}.join() }
            watchdogJob?.cancel()
            assertTrue(events.toString(),Settings.startedByUser)
            assertEquals(Status.Started,statusSnapshot.status)
            assertEquals(9L,statusSnapshot.generation)
            assertEquals(1,commandCount)
            assertTrue(events.indexOf("gate:4:8:true") in 0 until events.indexOf("gate:1:9:true"))
            return
        }
        if (mode=="binding") {
            pendingStartGeneration=null; activeService=null; onDestroy()
            assertTrue(events.toString(), events.isEmpty()); return
        }
        if (mode=="early" || mode=="late-stop" || mode=="new-start") {
            pendingStartGeneration=null; activeService=null
            if(mode!="late-stop") receiveStop(200L)
            launchStart(if (mode=="early") 100L else 300L)
            if(mode=="late-stop") receiveStop(200L)
            withTimeout(5000) { lifecycleQueue.enqueue {}.join() }
            watchdogJob?.cancel()
            println("$mode $events")
            if(mode=="early") {
                assertEquals(Status.Stopped,statusSnapshot.status)
                assertEquals(0,commandCount)
                assertFalse(Settings.startedByUser)
            } else {
                assertEquals(Status.Started,statusSnapshot.status)
                assertEquals(1,commandCount)
            }
            return
        }
        if (mode=="destroy-pending") onDestroy()
        hold=mode=="gap" || mode=="destroy-gap"
        blockNative=mode=="native"
        if (mode=="pending") stopService()
        val task=lifecycleQueue.enqueue { executeStart(8L) }
        if (hold || blockNative) {
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            try { if (mode=="gap") stopService() else onDestroy() } finally { release.countDown() }
        } else {
            task.join()
            if (mode=="throwing-stop") { failDelivery=true; stopService() }
            if (mode=="running") stopService()
            if (mode=="destroy") { onDestroy(); onDestroy() }
            if (mode=="busy") {
                val gate=CompletableDeferred<Unit>()
                lifecycleQueue.enqueue { gate.await() }
                onDestroy(); gate.complete(Unit)
            }
            if (mode=="duplicate") { stopService(); onDestroy() }
        }
        withTimeout(5000) { lifecycleQueue.enqueue {}.join() }
        watchdogJob?.cancel()
        println("$mode $events")
        assertFalse(events.toString(), events.any { it.startsWith("ERROR") })
        assertEquals(Status.Stopped,statusSnapshot.status)
        assertEquals(8L,statusSnapshot.generation)
        assertEquals(1,events.count { it=="gate:4:8:true" })
        assertEquals(null,fileDescriptor)
        if (hold || mode=="pending" || mode=="destroy-pending") {
            assertEquals(0,commandCount)
            assertFalse(events.contains("started"))
        } else {
            assertEquals(1,events.count { it=="nativeStop" })
            assertEquals(1,events.count { it=="destroy" })
            assertTrue(events.indexOf("gate:3:8:true") in 0 until events.indexOf("nativeStop"))
            assertTrue(events.indexOf("nativeStop") < events.indexOf("destroy"))
            assertTrue(events.indexOf("destroy") < events.indexOf("gate:4:8:true"))
        }
    }
}
class LifecycleProbe {
    @Test fun alertNotificationAndGateFailuresStillDestroy()=runBlocking { BoxService().run("throwing-stop") }
    @Test fun queuedCancellationPreservesSuccessorIntent()=runBlocking { BoxService().run("restart-chain") }
    @Test fun closeBeforeRegistration()=runBlocking { BoxService().run("early") }
    @Test fun delayedOldClose()=runBlocking { BoxService().run("late-stop") }
    @Test fun laterStart()=runBlocking { BoxService().run("new-start") }
    @Test fun destroyDuringNativeStart()=runBlocking { BoxService().run("native") }
    @Test fun destroyQueued()=runBlocking { BoxService().run("destroy-pending") }
    @Test fun coldGap()=runBlocking { BoxService().run("gap") }
    @Test fun restartGap()=runBlocking { BoxService(Status.Stopping).run("gap") }
    @Test fun pending()=runBlocking { BoxService().run("pending") }
    @Test fun running()=runBlocking { BoxService().run("running") }
    @Test fun destroyedInGap()=runBlocking { BoxService().run("destroy-gap") }
    @Test fun destroyedIdle()=runBlocking { BoxService().run("destroy") }
    @Test fun destroyedBusy()=runBlocking { BoxService().run("busy") }
    @Test fun alreadyStopping()=runBlocking { BoxService().run("duplicate") }
    @Test fun bindOnly()=runBlocking { BoxService().run("binding") }
}
'''
files['Os']='''
package android.os
class DeadObjectException:Exception()
class ParcelFileDescriptor
class RemoteCallbackList<T> {
    private val items=mutableListOf<T>()
    fun register(v:T)=items.add(v)
    fun unregister(v:T?)=items.remove(v)
    fun beginBroadcast()=items.size
    fun getBroadcastItem(i:Int)=items[i]
    fun finishBroadcast() {}
    fun kill()=items.clear()
}
'''
files['AndroidLog']='''
package android.util
object Log { fun w(t:String,m:String,e:Throwable?=null)=0 }
'''
files['Data']='''
package androidx.lifecycle
fun interface Observer<T> { fun onChanged(value:T) }
class MutableLiveData<T> {
    val observers=mutableListOf<Observer<in T>>()
    fun observeForever(observer:Observer<in T>) { observers.add(observer) }
    fun removeObserver(observer:Observer<in T>) { observers.remove(observer) }
}
'''
files['Aidl']='''
package io.nekohasekai.sfa.aidl
interface IService {
    abstract class Stub:IService
    fun getStatus():Int
    fun getStatusSnapshot():Long
    fun registerCallback(callback:IServiceCallback)
    fun unregisterCallback(callback:IServiceCallback?)
    fun execute(requestJson:String):android.os.ParcelFileDescriptor
}
interface IServiceCallback {
    fun onCoreEvent(eventJson:String)
    fun onServiceStatusChanged(status:Int,generation:Long)
}
'''
files['Settings']='''
package io.nekohasekai.sfa.database
object Settings { object dataStore { suspend fun refresh() {} } }
'''
files['Ipc']='''
package io.nekohasekai.libbox
import org.json.JSONObject
object CoreIpcClient {
    var boundService:Any?=null
    val isBound get()=boundService!=null
    var read:()->JSONObject={error("no reply")}
    fun executeObject(op:String,params:JSONObject=JSONObject())=read()
}
data class LogEntry(val level:Int,val message:String)
object RustCore {
    interface Subscriber {
        fun onLog(entry:LogEntry)
        fun onClashMode(mode:String)
        fun onSelect(group:String,member:String)
        fun onLogsCleared()
        fun onServiceStopped()
    }
    val subscribers=mutableSetOf<Subscriber>()
    fun subscribe(s:Subscriber) { subscribers.add(s) }
    fun unsubscribe(s:Subscriber) { subscribers.remove(s) }
}
'''
server=(bg/'CoreIpcServer.kt').read_text()
files['Server']='''
package io.nekohasekai.sfa.bg
import android.util.Log
import io.nekohasekai.libbox.*
import org.json.JSONObject
''' + server[server.index('internal object CoreIpcServer'):server.index('    /**\n     * Execute one request')] + '''
    fun execute(requestJson:String)=android.os.ParcelFileDescriptor()
}
'''
files['BinderProbe']='''
package io.nekohasekai.sfa.bg
import androidx.lifecycle.MutableLiveData
import io.nekohasekai.libbox.CoreIpcClient
import io.nekohasekai.libbox.RustCore
import io.nekohasekai.sfa.constant.Status
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import java.util.concurrent.*
class BinderProbe {
    @Test fun staleDeadObjectCannotClearNewBinding() {
        val m=CoreStateMirror
        m.markCoreDead()
        CoreIpcClient.boundService=Any()
        CoreIpcClient.read={
            CoreIpcClient.boundService=Any()
            m.apply(JSONObject().put("status",Status.Started.ordinal).put("statusGeneration",1))
            throw android.os.DeadObjectException()
        }
        try {
            assertFalse(m.refreshBlocking())
            assertEquals(Status.Started,m.status)
        } finally { CoreIpcClient.boundService=null; m.markCoreDead() }
    }
    @Test fun fullReadChangedBinding() {
        val m=CoreStateMirror
        m.markCoreDead()
        val response=JSONObject().put("status",Status.Starting.ordinal).put("statusGeneration",1)
            .put("dashboardGeneration",1).put("dashboardProfileId",1).put("dashboardContent","{}")
        var calls=0
        CoreIpcClient.boundService=Any()
        CoreIpcClient.read={
            if (++calls==2) CoreIpcClient.boundService=Any()
            response
        }
        try {
            assertFalse(m.refreshBlocking())
            assertEquals(2,calls)
            assertEquals(-1L,m.statusGeneration)
            assertNull(m.dashboard.value)
        } finally { CoreIpcClient.boundService=null; m.markCoreDead() }
    }
    @Test fun closeDetachesAndDrains() {
        val status=MutableLiveData<ServiceStatusSnapshot>()
        val a=ServiceBinder(status)
        val b=ServiceBinder(status)
        val delivered=CountDownLatch(1)
        b.registerCallback(object:io.nekohasekai.sfa.aidl.IServiceCallback {
            override fun onCoreEvent(eventJson:String) { delivered.countDown() }
            override fun onServiceStatusChanged(status:Int,generation:Long) {}
        })
        a.broadcast {}
        a.close(); a.close(); a.broadcast { error("closed") }
        CoreIpcServer.emitDashboardChanged(9)
        assertTrue(delivered.await(2,TimeUnit.SECONDS))
        b.close()
        val limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(2)
        fun threads()=Thread.getAllStackTraces().keys.count { it.name=="core-ipc-events" && it.isAlive }
        while (threads()!=0 && System.nanoTime()<limit) Thread.sleep(5)
        println("observers="+status.observers.size+" subscribers="+RustCore.subscribers.size+" executors="+threads())
        assertEquals(0,status.observers.size)
        assertEquals(0,RustCore.subscribers.size)
        assertEquals(0,threads())
    }
}
'''
with tempfile.TemporaryDirectory() as d:
    out = Path(d)
    for name,body in files.items(): (out/(name+'.kt')).write_text(body)
    inputs = [src/'constant/Status.kt', bg/'ServiceLifecycleState.kt', bg/'CoreStateMirror.kt',
              bg/'ServiceBinder.kt', Path('app/src/test/java/io/nekohasekai/sfa/bg/CoreStateMirrorTest.kt')]
    subprocess.run([os.getenv('KOTLINC','kotlinc'),'-nowarn','-classpath',cp,'-d',str(out/'test.jar'),
                    *map(str,inputs), *map(str,out.glob('*.kt'))],check=True)
    for _ in range(int(os.environ.get('SBR_ROUNDS', '1'))):
        result = subprocess.call(['java','-cp',str(out/'test.jar')+os.pathsep+cp,'org.junit.runner.JUnitCore',
            *['io.nekohasekai.sfa.bg.'+n for n in ['LifecycleProbe','BinderProbe','CoreStateMirrorTest']]])
        if result:
            raise SystemExit(result)
