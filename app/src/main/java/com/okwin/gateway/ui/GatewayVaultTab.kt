package com.okwin.gateway.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CurrencyRupee
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.okwin.gateway.data.GatewayRestClient
import com.okwin.gateway.model.GatewayPayout
import com.okwin.gateway.model.PayoutAccount
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VaultTab(
  state: GatewayUiState,
  onSavePayoutAccount: (type: String, label: String, upiId: String, holderName: String, bankName: String, accountNumber: String, ifsc: String) -> Unit,
  onDeletePayoutAccount: (accountId: String) -> Unit,
  onInitiateWithdrawal: (amount: Int, accountId: String, method: String, upiId: String, holderName: String, bankName: String, accountNumber: String, ifsc: String, note: String) -> Unit,
  onCompleteWithdrawal: (payoutId: String, referenceId: String) -> Unit,
  onCancelWithdrawal: (payoutId: String) -> Unit,
  onClearPendingUpiUri: () -> Unit,
  onShowMessage: (String, Boolean) -> Unit,
) {
  val context = LocalContext.current
  val fmt = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.US) }

  var showAddAccountDialog by remember { mutableStateOf(false) }
  var withdrawInitialMethod by remember { mutableStateOf<String?>(null) }
  var withdrawPreselectedAccount by remember { mutableStateOf<PayoutAccount?>(null) }
  var completeTarget by remember { mutableStateOf<GatewayPayout?>(null) }
  var upiLaunchUri by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(state.pendingUpiSettlementUri) {
    val uri = state.pendingUpiSettlementUri
    if (!uri.isNullOrBlank()) {
      upiLaunchUri = uri
      onClearPendingUpiUri()
    }
  }

  val openUpiApp: (String) -> Unit = { rawUri ->
    val parsed = runCatching { Uri.parse(rawUri) }.getOrNull()
    if (parsed == null || parsed.scheme?.lowercase() != "upi") {
      onShowMessage("Invalid UPI settlement link.", true)
    } else {
      val intent = Intent(Intent.ACTION_VIEW, parsed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      runCatching { context.startActivity(intent) }
        .onFailure { onShowMessage("No UPI app installed on this device.", true) }
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Card(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, GatewayGreen.copy(alpha = 0.45f)),
      ) {
        Column(
          modifier =
            Modifier.fillMaxWidth()
              .background(
                Brush.linearGradient(
                  listOf(Color(0xFF0E2925), Color(0xFF13223D)),
                ),
              )
              .padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Surface(
              shape = RoundedCornerShape(999.dp),
              color = GatewayGreen.copy(alpha = 0.16f),
            ) {
              Text(
                text = "Merchant Vault Balance",
                color = GatewayGreen,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
              )
            }
            Icon(
              imageVector = Icons.Filled.AccountBalanceWallet,
              contentDescription = null,
              tint = GatewayGold,
              modifier = Modifier.size(22.dp),
            )
          }

          Text(
            text = "₹${state.vault.availableBalance}",
            fontSize = 32.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
          )
          Text(
            text = "User deposits stay tracked in your Gateway Vault until you withdraw to your UPI or Bank Account.",
            fontSize = 11.sp,
            color = Color(0xFFCBD5E1),
            lineHeight = 16.sp,
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            VaultMetricPill("Collected", "₹${state.vault.totalCollected}", GatewayGold, Modifier.weight(1f))
            VaultMetricPill("In Payout", "₹${state.vault.pendingWithdrawal}", GatewayAmber, Modifier.weight(1f))
            VaultMetricPill("Withdrawn", "₹${state.vault.totalWithdrawn}", GatewayGreen, Modifier.weight(1f))
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Button(
              onClick = {
                withdrawPreselectedAccount = null
                withdrawInitialMethod = "UPI"
              },
              enabled = !state.isBusy && state.config.gatewayBaseUrl.isNotBlank(),
              colors = ButtonDefaults.buttonColors(containerColor = GatewayGold, contentColor = GatewayNavyBg),
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.weight(1f).height(48.dp).testTag("vault_withdraw_upi_button"),
            ) {
              Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Withdraw UPI", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
            }
            OutlinedButton(
              onClick = {
                withdrawPreselectedAccount = null
                withdrawInitialMethod = "BANK"
              },
              enabled = !state.isBusy && state.config.gatewayBaseUrl.isNotBlank(),
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, GatewayGold.copy(alpha = 0.7f)),
              modifier = Modifier.weight(1f).height(48.dp).testTag("vault_withdraw_bank_button"),
            ) {
              Icon(Icons.Filled.AccountBalance, contentDescription = null, modifier = Modifier.size(16.dp), tint = GatewayGold)
              Spacer(modifier = Modifier.width(6.dp))
              Text("Bank Transfer", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = GatewayGold)
            }
          }
        }
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "My Payout Destinations",
          fontWeight = FontWeight.Bold,
          fontSize = 15.sp,
          color = Color.White,
        )
        TextButton(
          onClick = { showAddAccountDialog = true },
          enabled = !state.isBusy && state.config.gatewayBaseUrl.isNotBlank(),
          modifier = Modifier.heightIn(min = 48.dp).testTag("vault_add_account_button"),
        ) {
          Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Add UPI / Bank", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
      }
    }

    if (state.payoutAccounts.isEmpty()) {
      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = GatewaySurface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          Text(
            text = "Save your personal UPI ID or Bank Account here so you can settle collected gateway funds in 1 tap.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
          )
        }
      }
    } else {
      items(state.payoutAccounts, key = { it.id }) { acc ->
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = GatewaySurface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              modifier = Modifier.weight(1f),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Box(
                modifier =
                  Modifier.size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(GatewayGold.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = if (acc.type == "BANK") Icons.Filled.AccountBalance else Icons.Filled.QrCode2,
                  contentDescription = acc.type,
                  tint = GatewayGold,
                  modifier = Modifier.size(20.dp),
                )
              }
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = acc.label,
                  fontWeight = FontWeight.Bold,
                  fontSize = 13.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = acc.maskedDestination,
                  fontSize = 12.sp,
                  color = GatewayGreen,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                if (acc.type == "BANK" && acc.ifsc.isNotBlank()) {
                  Text(
                    text = "${acc.holderName} • IFSC: ${acc.ifsc}",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              TextButton(
                onClick = {
                  withdrawPreselectedAccount = acc
                  withdrawInitialMethod = acc.type
                },
                enabled = !state.isBusy,
                modifier = Modifier.heightIn(min = 48.dp),
              ) {
                Text("Withdraw", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = GatewayGold)
              }
              IconButton(
                onClick = { onDeletePayoutAccount(acc.id) },
                enabled = !state.isBusy,
              ) {
                Icon(
                  imageVector = Icons.Filled.DeleteOutline,
                  contentDescription = "Remove payout account",
                  tint = GatewayRed,
                )
              }
            }
          }
        }
      }
    }

    item {
      Text(
        text = "Settlement & Withdrawal History",
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        color = Color.White,
        modifier = Modifier.padding(top = 4.dp),
      )
    }

    if (state.payouts.isEmpty()) {
      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = GatewaySurface),
        ) {
          Text(
            text = "No withdrawals yet. Collected user deposits remain safely in your Vault Balance.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(18.dp),
          )
        }
      }
    } else {
      items(state.payouts, key = { it.payoutId }) { payout ->
        val statusColor =
          when (payout.status) {
            "Completed" -> GatewayGreen
            "Cancelled" -> GatewayRed
            else -> GatewayAmber
          }
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = GatewaySurface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "₹${payout.amount} (${payout.method})",
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                color = GatewayGold,
              )
              Surface(
                shape = RoundedCornerShape(999.dp),
                color = statusColor.copy(alpha = 0.14f),
              ) {
                Text(
                  text = payout.status,
                  color = statusColor,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
              }
            }
            Text(
              text = "${payout.destinationLabel}: ${payout.maskedDestination}",
              fontSize = 12.sp,
              fontWeight = FontWeight.SemiBold,
            )
            if (payout.referenceId.isNotBlank()) {
              Text(
                text = "Ref / UTR: ${payout.referenceId}",
                fontSize = 11.sp,
                color = GatewayGreen,
                fontWeight = FontWeight.SemiBold,
              )
            }
            if (payout.createdAtMs > 0L) {
              Text(
                text = "${payout.payoutId} • ${fmt.format(Date(payout.createdAtMs))}",
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (payout.status == "Processing") {
              Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                if (payout.upiSettlementUri.isNotBlank()) {
                  OutlinedButton(
                    onClick = { openUpiApp(payout.upiSettlementUri) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                  ) {
                    Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Pay UPI", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                  }
                }
                Button(
                  onClick = { completeTarget = payout },
                  enabled = !state.isBusy,
                  colors = ButtonDefaults.buttonColors(containerColor = GatewayGreen, contentColor = Color.White),
                  modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                  Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                  Spacer(modifier = Modifier.width(4.dp))
                  Text("Mark Settled", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                IconButton(
                  onClick = { onCancelWithdrawal(payout.payoutId) },
                  enabled = !state.isBusy,
                ) {
                  Icon(Icons.Filled.Close, contentDescription = "Cancel & Refund to Vault", tint = GatewayRed)
                }
              }
            }
          }
        }
      }
    }
  }

  if (showAddAccountDialog) {
    AddPayoutAccountDialog(
      isBusy = state.isBusy,
      onDismiss = { showAddAccountDialog = false },
      onSave = { type, label, upiId, holderName, bankName, accountNumber, ifsc ->
        onSavePayoutAccount(type, label, upiId, holderName, bankName, accountNumber, ifsc)
        showAddAccountDialog = false
      },
      onError = { msg -> onShowMessage(msg, true) },
    )
  }

  withdrawInitialMethod?.let { initialMethod ->
    WithdrawFundsDialog(
      availableBalance = state.vault.availableBalance,
      savedAccounts = state.payoutAccounts,
      initialMethod = initialMethod,
      preselectedAccount = withdrawPreselectedAccount,
      isBusy = state.isBusy,
      onDismiss = {
        withdrawInitialMethod = null
        withdrawPreselectedAccount = null
      },
      onSubmit = { amount, accountId, method, upiId, holderName, bankName, accountNumber, ifsc, note ->
        onInitiateWithdrawal(amount, accountId, method, upiId, holderName, bankName, accountNumber, ifsc, note)
        withdrawInitialMethod = null
        withdrawPreselectedAccount = null
      },
      onError = { msg -> onShowMessage(msg, true) },
    )
  }

  completeTarget?.let { target ->
    var refInput by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { completeTarget = null },
      title = { Text("Confirm Settlement ₹${target.amount}") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Destination: ${target.maskedDestination}",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
            value = refInput,
            onValueChange = { refInput = it.filter { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' }.take(32) },
            label = { Text("UTR / Bank Ref ID (Optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            onCompleteWithdrawal(target.payoutId, refInput)
            completeTarget = null
          },
        ) {
          Text("Mark Completed")
        }
      },
      dismissButton = {
        TextButton(onClick = { completeTarget = null }) { Text("Cancel") }
      },
    )
  }

  upiLaunchUri?.let { uri ->
    AlertDialog(
      onDismissRequest = { upiLaunchUri = null },
      title = { Text("Open UPI App to Settle?") },
      text = {
        Text(
          text = "Your withdrawal record is locked in the Gateway Vault. Tap below to open your UPI app and complete the payout to your personal UPI ID.",
          fontSize = 13.sp,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            upiLaunchUri = null
            openUpiApp(uri)
          },
          colors = ButtonDefaults.buttonColors(containerColor = GatewayGold, contentColor = GatewayNavyBg),
        ) {
          Text("Open UPI App", fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { upiLaunchUri = null }) { Text("Later") }
      },
    )
  }
}

@Composable
private fun VaultMetricPill(
  label: String,
  value: String,
  color: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(12.dp),
    color = Color.White.copy(alpha = 0.06f),
  ) {
    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
      Text(label, fontSize = 10.sp, color = Color(0xFF94A3B8))
      Text(value, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = color)
    }
  }
}

@Composable
private fun AddPayoutAccountDialog(
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSave: (String, String, String, String, String, String, String) -> Unit,
  onError: (String) -> Unit,
) {
  var type by remember { mutableStateOf("UPI") }
  var label by remember { mutableStateOf("") }
  var upiId by remember { mutableStateOf("") }
  var holderName by remember { mutableStateOf("") }
  var bankName by remember { mutableStateOf("") }
  var accountNumber by remember { mutableStateOf("") }
  var ifsc by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Save Payout Destination") },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = type == "UPI",
            onClick = { type = "UPI" },
            label = { Text("UPI ID") },
          )
          FilterChip(
            selected = type == "BANK",
            onClick = { type = "BANK" },
            label = { Text("Bank Account") },
          )
        }
        OutlinedTextField(
          value = label,
          onValueChange = { label = it.take(40) },
          label = { Text("Label (e.g. My GPay / HDFC Main)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        if (type == "UPI") {
          OutlinedTextField(
            value = upiId,
            onValueChange = { upiId = it },
            label = { Text("Your Personal UPI ID") },
            placeholder = { Text("yourname@okaxis") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        } else {
          OutlinedTextField(
            value = holderName,
            onValueChange = { holderName = it.take(60) },
            label = { Text("Account Holder Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = bankName,
            onValueChange = { bankName = it.take(50) },
            label = { Text("Bank Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = accountNumber,
            onValueChange = { accountNumber = it.filter { ch -> ch.isDigit() }.take(18) },
            label = { Text("Account Number") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = ifsc,
            onValueChange = { ifsc = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(11) },
            label = { Text("IFSC Code") },
            placeholder = { Text("HDFC0001234") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    },
    confirmButton = {
      Button(
        enabled = !isBusy,
        onClick = {
          if (label.trim().length < 2) {
            onError("Enter an account label.")
            return@Button
          }
          if (type == "UPI" && !GatewayRestClient.isValidUpiId(upiId)) {
            onError("Enter a valid UPI ID (example@bank).")
            return@Button
          }
          if (type == "BANK") {
            if (holderName.trim().length < 2 || bankName.trim().length < 2) {
              onError("Enter account holder and bank name.")
              return@Button
            }
            if (!GatewayRestClient.isValidBankAccount(accountNumber)) {
              onError("Account number must be 9–18 digits.")
              return@Button
            }
            if (!GatewayRestClient.isValidIfsc(ifsc)) {
              onError("Enter a valid 11-character IFSC code.")
              return@Button
            }
          }
          onSave(type, label, upiId, holderName, bankName, accountNumber, ifsc)
        },
      ) {
        Text("Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}

@Composable
private fun WithdrawFundsDialog(
  availableBalance: Int,
  savedAccounts: List<PayoutAccount>,
  initialMethod: String,
  preselectedAccount: PayoutAccount?,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (Int, String, String, String, String, String, String, String, String) -> Unit,
  onError: (String) -> Unit,
) {
  var method by remember { mutableStateOf(preselectedAccount?.type ?: initialMethod) }
  var selectedAccountId by remember { mutableStateOf(preselectedAccount?.id ?: "") }
  var amountInput by remember { mutableStateOf("") }
  var upiId by remember { mutableStateOf("") }
  var holderName by remember { mutableStateOf("") }
  var bankName by remember { mutableStateOf("") }
  var accountNumber by remember { mutableStateOf("") }
  var ifsc by remember { mutableStateOf("") }
  var note by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Withdraw from Gateway Vault") },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = "Available Balance: ₹$availableBalance",
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold,
          color = GatewayGreen,
        )
        OutlinedTextField(
          value = amountInput,
          onValueChange = { amountInput = it.filter { ch -> ch.isDigit() }.take(6) },
          label = { Text("Withdraw Amount (₹)") },
          leadingIcon = { Icon(Icons.Filled.CurrencyRupee, contentDescription = null) },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("vault_withdraw_amount_input"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(100, 500, 1000, availableBalance).distinct().filter { it > 0 }.take(4).forEach { amt ->
            FilterChip(
              selected = amountInput == amt.toString(),
              onClick = { amountInput = amt.toString() },
              label = { Text(if (amt == availableBalance) "All" else "₹$amt", fontSize = 11.sp) },
            )
          }
        }

        if (savedAccounts.isNotEmpty()) {
          Text("Use Saved Destination (Optional)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          savedAccounts.forEach { acc ->
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = if (selectedAccountId == acc.id) GatewayGold.copy(alpha = 0.16f) else GatewayNavyBg,
              border = BorderStroke(1.dp, if (selectedAccountId == acc.id) GatewayGold else MaterialTheme.colorScheme.outlineVariant),
              modifier =
                Modifier.fillMaxWidth().clickable {
                  selectedAccountId = if (selectedAccountId == acc.id) "" else acc.id
                  method = acc.type
                },
            ) {
              Column(modifier = Modifier.padding(10.dp)) {
                Text(acc.label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(acc.maskedDestination, fontSize = 11.sp, color = GatewayGreen)
              }
            }
          }
        }

        if (selectedAccountId.isBlank()) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
              selected = method == "UPI",
              onClick = { method = "UPI" },
              label = { Text("My UPI") },
            )
            FilterChip(
              selected = method == "BANK",
              onClick = { method = "BANK" },
              label = { Text("My Bank Account") },
            )
          }
          if (method == "UPI") {
            OutlinedTextField(
              value = upiId,
              onValueChange = { upiId = it },
              label = { Text("Receiver UPI ID") },
              placeholder = { Text("yourname@okaxis") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
          } else {
            OutlinedTextField(
              value = holderName,
              onValueChange = { holderName = it.take(60) },
              label = { Text("Account Holder Name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = bankName,
              onValueChange = { bankName = it.take(50) },
              label = { Text("Bank Name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = accountNumber,
              onValueChange = { accountNumber = it.filter { ch -> ch.isDigit() }.take(18) },
              label = { Text("Account Number") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = ifsc,
              onValueChange = { ifsc = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(11) },
              label = { Text("IFSC Code") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }

        OutlinedTextField(
          value = note,
          onValueChange = { note = it.take(100) },
          label = { Text("Settlement Note (Optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        enabled = !isBusy,
        colors = ButtonDefaults.buttonColors(containerColor = GatewayGold, contentColor = GatewayNavyBg),
        onClick = {
          val amt = amountInput.toIntOrNull() ?: 0
          if (amt <= 0) {
            onError("Enter a valid withdrawal amount.")
            return@Button
          }
          if (amt > availableBalance) {
            onError("Insufficient vault balance (Available: ₹$availableBalance).")
            return@Button
          }
          if (selectedAccountId.isBlank()) {
            if (method == "UPI" && !GatewayRestClient.isValidUpiId(upiId)) {
              onError("Enter a valid UPI ID (example@bank).")
              return@Button
            }
            if (method == "BANK") {
              if (holderName.trim().length < 2 || bankName.trim().length < 2 ||
                !GatewayRestClient.isValidBankAccount(accountNumber) || !GatewayRestClient.isValidIfsc(ifsc)
              ) {
                onError("Enter valid holder name, bank name, 9–18 digit account no., and IFSC.")
                return@Button
              }
            }
          }
          onSubmit(amt, selectedAccountId, method, upiId, holderName, bankName, accountNumber, ifsc, note)
        },
      ) {
        Text("Withdraw ₹${amountInput.ifBlank { "0" }}", fontWeight = FontWeight.ExtraBold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
