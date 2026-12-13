package com.okwin.gateway

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.okwin.gateway.ui.GatewayAuthScreen
import com.okwin.gateway.ui.GatewayDashboardScreen
import com.okwin.gateway.ui.GatewayGreen
import com.okwin.gateway.ui.GatewayNavyBg
import com.okwin.gateway.ui.GatewayRed
import com.okwin.gateway.ui.GatewayTheme
import com.okwin.gateway.ui.GatewayViewModel
import com.okwin.gateway.ui.ProvideSafeTextToolbar
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      GatewayTheme {
        ProvideSafeTextToolbar {
          val vm: GatewayViewModel = viewModel()
          val state by vm.uiState.collectAsStateWithLifecycle()

          val notifPermLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
          LaunchedEffect(state.session?.uid) {
            if (state.session != null && Build.VERSION.SDK_INT >= 33) {
              val granted =
                ContextCompat.checkSelfPermission(
                  this@MainActivity,
                  Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
              if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
              }
            }
          }

          LaunchedEffect(state.bannerMessage) {
            if (state.bannerMessage != null) {
              delay(3500L)
              vm.dismissBanner()
            }
          }

          Box(modifier = Modifier.fillMaxSize().background(GatewayNavyBg)) {
            when {
              state.isBootstrapping -> {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
              }
              state.session == null -> {
                GatewayAuthScreen(
                  isBusy = state.isBusy,
                  googleWebClientId = state.googleWebClientId,
                  onSignIn = vm::signInAdmin,
                  onGoogleTokenSignIn = vm::signInAdminWithGoogleToken,
                  onGoogleAuthError = vm::reportAuthError,
                  onForgotPassword = vm::sendPasswordReset,
                )
              }
              else -> {
                GatewayDashboardScreen(
                  state = state,
                  onSelectTab = vm::selectTab,
                  onRefresh = { vm.refreshDashboard(silent = false) },
                  onApproveOrder = vm::approveOrder,
                  onRejectOrder = vm::rejectOrder,
                  onSavePayoutAccount = vm::savePayoutAccount,
                  onDeletePayoutAccount = vm::deletePayoutAccount,
                  onInitiateWithdrawal = vm::initiateWithdrawal,
                  onCompleteWithdrawal = vm::completeWithdrawal,
                  onCancelWithdrawal = vm::cancelWithdrawal,
                  onClearPendingUpiUri = vm::clearPendingUpiSettlementUri,
                  onShowMessage = vm::showBannerMessage,
                  onSaveConfig = vm::saveConfig,
                  onSyncOfflineAlerts = vm::syncOfflineAlerts,
                  onResetAdminPassword = vm::sendPasswordReset,
                  onLogout = vm::logout,
                )
              }
            }

            AnimatedVisibility(
              visible = state.bannerMessage != null,
              modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp),
            ) {
              state.bannerMessage?.let { msg ->
                Surface(
                  shape = RoundedCornerShape(14.dp),
                  color = if (state.bannerIsError) GatewayRed else GatewayGreen,
                  shadowElevation = 6.dp,
                  modifier = Modifier.fillMaxWidth().clickable { vm.dismissBanner() },
                ) {
                  Text(
                    text = msg,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}
