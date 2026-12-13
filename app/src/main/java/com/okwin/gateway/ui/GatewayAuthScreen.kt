package com.okwin.gateway.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.example.R
import com.okwin.gateway.model.AdminSecurityPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private tailrec fun Context?.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}

@Composable
fun GatewayAuthScreen(
  isBusy: Boolean,
  googleWebClientId: String = "",
  onSignIn: (String, String) -> Unit,
  onGoogleTokenSignIn: (String) -> Unit = {},
  onGoogleAuthError: (String) -> Unit = {},
  onForgotPassword: (String) -> Unit,
) {
  var email by remember { mutableStateOf(AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL) }
  var password by remember { mutableStateOf("") }
  var showPassword by remember { mutableStateOf(false) }
  var googleLaunching by remember { mutableStateOf(false) }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember(context) { CredentialManager.create(context) }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(
          Brush.verticalGradient(
            listOf(GatewayNavyBg, Color(0xFF0E1B36), GatewayNavyBg),
          ),
        )
        .statusBarsPadding()
        .imePadding()
        .verticalScroll(rememberScrollState())
        .padding(20.dp),
    contentAlignment = Alignment.Center,
  ) {
    Card(
      modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
      shape = RoundedCornerShape(24.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
      Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Box(
          modifier =
            Modifier.size(64.dp)
              .clip(CircleShape)
              .background(GatewayGold.copy(alpha = 0.14f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Filled.Shield,
            contentDescription = "Admin Shield",
            tint = GatewayGold,
            modifier = Modifier.size(34.dp),
          )
        }

        Spacer(modifier = Modifier.height(14.dp))
        Text(
          text = "Okwin Payment Gateway",
          fontSize = 21.sp,
          fontWeight = FontWeight.ExtraBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Surface(
          shape = RoundedCornerShape(999.dp),
          color = GatewayGreen.copy(alpha = 0.14f),
          border = BorderStroke(1.dp, GatewayGreen.copy(alpha = 0.45f)),
        ) {
          Text(
            text = "Admin Locked: ${AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL}",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = GatewayGreen,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
          )
        }

        Spacer(modifier = Modifier.height(20.dp))

        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          label = { Text("Authorized Admin Email") },
          leadingIcon = { Icon(Icons.Filled.Email, contentDescription = null) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
          modifier = Modifier.fillMaxWidth().testTag("gateway_email_input"),
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Admin Password") },
          leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
          trailingIcon = {
            IconButton(onClick = { showPassword = !showPassword }) {
              Icon(
                imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                contentDescription = if (showPassword) "Hide password" else "Show password",
              )
            }
          },
          singleLine = true,
          visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
          modifier = Modifier.fillMaxWidth().testTag("gateway_password_input"),
        )

        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          TextButton(
            onClick = { onForgotPassword(email) },
            enabled = !isBusy,
            modifier = Modifier.testTag("gateway_forgot_password_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.LockReset,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.size(6.dp))
            Text("Forgot / Reset Password", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Button(
          onClick = { onSignIn(email, password) },
          enabled = !isBusy && !googleLaunching,
          shape = RoundedCornerShape(14.dp),
          colors = ButtonDefaults.buttonColors(containerColor = GatewayGold, contentColor = GatewayNavyBg),
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("gateway_login_button"),
        ) {
          if (isBusy) {
            CircularProgressIndicator(
              strokeWidth = 2.dp,
              color = GatewayNavyBg,
              modifier = Modifier.size(20.dp),
            )
          } else {
            Text("Sign In as Admin", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
          }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          HorizontalDivider(modifier = Modifier.weight(1f))
          Text("OR", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          HorizontalDivider(modifier = Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(12.dp))

        OutlinedButton(
          onClick = {
            val activity = context.findActivity()
            if (activity == null) {
              onGoogleAuthError("Unable to launch Google Sign-In without Activity context.")
              return@OutlinedButton
            }
            val clientId = googleWebClientId.ifBlank {
              context.getString(R.string.google_web_client_id).trim()
            }
            if (clientId.isBlank()) {
              onGoogleAuthError(
                "Add Google Web Client ID in settings/general.googleWebClientId or config.xml first.",
              )
              return@OutlinedButton
            }
            googleLaunching = true
            scope.launch {
              try {
                val option = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
                val req = GetCredentialRequest.Builder().addCredentialOption(option).build()
                val cred = credentialManager.getCredential(activity, req).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                  val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                  googleLaunching = false
                  onGoogleTokenSignIn(token)
                } else {
                  googleLaunching = false
                  onGoogleAuthError("Unexpected Google credential response.")
                }
              } catch (e: GetCredentialCancellationException) {
                Log.w("GatewayAuth", "Google Sign-In cancelled: ${e.message}", e)
                googleLaunching = false
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                Log.e("GatewayAuth", "Google Sign-In failed", e)
                googleLaunching = false
                onGoogleAuthError(e.localizedMessage ?: "Google Sign-In failed.")
              }
            }
          },
          enabled = !isBusy && !googleLaunching,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("gateway_google_signin_button"),
        ) {
          if (googleLaunching) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
          } else {
            Box(
              modifier =
                Modifier.size(22.dp)
                  .clip(CircleShape)
                  .background(Color.White),
              contentAlignment = Alignment.Center,
            ) {
              Text("G", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = Color(0xFF4285F4))
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text("Continue with Google (Admin)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
          }
        }

        Spacer(modifier = Modifier.height(14.dp))
        Text(
          text = "Normal player accounts cannot sign in or reset passwords here. Access is strictly restricted to ${AdminSecurityPolicy.ALLOWED_ADMIN_EMAIL}.",
          fontSize = 11.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          lineHeight = 16.sp,
        )
      }
    }
  }
}
