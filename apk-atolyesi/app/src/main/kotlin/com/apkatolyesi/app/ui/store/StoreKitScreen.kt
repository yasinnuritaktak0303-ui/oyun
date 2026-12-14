package com.apkatolyesi.app.ui.store

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkatolyesi.app.R
import com.apkatolyesi.app.ui.common.BackTopBar
import com.apkatolyesi.app.ui.common.MessageEffect
import com.apkatolyesi.app.ui.common.NoticeCard
import com.apkatolyesi.app.ui.common.NoticeKind
import com.apkatolyesi.app.ui.common.SectionCard
import com.apkatolyesi.app.util.FileExport

private fun checklistTitle(item: ChecklistItem): Int = when (item) {
    ChecklistItem.DESCRIPTION -> R.string.check_description
    ChecklistItem.SCREENSHOTS -> R.string.check_screenshots
    ChecklistItem.ICON -> R.string.check_icon
    ChecklistItem.FEATURE_GRAPHIC -> R.string.check_feature_graphic
    ChecklistItem.PRIVACY_POLICY -> R.string.check_privacy_policy
    ChecklistItem.DATA_SAFETY -> R.string.check_data_safety
    ChecklistItem.CONTENT_RATING -> R.string.check_content_rating
    ChecklistItem.TARGET_AUDIENCE -> R.string.check_target_audience
    ChecklistItem.APP_ACCESS -> R.string.check_app_access
    ChecklistItem.ADS -> R.string.check_ads
}

private fun checklistHint(item: ChecklistItem): Int = when (item) {
    ChecklistItem.DESCRIPTION -> R.string.check_description_hint
    ChecklistItem.SCREENSHOTS -> R.string.check_screenshots_hint
    ChecklistItem.ICON -> R.string.check_icon_hint
    ChecklistItem.FEATURE_GRAPHIC -> R.string.check_feature_graphic_hint
    ChecklistItem.PRIVACY_POLICY -> R.string.check_privacy_policy_hint
    ChecklistItem.DATA_SAFETY -> R.string.check_data_safety_hint
    ChecklistItem.CONTENT_RATING -> R.string.check_content_rating_hint
    ChecklistItem.TARGET_AUDIENCE -> R.string.check_target_audience_hint
    ChecklistItem.APP_ACCESS -> R.string.check_app_access_hint
    ChecklistItem.ADS -> R.string.check_ads_hint
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StoreKitScreen(onBack: () -> Unit, viewModel: StoreKitViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val project by viewModel.project.collectAsStateWithLifecycle()
    val icon by viewModel.icon.collectAsStateWithLifecycle()
    val feature by viewModel.feature.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val shareTitle = stringResource(R.string.action_share)
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    MessageEffect(viewModel.messages, snackbar)

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingAction
        pendingAction = null
        if (granted) action?.invoke()
    }

    fun withStorage(action: () -> Unit) {
        if (FileExport.needsLegacyPermission() &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingAction = action
            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            action()
        }
    }

    Scaffold(
        topBar = { BackTopBar(title = stringResource(R.string.store_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val cardModifier = Modifier.widthIn(max = 720.dp)
            SectionCard(stringResource(R.string.store_icon_title), cardModifier) {
                Text(stringResource(R.string.store_icon_info), style = MaterialTheme.typography.bodySmall)
                icon?.let { bitmap ->
                    Image(bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.size(160.dp).clip(RoundedCornerShape(24.dp)))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { withStorage { viewModel.saveImage(bitmap, "ikon-512.png") } }) {
                            Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                            Text(stringResource(R.string.store_save_gallery), modifier = Modifier.padding(start = 8.dp))
                        }
                        OutlinedButton(onClick = {
                            FileExport.shareBytes(context, com.apkatolyesi.app.util.StoreGraphics.png(bitmap), "ikon-512.png", shareTitle)
                        }) { Icon(Icons.Filled.Share, contentDescription = shareTitle) }
                    }
                } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            SectionCard(stringResource(R.string.store_feature_title), cardModifier) {
                Text(stringResource(R.string.store_feature_info), style = MaterialTheme.typography.bodySmall)
                feature?.let { bitmap ->
                    Image(
                        bitmap.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1024f / 500f).clip(RoundedCornerShape(8.dp)),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { withStorage { viewModel.saveImage(bitmap, "one-cikan-gorsel-1024x500.png") } }) {
                            Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                            Text(stringResource(R.string.store_save_gallery), modifier = Modifier.padding(start = 8.dp))
                        }
                        OutlinedButton(onClick = {
                            FileExport.shareBytes(context, com.apkatolyesi.app.util.StoreGraphics.png(bitmap), "one-cikan-gorsel.png", shareTitle)
                        }) { Icon(Icons.Filled.Share, contentDescription = shareTitle) }
                    }
                } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            SectionCard(stringResource(R.string.store_privacy_title), cardModifier) {
                Text(stringResource(R.string.store_privacy_info), style = MaterialTheme.typography.bodySmall)
                val p = project
                if (p != null && p.contactEmail.isBlank()) {
                    NoticeCard(stringResource(R.string.store_privacy_need_email), NoticeKind.WARNING)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { withStorage { viewModel.savePrivacyPolicy() } }) { Text(stringResource(R.string.store_privacy_save)) }
                    OutlinedButton(onClick = {
                        viewModel.privacyPolicyHtml()?.let { FileExport.shareBytes(context, it.toByteArray(Charsets.UTF_8), "gizlilik-politikasi.html", shareTitle) }
                    }) { Text(shareTitle) }
                    OutlinedButton(onClick = viewModel::addPrivacyPolicyToProject) { Text(stringResource(R.string.store_privacy_add)) }
                }
            }
            SectionCard(stringResource(R.string.store_checklist_title), cardModifier) {
                val checked = project?.checkedItems() ?: emptySet()
                Text(
                    stringResource(R.string.store_checklist_progress, ChecklistItem.entries.count { it.key in checked }, ChecklistItem.entries.size),
                    style = MaterialTheme.typography.labelLarge,
                )
                ChecklistItem.entries.forEach { item ->
                    val isChecked = item.key in checked
                    Row(
                        Modifier.fillMaxWidth().clickable { viewModel.setChecked(item, !isChecked) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Checkbox(checked = isChecked, onCheckedChange = { viewModel.setChecked(item, it) })
                        Column(Modifier.padding(start = 4.dp, top = 12.dp)) {
                            Text(stringResource(checklistTitle(item)), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(checklistHint(item)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
