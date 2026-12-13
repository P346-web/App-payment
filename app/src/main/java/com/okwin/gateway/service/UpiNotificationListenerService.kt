package com.okwin.gateway.service

import android.app.Notification
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.okwin.gateway.data.GatewayRepository
import com.okwin.gateway.data.GatewayRestClient
import com.okwin.gateway.data.GatewaySessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class UpiNotificationListenerService : NotificationListenerService() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private lateinit var repository: GatewayRepository
  private val recentAlertKeys = LinkedHashMap<String, Long>()
  private var connectivityManager: ConnectivityManager? = null
  private var networkCallback: ConnectivityManager.NetworkCallback? = null

  override fun onCreate() {
    super.onCreate()
    repository =
      GatewayRepository(
        rest = GatewayRestClient(applicationContext),
        store = GatewaySessionStore(applicationContext),
      )
    registerNetworkAutoFlush()
    serviceScope.launch {
      runCatching { repository.flushPendingAlerts() }
    }
  }

  private fun registerNetworkAutoFlush() {
    runCatching {
      val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
      connectivityManager = cm
      val request =
        NetworkRequest.Builder()
          .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
          .build()
      val callback =
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) {
            serviceScope.launch {
              runCatching { repository.flushPendingAlerts() }
            }
          }
        }
      cm.registerNetworkCallback(request, callback)
      networkCallback = callback
    }
  }

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    val notification = sbn?.notification ?: return
    val extras = notification.extras ?: return
    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    val text =
      extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        ?: ""
    val pkg = sbn.packageName.orEmpty()

    val parsed = UpiAlertParser.parse(pkg, title, text) ?: return
    val dedupKey = "${parsed.amount}:${parsed.utr}:${parsed.rawText.hashCode()}"
    val now = System.currentTimeMillis()
    synchronized(recentAlertKeys) {
      recentAlertKeys.entries.removeIf { now - it.value > 60_000L }
      if (recentAlertKeys.containsKey(dedupKey)) return
      recentAlertKeys[dedupKey] = now
    }

    serviceScope.launch {
      runCatching { repository.forwardCapturedAlert(parsed) }
    }
  }

  override fun onDestroy() {
    runCatching {
      val cm = connectivityManager
      val cb = networkCallback
      if (cm != null && cb != null) {
        cm.unregisterNetworkCallback(cb)
      }
    }
    networkCallback = null
    connectivityManager = null
    serviceScope.cancel()
    super.onDestroy()
  }
}
