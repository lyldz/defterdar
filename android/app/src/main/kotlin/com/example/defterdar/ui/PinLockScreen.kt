package com.example.defterdar.ui

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.example.defterdar.R
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.security.BiometricHelper
import com.example.defterdar.ui.theme.DefterdarColors
import kotlinx.coroutines.launch

private const val PREFS_NAME = "defterdar_prefs"
private const val KEY_SERVER_URL = "server_url"
internal const val KEY_PIN_LENGTH = "pin_length"
internal const val KEY_USER2_ENABLED = "user2_enabled"

/** PIN yalnız bilinen uzunlukta kendiliğinden gönderilir; iki kullanıcının uzunluğu farklı olabileceği için ✓ beklenir. */
internal fun shouldAutoSubmitPin(length: Int, savedLength: Int, user2Enabled: Boolean): Boolean =
    !user2Enabled && length == savedLength

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PinLockScreen(onUnlockSuccess: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val shakeOffset = remember { Animatable(0f) }

    val canUseBiometric = remember {
        context is FragmentActivity &&
            BiometricHelper.isDeviceSupported(context) &&
            BiometricHelper.getSavedPin(context) != null
    }

    var serverUrl by remember {
        val saved = prefs.getString(KEY_SERVER_URL, null)
        val initial = if (!saved.isNullOrBlank()) saved else DefterdarApi.baseUrl
        DefterdarApi.baseUrl = initial
        mutableStateOf(initial)
    }
    var pin by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var showServerSheet by remember { mutableStateOf(false) }
    var serverDraft by remember { mutableStateOf(serverUrl) }

    fun triggerPinErrorShake() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            listOf(-12f, 12f, -9f, 9f, -5f, 5f, 0f).forEach { target ->
                shakeOffset.animateTo(target, animationSpec = tween(durationMillis = 42))
            }
        }
    }

    fun attemptLogin(enteredPin: String) {
        if (enteredPin.isBlank() || isSubmitting) return
        scope.launch {
            isSubmitting = true
            errorMsg = ""
            val cleanUrl = serverUrl.trim().trimEnd('/')
            DefterdarApi.baseUrl = cleanUrl
            prefs.edit().putString(KEY_SERVER_URL, cleanUrl).apply()
            val res = DefterdarApi.login(enteredPin)
            isSubmitting = false
            res.onSuccess {
                BiometricHelper.savePinIfEnabled(context, enteredPin)
                prefs.edit().putInt(KEY_PIN_LENGTH, enteredPin.length).apply()
                onUnlockSuccess()
            }.onFailure { err ->
                // PIN uzunluğu değişmiş olabilir: sonraki denemede ✓ beklenir
                prefs.edit().remove(KEY_PIN_LENGTH).apply()
                errorMsg = err.message ?: "Hatalı PIN kodu"
                pin = ""
                triggerPinErrorShake()
            }
        }
    }

    fun launchBiometricPrompt() {
        val act = context as? FragmentActivity ?: return
        val savedPin = BiometricHelper.getSavedPin(context) ?: return
        BiometricHelper.authenticate(
            activity = act,
            onSuccess = { attemptLogin(savedPin) },
            onError = { msg -> errorMsg = msg }
        )
    }

    LaunchedEffect(canUseBiometric) {
        if (canUseBiometric) {
            launchBiometricPrompt()
        }
    }

    fun onDigitTap(digit: String) {
        if (isSubmitting || pin.length >= 8) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        errorMsg = ""
        val next = pin + digit
        pin = next
        if (shouldAutoSubmitPin(next.length, prefs.getInt(KEY_PIN_LENGTH, 0), prefs.getBoolean(KEY_USER2_ENABLED, false))) {
            attemptLogin(next)
        }
    }

    fun onBackspaceTap() {
        if (isSubmitting || pin.isEmpty()) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        errorMsg = ""
        pin = pin.dropLast(1)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DefterdarColors.CanvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Üst: Marka logosu, başlık ve PIN göstergesi
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 28.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    shadowElevation = 6.dp,
                    color = DefterdarColors.SurfaceCard
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_brand_badge),
                        contentDescription = "Defterdar Logo",
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(22.dp))
                    )
                }

                Spacer(Modifier.height(16.dp))

                Text(
                    text = "Defterdar",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.5).sp,
                    color = DefterdarColors.InkPrimary
                )

                Spacer(Modifier.height(4.dp))

                Text(
                    text = "PIN kodunuzu girip ✓ tuşuna basın",
                    fontSize = 14.sp,
                    color = DefterdarColors.InkSecondary
                )

                Spacer(Modifier.height(28.dp))

                // 4 noktalı (uzun PIN'de genişleyen) animasyonlu PIN göstergesi
                val dotCount = maxOf(4, pin.length)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .height(24.dp)
                        .offset(x = shakeOffset.value.dp)
                ) {
                    repeat(dotCount) { index ->
                        val filled = index < pin.length
                        val hasError = errorMsg.isNotEmpty()
                        val dotColor by animateColorAsState(
                            targetValue = when {
                                hasError -> DefterdarColors.Coral
                                filled -> DefterdarColors.BrandNavyDark
                                else -> Color.Transparent
                            },
                            label = "pinDotColor"
                        )
                        val dotBorderColor by animateColorAsState(
                            targetValue = when {
                                hasError -> DefterdarColors.Coral
                                filled -> DefterdarColors.BrandNavyDark
                                else -> DefterdarColors.BorderStrong
                            },
                            label = "pinDotBorder"
                        )
                        val dotSize by animateDpAsState(
                            targetValue = if (filled) 15.dp else 13.dp,
                            label = "pinDotSize"
                        )
                        Box(
                            modifier = Modifier
                                .size(dotSize)
                                .clip(CircleShape)
                                .background(dotColor)
                                .border(1.5.dp, dotBorderColor, CircleShape)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                Box(
                    modifier = Modifier.height(22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSubmitting) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = DefterdarColors.BrandNavy
                            )
                            Text(
                                text = "Doğrulanıyor...",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = DefterdarColors.InkSecondary
                            )
                        }
                    } else if (errorMsg.isNotEmpty()) {
                        Text(
                            text = errorMsg,
                            color = DefterdarColors.Coral,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 2
                        )
                    }
                }
            }

            // Orta: Ferah dairesel tuş takımı
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9")
                )
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        row.forEach { digit ->
                            PinDigitButton(
                                digit = digit,
                                enabled = !isSubmitting,
                                onClick = { onDigitTap(digit) }
                            )
                        }
                    }
                }

                // Alt satır: Geri Sil — 0 — Onayla
                Row(
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Geri sil (Backspace)
                    Surface(
                        onClick = { onBackspaceTap() },
                        enabled = !isSubmitting && pin.isNotEmpty(),
                        shape = CircleShape,
                        color = Color.Transparent,
                        modifier = Modifier.size(72.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_backspace),
                                contentDescription = "Sil",
                                tint = if (pin.isNotEmpty()) DefterdarColors.InkPrimary else DefterdarColors.InkMuted,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    PinDigitButton(
                        digit = "0",
                        enabled = !isSubmitting,
                        onClick = { onDigitTap("0") }
                    )

                    // Onayla (Check)
                    Surface(
                        onClick = { attemptLogin(pin) },
                        enabled = !isSubmitting && pin.isNotEmpty(),
                        shape = CircleShape,
                        color = if (pin.isNotEmpty()) DefterdarColors.BrandNavyDark else DefterdarColors.SurfaceSubtle,
                        shadowElevation = if (pin.isNotEmpty()) 3.dp else 0.dp,
                        modifier = Modifier.size(72.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_check),
                                contentDescription = "Giriş Yap",
                                tint = if (pin.isNotEmpty()) Color.White else DefterdarColors.InkMuted,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }

            // Alt: Biyometrik giriş (aktifse) + Minimal Sunucu Bağlantısı
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (canUseBiometric) {
                    Surface(
                        onClick = { launchBiometricPrompt() },
                        shape = RoundedCornerShape(999.dp),
                        color = DefterdarColors.BrandNavySoft,
                        border = BorderStroke(1.dp, DefterdarColors.BrandNavyBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_fingerprint),
                                contentDescription = "Biyometrik Giriş",
                                tint = DefterdarColors.BrandNavy,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Parmak İzi / Yüz ile Giriş",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = DefterdarColors.BrandNavy
                            )
                        }
                    }
                }

                Surface(
                    onClick = {
                        serverDraft = serverUrl
                        showServerSheet = true
                    },
                    shape = RoundedCornerShape(999.dp),
                    color = DefterdarColors.SurfaceCard,
                    border = BorderStroke(1.dp, DefterdarColors.BorderHairline)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_server),
                            contentDescription = null,
                            tint = DefterdarColors.InkSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Sunucu Bağlantısı",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = DefterdarColors.InkSecondary
                        )
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(DefterdarColors.Emerald)
                        )
                    }
                }
            }
        }
    }

    if (showServerSheet) {
        var serverErr by remember { mutableStateOf("") }
        var isTesting by remember { mutableStateOf(false) }
        var testSuccessMsg by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showServerSheet = false },
            containerColor = DefterdarColors.SurfaceCard,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Sunucu Bağlantı Adresi",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = DefterdarColors.InkPrimary
                )
                Text(
                    text = "Defterdar arka uç sunucusunun Tailscale veya yerel ağ adresini girin. Değişiklik cihazda kalıcı olarak saklanır.",
                    fontSize = 13.sp,
                    color = DefterdarColors.InkSecondary
                )
                OutlinedTextField(
                    value = serverDraft,
                    onValueChange = { serverDraft = it; serverErr = ""; testSuccessMsg = "" },
                    singleLine = true,
                    label = { Text("Sunucu URL") },
                    placeholder = { Text("http://100.110.62.3:8765") },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        val valid = normalizeServerUrl(serverDraft)
                        if (valid == null) {
                            serverErr = "Geçerli bir adres girin (http:// veya https:// ile başlamalı)."
                            testSuccessMsg = ""
                        } else {
                            scope.launch {
                                isTesting = true
                                serverErr = ""
                                testSuccessMsg = ""
                                val res = DefterdarApi.testConnection(valid)
                                isTesting = false
                                res.onSuccess { ms ->
                                    testSuccessMsg = "Bağlantı başarılı ($ms ms)"
                                }.onFailure { err ->
                                    serverErr = err.message ?: "Sunucuya ulaşılamadı"
                                }
                            }
                        }
                    },
                    enabled = !isTesting,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Text(
                        if (isTesting) "Bağlantı test ediliyor..." else "Bağlantıyı Test Et",
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (testSuccessMsg.isNotEmpty()) {
                    Text(testSuccessMsg, color = DefterdarColors.EmeraldDark, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                if (serverErr.isNotEmpty()) {
                    Text(serverErr, color = DefterdarColors.Coral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showServerSheet = false },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Vazgeç", fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = {
                            val valid = normalizeServerUrl(serverDraft)
                            if (valid == null) {
                                serverErr = "Geçerli bir adres girin (http:// veya https:// ile başlamalı)."
                            } else {
                                serverUrl = valid
                                DefterdarApi.baseUrl = valid
                                prefs.edit().putString(KEY_SERVER_URL, valid).apply()
                                showServerSheet = false
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Kaydet", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PinDigitButton(
    digit: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = DefterdarColors.SurfaceCard,
        border = BorderStroke(1.dp, DefterdarColors.BorderHairline),
        shadowElevation = 2.dp,
        modifier = Modifier
            .size(72.dp)
            .shadow(0.dp, CircleShape)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = digit,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                color = DefterdarColors.InkPrimary
            )
        }
    }
}
