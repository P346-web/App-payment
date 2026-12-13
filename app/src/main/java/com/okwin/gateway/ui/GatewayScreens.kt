package com.okwin.gateway.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.okwin.gateway.model.AdminSecurityPolicy
import com.okwin.gateway.model.GatewayAlertRecord
import com.okwin.gateway.model.GatewayOrder
import com.okwin.gateway.service.UpiNotificationListenerService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GatewayDashboardScreen(
  state: GatewayUiState,
  onSelectTab: (GatewayTab) -> Unit,
  onRefresh: () -> Unit,
  onApproveOrder: (String, String) -> Unit,
  onRejectOrder: (String, String) -> Unit,
  onSavePayoutAccount: (String, String, String, String, String, String, String) -> Unit,
  onDeletePayoutAccount: (String) -> Unit,
  onInitiateWithdrawal: (Int, String, String, String, String, String, String, String, String) -> Unit,
  onCompleteWithdrawal: (String, String) -> Unit,
  onCancelWithdrawal: (String) -> Unit,
  onClearPendingUpiUri: () -> Unit,
  onShowMessage: (String, Boolean) -> Unit,
  onSaveConfig: (String, String, Boolean, String, Boolean) -> Unit,
  onSyncOfflineAlerts: () -> Unit,
  onResetAdminPassword: (String) -> Unit,
  onLogout: () -> Unit,
) {
  val context = LocalContext.current
  val isListenerEnabled = remember(state.selectedTab, state.orders.size) {
    isNotificationListenerActive(context)
  }
  val isBatteryUnrestricted = remember(state.selectedTab) {
    isIgnoringBatteryOptimizations(context)
  }

  var approveTarget by remember { mutableStateOf<GatewayOrder?>(null) }
  var approveUtrInput by remember { mutableStateOf("") }

  Scaffold(
    containerColor = GatewayNavyBg,
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("Okwin Gateway", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            Text(
              text = state.session?.email ?: AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL,
              fontSize = 11.sp,
              color = GatewayGreen,
              fontWeight = FontWeight.SemiBold,
            )
          }
        },
        actions = {
          IconButton(onClick = onRefresh, modifier = Modifier.testTag("gateway_refresh_button")) {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh orders")
          }
          IconButton(onClick = onLogout, modifier = Modifier.testTag("gateway_logout_button")) {
            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign out")
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = GatewaySurface),
      )
    },
    bottomBar = {
      NavigationBar(
        containerColor = GatewaySurface,
        modifier = Modifier.navigationBarsPadding(),
      ) {
        NavigationBarItem(
          selected = state.selectedTab == GatewayTab.ORDERS,
          onClick = { onSelectTab(GatewayTab.ORDERS) },
          icon = { Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = "Orders") },
          label = { Text("Orders") },
        )
        NavigationBarItem(
          selected = state.selectedTab == GatewayTab.VAULT,
          onClick = { onSelectTab(GatewayTab.VAULT) },
          icon = { Icon(Icons.Filled.AccountBalanceWallet, contentDescription = "Vault") },
          label = { Text("Vault") },
        )
        NavigationBarItem(
          selected = state.selectedTab == GatewayTab.ALERTS,
          onClick = { onSelectTab(GatewayTab.ALERTS) },
          icon = { Icon(Icons.Filled.NotificationsActive, contentDescription = "Alerts") },
          label = { Text("Alerts") },
        )
        NavigationBarItem(
          selected = state.selectedTab == GatewayTab.SETTINGS,
          onClick = { onSelectTab(GatewayTab.SETTINGS) },
          icon = { Icon(Icons.Filled.Settings, contentDescription = "Setup") },
          label = { Text("Setup") },
        )
      }
    },
  ) { innerPadding ->
    Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
      when (state.selectedTab) {
        GatewayTab.ORDERS ->
          OrdersTab(
            state = state,
            isListenerEnabled = isListenerEnabled,
            onOpenSetup = { onSelectTab(GatewayTab.SETTINGS) },
            onApproveClick = { order ->
              approveTarget = order
              approveUtrInput = order.utr
            },
            onRejectClick = { order -> onRejectOrder(order.orderId, "Rejected by admin") },
          )
        GatewayTab.VAULT ->
          VaultTab(
            state = state,
            onSavePayoutAccount = onSavePayoutAccount,
            onDeletePayoutAccount = onDeletePayoutAccount,
            onInitiateWithdrawal = onInitiateWithdrawal,
            onCompleteWithdrawal = onCompleteWithdrawal,
            onCancelWithdrawal = onCancelWithdrawal,
            onClearPendingUpiUri = onClearPendingUpiUri,
            onShowMessage = onShowMessage,
          )
        GatewayTab.ALERTS -> AlertsTab(alerts = state.alerts)
        GatewayTab.SETTINGS ->
          SettingsTab(
            state = state,
            isListenerEnabled = isListenerEnabled,
            isBatteryUnrestricted = isBatteryUnrestricted,
            onSaveConfig = onSaveConfig,
            onSyncOfflineAlerts = onSyncOfflineAlerts,
            onShowMessage = onShowMessage,
            onOpenNotificationSettings = {
              runCatching {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
              }
            },
            onOpenBatterySettings = {
              runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                  val intent =
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                      data = Uri.parse("package:${context.packageName}")
                    }
                  context.startActivity(intent)
                }
              }
            },
            onResetPassword = {
              onResetAdminPassword(state.session?.email ?: AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL)
            },
          )
      }
    }
  }

  approveTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { approveTarget = null },
      title = { Text("Approve Order ₹${target.amount}") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Order: ${target.orderId}\nUser: ${target.userEmail}",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
            value = approveUtrInput,
            onValueChange = { approveUtrInput = it.filter { ch -> ch.isDigit() }.take(12) },
            label = { Text("12-Digit UTR (Optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            onApproveOrder(target.orderId, approveUtrInput)
            approveTarget = null
          },
        ) {
          Text("Credit Wallet")
        }
      },
      dismissButton = {
        TextButton(onClick = { approveTarget = null }) {
          Text("Cancel")
        }
      },
    )
  }
}

@Composable
private fun OrdersTab(
  state: GatewayUiState,
  isListenerEnabled: Boolean,
  onOpenSetup: () -> Unit,
  onApproveClick: (GatewayOrder) -> Unit,
  onRejectClick: (GatewayOrder) -> Unit,
) {
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatCard(
          label = "Vault Balance",
          value = "₹${state.stats.availableBalance}",
          accent = GatewayGreen,
          modifier = Modifier.weight(1f),
        )
        StatCard(
          label = "Pending",
          value = "${state.stats.pendingCount}",
          accent = GatewayAmber,
          modifier = Modifier.weight(1f),
        )
        StatCard(
          label = "Success",
          value = "${state.stats.successCount}",
          accent = GatewayGold,
          modifier = Modifier.weight(1f),
        )
      }
    }

    if (!isListenerEnabled || state.config.gatewayBaseUrl.isBlank()) {
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = GatewayAmber.copy(alpha = 0.12f)),
          border = BorderStroke(1.dp, GatewayAmber.copy(alpha = 0.45f)),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "24/7 Auto-Verify Setup Incomplete",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = GatewayAmber,
              )
              Text(
                text =
                  if (state.config.gatewayBaseUrl.isBlank()) "Add your Firebase HTTPS Gateway URL."
                  else "Enable Notification Access so UPI payments verify automatically.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
              onClick = onOpenSetup,
              colors = ButtonDefaults.buttonColors(containerColor = GatewayGold, contentColor = GatewayNavyBg),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
              Text("Setup", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
          }
        }
      }
    }

    if (state.orders.isEmpty()) {
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = GatewaySurface),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Icon(
              imageVector = Icons.Filled.VerifiedUser,
              contentDescription = null,
              tint = GatewayGold,
              modifier = Modifier.size(36.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
              text =
                if (state.config.gatewayBaseUrl.isBlank()) "Configure Firebase Gateway URL in 24/7 Setup tab."
                else "No recent payment orders yet.",
              fontSize = 13.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(state.orders, key = { it.orderId }) { order ->
        OrderCard(
          order = order,
          isBusy = state.isBusy,
          onApprove = { onApproveClick(order) },
          onReject = { onRejectClick(order) },
        )
      }
    }
  }
}

@Composable
private fun StatCard(
  label: String,
  value: String,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Card(
    modifier = modifier,
    shape = RoundedCornerShape(14.dp),
    colors = CardDefaults.cardColors(containerColor = GatewaySurface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(modifier = Modifier.height(4.dp))
      Text(value, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = accent)
    }
  }
}

@Composable
private fun OrderCard(
  order: GatewayOrder,
  isBusy: Boolean,
  onApprove: () -> Unit,
  onReject: () -> Unit,
) {
  val statusColor =
    when (order.status) {
      "Success" -> GatewayGreen
      "Failed", "Cancelled" -> GatewayRed
      else -> GatewayAmber
    }
  Card(
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = GatewaySurface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "₹${order.amount}",
          fontSize = 18.sp,
          fontWeight = FontWeight.ExtraBold,
          color = GatewayGold,
        )
        Surface(
          shape = RoundedCornerShape(999.dp),
          color = statusColor.copy(alpha = 0.14f),
        ) {
          Text(
            text = order.status,
            color = statusColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
          )
        }
      }
      Text(
        text = "Order: ${order.orderId}",
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (order.userEmail.isNotBlank()) {
        Text(
          text = "Player: ${order.userEmail}",
          fontSize = 11.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (order.utr.isNotBlank()) {
        Text(
          text = "UTR: ${order.utr}",
          fontSize = 12.sp,
          color = GatewayGreen,
          fontWeight = FontWeight.Bold,
        )
      }
      if (!order.credited && (order.status == "Created" || order.status == "Verifying")) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = onReject,
            enabled = !isBusy,
            modifier = Modifier.weight(1f),
          ) {
            Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Reject", fontSize = 12.sp)
          }
          Button(
            onClick = onApprove,
            enabled = !isBusy,
            colors = ButtonDefaults.buttonColors(containerColor = GatewayGreen, contentColor = Color.White),
            modifier = Modifier.weight(1f),
          ) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Approve", fontSize = 12.sp, fontWeight = FontWeight.Bold)
          }
        }
      }
    }
  }
}

@Composable
private fun AlertsTab(alerts: List<GatewayAlertRecord>) {
  val fmt = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.US) }
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (alerts.isEmpty()) {
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = GatewaySurface),
        ) {
          Text(
            text = "No UPI notification alerts recorded on server yet.",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
          )
        }
      }
    } else {
      items(alerts, key = { it.id }) { alert ->
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = GatewaySurface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text("₹${alert.amount}", fontWeight = FontWeight.ExtraBold, color = GatewayGold, fontSize = 16.sp)
              Text(
                text = if (alert.matchedOrderId.isNotBlank()) "Matched: ${alert.matchedOrderId}" else "Unmatched",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (alert.matchedOrderId.isNotBlank()) GatewayGreen else GatewayAmber,
              )
            }
            if (alert.utr.isNotBlank()) {
              Text("UTR: ${alert.utr}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(alert.rawText, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (alert.receivedAtMs > 0L) {
              Text(
                text = fmt.format(Date(alert.receivedAtMs)),
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SettingsTab(
  state: GatewayUiState,
  isListenerEnabled: Boolean,
  isBatteryUnrestricted: Boolean,
  onSaveConfig: (String, String, Boolean, String, Boolean) -> Unit,
  onSyncOfflineAlerts: () -> Unit,
  onShowMessage: (String, Boolean) -> Unit,
  onOpenNotificationSettings: () -> Unit,
  onOpenBatterySettings: () -> Unit,
  onResetPassword: () -> Unit,
) {
  val context = LocalContext.current
  var baseUrl by remember(state.config.gatewayBaseUrl) { mutableStateOf(state.config.gatewayBaseUrl) }
  var hmacSecret by remember(state.config.hmacSecret) { mutableStateOf(state.config.hmacSecret) }
  var upiId by remember(state.config.upiId) { mutableStateOf(state.config.upiId) }
  var autoVerify by remember(state.config.autoVerifyEnabled) { mutableStateOf(state.config.autoVerifyEnabled) }
  var gatewayEnabled by remember(state.config.gatewayEnabled) { mutableStateOf(state.config.gatewayEnabled) }
  var showSecret by remember { mutableStateOf(false) }

  Column(
    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Card(
      shape = RoundedCornerShape(16.dp),
      colors = CardDefaults.cardColors(containerColor = GatewaySurface),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Live Okwin App Connection", fontWeight = FontWeight.Bold, fontSize = 15.sp)
          Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (state.config.gatewayBaseUrl.isNotBlank()) GatewayGreen.copy(alpha = 0.14f) else GatewayAmber.copy(alpha = 0.14f),
          ) {
            Text(
              text = if (state.config.gatewayBaseUrl.isNotBlank()) "Connected" else "Setup Needed",
              color = if (state.config.gatewayBaseUrl.isNotBlank()) GatewayGreen else GatewayAmber,
              fontSize = 11.sp,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
          }
        }
        OutlinedTextField(
          value = baseUrl,
          onValueChange = { baseUrl = it },
          label = { Text("Free Render / Koyeb / Cloud HTTPS URL") },
          placeholder = { Text("https://okwin-payment-gateway.onrender.com") },
          leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("gateway_url_input"),
        )
        Text(
          text = "Free Hosting Tip: Push repo to GitHub -> Connect on Render.com (Free Web Service using render.yaml) -> Paste HTTPS URL here.",
          fontSize = 11.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          lineHeight = 15.sp,
        )
        OutlinedTextField(
          value = upiId,
          onValueChange = { upiId = it },
          label = { Text("Merchant UPI ID (Syncs to Okwin App)") },
          placeholder = { Text("merchant@okaxis") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("gateway_upi_input"),
        )
        OutlinedTextField(
          value = hmacSecret,
          onValueChange = { hmacSecret = it },
          label = { Text("GATEWAY_HMAC_SECRET (16+ chars)") },
          leadingIcon = { Icon(Icons.Filled.Key, contentDescription = null) },
          trailingIcon = {
            TextButton(onClick = { showSecret = !showSecret }) {
              Text(if (showSecret) "Hide" else "Show", fontSize = 11.sp)
            }
          },
          visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("gateway_hmac_input"),
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Enable Gateway in Okwin App", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
          Switch(checked = gatewayEnabled, onCheckedChange = { gatewayEnabled = it })
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Auto-forward UPI notifications", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
          Switch(checked = autoVerify, onCheckedChange = { autoVerify = it })
        }
        Button(
          onClick = { onSaveConfig(baseUrl, hmacSecret, autoVerify, upiId, gatewayEnabled) },
          enabled = !state.isBusy,
          colors = ButtonDefaults.buttonColors(containerColor = GatewayGold, contentColor = GatewayNavyBg),
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("gateway_save_config_button"),
        ) {
          Text("Save & Connect to Okwin App", fontWeight = FontWeight.ExtraBold)
        }
      }
    }

    Card(
      shape = RoundedCornerShape(16.dp),
      colors = CardDefaults.cardColors(containerColor = GatewaySurface),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(Icons.Filled.CloudDone, contentDescription = null, tint = GatewayGreen, modifier = Modifier.size(18.dp))
          Text("24/7 Cloud & Phone-Offline Mode", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        Text(
          text = "Orders, Checkout, UTRs, aur Vault 24/7 cloud server par chalte hain — aapka phone band ya data off ho tab bhi.",
          fontSize = 11.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          lineHeight = 16.sp,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Offline Alert Retry Queue", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(
              text =
                if (state.pendingOfflineAlerts > 0) "${state.pendingOfflineAlerts} UPI alert(s) queued — data ON hote hi sync honge"
                else "All caught up (0 pending offline alerts)",
              fontSize = 11.sp,
              color = if (state.pendingOfflineAlerts > 0) GatewayAmber else GatewayGreen,
            )
          }
          OutlinedButton(
            onClick = onSyncOfflineAlerts,
            enabled = !state.isBusy,
            modifier = Modifier.testTag("gateway_sync_offline_queue"),
          ) {
            Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Sync")
          }
        }
        val webhookUrl =
          if (state.config.gatewayBaseUrl.isNotBlank()) "${state.config.gatewayBaseUrl}/api/webhook/cloud-alert"
          else "https://<your-render-url>/api/webhook/cloud-alert"
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = GatewayNavyBg,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = "Phone Data OFF Auto-Verify (Google Apps Script Webhook)",
              fontSize = 11.sp,
              fontWeight = FontWeight.Bold,
              color = GatewayGold,
            )
            Text(
              text = webhookUrl,
              fontSize = 11.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
              onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Cloud Webhook URL", webhookUrl))
                onShowMessage("Cloud Webhook URL copied!", false)
              },
              modifier = Modifier.fillMaxWidth().testTag("copy_cloud_webhook_button"),
            ) {
              Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Copy Cloud Webhook URL", fontSize = 12.sp)
            }
          }
        }
      }
    }

    Card(
      shape = RoundedCornerShape(16.dp),
      colors = CardDefaults.cardColors(containerColor = GatewaySurface),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("24/7 Phone Background Checklist", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Notification Access", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(
              text = if (isListenerEnabled) "Active — listening to UPI alerts" else "Disabled — tap to enable",
              fontSize = 11.sp,
              color = if (isListenerEnabled) GatewayGreen else GatewayAmber,
            )
          }
          OutlinedButton(onClick = onOpenNotificationSettings) {
            Text(if (isListenerEnabled) "Active" else "Enable")
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Battery Optimization", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(
              text = if (isBatteryUnrestricted) "Unrestricted (24/7 Ready)" else "Optimized — tap to set Unrestricted",
              fontSize = 11.sp,
              color = if (isBatteryUnrestricted) GatewayGreen else GatewayAmber,
            )
          }
          OutlinedButton(onClick = onOpenBatterySettings) {
            Icon(Icons.Filled.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(if (isBatteryUnrestricted) "OK" else "Fix")
          }
        }
      }
    }

    Card(
      shape = RoundedCornerShape(16.dp),
      colors = CardDefaults.cardColors(containerColor = GatewaySurface),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Admin Account Security", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(
          text = "Locked to: ${AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL}",
          fontSize = 12.sp,
          color = GatewayGreen,
          fontWeight = FontWeight.SemiBold,
        )
        OutlinedButton(
          onClick = onResetPassword,
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("gateway_settings_reset_password"),
        ) {
          Icon(Icons.Filled.LockReset, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Text("Send Password Reset Email")
        }
      }
    }
  }
}

private fun isNotificationListenerActive(context: Context): Boolean {
  val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
  val cn = ComponentName(context, UpiNotificationListenerService::class.java)
  return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString())
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
  val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
  return pm.isIgnoringBatteryOptimizations(context.packageName)
}
