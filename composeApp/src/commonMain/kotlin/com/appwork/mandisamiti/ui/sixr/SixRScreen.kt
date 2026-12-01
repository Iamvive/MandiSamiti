package com.appwork.mandisamiti.ui.sixr

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appwork.mandisamiti.domain.sixr.*
import com.appwork.mandisamiti.platform.MandiBackHandler
import com.appwork.mandisamiti.platform.PortalHandle
import com.appwork.mandisamiti.domain.math.MandiMathEngine
import com.appwork.mandisamiti.ui.components.*
import com.appwork.mandisamiti.ui.theme.*

@Composable
fun SixRUnsupported(isEnglish: Boolean, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MandiBackground)
    ) {
        MandiScreenHeader(
            title = "6R",
            onBack = onBack,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isEnglish) "eMandi filing works in the Android app only" else "ई-मंडी भरना सिर्फ़ Android ऐप में",
                color = MandiTextSecondary,
                fontSize = 16.sp,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SixRScreen(
    viewModel: SixRViewModel,
    portal: PortalHandle,
    isEnglish: Boolean,
    onBack: () -> Unit,
) {
    var showPortal by remember { mutableStateOf(false) }
    val uiState by viewModel.state.collectAsState()
    val dryRun by viewModel.dryRun.collectAsState()
    val submitting by viewModel.submitting.collectAsState()
    val currentUrl by portal.currentUrl.collectAsState()
    val leave = { if (!submitting) onBack() }
    val openPortal = {
        portal.openIfBlank(viewModel.formPath)
        showPortal = true
    }

    LaunchedEffect(Unit) {
        viewModel.load()
    }

    LaunchedEffect(uiState) {
        val state = uiState
        if (state is SixRUiState.Login && state.needsOtp) {
            showPortal = true
        }
    }

    LaunchedEffect(showPortal, uiState, currentUrl) {
        val loginState = uiState as? SixRUiState.Login ?: return@LaunchedEffect
        val url = currentUrl ?: return@LaunchedEffect
        if (showPortal &&
            loginState.needsOtp &&
            url != "about:blank" &&
            isAllowedPortalUrl(url) &&
            !url.contains("/Account/Login", ignoreCase = true) &&
            !url.contains("CheckOTP", ignoreCase = true)
        ) {
            showPortal = false
            viewModel.retry()
        }
    }

    MandiBackHandler {
        if (showPortal) {
            showPortal = false
        } else {
            leave()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MandiBackground)
    ) {
        MandiScreenHeader(
            title = "6R",
            onBack = leave,
            actions = {
                FilterChip(
                    selected = showPortal,
                    onClick = {
                        val next = !showPortal
                        if (next) portal.openIfBlank(viewModel.formPath)
                        showPortal = next
                    },
                    label = {
                        Text(
                            if (isEnglish) "Portal" else "पोर्टल",
                            fontSize = 12.sp,
                            color = if (showPortal) MandiTextPrimary else MandiTextSecondary
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MandiSurfaceElevated,
                        containerColor = Color.Transparent,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = showPortal,
                        borderColor = MandiBorder,
                        selectedBorderColor = MandiTextPrimary,
                    )
                )
            }
        )

        Box(modifier = Modifier.fillMaxSize()) {
            // Portal WebView host is always attached
            portal.content(Modifier.fillMaxSize())

            if (!showPortal) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MandiBackground)
                        .verticalScroll(rememberScrollState())
                        .imePadding()
                        .navigationBarsPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    when (val state = uiState) {
                        is SixRUiState.Loading -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = MandiPrimaryAction)
                            }
                        }

                        is SixRUiState.Sheet -> {
                            SheetContent(
                                state = state,
                                fieldMap = viewModel.fieldMap,
                                isEnglish = isEnglish,
                                onEdit = viewModel::edit,
                                onFill = viewModel::fill,
                            )
                        }

                        is SixRUiState.Working -> {
                            WorkingContent(step = state.step, isEnglish = isEnglish)
                        }

                        is SixRUiState.Login -> {
                            LoginContent(
                                state = state,
                                portal = portal,
                                isEnglish = isEnglish,
                                onLogin = viewModel::login,
                                onShowPortal = openPortal,
                                onRetryFill = viewModel::retry,
                            )
                        }

                        is SixRUiState.PickVariety -> {
                            PickVarietyContent(
                                options = state.options,
                                isEnglish = isEnglish,
                                onPick = viewModel::pickVariety,
                            )
                        }

                        is SixRUiState.Review -> {
                            ReviewContent(
                                review = state.review,
                                portal = portal,
                                isEnglish = isEnglish,
                                dryRun = dryRun,
                                onConfirm = viewModel::confirm,
                                onBackToSheet = viewModel::backToSheet,
                            )
                        }

                        is SixRUiState.Stopped -> {
                            StoppedContent(
                                state = state,
                                isEnglish = isEnglish,
                                onRetry = viewModel::fill,
                                onEditSheet = viewModel::backToSheet,
                                onShowPortal = openPortal,
                            )
                        }

                        is SixRUiState.Existing -> {
                            ExistingContent(
                                record = state.record,
                                isEnglish = isEnglish,
                                onCheckResult = viewModel::checkResult,
                                onBack = onBack,
                            )
                        }

                        is SixRUiState.CheckResult -> {
                            CheckResultContent(
                                state = state,
                                isEnglish = isEnglish,
                                onIssued = viewModel::markIssuedByUser,
                                onCheckAgain = viewModel::checkResult,
                                onNotIssued = viewModel::markNotIssuedByUser,
                                onShowPortal = openPortal,
                            )
                        }

                        is SixRUiState.Done -> {
                            DoneContent(state = state, isEnglish = isEnglish, onBack = onBack)
                        }

                        is SixRUiState.NotSubmitted -> {
                            NotSubmittedContent(
                                message = state.message,
                                isEnglish = isEnglish,
                                onRetry = viewModel::fill,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(48.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SheetContent(
    state: SixRUiState.Sheet,
    fieldMap: FieldMap,
    isEnglish: Boolean,
    onEdit: ((SheetChoices) -> SheetChoices) -> Unit,
    onFill: () -> Unit,
) {
    val draft = state.result.draft
    val reused = state.result.reused
    val issuesByField = remember(state.issues) {
        state.issues.associateBy { it.field }
    }
    fun issueMsg(field: SixRField): String? = issuesByField[field]?.let { if (isEnglish) it.en else it.hi }

    var tradeMandi by remember(state.result.draft.lotId) { mutableStateOf(draft.tradeMandi) }
    var sellerDetails by remember(state.result.draft.lotId) { mutableStateOf(draft.sellerDetails) }
    var sellerMobile by remember(state.result.draft.lotId) { mutableStateOf(draft.sellerMobile) }
    var district by remember(state.result.draft.lotId) { mutableStateOf(draft.district) }

    LaunchedEffect(draft.tradeMandi) { if (tradeMandi.isEmpty() && draft.tradeMandi.isNotEmpty()) tradeMandi = draft.tradeMandi }
    LaunchedEffect(draft.sellerDetails) { if (sellerDetails.isEmpty() && draft.sellerDetails.isNotEmpty()) sellerDetails = draft.sellerDetails }
    LaunchedEffect(draft.sellerMobile) { if (sellerMobile.isEmpty() && draft.sellerMobile.isNotEmpty()) sellerMobile = draft.sellerMobile }
    LaunchedEffect(draft.district) { if (district.isEmpty() && draft.district.isNotEmpty()) district = draft.district }

    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = if (isEnglish) "eMandi 6R Form" else "ई-मंडी 6R प्रपत्र",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiTextPrimary
            )

            // 1. विक्रय स्थल / Sale site
            FieldWrapper(
                label = if (isEnglish) "Sale site" else "विक्रय स्थल",
                isReused = SixRField.TRADE_MANDI in reused,
                issue = issueMsg(SixRField.TRADE_MANDI),
                content = {
                    MandiFlatTextField(
                        value = tradeMandi,
                        onValueChange = { value ->
                            tradeMandi = value
                            onEdit { it.copy(tradeMandi = value) }
                        },
                        label = if (isEnglish) "Sale site" else "विक्रय स्थल",
                        isError = issuesByField[SixRField.TRADE_MANDI] != null,
                    )
                }
            )

            // 2. विक्रेता नाम व विवरण / Seller name and district
            FieldWrapper(
                label = if (isEnglish) "Seller name and details" else "विक्रेता नाम व विवरण",
                isReused = SixRField.SELLER in reused,
                issue = issueMsg(SixRField.SELLER),
                content = {
                    MandiFlatTextField(
                        value = sellerDetails,
                        onValueChange = { value ->
                            sellerDetails = value
                            onEdit { it.copy(sellerDetails = value) }
                        },
                        label = if (isEnglish) "Seller details" else "विक्रेता विवरण",
                        isError = issuesByField[SixRField.SELLER] != null,
                    )
                }
            )

            // 3. मोबाइल / Mobile
            FieldWrapper(
                label = if (isEnglish) "Mobile" else "मोबाइल",
                isReused = SixRField.MOBILE in reused,
                issue = issueMsg(SixRField.MOBILE),
                content = {
                    MandiFlatTextField(
                        value = sellerMobile,
                        onValueChange = { value ->
                            sellerMobile = value
                            onEdit { it.copy(sellerMobile = value) }
                        },
                        label = if (isEnglish) "Mobile" else "मोबाइल",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        isError = issuesByField[SixRField.MOBILE] != null,
                    )
                }
            )

            // 4. जिला / District
            FieldWrapper(
                label = if (isEnglish) "District" else "जिला",
                isReused = SixRField.DISTRICT in reused,
                issue = issueMsg(SixRField.DISTRICT),
                content = {
                    MandiFlatTextField(
                        value = district,
                        onValueChange = { value ->
                            district = value
                            onEdit { it.copy(district = value) }
                        },
                        label = if (isEnglish) "District" else "जिला",
                        isError = issuesByField[SixRField.DISTRICT] != null,
                    )
                }
            )

            // 5. फसल कोड / Crop
            var cropMenuExpanded by remember { mutableStateOf(false) }
            val selectedCropOption = fieldMap.cropOptions.firstOrNull { it.value == draft.cropCode }
            FieldWrapper(
                label = if (isEnglish) "Crop" else "फसल",
                caption = "${if (isEnglish) "Ledger crop: " else "खाता फसल: "}${draft.cropName}",
                isReused = SixRField.CROP in reused,
                issue = issueMsg(SixRField.CROP),
                content = {
                    Box {
                        MandiFlatTextField(
                            value = selectedCropOption?.label ?: draft.cropCode,
                            onValueChange = {},
                            label = if (isEnglish) "Crop" else "फसल",
                            readOnly = true,
                            trailingIcon = {
                                IconButton(onClick = { cropMenuExpanded = true }) {
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MandiTextSecondary)
                                }
                            },
                            modifier = Modifier.clickable { cropMenuExpanded = true }
                        )
                        DropdownMenu(
                            expanded = cropMenuExpanded,
                            onDismissRequest = { cropMenuExpanded = false }
                        ) {
                            fieldMap.cropOptions.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text("${option.label} (${option.value})") },
                                    onClick = {
                                        cropMenuExpanded = false
                                        onEdit { it.copy(cropCode = option.value) }
                                    }
                                )
                            }
                        }
                    }
                }
            )

            // 6. किस्म / Variety
            var varietyMenuExpanded by remember { mutableStateOf(false) }
            val selectedVarietyOption = state.varieties.firstOrNull { it.value == draft.varietyCode }
            FieldWrapper(
                label = if (isEnglish) "Variety" else "किस्म",
                caption = if (state.varieties.isEmpty()) {
                    if (isEnglish) "Will be picked from the portal" else "पोर्टल से चुनेंगे"
                } else null,
                isReused = SixRField.VARIETY in reused,
                issue = issueMsg(SixRField.VARIETY),
                content = {
                    if (state.varieties.isEmpty()) {
                        Text(
                            text = if (isEnglish) "Will be picked from the portal" else "पोर्टल से चुनेंगे",
                            color = MandiTextSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    } else {
                        Box {
                            MandiFlatTextField(
                                value = selectedVarietyOption?.label ?: draft.varietyName.ifBlank { draft.varietyCode },
                                onValueChange = {},
                                label = if (isEnglish) "Variety" else "किस्म",
                                readOnly = true,
                                trailingIcon = {
                                    IconButton(onClick = { varietyMenuExpanded = true }) {
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MandiTextSecondary)
                                    }
                                },
                                modifier = Modifier.clickable { varietyMenuExpanded = true }
                            )
                            DropdownMenu(
                                expanded = varietyMenuExpanded,
                                onDismissRequest = { varietyMenuExpanded = false }
                            ) {
                                state.varieties.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.label) },
                                        onClick = {
                                            varietyMenuExpanded = false
                                            onEdit { it.copy(varietyCode = option.value, varietyName = option.label) }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            )

            // 7. ग्रेड / Grade
            FieldWrapper(
                label = if (isEnglish) "Grade" else "ग्रेड",
                isReused = SixRField.GRADE in reused,
                issue = issueMsg(SixRField.GRADE),
                content = {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        fieldMap.gradeOptions.forEach { option ->
                            FilterChip(
                                selected = draft.gradeCode == option.value,
                                onClick = { onEdit { it.copy(gradeCode = option.value) } },
                                label = { Text(option.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MandiSurfaceElevated,
                                    containerColor = Color.Transparent,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = draft.gradeCode == option.value,
                                    borderColor = MandiBorder,
                                    selectedBorderColor = MandiPrimaryAction,
                                )
                            )
                        }
                    }
                }
            )

            Divider(color = MandiBorder, modifier = Modifier.padding(vertical = 4.dp))

            // Read-only metrics: weight & rate
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(if (isEnglish) "Weight (Qtl)" else "वजन (क्विंटल)", fontSize = 12.sp, color = MandiTextSecondary)
                    Text(formatScaled(draft.weightGrams, 5), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MandiTextPrimary)
                }
                Column {
                    Text(if (isEnglish) "Rate (₹/Qtl)" else "भाव (₹/क्विंटल)", fontSize = 12.sp, color = MandiTextSecondary)
                    Text(formatScaled(draft.ratePaisaPerQuintal, 2), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MandiTextPrimary)
                }
            }

            state.fees?.let { fees ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(if (isEnglish) "Mandi Fee" else "मंडी शुल्क", fontSize = 12.sp, color = MandiTextSecondary)
                        Text(MandiMathEngine.formatRupees(fees.mandiFeePaisa), fontSize = 14.sp, color = MandiTextPrimary)
                    }
                    Column {
                        Text(if (isEnglish) "Cess" else "विकास उपकर", fontSize = 12.sp, color = MandiTextSecondary)
                        Text(MandiMathEngine.formatRupees(fees.cessPaisa), fontSize = 14.sp, color = MandiTextPrimary)
                    }
                }
            }

            val canFill = state.result.missing.isEmpty() && state.issues.isEmpty()
            Spacer(modifier = Modifier.height(8.dp))
            MandiPrimaryButton(
                text = if (isEnglish) "Fill portal" else "पोर्टल में भरें",
                onClick = onFill,
                enabled = canFill,
                fullWidth = true
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun FieldWrapper(
    label: String,
    caption: String? = null,
    isReused: Boolean = false,
    issue: String? = null,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        content()
        if (isReused) {
            Text("पिछली बार से / From last time", fontSize = 11.sp, color = MandiAmberDark)
        }
        if (caption != null) {
            Text(caption, fontSize = 11.sp, color = MandiTextSecondary)
        }
        if (issue != null) {
            Text(issue, fontSize = 12.sp, color = MandiRedText)
        }
    }
}

@Composable
private fun WorkingContent(step: FillStep, isEnglish: Boolean) {
    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                text = if (isEnglish) "Filling portal..." else "पोर्टल में भरा जा रहा है...",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiTextPrimary
            )

            val steps = listOf(
                FillStep.CROP to (if (isEnglish) "Commodity" else "कृषि उत्पाद"),
                FillStep.FEES to (if (isEnglish) "Fees" else "शुल्क"),
                FillStep.WEIGHT_RATE to (if (isEnglish) "Weight & Rate" else "तौल व भाव"),
                FillStep.READ_BACK to (if (isEnglish) "Read back" else "जांच")
            )

            steps.forEach { (s, label) ->
                val isCurrent = step == s
                val isPast = step.ordinal > s.ordinal
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label,
                        color = if (isCurrent) MandiPrimaryAction else if (isPast) MandiTextPrimary else MandiTextSecondary,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                    )
                    if (isCurrent) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MandiPrimaryAction)
                    } else if (isPast) {
                        Text("✓", color = MandiGreenText, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginContent(
    state: SixRUiState.Login,
    portal: PortalHandle,
    isEnglish: Boolean,
    onLogin: (String, String, String) -> Unit,
    onShowPortal: () -> Unit,
    onRetryFill: () -> Unit,
) {
    var username by remember(state.savedUsername) { mutableStateOf(state.savedUsername) }
    var password by remember { mutableStateOf("") }
    var captcha by remember(state.captcha) { mutableStateOf("") }

    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = if (isEnglish) "eMandi Login" else "ई-मंडी लॉगिन",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiTextPrimary
            )

            if (state.failed) {
                Text(
                    text = if (isEnglish) "Login failed" else "लॉगिन नहीं हुआ",
                    color = MandiRedText,
                    fontSize = 14.sp
                )
            }

            if (state.captcha == null) {
                Text(
                    text = if (state.needsOtp) {
                        if (isEnglish) "Enter the OTP on the portal" else "पोर्टल में OTP दर्ज करें"
                    } else {
                        if (isEnglish) "Log in on the portal" else "पोर्टल में लॉगिन करें"
                    },
                    color = MandiTextSecondary,
                    fontSize = 14.sp
                )
                MandiOutlinedButton(
                    text = if (isEnglish) "Show portal" else "पोर्टल देखें",
                    onClick = onShowPortal,
                    fullWidth = true
                )
                MandiPrimaryButton(
                    text = if (isEnglish) "Try again" else "फिर कोशिश करें",
                    onClick = onRetryFill,
                    fullWidth = true
                )
            } else {
                MandiFlatTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = if (isEnglish) "Username" else "उपयोगकर्ता नाम",
                )
                MandiFlatTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = if (isEnglish) "Password" else "पासवर्ड",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                portal.decodeImage(state.captcha)?.let { bitmap ->
                    Image(
                        bitmap = bitmap,
                        contentDescription = "Captcha",
                        modifier = Modifier
                            .height(50.dp)
                            .fillMaxWidth()
                            .border(1.dp, MandiBorder, RoundedCornerShape(4.dp))
                    )
                }
                MandiFlatTextField(
                    value = captcha,
                    onValueChange = { captcha = it },
                    label = if (isEnglish) "Captcha" else "कैप्चा कोड",
                )
                Spacer(modifier = Modifier.height(4.dp))
                MandiPrimaryButton(
                    text = if (isEnglish) "Log in" else "लॉगिन",
                    onClick = { onLogin(username, password, captcha) },
                    fullWidth = true
                )
            }
        }
    }
}

@Composable
private fun PickVarietyContent(
    options: List<PortalOption>,
    isEnglish: Boolean,
    onPick: (PortalOption) -> Unit,
) {
    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (isEnglish) "Pick Variety" else "किस्म चुनें",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiTextPrimary
            )
            options.forEach { option ->
                MandiOutlinedButton(
                    text = option.label,
                    onClick = { onPick(option) },
                    fullWidth = true
                )
            }
        }
    }
}

@Composable
private fun ReviewContent(
    review: SixRReview,
    portal: PortalHandle,
    isEnglish: Boolean,
    dryRun: Boolean,
    onConfirm: (String) -> Unit,
    onBackToSheet: () -> Unit,
) {
    var captchaText by remember(review) { mutableStateOf("") }
    var asking by remember(review) { mutableStateOf(false) }

    if (asking) {
        val draft = review.draft
        ConfirmDialog(
            title = if (isEnglish) "Issue 6R?" else "6R जारी करें?",
            lines = listOfNotNull(
                "${if (isEnglish) "Seller: " else "विक्रेता: "}${draft.sellerDetails}",
                "${if (isEnglish) "Crop: " else "फसल: "}${draft.cropName}",
                "${if (isEnglish) "Weight: " else "वजन: "}${formatScaled(draft.weightGrams, 5)} Qtl",
                "${if (isEnglish) "Rate: " else "भाव: "}₹${formatScaled(draft.ratePaisaPerQuintal, 2)}",
                "${if (isEnglish) "Total: " else "कुल: "}${MandiMathEngine.formatRupees(review.totalPaisa)}",
                (if (isEnglish) "Dry run: nothing will be submitted" else "ड्राई रन: कुछ जमा नहीं होगा").takeIf { dryRun },
            ),
            yes = if (isEnglish) "Yes" else "हाँ",
            no = if (isEnglish) "No" else "नहीं",
            onYes = { asking = false; onConfirm(captchaText) },
            onNo = { asking = false },
        )
    }

    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (isEnglish) "6R Review" else "6R प्रपत्र समीक्षा",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiTextPrimary
            )

            Text("${if (isEnglish) "Crop: " else "फसल: "}${review.draft.cropName} (${review.draft.varietyName})", color = MandiTextPrimary)
            Text("${if (isEnglish) "Seller: " else "विक्रेता: "}${review.draft.sellerDetails}", color = MandiTextPrimary)
            Text("${if (isEnglish) "Weight: " else "वजन: "}${formatScaled(review.draft.weightGrams, 5)} Qtl", color = MandiTextPrimary)
            Text("${if (isEnglish) "Rate: " else "भाव: "}₹${formatScaled(review.draft.ratePaisaPerQuintal, 2)}", color = MandiTextPrimary)

            Divider(color = MandiBorder)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (isEnglish) "Portal Amount" else "पोर्टल माल राशि", color = MandiTextSecondary)
                Text(MandiMathEngine.formatRupees(review.amountPaisa), color = MandiTextPrimary, fontWeight = FontWeight.SemiBold)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (isEnglish) "Mandi Fee" else "मंडी शुल्क", color = MandiTextSecondary)
                Text(MandiMathEngine.formatRupees(review.mandiFeePaisa), color = MandiTextPrimary)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (isEnglish) "Cess" else "विकास उपकर", color = MandiTextSecondary)
                Text(MandiMathEngine.formatRupees(review.cessPaisa), color = MandiTextPrimary)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (isEnglish) "Total Amount" else "कुल राशि", color = MandiTextPrimary, fontWeight = FontWeight.Bold)
                Text(MandiMathEngine.formatRupees(review.totalPaisa), color = MandiTextPrimary, fontWeight = FontWeight.Bold)
            }

            if (review.feesDiffer) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MandiAmberLight, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (isEnglish) "Calculated fees differ from portal:" else "हमारे शुल्क और पोर्टल में अंतर:",
                            color = MandiAmberDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        review.ourFees?.let { ours ->
                            Text(
                                "Mandi Fee: ${MandiMathEngine.formatRupees(ours.mandiFeePaisa)} vs ${MandiMathEngine.formatRupees(review.mandiFeePaisa)}",
                                fontSize = 12.sp,
                                color = MandiAmberDark
                            )
                            Text(
                                "Cess: ${MandiMathEngine.formatRupees(ours.cessPaisa)} vs ${MandiMathEngine.formatRupees(review.cessPaisa)}",
                                fontSize = 12.sp,
                                color = MandiAmberDark
                            )
                        }
                    }
                }
            }

            portal.decodeImage(review.captcha)?.let { bitmap ->
                Image(
                    bitmap = bitmap,
                    contentDescription = "Captcha",
                    modifier = Modifier
                        .height(50.dp)
                        .fillMaxWidth()
                        .border(1.dp, MandiBorder, RoundedCornerShape(4.dp))
                )
            }
            MandiFlatTextField(
                value = captchaText,
                onValueChange = { captchaText = it },
                label = if (isEnglish) "Captcha" else "कैप्चा कोड",
            )

            MandiPrimaryButton(
                text = if (isEnglish) "Issue" else "जारी करें",
                onClick = { asking = true },
                enabled = captchaText.isNotBlank(),
                fullWidth = true
            )

            MandiOutlinedButton(
                text = if (isEnglish) "Back" else "वापस",
                onClick = onBackToSheet,
                fullWidth = true
            )
        }
    }
}

@Composable
private fun StoppedContent(
    state: SixRUiState.Stopped,
    isEnglish: Boolean,
    onRetry: () -> Unit,
    onEditSheet: () -> Unit,
    onShowPortal: () -> Unit,
) {
    val outcome = state.outcome
    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (isEnglish) "Stopped" else "रुक गया",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiRedText
            )

            val desc = outcome.message ?: when (outcome.reason) {
                StopReason.FORM_CHANGED, StopReason.NOT_MAPPED ->
                    if (isEnglish) "eMandi form changed, please fill manually" else "ई-मंडी फ़ॉर्म बदल गया है, हाथ से भरें"
                StopReason.TIMEOUT ->
                    if (isEnglish) "Portal did not respond" else "पोर्टल ने जवाब नहीं दिया"
                StopReason.READ_BACK ->
                    if (isEnglish) "Portal values differ" else "पोर्टल में अलग मान"
                StopReason.PORTAL_ALERT ->
                    if (isEnglish) "Portal alert" else "पोर्टल सूचना"
                StopReason.LOAD_FAILED ->
                    if (isEnglish) "Page did not load" else "पेज नहीं खुला"
            }

            Text(text = desc, color = if (outcome.reason == StopReason.READ_BACK) MandiRedText else MandiTextPrimary)

            if (outcome.fields.isNotEmpty()) {
                Text(
                    text = "${if (isEnglish) "Fields: " else "फ़ील्ड: "}${outcome.fields.joinToString()}",
                    fontSize = 12.sp,
                    color = MandiRedText
                )
            }

            // A void or khaate slip has nothing to retry.
            if (outcome.reason != StopReason.NOT_MAPPED || outcome.message == null) {
                Spacer(modifier = Modifier.height(6.dp))
                MandiPrimaryButton(
                    text = if (isEnglish) "Retry" else "फिर भरें",
                    onClick = onRetry,
                    fullWidth = true
                )
                MandiOutlinedButton(
                    text = if (isEnglish) "Edit sheet" else "शीट बदलें",
                    onClick = onEditSheet,
                    fullWidth = true
                )
                MandiOutlinedButton(
                    text = if (isEnglish) "Show portal" else "पोर्टल देखें",
                    onClick = onShowPortal,
                    fullWidth = true
                )
            }
        }
    }
}

@Composable
private fun ExistingContent(
    record: SixRRecord,
    isEnglish: Boolean,
    onCheckResult: () -> Unit,
    onBack: () -> Unit,
) {
    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (isEnglish) "Existing 6R" else "6R प्रपत्र स्थिति",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiTextPrimary
            )

            when (record.status) {
                SixRStatus.ISSUED -> {
                    Text(
                        text = "6R: ${record.serialNumber.orEmpty()}",
                        color = MandiGreenText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    DuplicateSixRWarning(record, isEnglish)
                }
                SixRStatus.SENT -> {
                    Text(
                        text = if (isEnglish) "Result not checked" else "नतीजा जांचना बाकी",
                        color = MandiAmberDark,
                        fontSize = 14.sp
                    )
                    MandiPrimaryButton(
                        text = if (isEnglish) "Check result" else "नतीजा जांचें",
                        onClick = onCheckResult,
                        fullWidth = true
                    )
                }
                else -> {}
            }

            Spacer(modifier = Modifier.height(4.dp))
            MandiOutlinedButton(
                text = if (isEnglish) "Back" else "वापस",
                onClick = onBack,
                fullWidth = true
            )
        }
    }
}

@Composable
internal fun ConfirmDialog(
    title: String,
    lines: List<String>,
    yes: String,
    no: String,
    onYes: () -> Unit,
    onNo: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onNo,
        containerColor = MandiSurface,
        title = { Text(title, color = MandiTextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                lines.forEach { Text(it, color = MandiTextPrimary) }
            }
        },
        confirmButton = { TextButton(onClick = onYes) { Text(yes, color = MandiTextPrimary, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onNo) { Text(no, color = MandiTextSecondary) } },
    )
}

@Composable
private fun DoneContent(state: SixRUiState.Done, isEnglish: Boolean, onBack: () -> Unit) {
    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = when {
                    state.dryRun -> if (isEnglish) "Dry run complete" else "ड्राई रन पूरा"
                    else -> if (isEnglish) "6R issued" else "6R जारी हुआ"
                },
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiGreenText
            )
            state.serial?.let {
                Text(text = it, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MandiTextPrimary)
            }
            MandiOutlinedButton(
                text = if (isEnglish) "Back" else "वापस",
                onClick = onBack,
                fullWidth = true
            )
        }
    }
}

@Composable
private fun NotSubmittedContent(message: String?, isEnglish: Boolean, onRetry: () -> Unit) {
    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (isEnglish) "6R was not issued" else "6R जारी नहीं हुआ",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiRedText
            )
            message?.let { Text(it, color = MandiTextPrimary) }
            MandiPrimaryButton(
                text = if (isEnglish) "Fill again" else "फिर भरें",
                onClick = onRetry,
                fullWidth = true
            )
        }
    }
}

@Composable
private fun CheckResultContent(
    state: SixRUiState.CheckResult,
    isEnglish: Boolean,
    onIssued: (String) -> Unit,
    onCheckAgain: () -> Unit,
    onNotIssued: () -> Unit,
    onShowPortal: () -> Unit,
) {
    var picked by remember(state) { mutableStateOf<String?>(null) }
    var typed by remember(state) { mutableStateOf("") }
    var askNotIssued by remember(state) { mutableStateOf(false) }
    val yes = if (isEnglish) "Yes" else "हाँ"
    val no = if (isEnglish) "No" else "नहीं"
    val thisIsIt = if (isEnglish) "This is it" else "यही है"

    picked?.let { serial ->
        ConfirmDialog(
            title = if (isEnglish) "Is this the voucher?" else "क्या यही वाउचर है?",
            lines = listOf("6R: $serial"),
            yes = yes,
            no = no,
            onYes = { picked = null; onIssued(serial) },
            onNo = { picked = null },
        )
    }
    if (askNotIssued) {
        ConfirmDialog(
            title = if (isEnglish) "Not issued?" else "जारी नहीं हुआ?",
            lines = listOf(
                if (isEnglish) "Checked on the portal that no voucher exists?"
                else "पोर्टल में देख लिया कि वाउचर नहीं बना?"
            ),
            yes = yes,
            no = no,
            onYes = { askNotIssued = false; onNotIssued() },
            onNo = { askNotIssued = false },
        )
    }

    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (isEnglish) "Result check" else "नतीजा जांच",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiTextPrimary
            )
            Text(
                "${state.record.cropName}, ${formatScaled(state.record.weightGrams, 5)} Qtl, " +
                    "₹${formatScaled(state.record.ratePaisaPerQuintal, 2)}",
                color = MandiTextSecondary
            )
            when (val result = state.result) {
                is IssuedResult.Found -> {
                    if (result.slips.isEmpty()) {
                        Text(if (isEnglish) "No voucher found" else "कोई वाउचर नहीं मिला", color = MandiTextPrimary)
                    }
                    result.slips.forEach { slip ->
                        MandiCard(modifier = Modifier.fillMaxWidth()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(slip.serial, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MandiTextPrimary)
                                Text("${slip.crop}, ${slip.weight}, ${slip.rate}", color = MandiTextSecondary)
                                if (slip.matches) {
                                    Text(
                                        if (isEnglish) "Matches" else "मेल खाता",
                                        color = MandiGreenText,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                MandiOutlinedButton(text = thisIsIt, onClick = { picked = slip.serial }, fullWidth = true)
                            }
                        }
                    }
                }
                IssuedResult.NotMapped -> {
                    Text(
                        if (isEnglish) "The list cannot be read yet, check it on the portal"
                        else "सूची अपने आप नहीं पढ़ी जा सकती, पोर्टल में देखें",
                        color = MandiTextPrimary
                    )
                    MandiFlatTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        label = if (isEnglish) "6R serial number" else "6R क्रमांक",
                    )
                    MandiOutlinedButton(
                        text = thisIsIt,
                        onClick = { picked = typed.trim() },
                        enabled = typed.isNotBlank(),
                        fullWidth = true
                    )
                }
                IssuedResult.Failed -> Text(
                    if (isEnglish) "The list did not load" else "सूची नहीं खुली",
                    color = MandiRedText
                )
                IssuedResult.NeedLogin -> {} // shown as the login screen instead
            }
            MandiPrimaryButton(
                text = if (isEnglish) "Check again" else "फिर जांचें",
                onClick = onCheckAgain,
                fullWidth = true
            )
            MandiOutlinedButton(
                text = if (isEnglish) "Not issued" else "जारी नहीं हुआ",
                onClick = { askNotIssued = true },
                fullWidth = true
            )
            MandiOutlinedButton(
                text = if (isEnglish) "Show portal" else "पोर्टल देखें",
                onClick = onShowPortal,
                fullWidth = true
            )
        }
    }
}
