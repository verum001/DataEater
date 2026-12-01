package com.dataeater.app.actions

import android.app.*
import android.content.*
import android.os.*
import kotlinx.coroutines.*

internal class SorterStopped(message:String):CancellationException(message)

/** User-started foreground work. No boot receiver, sticky restart, automatic scan or saved approval. */
class SorterService:Service() {
    private var owner:Job?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action=="stop") { stopReason="Stopped by you. No further files will be processed.";active?.cancel(SorterStopped(stopReason ?: "Stopped safely."));stopSelf();return START_NOT_STICKY }
        owner=active
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("file-sorter","File sorter",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,0,Intent(this,com.dataeater.app.MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop=PendingIntent.getService(this,0,Intent(this,SorterService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(this,"file-sorter").setSmallIcon(com.dataeater.app.R.mipmap.ic_launcher).setContentTitle("File sorter")
            .setContentText("Local work running · Stop or resume later").setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null,"Stop",stop).build()).build()
        if(Build.VERSION.SDK_INT>=29)startForeground(9202,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(9202,notification)
        ready?.complete(Unit)
        if(active==null)stopSelf()
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        val job=owner
        if(job!=null && job.isActive && active===job && finishing!==job)job.cancel(SorterStopped("Background work was stopped. Review again before continuing."))
        closed?.complete(Unit)
        super.onDestroy()
    }
    override fun onTimeout(startId:Int,fgsType:Int) { stopReason="Android stopped the background task. Review again before continuing.";active?.cancel(SorterStopped(stopReason ?: "Stopped safely."));stopSelf() }
    companion object {
        @Volatile private var active:Job?=null
        @Volatile private var ready:CompletableDeferred<Unit>?=null
        @Volatile private var stopReason:String?=null
        @Volatile private var finishing:Job?=null
        @Volatile private var closed:CompletableDeferred<Unit>?=null
        fun requestStop() { stopReason="Stopped by you. No further files will be processed.";active?.cancel() }
        suspend fun <T> protect(context:Context,budgetMs:Long=SorterWorkPolicy.MAX_RUN_MS,work:suspend()->T):T=coroutineScope {
            require(budgetMs in 1..SorterWorkPolicy.QUEUE_RUN_MS)
            val app=context.applicationContext
            val job=currentCoroutineContext().job
            synchronized(SorterService::class.java) { check(active==null) { "File sorter is already running." };active=job;ready=CompletableDeferred();closed=CompletableDeferred();stopReason=null;finishing=null }
            val power=app.getSystemService(PowerManager::class.java)
            var wake:PowerManager.WakeLock?=null
            var started=false
            fun safetyCheck() {
                val battery=app.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level=battery?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)?:-1
                val scale=battery?.getIntExtra(BatteryManager.EXTRA_SCALE,100)?:100
                val status=battery?.getIntExtra(BatteryManager.EXTRA_STATUS,-1)
                val charging=status==BatteryManager.BATTERY_STATUS_CHARGING || status==BatteryManager.BATTERY_STATUS_FULL
                val reason=SorterWorkPolicy.stopReason(if(level<0 || scale<=0)-1 else level*100/scale,charging,battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)?:0,if(Build.VERSION.SDK_INT>=29)power.currentThermalStatus else 0,power.isPowerSaveMode)
                if(reason!=null)throw SorterStopped(reason)
            }
            try {
                safetyCheck()
                app.startForegroundService(Intent(app,SorterService::class.java))
                started=true
                withTimeout(5_000){requireNotNull(ready).await()}
                wake=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"${app.packageName}:file-sorter").apply { acquire(budgetMs) }
                withTimeout(budgetMs) {
                    val monitor=launch { while(isActive) { delay(1_000);try { safetyCheck() } catch(stopped:SorterStopped) { stopReason=stopped.message;job.cancel(stopped);return@launch } } }
                    try { work() } finally { monitor.cancel() }
                }
            } catch(timeout:TimeoutCancellationException) { throw SorterStopped("Paused at the work limit. Resume the review when ready.") }
            catch(cancelled:CancellationException) { throw stopReason?.let(::SorterStopped) ?: cancelled }
            finally {
                runCatching { if(wake?.isHeld==true)wake.release() }
                // Android destroys a stopped service asynchronously. Hold this run's slot until
                // destruction completes so its callback cannot cancel a newly started run.
                finishing=job
                if(started)withContext(NonCancellable) {
                    runCatching { app.stopService(Intent(app,SorterService::class.java)) }
                    withTimeoutOrNull(5_000) { closed?.await() }
                }
                synchronized(SorterService::class.java) { active=null;ready=null;closed=null;stopReason=null;finishing=null }
            }
        }
    }
}
